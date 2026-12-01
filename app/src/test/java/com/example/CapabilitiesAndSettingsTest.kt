package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.HardwareCapabilitiesInspector
import com.example.data.SettingsRepository
import com.example.model.CameraFramingMode
import com.example.model.CaptureMode
import com.example.model.CompositionMode
import com.example.model.RecordingConfig
import com.example.recording.RecordingSessionClock
import com.example.recording.TrackPtsGuard
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CapabilitiesAndSettingsTest {

    @Test
    fun capabilitiesQueryDoesNotFabricateFallback30FpsWhenEmpty() {
        val empty = HardwareCapabilitiesInspector.querySupportedFps(
            candidates = listOf(24, 30, 60),
            isRateSupported = { false }
        )
        assertTrue("Must not invent 30 FPS fallback when encoder reports no supported rates", empty.isEmpty())

        val partial = HardwareCapabilitiesInspector.querySupportedFps(
            candidates = listOf(24, 30, 60),
            isRateSupported = { it == 24 || it == 30 }
        )
        assertEquals(listOf(24, 30), partial)
    }

    @Test
    fun sessionClockFreezesAcrossPauseAndResumeWithZeroDrift() {
        var fakeNano = 1_000_000_000L
        val clock = RecordingSessionClock { fakeNano }

        clock.start()
        fakeNano += 500_000_000L // +500ms active
        assertEquals(500_000L, clock.mediaTimeUs())

        clock.setPaused(true)
        fakeNano += 2_000_000_000L // 2s paused!
        assertEquals(500_000L, clock.mediaTimeUs())

        clock.setPaused(false)
        fakeNano += 300_000_000L // +300ms active
        assertEquals(800_000L, clock.mediaTimeUs())
    }

    @Test
    fun trackPtsGuardEnforcesStrictMonotonicOrder() {
        val guard = TrackPtsGuard()
        assertEquals(0L, guard.normalize(-100L))
        assertEquals(1000L, guard.normalize(1000L))
        assertEquals(1001L, guard.normalize(1000L)) // equal timestamp bumped
        assertEquals(1002L, guard.normalize(500L))  // backward jump bumped
        assertEquals(5000L, guard.normalize(5000L))
    }

    @Test
    fun settingsRepositoryPersistsIndependentMirrorsGainsAndOriginalMode() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = SettingsRepository(context)

        repo.updateCompositionMode(CompositionMode.ORIGINAL)
        repo.updateFrontPreviewMirrored(false)
        repo.updateFrontRecordingMirrored(true)
        repo.updateBackPreviewMirrored(true)
        repo.updateBackRecordingMirrored(false)
        repo.updateMicGain(1.45f)
        repo.updateInternalAudioGain(0.75f)

        val loaded = repo.configFlow.first()
        assertEquals(CompositionMode.ORIGINAL, loaded.compositionMode)
        assertFalse(loaded.frontPreviewMirrored)
        assertTrue(loaded.frontRecordingMirrored)
        assertTrue(loaded.backPreviewMirrored)
        assertFalse(loaded.backRecordingMirrored)
        assertEquals(1.45f, loaded.micGain, 1e-3f)
        assertEquals(0.75f, loaded.internalAudioGain, 1e-3f)
    }

    @Test
    fun systemPipPolicyDisabledWheneverScreenIsCaptured() {
        val defaultCfg = RecordingConfig()
        assertEquals(CameraFramingMode.PRESERVE_ASPECT, defaultCfg.framingMode)

        assertFalse(RecordingConfig(captureMode = CaptureMode.SCREEN, autoPipWhenRecording = true).shouldAllowSystemPip())
        assertFalse(RecordingConfig(captureMode = CaptureMode.SCREEN_AND_CAMERA, autoPipWhenRecording = true).shouldAllowSystemPip())
        assertTrue(RecordingConfig(captureMode = CaptureMode.CAMERA, autoPipWhenRecording = true).shouldAllowSystemPip())
        assertFalse(RecordingConfig(captureMode = CaptureMode.CAMERA, autoPipWhenRecording = false).shouldAllowSystemPip())
    }
}
