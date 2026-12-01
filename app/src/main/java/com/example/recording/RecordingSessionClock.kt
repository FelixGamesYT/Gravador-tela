package com.example.recording

/**
 * Shared monotonic session clock anchoring both OpenGL video presentation timestamps
 * and AAC audio buffer timestamps to the exact same timeline, including pause/resume gaps.
 */
class RecordingSessionClock(
    private val nanoTimeProvider: () -> Long = { System.nanoTime() }
) {
    private val lock = Any()

    private var started = false
    private var startNs: Long = 0L
    private var paused = false
    private var pauseStartNs: Long = 0L
    private var totalPausedNs: Long = 0L

    fun start(nowNs: Long = nanoTimeProvider()) {
        synchronized(lock) {
            started = true
            startNs = nowNs
            paused = false
            pauseStartNs = 0L
            totalPausedNs = 0L
        }
    }

    fun reset() {
        synchronized(lock) {
            started = false
            startNs = 0L
            paused = false
            pauseStartNs = 0L
            totalPausedNs = 0L
        }
    }

    fun setPaused(isPaused: Boolean, nowNs: Long = nanoTimeProvider()) {
        synchronized(lock) {
            if (!started || paused == isPaused) return
            if (isPaused) {
                paused = true
                pauseStartNs = nowNs
            } else {
                if (pauseStartNs > 0L) {
                    totalPausedNs += (nowNs - pauseStartNs).coerceAtLeast(0L)
                }
                paused = false
                pauseStartNs = 0L
            }
        }
    }

    fun isStarted(): Boolean = synchronized(lock) { started }

    fun isPaused(): Boolean = synchronized(lock) { paused }

    fun mediaTimeNs(nowNs: Long = nanoTimeProvider()): Long {
        synchronized(lock) {
            if (!started) return 0L
            val activePausedNs = if (paused && pauseStartNs > 0L) {
                totalPausedNs + (nowNs - pauseStartNs).coerceAtLeast(0L)
            } else {
                totalPausedNs
            }
            return (nowNs - startNs - activePausedNs).coerceAtLeast(0L)
        }
    }

    fun mediaTimeUs(nowNs: Long = nanoTimeProvider()): Long = mediaTimeNs(nowNs) / 1_000L
}
