package com.example

import com.example.recording.AudioTimelineMixer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin

class AudioTimelineMixerTest {

    private val sampleRate = 48000
    private val nsPerFrame = 1_000_000_000.0 / sampleRate

    private fun generateSineStereo(
        freqHz: Double,
        amplitude: Float,
        startFrameIndex: Int,
        frameCount: Int
    ): FloatArray {
        val out = FloatArray(frameCount * 2)
        for (i in 0 until frameCount) {
            val t = (startFrameIndex + i).toDouble() / sampleRate
            val s = (sin(2.0 * PI * freqHz * t) * amplitude).toFloat()
            out[i * 2] = s
            out[i * 2 + 1] = s
        }
        return out
    }

    @Test
    fun dualStreamsStayPhaseAlignedAcrossStartupOffsets() {
        val offsetsMs = listOf(0L, 5L, 10L, 20L)
        for (offsetMs in offsetsMs) {
            val mixer = AudioTimelineMixer(sampleRate = sampleRate, outputChannels = 2)
            val baseTimeNs = 10_000_000_000L
            val offsetFrames = ((offsetMs / 1000.0) * sampleRate).roundToInt()

            // Feed 100ms of identical 440Hz sine on both mic and internal,
            // where internal starts `offsetMs` later than mic, each stamped at its real monotonic time.
            val chunkFrames = 512
            for (c in 0 until 10) {
                val micStartFrame = c * chunkFrames
                val micEndNs = baseTimeNs + ((micStartFrame + chunkFrames) * nsPerFrame).roundToLong()
                val micBuf = generateSineStereo(440.0, 0.35f, micStartFrame, chunkFrames)
                mixer.micStream.pushNormalizedStereo(micBuf, chunkFrames, micEndNs, micEndNs)

                val intStartFrame = micStartFrame + offsetFrames
                val intEndNs = baseTimeNs + ((intStartFrame + chunkFrames) * nsPerFrame).roundToLong()
                val intBuf = generateSineStereo(440.0, 0.35f, intStartFrame, chunkFrames)
                mixer.internalStream.pushNormalizedStereo(intBuf, chunkFrames, intEndNs, intEndNs)
            }

            assertTrue("Offset ${offsetMs}ms should anchor cursor", mixer.tryAnchorCursor(true, true, 50L))
            val cursorFrameStart = ((mixer.currentCursorNs() - baseTimeNs) / nsPerFrame).roundToInt()

            val outPcm = ShortArray(1024 * 2)
            val res = mixer.mixNextChunk(useMic = true, useInternal = true, frameCount = 1024, outPcm16 = outPcm)
            assertNotNull("Offset ${offsetMs}ms should produce mixed chunk", res)

            // Both 0.35 waves are phase-locked at their timestamps -> coherent sum is 0.70 amplitude (no comb cancellation!)
            var maxCorrErr = 0f
            for (i in 0 until 1024) {
                val t = (cursorFrameStart + i).toDouble() / sampleRate
                val expected = (sin(2.0 * PI * 440.0 * t) * 0.70f).toFloat()
                val actual = outPcm[i * 2].toFloat() / 32767f
                val err = abs(expected - actual)
                if (err > maxCorrErr) maxCorrErr = err
            }
            assertTrue(
                "Offset ${offsetMs}ms phase alignment error too large: $maxCorrErr",
                maxCorrErr < 0.03f
            )
        }
    }

    @Test
    fun internalSilenceGapDoesNotShiftOrBlockMicrophoneAudio() {
        val mixer = AudioTimelineMixer(sampleRate = sampleRate, outputChannels = 2)
        val baseTimeNs = 5_000_000_000L
        val chunkFrames = 1024

        // Push 3 mic chunks (continuous)
        for (c in 0 until 3) {
            val endNs = baseTimeNs + ((c + 1) * chunkFrames * nsPerFrame).roundToLong()
            val micSamples = FloatArray(chunkFrames * 2) { 0.4f }
            mixer.micStream.pushNormalizedStereo(micSamples, chunkFrames, endNs, wallNowNs = baseTimeNs)
        }

        // Push 1 internal chunk then silence (stall tolerance surpassed on wall clock)
        val intEndNs = baseTimeNs + (chunkFrames * nsPerFrame).roundToLong()
        mixer.internalStream.pushNormalizedStereo(
            FloatArray(chunkFrames * 2) { 0.2f },
            chunkFrames,
            intEndNs,
            wallNowNs = baseTimeNs
        )

        assertTrue(mixer.tryAnchorCursor(useMic = true, useInternal = true, elapsedSinceStartMs = 80L))
        // Window 0 has both sources -> sum = 0.6
        val out0 = ShortArray(chunkFrames * 2)
        assertTrue(mixer.isNextWindowReady(true, true, chunkFrames, wallNowNs = baseTimeNs + 50_000_000L))
        mixer.mixNextChunk(true, true, chunkFrames, out0)
        assertEquals(0.6f, out0[0] / 32767f, 0.02f)

        // Window 1 happens 100ms later in wall clock while internal produced nothing -> mic (0.4) still continues unshifted!
        val out1 = ShortArray(chunkFrames * 2)
        assertTrue(mixer.isNextWindowReady(true, true, chunkFrames, wallNowNs = baseTimeNs + 150_000_000L))
        mixer.mixNextChunk(true, true, chunkFrames, out1)
        assertEquals(0.4f, out1[0] / 32767f, 0.02f)
    }

