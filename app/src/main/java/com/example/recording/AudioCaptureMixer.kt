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
import android.util.Log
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
    private val channelCount = 2
    private val channelConfig = AudioFormat.CHANNEL_IN_STEREO
    private val audioEncoding = AudioFormat.ENCODING_PCM_16BIT
    private val bitRate = 128_000

    private var micRecord: AudioRecord? = null
    private var internalRecord: AudioRecord? = null
    private var audioCodec: MediaCodec? = null
    private var captureThread: Thread? = null
    private var drainThread: Thread? = null

    private val isRunning = AtomicBoolean(false)
    private val isPaused = AtomicBoolean(false)
    private val stopRequested = AtomicBoolean(false)

    private var samplesEncodedCount = 0L

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        if (audioOption == AudioSourceOption.NONE) return false

        val minBufBytes = AudioRecord.getMinBufferSize(sampleRate, channelConfig, audioEncoding)
            .coerceAtLeast(4096)
        val bufferSizeBytes = minBufBytes * 2

        val wantMic = audioOption.usesMic
        val wantInternal = audioOption.usesInternal

        if (wantMic) {
            micRecord = createMicRecord(bufferSizeBytes)
            if (micRecord == null) {
                onWarning("Microfone indisponível neste momento.")
            }
        }

        if (wantInternal) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && mediaProjection != null) {
                internalRecord = createInternalAudioRecord(mediaProjection, bufferSizeBytes)
                if (internalRecord == null) {
                    onWarning("Captura de áudio interno indisponível para este modo.")
                }
            } else {
                onWarning("Áudio interno exige Android 10+ e Modo Tela.")
            }
        }

        if (micRecord == null && internalRecord == null) {
            return false
        }

        val format = MediaFormat.createAudioFormat(
            MediaFormat.MIMETYPE_AUDIO_AAC,
            sampleRate,
            channelCount
        ).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, bitRate)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, bufferSizeBytes * 2)
        }

        audioCodec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
            configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            start()
        }

        isRunning.set(true)
        stopRequested.set(false)
        samplesEncodedCount = 0L

        micRecord?.startRecording()
        internalRecord?.startRecording()

        val readShorts = (minBufBytes / 2).coerceAtLeast(1024)

        drainThread = Thread({ drainLoop() }, "AudioDrainThread").apply { start() }
        captureThread = Thread({ captureLoop(readShorts) }, "AudioCaptureThread").apply { start() }
        return true
    }

    @SuppressLint("MissingPermission")
    private fun createMicRecord(bufferSizeBytes: Int): AudioRecord? {
        return try {
            val rec = AudioRecord(
                MediaRecorder.AudioSource.MIC,
                sampleRate,
                channelConfig,
                audioEncoding,
                bufferSizeBytes
            )
            if (rec.state == AudioRecord.STATE_INITIALIZED) rec else {
                rec.release()
                null
            }
        } catch (e: Exception) {
            Log.w(tag, "Erro ao inicializar AudioRecord Mic: ${e.message}")
            null
        }
    }

    @SuppressLint("MissingPermission")
    private fun createInternalAudioRecord(projection: MediaProjection, bufferSizeBytes: Int): AudioRecord? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return try {
            val config = AudioPlaybackCaptureConfiguration.Builder(projection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .build()
            val format = AudioFormat.Builder()
                .setEncoding(audioEncoding)
                .setSampleRate(sampleRate)
                .setChannelMask(channelConfig)
                .build()
            val rec = AudioRecord.Builder()
                .setAudioFormat(format)
                .setBufferSizeInBytes(bufferSizeBytes)
                .setAudioPlaybackCaptureConfig(config)
                .build()
            if (rec.state == AudioRecord.STATE_INITIALIZED) rec else {
                rec.release()
                null
            }
        } catch (e: Exception) {
            Log.w(tag, "Erro ao inicializar AudioPlaybackCapture: ${e.message}")
            null
        }
    }

    fun setPaused(paused: Boolean) {
        isPaused.set(paused)
        if (paused) onAudioLevel(0f)
    }

    private fun captureLoop(chunkShorts: Int) {
        val micBuf = ShortArray(chunkShorts)
        val internalBuf = ShortArray(chunkShorts)
        val mixedBuf = ShortArray(chunkShorts)
        val byteBuf = ByteArray(chunkShorts * 2)

        while (isRunning.get() && !stopRequested.get()) {
            val micCount = micRecord?.read(micBuf, 0, chunkShorts) ?: 0
            val intCount = internalRecord?.read(internalBuf, 0, chunkShorts) ?: 0

            val validSamples = maxOf(
                if (micCount > 0) micCount else 0,
                if (intCount > 0) intCount else 0
            )
            if (validSamples <= 0) continue

            if (isPaused.get()) {
                continue
            }

            var sumSquares = 0.0
            for (i in 0 until validSamples) {
                val m = if (i < micCount) micBuf[i].toInt() else 0
                val p = if (i < intCount) internalBuf[i].toInt() else 0
                val mixed = (m + p).coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                mixedBuf[i] = mixed.toShort()
                val norm = abs(mixed) / 32768.0
                sumSquares += norm * norm
            }
            val rms = sqrt(sumSquares / validSamples).toFloat().coerceIn(0f, 1f)
            onAudioLevel((rms * 2.2f).coerceIn(0f, 1f))

            ByteBuffer.wrap(byteBuf, 0, validSamples * 2)
                .order(ByteOrder.LITTLE_ENDIAN)
                .asShortBuffer()
                .put(mixedBuf, 0, validSamples)

            queueToEncoder(byteBuf, validSamples * 2, validSamples / channelCount)
        }

        // Send End-of-Stream to audio encoder
        signalEncoderEos()
        onAudioLevel(0f)
    }

    private fun queueToEncoder(data: ByteArray, sizeBytes: Int, framesCount: Int) {
        val codec = audioCodec ?: return
        var offset = 0
        while (offset < sizeBytes && isRunning.get()) {
            val inputIndex = try {
                codec.dequeueInputBuffer(10_000L)
            } catch (_: Exception) {
                return
            }
            if (inputIndex >= 0) {
                val inputBuffer = codec.getInputBuffer(inputIndex) ?: return
                inputBuffer.clear()
                val chunk = minOf(inputBuffer.remaining(), sizeBytes - offset)
                inputBuffer.put(data, offset, chunk)
                val ptsUs = (samplesEncodedCount * 1_000_000L) / sampleRate
                val chunkFrames = (chunk / 2) / channelCount
                samplesEncodedCount += chunkFrames
                offset += chunk
                codec.queueInputBuffer(inputIndex, 0, chunk, ptsUs, 0)
            }
        }
    }

    private fun signalEncoderEos() {
        val codec = audioCodec ?: return
        try {
            val idx = codec.dequeueInputBuffer(50_000L)
            if (idx >= 0) {
                val ptsUs = (samplesEncodedCount * 1_000_000L) / sampleRate
                codec.queueInputBuffer(idx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            }
        } catch (e: Exception) {
            Log.w(tag, "Erro ao enviar EOS de áudio: ${e.message}")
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
                        muxerCoordinator.waitUntilStarted(2000L)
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
                    codec.releaseOutputBuffer(outIndex, false)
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
        isRunning.set(false)
        runCatching { captureThread?.join(1500L) }
        runCatching { drainThread?.join(1500L) }
        captureThread = null
        drainThread = null

        runCatching { micRecord?.stop() }
        runCatching { micRecord?.release() }
        micRecord = null

        runCatching { internalRecord?.stop() }
        runCatching { internalRecord?.release() }
        internalRecord = null

        runCatching { audioCodec?.stop() }
        runCatching { audioCodec?.release() }
        audioCodec = null
        onAudioLevel(0f)
    }
}
