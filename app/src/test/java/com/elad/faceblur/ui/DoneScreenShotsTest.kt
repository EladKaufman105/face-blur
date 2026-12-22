package com.elad.faceblur.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elad.faceblur.i18n.I18n
import com.elad.faceblur.i18n.Lang
import com.elad.faceblur.i18n.t
import com.elad.faceblur.prefs.ThemeMode
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Screenshots of the done screen (the real composable, a drawn picture for the video), in app/build/shots. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
class DoneScreenShotsTest {
    @get:Rule val rule = createComposeRule()

    @After fun reset() { I18n.lang = Lang.HE }

    private fun shot(
        name: String,
        view: () -> ResultView,
        hebrew: Boolean = true,
        light: Boolean = false,
        font: Float = 1f,
        aspect: Float = 16f / 9f,
        wide: Boolean = false,
        srt: Boolean = false,
        canEdit: Boolean = true,
        white: Boolean = false,
        after: () -> Unit = {},
    ) {
        I18n.lang = if (hebrew) Lang.HE else Lang.EN
        rule.setContent {
            FaceBlurTheme(if (light) ThemeMode.LIGHT else ThemeMode.DARK) {
                val d = LocalDensity.current
                CompositionLocalProvider(
                    LocalLayoutDirection provides if (hebrew) LayoutDirection.Rtl else LayoutDirection.Ltr,
                    LocalDensity provides Density(d.density, font),
                ) {
                    Surface(color = MaterialTheme.colorScheme.background) {
                        val v = view()
                        ResultScreen(
                            v, canEdit,
                            ResultActions(onBack = {}, onOpen = { false }, onSaveSrt = if (srt) ({}) else null),
                            aspect = aspect, wide = wide,
                        ) { m -> if (v is ResultView.Audio) AudioControls(false, 3_000, 42_000, {}, {}, Modifier.fillMaxWidth()) else Picture(m, aspect, white) }
                    }
                }
            }
        }
        rule.mainClock.advanceTimeBy(1500)
        rule.waitForIdle()
        after()
        rule.waitForIdle()
        rule.onRoot().captureRoboImage("build/shots/done-$name.png")
    }

    /** A drawn frame in the video's shape, with the real controls over its box. */
    @Composable
    private fun Picture(modifier: Modifier, aspect: Float, white: Boolean) {
        Box(modifier, contentAlignment = Alignment.Center) {
            Canvas(Modifier.aspectRatio(aspect)) {
                drawRect(Brush.verticalGradient(if (white) listOf(Color.White, Color.White) else listOf(Color(0xFF7A8C90), Color(0xFF39404C))))
                drawCircle(Color(0xFFC9B29B), size.minDimension * 0.13f, Offset(size.width * 0.3f, size.height * 0.34f))
                drawCircle(Color(0xFFA79482), size.minDimension * 0.1f, Offset(size.width * 0.72f, size.height * 0.45f))
            }
            VideoControls(false, 0, 10_000, {}, {})
        }
    }

    private fun video(
        faces: Int? = 2,
        hdr: Boolean = false,
        subtitles: () -> List<SubtitleFact> = { emptyList() },
        note: () -> ResultNote = { ResultNote(com.elad.faceblur.edit.doneNote(faces != null, false)) },
    ): () -> ResultView = { ResultView.Video("walk_blur_20261222_101500.mp4", 12_345_678, faces, hdr, subtitles(), note()) }

    private val fast = { ResultNote(fastDetectionText(), Tags.FAST_WARNING) }
    private val selfie = { ResultNote(selfieDetectionText(), Tags.SELFIE_WARNING) }
    private val saved = { subtitleFacts(2, true, 0, false) }
    private val partly = { subtitleFacts(2, false, 3, false) }
    private val srtFailed = { subtitleFacts(0, false, 0, true) }
    private val audio: () -> ResultView = { ResultView.Audio("walk_20261222_101500.mp3", 1_012_000) }
    private val failed: () -> ResultView = {
        ResultView.Failed(
            t("העיבוד נכשל (%s): %s").format("4003", "Video frame processing failed"),
            "androidx.media3.transformer.ExportException: Video frame processing failed\n  at androidx.media3.transformer.ExportException.createForAssetLoader\n  Codec: c2.qti.avc.encoder, 1080x1920",
            retry = true,
        )
    }
    private val openDetails = { rule.onNodeWithTag(Tags.RESULT_DETAILS).performScrollTo().performClick(); Unit }

