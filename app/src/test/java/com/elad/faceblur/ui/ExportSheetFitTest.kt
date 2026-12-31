package com.elad.faceblur.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import android.net.Uri
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elad.faceblur.pipeline.ExportOptions
import com.elad.faceblur.pipeline.VideoInfo
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import com.elad.faceblur.i18n.tn
import com.elad.faceblur.i18n.t
import com.elad.faceblur.edit.ExportFaces
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.Density
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsEnabled
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The export sheet on a short phone (360 x 640 dp): its warning and its button are in view without scrolling. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
class ExportSheetFitTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun theWarningAndTheExportButtonAreInViewOnAShortPhone() {
        val info = VideoInfo(Uri.parse("file:///x.mp4"), "x.mp4", 1920, 1080, 0, 20_000L, 8_000_000, false, 30f, null, "video/avc")
        rule.setContent {
            EditorTheme {
                ExportSheet(
                    info, ExportOptions(), {}, onExport = {}, onDismiss = {},
                    hasSubs = true, hasTranslation = true, audioOnly = false, onAudioOnly = {}, noBlur = true,
                )
            }
        }
        rule.waitForIdle()
        for (tag in listOf(Tags.NO_BLUR_WARNING, Tags.EXPORT_GO)) {
            val b = rule.onNodeWithTag(tag).getBoundsInRoot()
            assertTrue("$tag is at ${b.top}..${b.bottom}, past the 640 dp screen", b.bottom <= 640.dp && b.top >= 0.dp)
        }
    }

    /** What a fast or selfie detection may have missed is said again where the video leaves; not where no blur goes out anyway. */
    @Test
    fun theFooterRepeatsWhatFastAndSelfieDetectionMayMiss() {
        val info = VideoInfo(Uri.parse("file:///x.mp4"), "x.mp4", 1920, 1080, 0, 20_000L, 8_000_000, false, 30f, null, "video/avc")
        var noBlur by mutableStateOf(false)
        rule.setContent {
            EditorTheme {
                ExportSheetBody(
                    info, ExportOptions(), {}, onExport = {}, hasSubs = false, hasTranslation = false, action = "Export",
                    audioOnly = false, onAudioOnly = null, noBlur = noBlur,
                    fast = true, selfie = true,
                )
            }
        }
        for (tag in listOf("export.fastNote", "export.selfieNote")) rule.onNodeWithTag(tag).assertIsDisplayed()
        noBlur = true
        rule.waitForIdle()
        for (tag in listOf("export.fastNote", "export.selfieNote")) rule.onNodeWithTag(tag).assertDoesNotExist()
    }

    private val video = VideoInfo(Uri.parse("file:///x.mp4"), "x.mp4", 2160, 3840, 0, 20_000L, 20_000_000, false, 30f, null, "video/avc")

    private fun absent(vararg tags: String) = tags.forEach { rule.onNodeWithTag(it).assertDoesNotExist() }

    /** The frame rate, the codec and "only the sound" are behind a fold that is closed when the sheet opens. */
    @Test
    fun theAdvancedFoldIsClosedOnOpeningAndOpens() {
        rule.setContent {
            EditorTheme {
                ExportSheetBody(video, ExportOptions(), {}, onExport = {}, hasSubs = false, hasTranslation = false, action = "Export", audioOnly = false, onAudioOnly = {}, noBlur = false)
            }
        }
        rule.onNodeWithTag(Tags.EXPORT_MORE).assertIsDisplayed()
        absent(Tags.EXPORT_MP3)
        rule.onNodeWithText(t("קצב פריימים")).assertDoesNotExist()
        rule.onNodeWithText(t("מתקדם")).performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag(Tags.EXPORT_MP3).assertExists()
        rule.onNodeWithText(t("קצב פריימים")).assertExists()
        rule.onNodeWithText(t("קידוד")).assertExists()
    }

    /** MP3 hides the video's choices and keeps the switch; the sheet opened again is on the video, the fold closed. */
    @Test
    fun mp3OnOffAndTheSheetOpensOnTheVideoAgain() {
        var audio by mutableStateOf(false)
        var shown by mutableStateOf(true)
        rule.setContent {
            EditorTheme {
                if (shown) ExportSheet(video, ExportOptions(), {}, onExport = {}, onDismiss = {}, hasSubs = true, action = "Export", audioOnly = audio, onAudioOnly = { audio = it })
            }
        }
        fun openFold() { rule.onNodeWithText(t("מתקדם")).performScrollTo().performClick(); rule.waitForIdle() }
        fun toggle() { rule.onNodeWithTag(Tags.EXPORT_MP3).performScrollTo().performClick(); rule.waitForIdle() }
        openFold()
        toggle()
        assertTrue("the switch did not turn MP3 on", audio)
        for (gone in listOf("רזולוציה", "איכות וגודל קובץ", "כתוביות בסרטון", "קצב פריימים", "קידוד")) rule.onNodeWithText(t(gone)).assertDoesNotExist()
        rule.onNodeWithText(t("הסרטון לא יישמר, רק הסאונד שלו.")).assertExists()
        rule.onNodeWithTag(Tags.EXPORT_GO).assertTextContains(t("שמור MP3"))
        // Held open: a tap on its name leaves the switch there.
        openFold()
        rule.onNodeWithTag(Tags.EXPORT_MP3).assertExists()
        toggle()
        assertFalse(audio)
        rule.onNodeWithText(t("רזולוציה")).assertExists()
        rule.onNodeWithTag(Tags.EXPORT_GO).assertTextContains("Export")
        toggle()
        assertTrue(audio)
        shown = false
        rule.waitForIdle()
        shown = true
        rule.waitForIdle()
        assertFalse("the sheet reopened on MP3", audio)
        absent(Tags.EXPORT_MP3)
        rule.onNodeWithText(t("רזולוציה")).assertExists()
    }

    /** The footer's warnings and the mask gate don't depend on the fold, and MP3 treats them as before. */
    @Test
    fun theWarningsAndTheMaskGateStayWithTheFoldClosedAndWithMp3() {
        var audio by mutableStateOf(false)
        rule.setContent {
            EditorTheme {
                ExportSheetBody(
                    video, ExportOptions(), {}, onExport = {}, hasSubs = false, hasTranslation = false, action = "Export",
                    audioOnly = audio, onAudioOnly = { audio = it }, noBlur = false, unsearched = true, maskWarn = 2,
                )
            }
        }
        fun gated() {
            for (tag in listOf(Tags.NO_BLUR_WARNING, Tags.MASK_WARN_NOTE, Tags.EXPORT_GO)) rule.onNodeWithTag(tag).assertIsDisplayed()
            rule.onNodeWithTag(Tags.EXPORT_GO).assertIsNotEnabled()
        }
        gated()
        rule.onNodeWithText(t("מתקדם")).performScrollTo().performClick()
        rule.waitForIdle()
        gated()
        rule.onNodeWithTag(Tags.EXPORT_MP3).performScrollTo().performClick()
        rule.waitForIdle()
        absent(Tags.NO_BLUR_WARNING, Tags.MASK_WARN_NOTE)
        rule.onNodeWithTag(Tags.EXPORT_GO).assertIsEnabled()
    }

    /** The line about the faces: its words, its tap, and every state it is not said in. */
    @Test
    fun theFacesLineSaysTheCountOpensTheListAndStepsAsideForTheWarnings() {
        var faces by mutableStateOf<ExportFaces?>(ExportFaces(5, 0))
        var noBlur by mutableStateOf(false)
        var unsearched by mutableStateOf(false)
        var audio by mutableStateOf(false)
        var opened = 0
        rule.setContent {
            EditorTheme {
                ExportSheetBody(
                    video, ExportOptions(), {}, onExport = {}, hasSubs = false, hasTranslation = false, action = "Export",
                    audioOnly = audio, onAudioOnly = {}, noBlur = noBlur, unsearched = unsearched, faces = faces, onOpenFaces = { opened++ },
                )
            }
        }
        val line = { rule.onNodeWithTag(Tags.EXPORT_FACES) }
        line().assertIsDisplayed().assertTextContains(tn(5, "טשטוש פעיל על פנים אחת", "טשטוש פעיל על %d פנים"))
        line().performClick()
        assertEquals(1, opened)
        faces = ExportFaces(4, 1)
        rule.waitForIdle()
        val on = tn(4, "טשטוש פעיל על פנים אחת", "טשטוש פעיל על %d פנים")
        line().assertTextContains(on + " · " + t("כבוי על %d").format(1))
        faces = ExportFaces(4, 1, holes = 2)
        rule.waitForIdle()
        line().assertTextContains(on + " · " + t("כבוי על %d").format(1) + " · " + tn(2, "מקום אחד לבדיקה", "%d מקומות לבדיקה"))
        faces = ExportFaces(0, 1, holes = 1)
        rule.waitForIdle()
        line().assertTextContains(tn(1, "טשטוש כבוי על פנים אחת", "טשטוש כבוי על %d פנים") + " · " + tn(1, "מקום אחד לבדיקה", "%d מקומות לבדיקה"))
        faces = ExportFaces(4, 1)
        rule.waitForIdle()
        val row = line().getBoundsInRoot()
        assertTrue("the row is ${row.bottom - row.top} tall", row.bottom - row.top >= 48.dp)
        assertTrue("the line is above the button", row.bottom <= rule.onNodeWithTag(Tags.EXPORT_GO).getBoundsInRoot().top)
        for (state in listOf<(Boolean) -> Unit>({ noBlur = it }, { unsearched = it }, { audio = it })) {
            state(true)
            rule.waitForIdle()
            absent(Tags.EXPORT_FACES)
            state(false)
            rule.waitForIdle()
            line().assertExists()
        }
        faces = null
        rule.waitForIdle()
        absent(Tags.EXPORT_FACES)
    }

    /** With subtitles and nothing to warn about, the whole sheet is there on a 360 x 640 phone without scrolling. */
    private fun fitsWithoutScrolling(faces: ExportFaces?, translation: Boolean) {
        rule.setContent {
            EditorTheme {
                ExportSheet(video, ExportOptions(), {}, onExport = {}, onDismiss = {}, hasSubs = true, hasTranslation = translation, audioOnly = false, onAudioOnly = {}, faces = faces)
            }
        }
        rule.waitForIdle()
        val scroll = rule.onNodeWithTag(Tags.EXPORT_SCROLL).fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        val over = scroll.maxValue() / rule.density.density
        assertTrue("the options are $over dp taller than their room", over == 0f)
        rule.onNodeWithTag(Tags.EXPORT_MORE).assertIsDisplayed()
        rule.onNodeWithTag(Tags.EXPORT_GO).assertIsDisplayed()
    }

    @Test fun theSheetWithSubtitlesFitsAShortPhone() = fitsWithoutScrolling(null, translation = false)

    @Test fun theSheetWithTranslatedSubtitlesAndTheFacesLineFitsAShortPhone() = fitsWithoutScrolling(ExportFaces(5, 0), translation = true)

    /** Everything the footer can say at once, the faces line too, at twice the text size: the button is still reached. */
    @Test
    fun theButtonIsReachedWithEveryFooterLineAtTwiceTheTextSize() {
        var went = 0
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                EditorTheme {
                    ExportSheetBody(
                        video, ExportOptions(), {}, onExport = { went++ }, hasSubs = true, hasTranslation = true, action = "Export",
                        audioOnly = false, onAudioOnly = {}, noBlur = false, maskWarn = 3, srtLeftOut = 2, fast = true, selfie = true,
                        bleeped = 2, bleepShown = true, onOpenBleeps = {}, faces = ExportFaces(4, 1),
                    )
                }
            }
        }
        rule.waitForIdle()
        for (tag in listOf("export.fastNote", "export.selfieNote", Tags.EXPORT_FACES, Tags.MASK_WARN_NOTE, Tags.EXPORT_GO)) {
            rule.onNodeWithTag(tag).performScrollTo().assertIsDisplayed()
        }
        rule.onNodeWithTag(Tags.MASK_WARN_NOTE).performScrollTo().performClick()
        rule.onNodeWithTag(Tags.EXPORT_GO).performScrollTo().performClick()
        assertEquals(1, went)
    }

    /** In a very short window the longest faces line can fill the footer by itself: the button keeps its height and is reached. */
    @Test
    fun theButtonIsNeverSqueezedByTheFacesLine() {
        var height by mutableStateOf(640.dp)
        var went = 0
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                EditorTheme {
                    ExportSheetBody(
                        video, ExportOptions(), {}, onExport = { went++ }, hasSubs = true, hasTranslation = true, action = "Export",
                        audioOnly = false, onAudioOnly = {}, noBlur = false, bleeped = 12, bleepShown = true, onOpenBleeps = {},
                        faces = ExportFaces(24, 11, holes = 12), modifier = Modifier.height(height),
                    )
                }
            }
        }
        for (h in 640 downTo 240 step 40) {
            height = h.dp
            rule.waitForIdle()
            val scrolls = runCatching { rule.onNodeWithTag(Tags.EXPORT_GO).performScrollTo() }.isSuccess
            val go = rule.onNodeWithTag(Tags.EXPORT_GO).assertIsDisplayed().getBoundsInRoot()
            assertTrue("at $h dp (scrolls: $scrolls) the button is ${go.bottom - go.top} tall and ends at ${go.bottom}", go.bottom - go.top >= 48.dp && go.bottom <= h.dp)
        }
        rule.onNodeWithTag(Tags.EXPORT_GO).performClick()
        assertEquals(1, went)
    }
}
