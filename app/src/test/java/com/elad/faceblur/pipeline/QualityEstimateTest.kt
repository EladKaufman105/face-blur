package com.elad.faceblur.pipeline

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** What each export quality really gives (the web app's tests/quality.cjs has the same cases and numbers). */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class QualityEstimateTest {
    private class Want(val bitrate: Int, val bytes: Long, val percent: Int, val same: Boolean)

    /** [source]: the video track's bitrate (the container's total is that plus the sound's 128 kbit/s; 0: unknown). */
    private fun info(w: Int, h: Int, fps: Float, source: Int, hevc: Boolean, audio: Boolean = true) = VideoInfo(
        Uri.parse("file:///x.mp4"), "x", w, h, 0, 60_000L, if (source > 0) source + 128_000 else 0, false, fps, null,
        if (hevc) "video/hevc" else "video/avc", audio,
    )

    private fun check(name: String, info: VideoInfo, options: ExportOptions, durationMs: Long, vararg want: Want) {
        val got = options.qualityEstimates(info, durationMs)
        assertEquals(name, ExportQuality.entries, got.map { it.quality })
        got.zip(want).forEach { (g, w) ->
            assertEquals("$name ${g.quality} bitrate", w.bitrate, g.bitrate)
            assertEquals("$name ${g.quality} bytes", w.bytes.toDouble(), g.bytes.toDouble(), 1.0)
            assertEquals("$name ${g.quality} percent", w.percent, g.percentOfOriginal)
            assertEquals("$name ${g.quality} same", w.same, g.sameAsOriginal)
            // No quality changes the resolution.
            assertEquals(name, options.outputSize(info), options.copy(quality = g.quality).outputSize(info))
        }
    }

    @Test
    fun eachQualityInRealNumbers() {
        val full = ExportOptions()
        check("heavy 4K", info(2160, 3840, 30f, 20_000_000, false), full, 60_000, Want(20_000_000, 150_960_000, 100, false), Want(20_000_000, 150_960_000, 100, true), Want(10_000_000, 75_960_000, 50, false))
        check("heavy 1080p", info(1920, 1080, 30f, 20_000_000, false), full, 60_000, Want(20_000_000, 150_960_000, 100, false), Want(8_087_040, 61_612_800, 41, false), Want(4_043_520, 31_286_400, 21, false))
        check("light 1080p", info(1920, 1080, 30f, 3_000_000, false), full, 60_000, Want(3_000_000, 23_460_000, 100, false), Want(3_000_000, 23_460_000, 100, true), Want(1_500_000, 12_210_000, 52, false))
        check("HEVC 1080p", info(1920, 1080, 30f, 20_000_000, true), full, 60_000, Want(20_000_000, 150_960_000, 100, false), Want(5_256_576, 40_384_320, 27, false), Want(2_628_288, 20_672_160, 14, false))
        check("lowered to 720p", info(1920, 1080, 30f, 20_000_000, false), ExportOptions(shortSide = 720), 60_000, Want(8_888_889, 67_626_667, 100, false), Want(3_594_240, 27_916_800, 41, false), Want(1_797_120, 14_438_400, 21, false))
        check("unknown bitrate", info(1920, 1080, 30f, 0, false), full, 60_000, Want(11_321_856, 85_873_920, 100, false), Want(8_087_040, 61_612_800, 72, false), Want(4_043_520, 31_286_400, 36, false))
        check("half cut out", info(1920, 1080, 30f, 20_000_000, false), full, 30_000, Want(20_000_000, 75_480_000, 100, false), Want(8_087_040, 30_806_400, 41, false), Want(4_043_520, 15_643_200, 21, false))
        check("60 to 30 fps", info(1920, 1080, 60f, 30_000_000, false), ExportOptions(fps = 30), 60_000, Want(19_792_619, 149_404_642, 100, false), Want(8_087_040, 61_612_800, 41, false), Want(4_043_520, 31_286_400, 21, false))
    }

    @Test
    fun aVideoWithoutSoundCountsNoSoundBytes() {
        val silent = info(1920, 1080, 30f, 8_000_000, false, audio = false)
        assertEquals(60_000_000L, ExportOptions().estimatedBytes(silent))
        assertEquals(30_000_000L, ExportOptions().estimatedBytes(silent, 30_000))
    }

    @Test
    fun theSizesOfferedAreBelowWhatTheFramesShapeGives() {
        val wide = info(1920, 1080, 30f, 8_000_000, false)
        assertEquals(listOf(720, 480), ExportOptions.resolutionChoices(wide))
        // A 9:16 frame of it is 608 px wide: 720p would not be smaller.
        assertEquals(listOf(480), ExportOptions.resolutionChoices(wide, com.elad.faceblur.edit.ExportAspect.VERTICAL))
    }

    @Test
    fun anEncoderThatGivesAnotherSizeIsNoticed() {
        assertEquals(0, encoderResizedTo(2160, 3840, 3840, 2160))
        assertEquals(0, encoderResizedTo(1920, 1080, 1920, 1088))
        assertEquals(1080, encoderResizedTo(2160, 3840, 1920, 1080))
        assertEquals(0, encoderResizedTo(1920, 1080, -1, -1))
    }
}