    @Test fun a01() = shot("01-he-360-faces", video(), aspect = 9f / 16f)
    @Test fun a02() = shot("02-en-360-faces", video(), hebrew = false, aspect = 9f / 16f)
    @Test fun a03() = shot("03-he-360-noblur", video(faces = null))
    @Test fun a04() = shot("04-he-360-fast", video(note = fast), aspect = 9f / 16f)
    @Test fun a05() = shot("05-en-360-fast", video(note = fast), hebrew = false, aspect = 9f / 16f)
    @Test fun a06() = shot("06-he-360-selfie", video(faces = 1, note = selfie), aspect = 9f / 16f)
    @Test fun a07() = shot("07-he-360-srt-masked", video(hdr = true, subtitles = saved), aspect = 9f / 16f, srt = true)
    @Test fun a08() = shot("08-he-360-srt-leftout", video(note = fast, subtitles = partly), aspect = 9f / 16f, srt = true)
    @Test fun a09() = shot("09-en-360-srt-leftout", video(note = fast, subtitles = partly), hebrew = false, aspect = 9f / 16f, srt = true)
    @Test fun a10() = shot("10-he-360-srt-failed", video(subtitles = srtFailed), srt = true)
    @Test fun a11() = shot("11-he-360-wide169", video())
    @Test fun a12() = shot("12-he-360-square", video(), aspect = 1f)
    @Test fun a13() = shot("13-he-360-mp3", audio)
    @Test fun a14() = shot("14-en-360-mp3", audio, hebrew = false)
    @Test fun a15() = shot("15-he-360-failed", failed, after = openDetails)
    @Test fun a16() = shot("16-en-360-failed", failed, hebrew = false, after = openDetails)
    @Test fun a17() = shot("17-he-360-openfail", video(faces = null), srt = true, after = { rule.onNodeWithTag(Tags.RESULT_OPEN).performScrollTo().performClick() })
    @Test fun a18() = shot("18-he-360-font15", video(), aspect = 9f / 16f, font = 1.5f, srt = true)
    @Test fun a19() = shot("19-en-360-font15-srt", video(subtitles = partly), hebrew = false, aspect = 9f / 16f, font = 1.5f, srt = true)
    @Test fun a20() = shot("20-he-360-font15-fast", video(note = fast), aspect = 9f / 16f, font = 1.5f)
    @Test fun a21() = shot("21-he-360-light-srt", video(subtitles = partly), light = true, aspect = 9f / 16f, srt = true)
    @Test fun a22() = shot("22-he-360-light-mp3", audio, light = true)
    @Test fun a23() = shot("23-en-360-light-failed", failed, hebrew = false, light = true, after = openDetails)

    @Test fun a24() = shot("32-en-360-noblur", video(faces = null), hebrew = false)
    @Test fun a25() = shot("33-en-360-selfie", video(faces = 1, note = selfie), hebrew = false, aspect = 9f / 16f)
    @Test fun a26() = shot("34-en-360-srt-masked", video(hdr = true, subtitles = saved), hebrew = false, aspect = 9f / 16f, srt = true)
    @Test fun a27() = shot("35-en-360-srt-failed", video(subtitles = srtFailed), hebrew = false, srt = true)

    @Test fun a28() = shot("37-he-360-white", video(), white = true)
    @Test fun a29() = shot("38-en-360-white-tall", video(), hebrew = false, aspect = 9f / 16f, white = true)
    @Test fun a30() = shot("39-he-360-font115-srt", video(hdr = true), aspect = 9f / 16f, font = 1.15f, srt = true)
    @Test fun a31() = shot("40-en-360-longname", { ResultView.Video("VID_20261222_101010_from_the_market_tour_final_blur_20261222_101500.mp4", 0, 2, true, emptyList(), ResultNote(com.elad.faceblur.edit.doneNote(true, false))) }, hebrew = false, srt = true)

    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    @Test fun b04() = shot("36-en-412-faces", video(), hebrew = false, aspect = 9f / 16f)

    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    @Test fun b01() = shot("24-he-412-faces", video(), aspect = 9f / 16f)

    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    @Test fun b02() = shot("25-en-412-srt", video(subtitles = saved), hebrew = false, aspect = 16f / 9f, srt = true)

    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    @Test fun b03() = shot("26-he-412-light-selfie", video(note = selfie), light = true, aspect = 9f / 16f, srt = true)

    @Config(qualifiers = "w1280dp-h800dp-land-mdpi")
    @Test fun c01() = shot("27-he-1280x800", video(subtitles = partly), wide = true, srt = true)

    @Config(qualifiers = "w1280dp-h800dp-land-mdpi")
    @Test fun c02() = shot("28-en-1280x800-tall", video(), hebrew = false, wide = true, aspect = 9f / 16f, srt = true)

    @Config(qualifiers = "w1280dp-h800dp-land-mdpi")
    @Test fun c03() = shot("29-he-1280x800-mp3", audio, wide = true)

    @Config(qualifiers = "w800dp-h1280dp-port-mdpi")
    @Test fun c04() = shot("30-he-800x1280", video(subtitles = saved), srt = true)

    @Config(qualifiers = "w800dp-h1280dp-port-mdpi")
    @Test fun c05() = shot("31-en-800x1280-tall", video(), hebrew = false, aspect = 9f / 16f)
}
