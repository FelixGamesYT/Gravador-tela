package com.example.recording

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.view.Surface
import com.example.logging.AppLogger
import java.util.concurrent.atomic.AtomicBoolean

class VideoEncoderSession(
    val width: Int,
    val height: Int,
    private val requestedFps: Int,
    private val bitrateBps: Int,
    private val muxerCoordinator: MediaMuxerCoordinator,
    private val onEncoderError: (String) -> Unit
) {
    private val tag = "VideoEncoderSession"
    private var codec: MediaCodec? = null
    var inputSurface: Surface? = null
        private set

    var actualFps: Int = requestedFps
        private set

    private var drainThread: Thread? = null
    private val isRunning = AtomicBoolean(false)

    fun start() {
        val candidates = if (requestedFps > 30) listOf(requestedFps, 30, 24) else listOf(requestedFps, 30)
            .distinct()

        var configuredCodec: MediaCodec? = null
        var lastException: Exception? = null
        var chosenFps = requestedFps

        for (fpsCandidate in candidates) {
            var attemptCodec: MediaCodec? = null
            try {
                val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                    setInteger(
                        MediaFormat.KEY_COLOR_FORMAT,
                        MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface
                    )
                    setInteger(MediaFormat.KEY_BIT_RATE, bitrateBps)
                    setInteger(MediaFormat.KEY_FRAME_RATE, fpsCandidate)
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                }
                attemptCodec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
                attemptCodec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                inputSurface = attemptCodec.createInputSurface()
                attemptCodec.start()
                configuredCodec = attemptCodec
                chosenFps = fpsCandidate
                break
            } catch (e: Exception) {
                lastException = e
                AppLogger.w(tag, "Falha ao configurar H.264 ${width}x${height}@${fpsCandidate}fps: ${e.message}")
                runCatching { attemptCodec?.release() }
            }
        }

        val encoder = configuredCodec
            ?: throw (lastException ?: IllegalStateException("Falha ao inicializar encoder H.264"))

        codec = encoder
        actualFps = chosenFps
        if (chosenFps != requestedFps) {
            AppLogger.w(tag, "Fallback seguro de FPS: solicitado=${requestedFps}fps, ativo=${chosenFps}fps em ${width}x${height}")
        } else {
            AppLogger.i(tag, "Encoder H.264 iniciado: ${width}x${height} @ ${chosenFps}fps, ${bitrateBps / 1000}kbps")
        }

        isRunning.set(true)
        drainThread = Thread({ drainLoop() }, "VideoDrainThread").apply { start() }
    }

    private fun drainLoop() {
        val encoder = codec ?: return
        val bufferInfo = MediaCodec.BufferInfo()
        var formatAdded = false

        try {
            while (isRunning.get()) {
                val outIndex = encoder.dequeueOutputBuffer(bufferInfo, 10_000L)
                when {
                    outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        if (!formatAdded) {
                            muxerCoordinator.addVideoTrack(encoder.outputFormat)
                            if (!muxerCoordinator.waitUntilStarted(5000L) && isRunning.get()) {
                                AppLogger.w(tag, "Timeout aguardando início do muxer de vídeo")
                            }
                            formatAdded = true
                        }
                    }
                    outIndex >= 0 -> {
                        val outBuf = encoder.getOutputBuffer(outIndex)
                        if (outBuf != null && bufferInfo.size > 0 && (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                            outBuf.position(bufferInfo.offset)
                            outBuf.limit(bufferInfo.offset + bufferInfo.size)
                            muxerCoordinator.writeVideoSample(outBuf, bufferInfo)
                        }
                        encoder.releaseOutputBuffer(outIndex, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            muxerCoordinator.markVideoEos()
                            break
                        }
                    }
                }
            }
        } catch (e: Exception) {
            if (isRunning.get()) {
                AppLogger.e(tag, "Erro no loop de drenagem do encoder de vídeo", e)
                muxerCoordinator.abortPendingStart()
                onEncoderError("Falha na codificação de vídeo: ${e.localizedMessage ?: "erro de codec"}")
            }
        }
    }

    fun stopAndRelease() {
        val encoder = codec
        if (encoder != null && isRunning.get()) {
            runCatching { encoder.signalEndOfInputStream() }
        }
        runCatching { drainThread?.join(1800L) }
        isRunning.set(false)
        drainThread = null

        runCatching { encoder?.stop() }
        runCatching { encoder?.release() }
        codec = null
        runCatching { inputSurface?.release() }
        inputSurface = null
        AppLogger.i(tag, "Encoder H.264 finalizado.")
    }
}
