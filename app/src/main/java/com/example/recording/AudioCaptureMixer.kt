package com.example.recording

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.os.Build
import com.example.logging.AppLogger
import com.example.model.AudioSourceOption
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.sqrt

class AudioCaptureMixer(
    private val audioOption: AudioSourceOption,
    private val mediaProjection: MediaProjection?,
    private val muxerCoordinator: MediaMuxerCoordinator,
    private val onAudioLevel: (Float) -> Unit,
    private val onWarning: (String) -> Unit
) {
    private val tag = "AudioCaptureMixer"
    private val sampleRate = 44100
    private val outputChannelCount = 2
    private val audioEncoding = AudioFormat.ENCODING_PCM_16BIT
    private val bitRate = 128_000

    private var micRecord: AudioRecord? = null
    private var micChannels = 1
    private var internalRecord: AudioRecord? = null
    private var internalChannels = 2

    private var audioCodec: MediaCodec? = null
    private var captureThread: Thread? = null
    private var drainThread: Thread? = null

    private val isRunning = AtomicBoolean(false)
    private val isPaused = AtomicBoolean(false)
    private val stopRequested = AtomicBoolean(false)

    private var framesEncodedCount = 0L
    private var lastLevelEmitMs = 0L

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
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

        val maxInputBytes = 16384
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
            runCatching { micRecord?.stop(); micRecord?.release() }
            runCatching { internalRecord?.stop(); internalRecord?.release() }
            micRecord = null
            internalRecord = null
            audioCodec = null
            return false
        }

        isRunning.set(true)
        stopRequested.set(false)
        framesEncodedCount = 0L

        drainThread = Thread({ drainLoop() }, "AudioDrainThread").apply { start() }
        captureThread = Thread({ captureLoop() }, "AudioCaptureThread").apply { start() }
        AppLogger.i(
            tag,
            "Áudio iniciado: opção=${audioOption.name}, mic=${micRecord != null}(${micChannels}ch), interno=${internalRecord != null}(${internalChannels}ch)"
        )
        return true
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
        isPaused.set(paused)
        if (paused) onAudioLevel(0f)
    }

    private fun captureLoop() {
        val framesPerChunk = 1024
        val micBuf = ShortArray(framesPerChunk * micChannels)
        val internalBuf = ShortArray(framesPerChunk * internalChannels)
        val mixedBuf = ShortArray(framesPerChunk * outputChannelCount)
        val byteBuf = ByteArray(framesPerChunk * outputChannelCount * 2)

        // Prime AAC encoder with 1 silent frame so INFO_OUTPUT_FORMAT_CHANGED fires immediately
        // and never stalls MediaMuxerCoordinator startup even if playback capture is initially quiet.
        val primeBytes = ByteArray(framesPerChunk * outputChannelCount * 2)
        queueToEncoder(primeBytes, primeBytes.size)

        while (isRunning.get() && !stopRequested.get()) {
            val activeMic = micRecord
            val activeInternal = internalRecord

            var frameCount = 0
            var micFrames = 0
            var intFrames = 0

            if (activeMic != null) {
                val micRead = activeMic.read(micBuf, 0, micBuf.size)
                if (micRead < 0) {
                    AppLogger.w(tag, "Erro na leitura do microfone: code=$micRead")
                    break
                }
                micFrames = micRead / micChannels
                frameCount = micFrames

                if (activeInternal != null && micFrames > 0) {
                    val intWantShorts = micFrames * internalChannels
                    val intRead = activeInternal.read(
                        internalBuf,
                        0,
                        intWantShorts,
                        AudioRecord.READ_NON_BLOCKING
                    )
                    if (intRead > 0) {
                        intFrames = intRead / internalChannels
                    }
                }
            } else if (activeInternal != null) {
                val intRead = activeInternal.read(internalBuf, 0, internalBuf.size)
                if (intRead < 0) {
                    AppLogger.w(tag, "Erro na leitura do áudio interno: code=$intRead")
                    break
                }
                intFrames = intRead / internalChannels
                frameCount = intFrames
            }

            if (frameCount <= 0) {
                if (stopRequested.get()) break
                try {
                    Thread.sleep(10L)
                } catch (_: InterruptedException) {
                    break
                }
                continue
            }

            if (isPaused.get()) {
                continue
            }

            var sumSquares = 0.0
            for (f in 0 until frameCount) {
                val micL = if (f < micFrames) {
                    if (micChannels == 1) micBuf[f].toInt() else micBuf[f * 2].toInt()
                } else 0
                val micR = if (f < micFrames) {
                    if (micChannels == 1) micBuf[f].toInt() else micBuf[f * 2 + 1].toInt()
                } else 0

                val intL = if (f < intFrames) {
                    if (internalChannels == 1) internalBuf[f].toInt() else internalBuf[f * 2].toInt()
                } else 0
                val intR = if (f < intFrames) {
                    if (internalChannels == 1) internalBuf[f].toInt() else internalBuf[f * 2 + 1].toInt()
                } else 0

                val outL = (micL + intL).coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                val outR = (micR + intR).coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())

                mixedBuf[f * 2] = outL.toShort()
                mixedBuf[f * 2 + 1] = outR.toShort()

                val avg = (abs(outL) + abs(outR)) * 0.5 / 32768.0
                sumSquares += avg * avg
            }

            val nowMs = System.currentTimeMillis()
            if (nowMs - lastLevelEmitMs >= 70L) {
                lastLevelEmitMs = nowMs
                val rms = sqrt(sumSquares / frameCount).toFloat().coerceIn(0f, 1f)
                onAudioLevel((rms * 2.4f).coerceIn(0f, 1f))
            }

            val totalShorts = frameCount * outputChannelCount
            val totalBytes = totalShorts * 2
            ByteBuffer.wrap(byteBuf, 0, totalBytes)
                .order(ByteOrder.LITTLE_ENDIAN)
                .asShortBuffer()
                .put(mixedBuf, 0, totalShorts)

            queueToEncoder(byteBuf, totalBytes)
        }

        signalEncoderEos()
        onAudioLevel(0f)
    }

    private fun queueToEncoder(data: ByteArray, sizeBytes: Int) {
        val codec = audioCodec ?: return
        val frameAlign = outputChannelCount * 2
        var offset = 0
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
                val ptsUs = (framesEncodedCount * 1_000_000L) / sampleRate
                val chunkFrames = chunk / frameAlign
                framesEncodedCount += chunkFrames
                offset += chunk
                runCatching {
                    codec.queueInputBuffer(inputIndex, 0, chunk, ptsUs, 0)
                }
            }
        }
    }

    private fun signalEncoderEos() {
        val codec = audioCodec ?: return
        try {
            val idx = codec.dequeueInputBuffer(30_000L)
            if (idx >= 0) {
                val ptsUs = (framesEncodedCount * 1_000_000L) / sampleRate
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

        while (isRunning.get()) {
            val outIndex = try {
                codec.dequeueOutputBuffer(bufferInfo, 10_000L)
            } catch (_: Exception) {
                break
            }

            when {
                outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    if (!formatAdded) {
                        muxerCoordinator.addAudioTrack(codec.outputFormat)
                        muxerCoordinator.waitUntilStarted(4000L)
                        formatAdded = true
                    }
                }
                outIndex >= 0 -> {
                    val outBuf = codec.getOutputBuffer(outIndex)
                    if (outBuf != null && bufferInfo.size > 0 && (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        outBuf.position(bufferInfo.offset)
                        outBuf.limit(bufferInfo.offset + bufferInfo.size)
                        muxerCoordinator.writeAudioSample(outBuf, bufferInfo)
                    }
                    runCatching { codec.releaseOutputBuffer(outIndex, false) }
                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        muxerCoordinator.markAudioEos()
                        break
                    }
                }
            }
        }
    }

    fun stop() {
        stopRequested.set(true)
        runCatching { micRecord?.stop() }
        runCatching { internalRecord?.stop() }

        runCatching { captureThread?.join(1500L) }
        runCatching { drainThread?.join(1500L) }
        isRunning.set(false)
        captureThread = null
        drainThread = null

        runCatching { micRecord?.release() }
        micRecord = null

        runCatching { internalRecord?.release() }
        internalRecord = null

        runCatching { audioCodec?.stop() }
        runCatching { audioCodec?.release() }
        audioCodec = null
        onAudioLevel(0f)
        AppLogger.i(tag, "Áudio finalizado.")
    }
}
