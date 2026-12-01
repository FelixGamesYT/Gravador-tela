package com.example.recording

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.os.Build
import android.os.Process
import com.example.logging.AppLogger
import com.example.model.AudioSourceOption
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Independent multi-threaded audio capture, timestamp-aligned mixing, and AAC encoder pipeline.
 *
 * - Dynamically negotiates native mixer sample rate (48 kHz preferred, 44.1 kHz fallback).
 * - Microphone and internal AudioPlaybackCapture run at THREAD_PRIORITY_AUDIO on independent threads.
 * - Symmetric read-arrival PLL keeps Mic and Internal locked on a shared CLOCK_MONOTONIC timebase
 *   without OEM AudioTimestamp pipeline-offset echo.
 * - Discards startup preamp transients, strips microphone DC offset, and applies 5ms edge ramps
 *   at start/resume to eliminate 00:00 clicks and boundary crackle.
 */
class AudioCaptureMixer(
    private val context: Context,
    private val audioOption: AudioSourceOption,
    private val mediaProjection: MediaProjection?,
    initialMuxerCoordinator: MediaMuxerCoordinator? = null,
    private val sessionClock: RecordingSessionClock,
    private val initialMicGain: Float = 1.0f,
    private val initialInternalGain: Float = 1.0f,
    private val onAudioLevel: (Float) -> Unit,
    private val onWarning: (String) -> Unit
) {
    private val tag = "AudioCaptureMixer"
    @Volatile
    private var muxerCoordinator: MediaMuxerCoordinator? = initialMuxerCoordinator

    val sampleRate: Int = resolveNativeSampleRate(context)
    private val outputChannelCount = 2
    private val audioEncoding = AudioFormat.ENCODING_PCM_16BIT
    private val bitRate = 128_000
    private val mixChunkFrames = 1024
    private val fadeDurationFrames = (sampleRate / 200).coerceAtLeast(128) // ~5 ms

    private val timelineMixer = AudioTimelineMixer(
        sampleRate = sampleRate,
        outputChannels = outputChannelCount,
        micGain = initialMicGain,
        internalGain = initialInternalGain
    )

    private var micRecord: AudioRecord? = null
    private var micChannels = 1
    private var internalRecord: AudioRecord? = null
    private var internalChannels = 2

    private var audioCodec: MediaCodec? = null
    private var micThread: Thread? = null
    private var internalThread: Thread? = null
    private var mixThread: Thread? = null
    private var drainThread: Thread? = null

    private val isRunning = AtomicBoolean(false)
    private val isPaused = AtomicBoolean(false)
    private val stopRequested = AtomicBoolean(false)
    private val resumeGeneration = AtomicInteger(0)

    private var ptsAnchorUs = -1L
    private var totalEncodedFrames = 0L
    private var lastPtsUs = -1L
    private var lastLevelEmitMs = 0L

    fun attachMuxer(muxer: MediaMuxerCoordinator) {
        muxerCoordinator = muxer
    }

    fun updateGains(micGain: Float, internalGain: Float) {
        timelineMixer.activeMicGain = micGain.coerceIn(0f, 2f)
        timelineMixer.activeInternalGain = internalGain.coerceIn(0f, 2f)
    }

    /**
     * Opens AudioRecord sources and configures MediaCodec AAC before MediaMuxer starts,
     * so if audio hardware is unavailable we know cleanly without restarting MediaMuxer.
     */
    @SuppressLint("MissingPermission")
    fun prepare(): Boolean {
        if (audioOption == AudioSourceOption.NONE) return false

        val wantMic = audioOption.usesMic
        val wantInternal = audioOption.usesInternal

        if (wantMic) {
            val (rec, ch) = createMicRecord()
            micRecord = rec
            micChannels = ch
            if (micRecord == null) {
                val msg = "Microfone indisponível neste momento."
                AppLogger.w(tag, msg)
                onWarning(msg)
            }
        }

        if (wantInternal) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && mediaProjection != null) {
                val (rec, ch) = createInternalAudioRecord(mediaProjection)
                internalRecord = rec
                internalChannels = ch
                if (internalRecord == null) {
                    val msg = "Captura de áudio interno indisponível para este modo."
                    AppLogger.w(tag, msg)
                    onWarning(msg)
                }
            } else {
                val msg = "Áudio interno exige Android 10+ e Modo Tela."
                AppLogger.w(tag, msg)
                onWarning(msg)
            }
        }

        if (micRecord == null && internalRecord == null) {
            AppLogger.w(tag, "Nenhuma fonte de áudio inicializada; gravando sem trilha de áudio.")
            return false
        }

        runCatching { micRecord?.startRecording() }
            .onFailure { AppLogger.e(tag, "Falha startRecording Mic", it) }
        if (micRecord != null && micRecord?.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            AppLogger.w(tag, "Microfone não entrou em RECORDSTATE_RECORDING; liberando.")
            runCatching { micRecord?.release() }
            micRecord = null
            onWarning("Microfone ocupado por outro app.")
        }

        runCatching { internalRecord?.startRecording() }
            .onFailure { AppLogger.e(tag, "Falha startRecording Interno", it) }
        if (internalRecord != null && internalRecord?.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            AppLogger.w(tag, "Áudio interno não entrou em RECORDSTATE_RECORDING; liberando.")
            runCatching { internalRecord?.release() }
            internalRecord = null
            onWarning("Áudio interno bloqueado pelo sistema.")
        }

        if (micRecord == null && internalRecord == null) {
            AppLogger.w(tag, "Nenhuma trilha de áudio ativa após startRecording; seguindo somente com vídeo.")
            return false
        }

        val maxInputBytes = mixChunkFrames * outputChannelCount * 2 * 4
        val format = MediaFormat.createAudioFormat(
            MediaFormat.MIMETYPE_AUDIO_AAC,
            sampleRate,
            outputChannelCount
        ).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, bitRate)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, maxInputBytes)
        }

        try {
            audioCodec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
                configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                start()
            }
        } catch (e: Exception) {
            AppLogger.e(tag, "Erro ao configurar encoder AAC", e)
            releaseRecordsOnly()
            audioCodec = null
            return false
        }
        return true
    }

    fun startLoops() {
        if (audioCodec == null || isRunning.get()) return
        timelineMixer.resetTimeline()
        isRunning.set(true)
        stopRequested.set(false)
        ptsAnchorUs = -1L
        totalEncodedFrames = 0L
        lastPtsUs = -1L
        resumeGeneration.set(0)

        drainThread = Thread({ drainLoop() }, "AudioDrainThread").apply { start() }
        if (micRecord != null) {
            micThread = Thread({
                captureSourceLoop(
                    record = micRecord!!,
                    channels = micChannels,
                    stream = timelineMixer.micStream,
                    isMicSource = true,
                    sourceLabel = "Microfone"
                )
            }, "MicCaptureThread").apply { start() }
        }
        if (internalRecord != null) {
            internalThread = Thread({
                captureSourceLoop(
                    record = internalRecord!!,
                    channels = internalChannels,
                    stream = timelineMixer.internalStream,
                    isMicSource = false,
                    sourceLabel = "Áudio Interno"
                )
            }, "InternalAudioCaptureThread").apply { start() }
        }
        mixThread = Thread({ mixAndEncodeLoop() }, "AudioMixThread").apply { start() }

        AppLogger.i(
            tag,
            "Áudio iniciado (${sampleRate}Hz): opção=${audioOption.name}, mic=${micRecord != null}(${micChannels}ch, gain=${timelineMixer.activeMicGain}), interno=${internalRecord != null}(${internalChannels}ch, gain=${timelineMixer.activeInternalGain})"
        )
    }

    @SuppressLint("MissingPermission")
    private fun createMicRecord(): Pair<AudioRecord?, Int> {
        val sources = intArrayOf(
            MediaRecorder.AudioSource.MIC,
            MediaRecorder.AudioSource.CAMCORDER,
            MediaRecorder.AudioSource.DEFAULT
        )
        val channelConfigs = listOf(
            AudioFormat.CHANNEL_IN_MONO to 1,
            AudioFormat.CHANNEL_IN_STEREO to 2
        )

        for ((mask, chCount) in channelConfigs) {
            val minBuf = AudioRecord.getMinBufferSize(sampleRate, mask, audioEncoding)
            if (minBuf <= 0) continue
            val bufBytes = (minBuf * 2).coerceAtLeast(4096)

            for (source in sources) {
                try {
                    val rec = AudioRecord(source, sampleRate, mask, audioEncoding, bufBytes)
                    if (rec.state == AudioRecord.STATE_INITIALIZED) {
                        return rec to chCount
                    }
                    rec.release()
                } catch (e: Exception) {
                    AppLogger.w(tag, "Tentativa Mic source=$source ch=$chCount falhou: ${e.message}")
                }
            }
        }
        return null to 1
    }

    @SuppressLint("MissingPermission")
    private fun createInternalAudioRecord(projection: MediaProjection): Pair<AudioRecord?, Int> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null to 2
        val channelConfigs = listOf(
            AudioFormat.CHANNEL_IN_STEREO to 2,
            AudioFormat.CHANNEL_IN_MONO to 1
        )
        for ((mask, chCount) in channelConfigs) {
            val minBuf = AudioRecord.getMinBufferSize(sampleRate, mask, audioEncoding)
            if (minBuf <= 0) continue
            val bufBytes = (minBuf * 2).coerceAtLeast(8192)
            try {
                val config = AudioPlaybackCaptureConfiguration.Builder(projection)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                    .build()
                val format = AudioFormat.Builder()
                    .setEncoding(audioEncoding)
                    .setSampleRate(sampleRate)
                    .setChannelMask(mask)
                    .build()
                val rec = AudioRecord.Builder()
                    .setAudioFormat(format)
                    .setBufferSizeInBytes(bufBytes)
                    .setAudioPlaybackCaptureConfig(config)
                    .build()
                if (rec.state == AudioRecord.STATE_INITIALIZED) {
                    return rec to chCount
                }
                rec.release()
            } catch (e: Exception) {
                AppLogger.e(tag, "Erro AudioPlaybackCapture ch=$chCount", e)
            }
        }
        return null to 2
    }

    fun setPaused(paused: Boolean) {
        val wasPaused = isPaused.getAndSet(paused)
        if (paused) {
            onAudioLevel(0f)
        } else if (wasPaused && !paused) {
            timelineMixer.resetTimeline()
            ptsAnchorUs = -1L
            totalEncodedFrames = 0L
            resumeGeneration.incrementAndGet()
        }
    }

    private fun captureSourceLoop(
        record: AudioRecord,
        channels: Int,
        stream: AudioTimelineMixer.TimestampedStream,
        isMicSource: Boolean,
        sourceLabel: String
    ) {
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO) }

        val readFrames = 512
        val readBuf = ShortArray(readFrames * channels)
        val nsPerFrame = 1_000_000_000.0 / sampleRate

        // Flush any stale audio pre-buffered during setup before capture loops launched
        val flushBuf = ShortArray(readFrames * channels)
        for (i in 0 until 8) {
            val flushed = record.read(flushBuf, 0, flushBuf.size, AudioRecord.READ_NON_BLOCKING)
            if (flushed <= 0) break
        }

        // First-order DC-blocker state per channel (removes mic preamp DC step / click)
        val dcPrevX = FloatArray(channels)
        val dcPrevY = FloatArray(channels)

        // Discard initial ~16ms turn-on transient on mic and ramp 5ms fade-in cleanly
        var discardFramesRemaining = if (isMicSource) (sampleRate / 60) else 0
        var fadeFramesRemaining = fadeDurationFrames
        var fadeFrameProgress = 0
        var seenResumeGen = resumeGeneration.get()

        // Smoothed PLL read-arrival clock (keeps Mic & Internal locked on CLOCK_MONOTONIC)
        var pllEndNs = Long.MIN_VALUE

        while (isRunning.get() && !stopRequested.get()) {
            val readShorts = record.read(readBuf, 0, readBuf.size, AudioRecord.READ_BLOCKING)
            if (readShorts < 0) {
                if (!stopRequested.get()) {
                    AppLogger.w(tag, "Erro na leitura de $sourceLabel: code=$readShorts")
                }
                break
            }
            if (readShorts == 0) continue

            val framesJustRead = readShorts / channels
            if (framesJustRead <= 0) continue
            val nowNs = System.nanoTime()

            if (isPaused.get()) {
                pllEndNs = Long.MIN_VALUE
                continue
            }

            val currentGen = resumeGeneration.get()
            if (currentGen != seenResumeGen) {
                seenResumeGen = currentGen
                fadeFramesRemaining = fadeDurationFrames
                fadeFrameProgress = 0
                pllEndNs = Long.MIN_VALUE
            }

            val stereo = FloatArray(framesJustRead * 2)
            for (f in 0 until framesJustRead) {
                var l = readBuf[f * channels].toFloat() / 32768f
                var r = if (channels >= 2) readBuf[f * channels + 1].toFloat() / 32768f else l

                if (isMicSource) {
                    val outL = l - dcPrevX[0] + 0.995f * dcPrevY[0]
                    dcPrevX[0] = l
                    dcPrevY[0] = outL
                    l = outL.coerceIn(-1f, 1f)

                    if (channels >= 2) {
                        val outR = r - dcPrevX[1] + 0.995f * dcPrevY[1]
                        dcPrevX[1] = r
                        dcPrevY[1] = outR
                        r = outR.coerceIn(-1f, 1f)
                    } else {
                        r = l
                    }
                }

                if (discardFramesRemaining > 0) {
                    discardFramesRemaining--
                    stereo[f * 2] = 0f
                    stereo[f * 2 + 1] = 0f
                    continue
                }

                if (fadeFramesRemaining > 0) {
                    val gain = (fadeFrameProgress.toFloat() / fadeDurationFrames.toFloat()).coerceIn(0f, 1f)
                    l *= gain
                    r *= gain
                    fadeFrameProgress++
                    fadeFramesRemaining--
                }

                stereo[f * 2] = l
                stereo[f * 2 + 1] = r
            }

            if (discardFramesRemaining > 0 && framesJustRead <= discardFramesRemaining + 1) {
                // Entire chunk was turn-on transient warm-up
                pllEndNs = Long.MIN_VALUE
                continue
            }

            val chunkDurationNs = (framesJustRead * nsPerFrame).roundToLong()
            pllEndNs = if (pllEndNs == Long.MIN_VALUE || abs(nowNs - (pllEndNs + chunkDurationNs)) > 40_000_000L) {
                nowNs
            } else {
                val predicted = pllEndNs + chunkDurationNs
                val blended = (predicted * 0.90 + nowNs * 0.10).roundToLong()
                blended.coerceIn(nowNs - 12_000_000L, nowNs + 6_000_000L)
            }

            stream.pushNormalizedStereo(
                stereoSamples = stereo,
                frameCount = framesJustRead,
                endTimestampNs = pllEndNs,
                wallNowNs = nowNs
            )
        }
    }

    private fun mixAndEncodeLoop() {
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO) }

        val useMic = micRecord != null
        val useInternal = internalRecord != null
        val mixedShorts = ShortArray(mixChunkFrames * outputChannelCount)
        val byteBuf = ByteArray(mixChunkFrames * outputChannelCount * 2)
        val startWallMs = System.currentTimeMillis()
        val chunkDurationUs = (mixChunkFrames * 1_000_000L) / sampleRate
        var idleSilenceSent = false

        while (isRunning.get() && !stopRequested.get()) {
            if (isPaused.get()) {
                sleepQuietly(12L)
                continue
            }

            val elapsedStartMs = System.currentTimeMillis() - startWallMs
            if (!timelineMixer.tryAnchorCursor(useMic, useInternal, elapsedStartMs)) {
                if (!useMic && useInternal && elapsedStartMs > 120L && !idleSilenceSent) {
                    val silencePtsUs = nextContinuousPtsUs(sessionClock.mediaTimeUs(System.nanoTime()), mixChunkFrames)
                    queuePcmToEncoder(ByteArray(byteBuf.size), byteBuf.size, silencePtsUs)
                    idleSilenceSent = true
                }
                sleepQuietly(8L)
                continue
            }

            val nowNs = System.nanoTime()
            val latestEnd = maxOf(
                if (useMic) timelineMixer.micStream.latestEndNs else Long.MIN_VALUE,
                if (useInternal) timelineMixer.internalStream.latestEndNs else Long.MIN_VALUE
            )
            timelineMixer.clampLagBehindWallClock(latestEnd)

            if (!timelineMixer.isNextWindowReady(useMic, useInternal, mixChunkFrames, nowNs)) {
                if (!useMic && useInternal &&
                    timelineMixer.internalStream.lastActivityWallNs > 0L &&
                    nowNs - timelineMixer.internalStream.lastActivityWallNs > 80_000_000L
                ) {
                    val ptsUs = nextContinuousPtsUs(sessionClock.mediaTimeUs(timelineMixer.currentCursorNs()), mixChunkFrames)
                    queuePcmToEncoder(ByteArray(byteBuf.size), byteBuf.size, ptsUs)
                    timelineMixer.mixNextChunk(false, false, mixChunkFrames, mixedShorts)
                } else {
                    sleepQuietly(6L)
                }
                continue
            }

            val result = timelineMixer.mixNextChunk(useMic, useInternal, mixChunkFrames, mixedShorts)
            if (result == null) {
                sleepQuietly(6L)
                continue
            }

            val nowMs = System.currentTimeMillis()
            if (nowMs - lastLevelEmitMs >= 70L) {
                lastLevelEmitMs = nowMs
                onAudioLevel((result.rmsLevel * 2.4f).coerceIn(0f, 1f))
            }

            ByteBuffer.wrap(byteBuf, 0, byteBuf.size)
                .order(ByteOrder.LITTLE_ENDIAN)
                .asShortBuffer()
                .put(mixedShorts, 0, mixedShorts.size)

            val ptsUs = nextContinuousPtsUs(sessionClock.mediaTimeUs(result.windowStartNs), result.frameCount)
            queuePcmToEncoder(byteBuf, byteBuf.size, ptsUs)
        }

        signalEncoderEos(chunkDurationUs)
        onAudioLevel(0f)
    }

    private fun nextContinuousPtsUs(sessionUs: Long, frameCount: Int): Long {
        if (ptsAnchorUs < 0L) {
            ptsAnchorUs = maxOf(sessionUs, if (lastPtsUs >= 0L) lastPtsUs + 1_000L else 0L)
            totalEncodedFrames = 0L
        }
        val nextPts = ptsAnchorUs + (totalEncodedFrames * 1_000_000L) / sampleRate
        val clamped = if (lastPtsUs >= 0L && nextPts <= lastPtsUs) lastPtsUs + 1_000L else nextPts
        totalEncodedFrames += frameCount
        lastPtsUs = clamped
        return clamped
    }

    private fun queuePcmToEncoder(data: ByteArray, sizeBytes: Int, ptsUs: Long) {
        val codec = audioCodec ?: return
        val frameAlign = outputChannelCount * 2
        var offset = 0
        var chunkPtsUs = ptsUs
        while (offset < sizeBytes && isRunning.get() && !stopRequested.get()) {
            val inputIndex = try {
                codec.dequeueInputBuffer(10_000L)
            } catch (_: Exception) {
                return
            }
            if (inputIndex >= 0) {
                val inputBuffer = codec.getInputBuffer(inputIndex) ?: return
                inputBuffer.clear()
                val rawChunk = minOf(inputBuffer.remaining(), sizeBytes - offset)
                val chunk = (rawChunk / frameAlign) * frameAlign
                if (chunk <= 0) break
                inputBuffer.put(data, offset, chunk)
                val chunkFrames = chunk / frameAlign
                offset += chunk
                runCatching {
                    codec.queueInputBuffer(inputIndex, 0, chunk, chunkPtsUs, 0)
                }
                chunkPtsUs += (chunkFrames * 1_000_000L) / sampleRate
            }
        }
    }

    private fun signalEncoderEos(chunkDurationUs: Long) {
        val codec = audioCodec ?: return
        try {
            val idx = codec.dequeueInputBuffer(30_000L)
            if (idx >= 0) {
                val ptsUs = (lastPtsUs + chunkDurationUs).coerceAtLeast(0L)
                codec.queueInputBuffer(idx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            }
        } catch (e: Exception) {
            AppLogger.w(tag, "Erro ao enviar EOS de áudio: ${e.message}")
        }
    }

    private fun drainLoop() {
        val codec = audioCodec ?: return
        val bufferInfo = MediaCodec.BufferInfo()
        var formatAdded = false
        var stopDeadlineNs = Long.MAX_VALUE

        while (isRunning.get()) {
            if (stopRequested.get() && stopDeadlineNs == Long.MAX_VALUE) {
                stopDeadlineNs = System.nanoTime() + 1_400_000_000L
            }
            if (stopRequested.get() && System.nanoTime() > stopDeadlineNs) {
                break
            }

            val outIndex = try {
                codec.dequeueOutputBuffer(bufferInfo, 10_000L)
            } catch (_: Exception) {
                break
            }

            when {
                outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    if (!formatAdded) {
                        muxerCoordinator?.addAudioTrack(codec.outputFormat)
                        muxerCoordinator?.waitUntilStarted(4000L)
                        formatAdded = true
                    }
                }
                outIndex >= 0 -> {
                    val outBuf = codec.getOutputBuffer(outIndex)
                    if (outBuf != null && bufferInfo.size > 0 && (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        outBuf.position(bufferInfo.offset)
                        outBuf.limit(bufferInfo.offset + bufferInfo.size)
                        muxerCoordinator?.writeAudioSample(outBuf, bufferInfo)
                    }
                    runCatching { codec.releaseOutputBuffer(outIndex, false) }
                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        muxerCoordinator?.markAudioEos()
                        break
                    }
                }
            }
        }
    }

    private fun sleepQuietly(ms: Long) {
        try {
            Thread.sleep(ms)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private fun releaseRecordsOnly() {
        runCatching { micRecord?.stop() }
        runCatching { micRecord?.release() }
        micRecord = null
        runCatching { internalRecord?.stop() }
        runCatching { internalRecord?.release() }
        internalRecord = null
    }

    fun stop() {
        stopRequested.set(true)
        runCatching { micRecord?.stop() }
        runCatching { internalRecord?.stop() }

        runCatching { micThread?.join(1000L) }
        runCatching { internalThread?.join(1000L) }
        runCatching { mixThread?.join(1500L) }
        runCatching { drainThread?.join(1500L) }
        isRunning.set(false)
        micThread = null
        internalThread = null
        mixThread = null
        drainThread = null

        runCatching { micRecord?.release() }
        micRecord = null

        runCatching { internalRecord?.release() }
        internalRecord = null

        runCatching { audioCodec?.stop() }
        runCatching { audioCodec?.release() }
        audioCodec = null
        timelineMixer.resetTimeline()
        onAudioLevel(0f)
        AppLogger.i(tag, "Áudio finalizado.")
    }

    companion object {
        fun resolveNativeSampleRate(context: Context): Int {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            val rawRate = am?.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull()
            val preferred = when {
                rawRate == 48000 || rawRate == 44100 -> rawRate
                else -> 48000
            }
            val minBuf = runCatching {
                AudioRecord.getMinBufferSize(
                    preferred,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                )
            }.getOrDefault(-1)
            if (minBuf > 0) return preferred
            return 44100
        }
    }
}
