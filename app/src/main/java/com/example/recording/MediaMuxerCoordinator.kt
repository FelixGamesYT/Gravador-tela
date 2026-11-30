package com.example.recording

import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import android.util.Log
import com.example.data.OutputMediaTarget
import java.nio.ByteBuffer

class MediaMuxerCoordinator(
    private val target: OutputMediaTarget,
    private val hasAudioTrack: Boolean
) {
    private val tag = "MediaMuxerCoordinator"
    private val lock = Object()

    private val muxer: MediaMuxer = if (target.pfd != null) {
        MediaMuxer(target.pfd.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    } else {
        val path = target.legacyFile?.absolutePath
            ?: throw IllegalStateException("Destino de arquivo inválido para MediaMuxer")
        MediaMuxer(path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    }

    private var videoTrackIndex = -1
    private var audioTrackIndex = -1
    private var videoEos = false
    private var audioEos = !hasAudioTrack
    private var isStarted = false
    private var isReleased = false
    private var wroteAnySample = false

    fun addVideoTrack(format: MediaFormat): Int {
        synchronized(lock) {
            if (isReleased || videoTrackIndex != -1) return videoTrackIndex
            videoTrackIndex = muxer.addTrack(format)
            tryStartLocked()
            return videoTrackIndex
        }
    }

    fun addAudioTrack(format: MediaFormat): Int {
        synchronized(lock) {
            if (isReleased || !hasAudioTrack || audioTrackIndex != -1) return audioTrackIndex
            audioTrackIndex = muxer.addTrack(format)
            tryStartLocked()
            return audioTrackIndex
        }
    }

    private fun tryStartLocked() {
        if (isStarted || isReleased) return
        val videoReady = videoTrackIndex != -1
        val audioReady = !hasAudioTrack || audioTrackIndex != -1
        if (videoReady && audioReady) {
            muxer.start()
            isStarted = true
            lock.notifyAll()
        }
    }

    fun waitUntilStarted(timeoutMs: Long = 2000L): Boolean {
        synchronized(lock) {
            val deadline = System.currentTimeMillis() + timeoutMs
            while (!isStarted && !isReleased) {
                val remaining = deadline - System.currentTimeMillis()
                if (remaining <= 0L) break
                try {
                    lock.wait(remaining)
                } catch (_: InterruptedException) {
                    break
                }
            }
            return isStarted
        }
    }

    fun writeVideoSample(buffer: ByteBuffer, info: MediaCodec.BufferInfo) {
        synchronized(lock) {
            if (isReleased || !isStarted || videoTrackIndex == -1) return
            if (info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                muxer.writeSampleData(videoTrackIndex, buffer, info)
                wroteAnySample = true
            }
            if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                videoEos = true
            }
        }
    }

    fun writeAudioSample(buffer: ByteBuffer, info: MediaCodec.BufferInfo) {
        synchronized(lock) {
            if (isReleased || !isStarted || audioTrackIndex == -1) return
            if (info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                muxer.writeSampleData(audioTrackIndex, buffer, info)
                wroteAnySample = true
            }
            if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                audioEos = true
            }
        }
    }

    fun markVideoEos() {
        synchronized(lock) {
            videoEos = true
        }
    }

    fun markAudioEos() {
        synchronized(lock) {
            audioEos = true
        }
    }

    fun stopAndRelease(): Boolean {
        synchronized(lock) {
            if (isReleased) return wroteAnySample
            isReleased = true
            lock.notifyAll()
            if (isStarted) {
                try {
                    muxer.stop()
                } catch (e: Exception) {
                    Log.w(tag, "Falha ao parar MediaMuxer: ${e.message}")
                }
            }
            try {
                muxer.release()
            } catch (e: Exception) {
                Log.w(tag, "Falha ao liberar MediaMuxer: ${e.message}")
            }
            return wroteAnySample
        }
    }
}
