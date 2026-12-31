package com.elad.faceblur.edit

import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elad.faceblur.analysis.AnalysisResult
import com.elad.faceblur.effects.BlurMode
import com.elad.faceblur.pipeline.Settings
import com.elad.faceblur.pipeline.VideoInfo
import com.elad.faceblur.prefs.AppPrefs
import com.elad.faceblur.subs.SubLanguages
import com.elad.faceblur.template.SubsPart
import com.elad.faceblur.template.Template
import com.elad.faceblur.template.TemplateSettings
import com.elad.faceblur.template.applyTo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** What the subtitles are translated into: chosen by the person and remembered; "automatic" only for what was saved with it. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class TranslateTargetTest {
    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()

    private fun controller(prefs: AppPrefs): EditorController {
        val analysis = AnalysisResult(LongArray(30) { it * 33_333L }, IntArray(0), FloatArray(60), emptyMap(), emptyList(), 1080, 1920, 0, 30f, null)
        val info = VideoInfo(Uri.EMPTY, "walk.mp4", 1080, 1920, 0, 1_000, 8_000_000, false, 30f, null)
        val session = EditSession(info, Settings(BlurMode.BLUR, 0.6f, 1.6f, false), analysis, 0)
        return EditorController(session, CoroutineScope(SupervisorJob() + Dispatchers.Main), prefs = prefs)
    }

    @Test fun nothingIsChosenUntilThePersonChoosesAndTheChoiceIsRemembered() {
        val prefs = AppPrefs(ctx)
        val first = controller(prefs)
        assertNull(first.chosenTarget(SubLanguages.HEBREW))
        assertEquals("none", first.savedTranslateTo)
        first.changeTranslateTo(SubLanguages.ARABIC)
        assertEquals(SubLanguages.ARABIC, first.chosenTarget(SubLanguages.HEBREW))
        val next = controller(prefs)
        assertEquals(SubLanguages.ARABIC, next.chosenTarget(SubLanguages.HEBREW))
        // The spoken language is never the chosen one.
        assertNull(next.chosenTarget(SubLanguages.ARABIC))
        // A project saved with nothing chosen takes the remembered one.
        next.restoreTranslateTo("none")
        assertEquals(SubLanguages.ARABIC, next.translateTo)
    }

    @Test fun aProjectSavedWithAutomaticStillTranslatesAsItDid() {
        val prefs = AppPrefs(ctx).apply { updateTranslateTarget(SubLanguages.RUSSIAN) }
        val ctrl = controller(prefs)
        ctrl.restoreTranslateTo("")
        assertNull(ctrl.translateTo)
        assertEquals(SubLanguages.ENGLISH, ctrl.chosenTarget(SubLanguages.HEBREW))
        assertEquals(SubLanguages.HEBREW, ctrl.chosenTarget(SubLanguages.ENGLISH))
        assertEquals("", ctrl.savedTranslateTo)
    }

    @Test fun aTemplateKeepsItsLanguageAndAnOldOneHasNone() {
        fun read(part: SubsPart) = Template.fromJson(Template(id = "t", name = "n", subs = part).toJson())!!.applyTo(TemplateSettings())
        assertEquals("ru", read(SubsPart(create = true, translate = true, translateTo = "ru")).translateTo)
        assertNull(read(SubsPart(create = true, translate = true)).translateTo)
        assertNull(read(SubsPart(create = true, translate = true, translateTo = "")).translateTo)
    }

    @Test fun withNothingPickedAVideoGoesOnInTheLanguageOfItsTranslations() {
        val prefs = AppPrefs(ctx)
        val ctrl = controller(prefs)
        ctrl.session.model.setSentences(
            listOf(
                NewCue(0, 400, "שלום", "Hello", SubLanguages.HEBREW, emptyList()),
                NewCue(500, 900, "להתראות", "", SubLanguages.HEBREW, emptyList()),
            ),
        )
        assertEquals(SubLanguages.ENGLISH, ctrl.chosenTarget(SubLanguages.HEBREW))
        // Shown, not picked: nothing is stored.
        assertNull(ctrl.translateTo)
        assertNull(prefs.translateTarget)
        // Never the spoken language, and a pick comes first.
        assertNull(ctrl.chosenTarget(SubLanguages.ENGLISH))
        ctrl.changeTranslateTo(SubLanguages.RUSSIAN)
        assertEquals(SubLanguages.RUSSIAN, ctrl.chosenTarget(SubLanguages.HEBREW))
    }
}
