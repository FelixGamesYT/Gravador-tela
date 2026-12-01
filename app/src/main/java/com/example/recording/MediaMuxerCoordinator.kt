package com.example.recording

import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import android.util.Log
import com.example.data.OutputMediaTarget
import java.nio.ByteBuffer

/**
 * Pure monotonic PTS normalizer/guard helper (extracted for JVM unit testing).
 */
internal class TrackPtsGuard {
    private var lastPtsUs: Long = -1L

    fun normalize(rawPtsUs: Long): Long {
        val safeRaw = rawPtsUs.coerceAtLeast(0L)
        val normalized = if (lastPtsUs >= 0L && safeRaw <= lastPtsUs) {
            lastPtsUs + 1L
        } else {
            safeRaw
        }
        lastPtsUs = normalized
        return normalized
    }

    fun last(): Long = lastPtsUs
}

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
    private var wroteVideoSample = false
    private var wroteAudioSample = false

    private val videoPtsGuard = TrackPtsGuard()
    private val audioPtsGuard = TrackPtsGuard()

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

    fun abortPendingStart() {
        synchronized(lock) {
            if (!isStarted) {
                isReleased = true
                lock.notifyAll()
            }
        }
    }

    fun writeVideoSample(buffer: ByteBuffer, info: MediaCodec.BufferInfo) {
        synchronized(lock) {
            if (isReleased || videoTrackIndex == -1) return
            if (!isStarted) {
                val deadline = System.currentTimeMillis() + 2000L
                while (!isStarted && !isReleased) {
                    val rem = deadline - System.currentTimeMillis()
                    if (rem <= 0L) break
                    try {
                        lock.wait(rem)
                    } catch (_: InterruptedException) {
                        break
                    }
                }
                if (!isStarted || isReleased) return
            }
            if (info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                info.presentationTimeUs = videoPtsGuard.normalize(info.presentationTimeUs)
                muxer.writeSampleData(videoTrackIndex, buffer, info)
                wroteVideoSample = true
            }
            if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                videoEos = true
            }
        }
    }

    fun writeAudioSample(buffer: ByteBuffer, info: MediaCodec.BufferInfo) {
        synchronized(lock) {
            if (isReleased || audioTrackIndex == -1) return
            if (!isStarted) {
                val deadline = System.currentTimeMillis() + 2000L
                while (!isStarted && !isReleased) {
                    val rem = deadline - System.currentTimeMillis()
                    if (rem <= 0L) break
                    try {
                        lock.wait(rem)
                    } catch (_: InterruptedException) {
                        break
                    }
                }
                if (!isStarted || isReleased) return
            }
            if (info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                info.presentationTimeUs = audioPtsGuard.normalize(info.presentationTimeUs)
                muxer.writeSampleData(audioTrackIndex, buffer, info)
                wroteAudioSample = true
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
            if (isReleased) return wroteVideoSample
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
            return wroteVideoSample
        }
    }
}
