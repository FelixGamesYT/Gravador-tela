package com.example

import com.example.model.AspectRatioPreset
import com.example.model.BitratePreset
import com.example.model.RecordingConfig
import com.example.model.VideoOrientation
import com.example.model.VideoResolutionPreset
import com.example.ui.screens.formatChronometer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExampleUnitTest {

    @Test
    fun allVideoResolutionPresetsAreExact16By9() {
        VideoResolutionPreset.entries.forEach { preset ->
            assertEquals(
                "Preset ${preset.name} must be exact 16:9",
                preset.width * 9,
                preset.height * 16
            )
            assertTrue(preset.width > 0 && preset.height > 0)
        }
    }

    @Test
    fun orientationOutputsExactHorizontal16By9OrVertical9By16() {
        val horizontal = RecordingConfig(
            resolution = VideoResolutionPreset.P1080,
            orientation = VideoOrientation.HORIZONTAL,
            aspectPreset = AspectRatioPreset.R_16_9
        )
        assertEquals(1920, horizontal.outputWidth())
        assertEquals(1080, horizontal.outputHeight())

        val vertical = horizontal.copy(
            orientation = VideoOrientation.VERTICAL,
            aspectPreset = AspectRatioPreset.R_9_16
        )
        assertEquals(1080, vertical.outputWidth())
        assertEquals(1920, vertical.outputHeight())
        assertEquals(vertical.outputWidth() * 16, vertical.outputHeight() * 9)
    }

    @Test
    fun effectiveBitrateScalesFor60FpsAutoPreset() {
        val config30 = RecordingConfig(
            resolution = VideoResolutionPreset.P1080,
            fps = 30,
            bitratePreset = BitratePreset.AUTO
        )
        val config60 = config30.copy(fps = 60)
        assertEquals(10_000_000, config30.effectiveBitrateBps())
        assertTrue(config60.effectiveBitrateBps() > config30.effectiveBitrateBps())
    }

    @Test
    fun chronometerFormatsHhMmSsProperly() {
        assertEquals("00:00:00", formatChronometer(0L))
        assertEquals("00:01:05", formatChronometer(65_400L))
        assertEquals("01:02:03", formatChronometer((3600 + 120 + 3) * 1000L))
    }
}
