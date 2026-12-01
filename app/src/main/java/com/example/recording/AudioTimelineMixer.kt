package com.example.recording

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.tanh

/**
 * Pure-Kotlin timestamp-aligned audio stream mixer and peak-limiter.
 *
 * Independently buffers timestamped PCM streams (microphone and internal playback capture),
 * aligns them onto a shared monotonic timeline using fractional linear interpolation,
 * applies independent source gains, and prevents hard clipping via soft-knee headroom limiting.
 */
class AudioTimelineMixer(
    val sampleRate: Int = 44100,
    val outputChannels: Int = 2,
    val micGain: Float = 1.0f,
    val internalGain: Float = 1.0f
) {
    private val nsPerFrameDouble: Double = 1_000_000_000.0 / sampleRate
    private val nsPerFrameLong: Long = (1_000_000_000L / sampleRate)

    // Snap sub-4ms driver wake-up jitter to avoid unnecessary micro-interpolation artifacts,
    // while preserving any real gap/offset/drift > 4ms.
    private val jitterSnapNs: Long = 4_000_000L
    private val maxBufferHistoryNs: Long = 2_000_000_000L

    private class Chunk(
        val startNs: Long,
        val frameCount: Int,
        val endNs: Long,
        val stereoSamples: FloatArray
    )

    class TimestampedStream(
        private val sampleRate: Int,
        private val jitterSnapNs: Long,
        private val maxBufferHistoryNs: Long
    ) {
        private val lock = Any()
        private val chunks = ArrayDeque<Chunk>()
        private val nsPerFrame = 1_000_000_000.0 / sampleRate
        private var lastChunkEndNs: Long = Long.MIN_VALUE

        @Volatile
        var firstChunkStartNs: Long = Long.MIN_VALUE
            private set

        @Volatile
        var latestEndNs: Long = Long.MIN_VALUE
            private set

        @Volatile
        var lastActivityWallNs: Long = 0L
            private set

        fun reset() {
            synchronized(lock) {
                chunks.clear()
                lastChunkEndNs = Long.MIN_VALUE
                firstChunkStartNs = Long.MIN_VALUE
                latestEndNs = Long.MIN_VALUE
                lastActivityWallNs = 0L
            }
        }

        fun pushPcm16(
            samples: ShortArray,
            sampleCount: Int,
            channels: Int,
            endTimestampNs: Long,
            wallNowNs: Long = endTimestampNs
        ) {
            if (sampleCount <= 0 || channels <= 0) return
            val frames = sampleCount / channels
            if (frames <= 0) return

            val stereo = FloatArray(frames * 2)
            for (f in 0 until frames) {
                val l = samples[f * channels].toFloat() / 32768f
                val r = if (channels >= 2) samples[f * channels + 1].toFloat() / 32768f else l
                stereo[f * 2] = l
                stereo[f * 2 + 1] = r
            }
            pushNormalizedStereo(stereo, frames, endTimestampNs, wallNowNs)
        }

        fun pushNormalizedStereo(
            stereoSamples: FloatArray,
            frameCount: Int,
            endTimestampNs: Long,
            wallNowNs: Long = endTimestampNs
        ) {
            if (frameCount <= 0) return
            val durationNs = (frameCount * nsPerFrame).roundToLong()
            val rawStartNs = endTimestampNs - durationNs

            synchronized(lock) {
                var srcStartFrame = 0
                val effectiveStartNs: Long
                val effectiveFrames: Int
                val samplesToStore: FloatArray

                when {
                    lastChunkEndNs == Long.MIN_VALUE -> {
                        effectiveStartNs = rawStartNs
                        effectiveFrames = frameCount
                        samplesToStore = stereoSamples
                    }
                    abs(rawStartNs - lastChunkEndNs) <= jitterSnapNs -> {
                        effectiveStartNs = lastChunkEndNs
                        effectiveFrames = frameCount
                        samplesToStore = stereoSamples
                    }
                    rawStartNs < lastChunkEndNs -> {
                        val overlapNs = lastChunkEndNs - rawStartNs
                        srcStartFrame = (overlapNs / nsPerFrame).roundToInt()
                        if (srcStartFrame >= frameCount) {
                            lastActivityWallNs = wallNowNs
                            return
                        }
                        effectiveStartNs = lastChunkEndNs
                        effectiveFrames = frameCount - srcStartFrame
                        samplesToStore = stereoSamples.copyOfRange(srcStartFrame * 2, frameCount * 2)
                    }
                    else -> {
                        effectiveStartNs = rawStartNs
                        effectiveFrames = frameCount
                        samplesToStore = stereoSamples
                    }
                }

                val effectiveDurationNs = (effectiveFrames * nsPerFrame).roundToLong()
                val effectiveEndNs = effectiveStartNs + effectiveDurationNs
                chunks.addLast(Chunk(effectiveStartNs, effectiveFrames, effectiveEndNs, samplesToStore))
                if (firstChunkStartNs == Long.MIN_VALUE) {
                    firstChunkStartNs = effectiveStartNs
                }
                lastChunkEndNs = effectiveEndNs
                latestEndNs = effectiveEndNs
                lastActivityWallNs = wallNowNs

                val pruneBefore = effectiveEndNs - maxBufferHistoryNs
                while (chunks.size > 1 && chunks.first().endNs < pruneBefore) {
                    chunks.removeFirst()
                }
            }
        }

        fun hasData(): Boolean = synchronized(lock) { chunks.isNotEmpty() }

        /**
         * Samples stereo frames aligned to [targetStartNs, targetStartNs + frameCount * nsPerFrame).
         * Interpolates smoothly across contiguous chunk boundaries to eliminate boundary discontinuities.
         * Returns the number of output frames that overlapped actual captured chunks.
         */
        fun sampleWindow(
            targetStartNs: Long,
            frameCount: Int,
            outStereo: FloatArray
        ): Int {
            outStereo.fill(0f, 0, frameCount * 2)
            var coveredFrames = 0

            synchronized(lock) {
                if (chunks.isEmpty()) return 0

                while (chunks.size > 1 && chunks.first().endNs <= targetStartNs - 2_000_000L) {
                    chunks.removeFirst()
                }

                var chunkIdx = 0
                for (i in 0 until frameCount) {
                    val tNs = targetStartNs + (i * nsPerFrame).roundToLong()
                    while (chunkIdx < chunks.size && chunks[chunkIdx].endNs <= tNs) {
                        chunkIdx++
                    }
                    if (chunkIdx >= chunks.size) break
                    val c = chunks[chunkIdx]
                    if (tNs < c.startNs) continue

                    val posFloat = (tNs - c.startNs) / nsPerFrame
                    val idx0 = posFloat.toInt().coerceIn(0, c.frameCount - 1)
                    val frac = (posFloat - idx0).toFloat().coerceIn(0f, 1f)

                    val l0 = c.stereoSamples[idx0 * 2]
                    val r0 = c.stereoSamples[idx0 * 2 + 1]
                    val l1: Float
                    val r1: Float
                    if (idx0 + 1 < c.frameCount) {
                        l1 = c.stereoSamples[(idx0 + 1) * 2]
                        r1 = c.stereoSamples[(idx0 + 1) * 2 + 1]
                    } else if (chunkIdx + 1 < chunks.size &&
                        abs(chunks[chunkIdx + 1].startNs - c.endNs) <= nsPerFrame.roundToLong() * 2L
                    ) {
                        val nextC = chunks[chunkIdx + 1]
                        l1 = nextC.stereoSamples[0]
                        r1 = nextC.stereoSamples[1]
                    } else {
                        l1 = l0
                        r1 = r0
                    }

                    outStereo[i * 2] = l0 + (l1 - l0) * frac
                    outStereo[i * 2 + 1] = r0 + (r1 - r0) * frac
                    coveredFrames++
                }
            }
            return coveredFrames
        }
    }

    val micStream = TimestampedStream(sampleRate, jitterSnapNs, maxBufferHistoryNs)
    val internalStream = TimestampedStream(sampleRate, jitterSnapNs, maxBufferHistoryNs)

    @Volatile
    var activeMicGain: Float = micGain.coerceIn(0f, 2f)

    @Volatile
    var activeInternalGain: Float = internalGain.coerceIn(0f, 2f)

    private var mixCursorNs: Long = Long.MIN_VALUE
    private var micTemp = FloatArray(0)
    private var intTemp = FloatArray(0)

    fun resetTimeline() {
        micStream.reset()
        internalStream.reset()
        mixCursorNs = Long.MIN_VALUE
    }

    fun hasCursor(): Boolean = mixCursorNs != Long.MIN_VALUE

    fun currentCursorNs(): Long = mixCursorNs

    /**
     * Initializes [mixCursorNs] cleanly when sources have produced their first chunks.
     * In dual mode, if both streams have started within [maxDualSyncWaitMs], anchors at
     * max(micFirstStartNs, internalFirstStartNs) so both streams overlap with zero initial skew.
     */
    fun tryAnchorCursor(
        useMic: Boolean,
        useInternal: Boolean,
        elapsedSinceStartMs: Long,
        maxDualSyncWaitMs: Long = 70L
    ): Boolean {
        if (mixCursorNs != Long.MIN_VALUE) return true

        val micReady = useMic && micStream.hasData()
        val intReady = useInternal && internalStream.hasData()

        return when {
            useMic && useInternal -> {
                if (micReady && intReady) {
                    val micStart = micStream.firstChunkStartNs
                    val intStart = internalStream.firstChunkStartNs
                    val skewMs = abs(micStart - intStart) / 1_000_000L
                    mixCursorNs = if (skewMs <= 120L) {
                        maxOf(micStart, intStart)
                    } else {
                        minOf(micStart, intStart)
                    }
                    true
                } else if (elapsedSinceStartMs >= maxDualSyncWaitMs && (micReady || intReady)) {
                    // Internal playback may be idle/silent initially; anchor to whichever stream is active
                    mixCursorNs = if (micReady) micStream.firstChunkStartNs else internalStream.firstChunkStartNs
                    true
                } else {
                    false
                }
            }
            useMic && micReady -> {
                mixCursorNs = micStream.firstChunkStartNs
                true
            }
            useInternal && intReady -> {
                mixCursorNs = internalStream.firstChunkStartNs
                true
            }
            else -> false
        }
    }

    /**
     * Checks whether enough captured audio is buffered up to [mixCursorNs + frameCount] to
     * perform an aligned mix without dropping or prematurely zero-padding a stream.
     */
    fun isNextWindowReady(
        useMic: Boolean,
        useInternal: Boolean,
        frameCount: Int,
        wallNowNs: Long,
        stallToleranceNs: Long = 45_000_000L
    ): Boolean {
        if (mixCursorNs == Long.MIN_VALUE) return false
        val targetEndNs = mixCursorNs + (frameCount * nsPerFrameDouble).roundToLong()

        val micOk = !useMic || micStream.latestEndNs >= targetEndNs ||
            (micStream.lastActivityWallNs > 0L && (wallNowNs - micStream.lastActivityWallNs) > stallToleranceNs)
        val intOk = !useInternal || internalStream.latestEndNs >= targetEndNs ||
            (internalStream.lastActivityWallNs > 0L && (wallNowNs - internalStream.lastActivityWallNs) > stallToleranceNs) ||
            (!internalStream.hasData() && (wallNowNs > targetEndNs + stallToleranceNs))

        return micOk && intOk
    }

    data class MixedChunkResult(
        val windowStartNs: Long,
        val windowEndNs: Long,
        val frameCount: Int,
        val rmsLevel: Float,
        val peakSample: Float,
        val clippedSoftCount: Int
    )

    /**
     * Mixes [frameCount] stereo frames starting at [mixCursorNs] into [outPcm16],
     * advancing [mixCursorNs] contiguously.
     */
    fun mixNextChunk(
        useMic: Boolean,
        useInternal: Boolean,
        frameCount: Int,
        outPcm16: ShortArray
    ): MixedChunkResult? {
        if (mixCursorNs == Long.MIN_VALUE || frameCount <= 0) return null
        val needed = frameCount * 2
        if (micTemp.size < needed) micTemp = FloatArray(needed)
        if (intTemp.size < needed) intTemp = FloatArray(needed)

        val windowStart = mixCursorNs
        val durationNs = (frameCount * nsPerFrameDouble).roundToLong()
        val windowEnd = windowStart + durationNs

        if (useMic) {
            micStream.sampleWindow(windowStart, frameCount, micTemp)
        } else {
            micTemp.fill(0f, 0, needed)
        }

        if (useInternal) {
            internalStream.sampleWindow(windowStart, frameCount, intTemp)
        } else {
            intTemp.fill(0f, 0, needed)
        }

        val mGain = activeMicGain
        val iGain = activeInternalGain

        var sumSquares = 0.0
        var peak = 0f
        var softCount = 0

        for (f in 0 until frameCount) {
            val lIdx = f * 2
            val rIdx = lIdx + 1

            val rawL = micTemp[lIdx] * mGain + intTemp[lIdx] * iGain
            val rawR = micTemp[rIdx] * mGain + intTemp[rIdx] * iGain

            if (abs(rawL) > 0.85f) softCount++
            if (abs(rawR) > 0.85f) softCount++

            val outL = softClipSample(rawL)
            val outR = softClipSample(rawR)

            val absMax = maxOf(abs(outL), abs(outR))
            if (absMax > peak) peak = absMax

            outPcm16[lIdx] = (outL * 32767f).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            outPcm16[rIdx] = (outR * 32767f).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()

            val mid = (abs(outL) + abs(outR)) * 0.5
            sumSquares += mid * mid
        }

        mixCursorNs = windowEnd
        val rms = kotlin.math.sqrt(sumSquares / frameCount).toFloat().coerceIn(0f, 1f)
        return MixedChunkResult(
            windowStartNs = windowStart,
            windowEndNs = windowEnd,
            frameCount = frameCount,
            rmsLevel = rms,
            peakSample = peak,
            clippedSoftCount = softCount
        )
    }

    /**
     * If one source is paused/idle or stalled temporarily, ensure [mixCursorNs] never gets
     * left permanently behind wall clock by more than [maxLagNs].
     */
    fun clampLagBehindWallClock(latestStreamEndNs: Long, maxLagNs: Long = 160_000_000L) {
        if (mixCursorNs != Long.MIN_VALUE && latestStreamEndNs != Long.MIN_VALUE) {
            if (latestStreamEndNs - mixCursorNs > maxLagNs) {
                mixCursorNs = latestStreamEndNs - (maxLagNs / 2L)
            }
        }
    }

    companion object {
        private const val HEADROOM_THRESHOLD = 0.85f
        private const val HEADROOM_RANGE = 0.15f

        /**
         * Transparent soft-knee peak limiter:
         * - Bit-linear (unchanged) within [-0.85, +0.85]
         * - Smooth tanh asymptotic saturation in (0.85..infinity) -> (0.85..1.0)
         * Eliminates harsh digital clipping when summing two hot sources while preserving loudness.
         */
        fun softClipSample(x: Float): Float {
            val mag = abs(x)
            if (mag <= HEADROOM_THRESHOLD) return x
            val excess = (mag - HEADROOM_THRESHOLD) / HEADROOM_RANGE
            val limited = HEADROOM_THRESHOLD + HEADROOM_RANGE * tanh(excess.toDouble()).toFloat()
            return if (x >= 0f) limited else -limited
        }
    }
}
