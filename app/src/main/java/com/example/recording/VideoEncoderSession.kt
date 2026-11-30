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
    private val fps: Int,
    private val bitrateBps: Int,
    private val muxerCoordinator: MediaMuxerCoordinator,
    private val onEncoderError: (String) -> Unit
) {
    private val tag = "VideoEncoderSession"
    private var codec: MediaCodec? = null
    var inputSurface: Surface? = null
        private set

    private var drainThread: Thread? = null
    private val isRunning = AtomicBoolean(false)

    fun start() {
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(
                MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface
            )
            setInteger(MediaFormat.KEY_BIT_RATE, bitrateBps)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }

        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        inputSurface = encoder.createInputSurface()
        encoder.start()
        codec = encoder
        AppLogger.i(tag, "Encoder H.264 iniciado: ${width}x${height} @ ${fps}fps, ${bitrateBps / 1000}kbps")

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
                            muxerCoordinator.waitUntilStarted(4000L)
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
                onEncoderError("Falha na codificação de vídeo: ${e.localizedMessage ?: "erro de codec"}")
            }
        }
    }

    fun stopAndRelease() {
        val encoder = codec
        if (encoder != null && isRunning.get()) {
            runCatching { encoder.signalEndOfInputStream() }
        }
        runCatching { drainThread?.join(1500L) }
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
