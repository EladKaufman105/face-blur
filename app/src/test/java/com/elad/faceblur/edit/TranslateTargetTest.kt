package com.elad.faceblur.edit

import android.net.Uri
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import com.elad.faceblur.i18n.t
import com.elad.faceblur.batch.BatchTranslation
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

    @Test fun whatIsSwitchedOnNowNeverTakesTheOldAutomatic() {
        val prefs = AppPrefs(ctx)
        val ctrl = controller(prefs)
        ctrl.changeTranslateOnCreate(true)
        assertEquals(SubLanguages.NONE, prefs.translateTarget)
        assertNull(ctrl.translateTo)
        val next = controller(prefs)
        assertNull(next.chosenTarget(SubLanguages.HEBREW))
        assertEquals("none", next.savedTranslateTo)
        // Also in a project saved with it, once the switch is turned on again.
        next.restoreTranslateTo("")
        next.changeTranslateOnCreate(false)
        next.changeTranslateOnCreate(true)
        assertEquals("none", next.savedTranslateTo)
    }

    @Test fun settingsSwitchedOnByAnOlderVersionKeepTheAutomatic() {
        val prefs = AppPrefs(ctx).apply { updateSubsTranslate(true) }
        val ctrl = controller(prefs)
        assertEquals(SubLanguages.ENGLISH, ctrl.chosenTarget(SubLanguages.HEBREW))
        assertEquals("", ctrl.savedTranslateTo)
    }

    @Test fun aTranslationThatCannotBeMadeSaysWhy() {
        val ctrl = controller(AppPrefs(ctx))
        ctrl.session.model.setSentences(listOf(NewCue(0, 400, "שלום", "", SubLanguages.HEBREW, emptyList())))
        ctrl.setTranslateTransient(true, SubLanguages.NONE)
        assertEquals(t("לא נבחרה שפת תרגום"), ctrl.untranslatable(1))
        ctrl.setTranslateTransient(true, SubLanguages.HEBREW)
        assertEquals(t("נוצרו %d כתוביות, בלי תרגום: צריך לבחור שפה אחרת משפת הדיבור.").format(1), ctrl.untranslatable(1))
        ctrl.setTranslateTransient(true, SubLanguages.ENGLISH)
        assertNull(ctrl.untranslatable(1))
        // An old template's (no target at all) is translated.
        ctrl.setTranslateTransient(true, null)
        assertNull(ctrl.untranslatable(1))
    }

    @Test fun aTemplateWithNoLanguageKeepsSayingSoAndNoPackIsAskedFor() {
        val saved = Template(id = "t", name = "n", subs = SubsPart(create = true, translate = true, translateTo = SubLanguages.NONE))
        assertEquals(SubLanguages.NONE, Template.fromJson(saved.toJson())!!.applyTo(TemplateSettings()).translateTo)
        val s = TemplateSettings(createSubs = true, translate = true, language = SubLanguages.HEBREW)
        assertTrue(BatchTranslation.packs(s.copy(translateTo = SubLanguages.NONE)).isEmpty())
        assertTrue(BatchTranslation.packs(s.copy(translateTo = SubLanguages.HEBREW)).isEmpty())
        assertFalse(BatchTranslation.packs(s.copy(translateTo = SubLanguages.ENGLISH)).isEmpty())
        assertFalse(BatchTranslation.packs(s).isEmpty())
    }

    @Test fun translateOnOneLineWithNothingChosenAsksWhichLanguageAndTranslatesNothing() {
        val ctrl = controller(AppPrefs(ctx))
        ctrl.session.model.setSentences(listOf(NewCue(0, 400, "שלום", "", SubLanguages.HEBREW, emptyList())))
        ctrl.translateLine(ctrl.session.model.cues.single().id)
        assertEquals(SubLanguages.HEBREW, ctrl.askTargetFrom)
        assertEquals("", ctrl.session.model.cues.single().en)
        assertNull(ctrl.subsProgress)
        ctrl.closeTargetAsk()
        assertNull(ctrl.askTargetFrom)
    }

    @Test fun aTemplatesNoLanguageEndsWithItsRun() {
        val ctrl = controller(AppPrefs(ctx))
        ctrl.session.model.setSentences(listOf(NewCue(0, 400, "שלום", "Hello", SubLanguages.HEBREW, emptyList())))
        ctrl.setTranslateTransient(true, SubLanguages.NONE)
        ctrl.endTemplateTranslation()
        // What the menu shows as chosen (the translations' language) is what "create again" goes by.
        assertEquals(SubLanguages.ENGLISH, ctrl.chosenTarget(SubLanguages.HEBREW))
    }
}