    @Test
    fun softLimiterPreventsClippingAndPreservesLinearHeadroom() {
        // Linear under 0.85
        assertEquals(0.5f, AudioTimelineMixer.softClipSample(0.5f), 1e-5f)
        assertEquals(-0.84f, AudioTimelineMixer.softClipSample(-0.84f), 1e-5f)

        // Above headroom (>0.85) stays smoothly bounded below 1.0 even for 2.0 + 2.0 hot mix
        val clippedPos = AudioTimelineMixer.softClipSample(3.2f)
        val clippedNeg = AudioTimelineMixer.softClipSample(-3.2f)
        assertTrue("Positive soft limit should be in (0.85, 1.0]", clippedPos in 0.85f..1.0f)
        assertTrue("Negative soft limit should be in [-1.0, -0.85)", clippedNeg in -1.0f..-0.85f)

        // Verify full mixer gain summation + soft limiter never wraps or overflows PCM16
        val mixer = AudioTimelineMixer(sampleRate = sampleRate, outputChannels = 2, micGain = 2.0f, internalGain = 2.0f)
        val endNs = 1_000_000_000L + (1024 * nsPerFrame).roundToLong()
        mixer.micStream.pushNormalizedStereo(FloatArray(2048) { 0.8f }, 1024, endNs)
        mixer.internalStream.pushNormalizedStereo(FloatArray(2048) { 0.8f }, 1024, endNs)
        assertTrue(mixer.tryAnchorCursor(true, true, 10L))

        val out = ShortArray(2048)
        val res = mixer.mixNextChunk(true, true, 1024, out)!!
        assertTrue(res.clippedSoftCount > 0)
        assertTrue(res.peakSample <= 1.0f)
        assertTrue(out[0] in 28000..Short.MAX_VALUE.toInt())
    }

    @Test
    fun cursorPauseResetDropsOldTimelineCleanly() {
        val mixer = AudioTimelineMixer(sampleRate = sampleRate, outputChannels = 2)
        val endNs = 2_000_000_000L + (512 * nsPerFrame).roundToLong()
        mixer.micStream.pushNormalizedStereo(FloatArray(1024) { 0.3f }, 512, endNs)
        assertTrue(mixer.tryAnchorCursor(true, false, 10L))
        assertTrue(mixer.hasCursor())

        mixer.resetTimeline()
        assertFalse(mixer.hasCursor())
        assertFalse(mixer.micStream.hasData())
    }

    @Test
    fun overlappingTimestampsTrimCleanlyWithoutCumulativeDrift() {
        val mixer = AudioTimelineMixer(sampleRate = sampleRate, outputChannels = 2)
        val baseTimeNs = 3_000_000_000L
        val chunkFrames = 512
        val chunkDurNs = (chunkFrames * nsPerFrame).roundToLong()

        val c0 = generateSineStereo(440.0, 0.5f, 0, chunkFrames)
        mixer.micStream.pushNormalizedStereo(c0, chunkFrames, baseTimeNs + chunkDurNs)

        // Second chunk overlaps first chunk by 6ms (> 4ms jitterSnap): must NOT push end timestamp later!
        val overlapNs = 6_000_000L
        val overlapEndNs = baseTimeNs + (chunkDurNs * 2L) - overlapNs
        val c1 = generateSineStereo(440.0, 0.5f, chunkFrames, chunkFrames)
        mixer.micStream.pushNormalizedStereo(c1, chunkFrames, overlapEndNs)

        assertTrue(
            "Latest end timestamp must track real endTimestampNs without cumulative forward push",
            abs(mixer.micStream.latestEndNs - overlapEndNs) <= 100_000L
        )
    }
}
