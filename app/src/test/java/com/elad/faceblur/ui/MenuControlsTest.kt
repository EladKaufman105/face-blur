package com.elad.faceblur.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elad.faceblur.i18n.I18n
import com.elad.faceblur.i18n.Lang
import com.elad.faceblur.i18n.t
import com.elad.faceblur.pipeline.Watermark
import com.elad.faceblur.prefs.ThemeMode
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** The controls the menus share (MenuControls.kt): how they behave, and a picture of them side by side. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h1100dp-xhdpi")
class MenuControlsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val out = File("build/shots").also { it.mkdirs() }

    @After fun reset() { I18n.lang = Lang.HE }

    private fun show(lang: Lang = Lang.HE, light: Boolean = false, font: Float = 1f, content: @Composable () -> Unit) {
        I18n.lang = lang
        val body: @Composable () -> Unit = {
            Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxSize()) { content() }
        }
        rule.setContent {
            CompositionLocalProvider(
                LocalLayoutDirection provides if (lang == Lang.HE) LayoutDirection.Rtl else LayoutDirection.Ltr,
                LocalDensity provides Density(LocalDensity.current.density, font),
            ) {
                if (light) FaceBlurTheme(ThemeMode.LIGHT) { body() } else EditorTheme { body() }
            }
        }
        rule.waitForIdle()
    }

    private fun top(text: String) = rule.onNodeWithText(text).getBoundsInRoot().top.value

    @Test fun segmentsAreOneRowWhileTheNamesFit() {
        show {
            Column(Modifier.width(320.dp)) { Segments(listOf(0 to "aa", 1 to "bb", 2 to "cc"), 1) {} }
        }
        assertEquals(top("aa"), top("cc"), 0.5f)
    }

    @Test fun segmentsBecomeChipsWhenANameDoesNotFit() {
        var picked = 0
        val names = listOf(0 to "A rather long first name", 1 to "A rather long second name", 2 to "A rather long third name")
        show(Lang.EN) {
            Column(Modifier.width(320.dp)) { Segments(names, picked) { picked = it } }
        }
        // Chips wrap to more lines, each name whole on one.
        assertNotEquals(top(names[0].second), top(names[2].second))
        rule.onNodeWithText(names[2].second).performClick()
        assertEquals(2, picked)
    }

    @Test fun theWholeSwitchRowIsOneSwitch() {
        var on by mutableStateOf(false)
        show { Column { SwitchRow("Title", on, "About it") { on = it } } }
        rule.onAllNodes(isToggleable()).assertCountEquals(1)
        rule.onNodeWithText("About it").performClick()
        assertTrue(on)
        rule.onNode(isToggleable()).assertIsOn()
    }

    @Test fun aDragOfAnAmountIsOneDone() {
        var changes = 0
        var done = 0
        show {
            var v by remember { mutableStateOf(0f) }
            Column { AmountRow("Amount", "$v", v, 0f..1f, { v = it; changes++ }, onDone = { done++ }) }
        }
        rule.onNodeWithContentDescription("Amount").performTouchInput { swipeRight() }
        rule.waitForIdle()
        assertTrue("moved", changes > 0)
        assertEquals("one undo step a drag", 1, done)
    }

    @Test fun theWatermarkNumberIsTransparency() {
        var w by mutableStateOf(Watermark(text = "@onit", opacity = 1f))
        show { Column(Modifier.verticalScroll(rememberScrollState())) { WatermarkControls(w) { w = it } } }
        val slider = rule.onNodeWithContentDescription(t("שקיפות")).performScrollTo()
        // Fully solid is 0% transparent; the stored number stays the opacity.
        slider.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, ltr("0%")))
        slider.performSemanticsAction(SemanticsActions.SetProgress) { it(0.6f) }
        rule.waitForIdle()
        assertEquals(0.4f, w.opacity, 0.01f)
        rule.onNodeWithContentDescription(t("שקיפות")).assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, ltr("60%")))
    }

    @Composable
    private fun Showcase() {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(Space.L), verticalArrangement = Arrangement.spacedBy(Space.M)) {
            Segments(listOf(0 to t("כבוי"), 1 to t("קל"), 2 to t("בינוני"), 3 to t("חזק")), 2) {}
            Segments(listOf(0 to t("מקור"), 1 to "H.264", 2 to "H.265"), 0, {}, under = { ltr("~12 MB") })
            ChoiceChips(listOf(0 to t("אוטומטי"), 1 to t("עברית"), 2 to t("אנגלית"), 3 to t("ערבית"), 4 to t("רוסית")), 1) {}
            ToggleChips(listOf(ChipToggle(t("צל"), true) {}, ChipToggle(t("רקע"), false) {}))
            AmountRow(t("גודל"), ltr("120%"), 0.4f, 0f..1f, {})
            SwitchRow(t("שיפור קול"), true, t("קול ברור ואחיד: בלי רעמים נמוכים, מילים חדות יותר, עוצמה מאוזנת")) {}
            SwitchRow(t("הוסף תרגום"), false, t("עברית, אנגלית, ערבית ורוסית, במכשיר")) {}
            OptionRows(
                t("דיוק ומהירות"),
                listOf(OptionRow(0, t("רב-לשוני"), t("במכשיר")), OptionRow(1, t("עברית (ivrit.ai)"), ltr("574 MB"), t("מותאם לעברית ומבין גם אנגלית."))),
                1, { "$it" }, {},
            )
            TimingControls(150) {}
            WarnBox(t("שים לב: טשטושים שזוהו אוטומטית ולא נמצאו שוב יוסרו."))
            SmallButton(t("שאל שוב"), {})
        }
    }

    /** Named to be printed first: ci/print-shots.py prints a limited number. */
    private fun shoot(name: String) = rule.onRoot().captureRoboImage(File(out, "00-0-0-0-0-0-menu-$name.png").path)

    @Test fun shotHebrewDark() { show { Showcase() }; shoot("he-dark") }

    @Test fun shotHebrewLight() { show(light = true) { Showcase() }; shoot("he-light") }

    @Test fun shotRussian() { show(Lang.RU) { Showcase() }; shoot("ru-dark") }

    @Test fun shotLargeText() { show(font = 1.5f) { Showcase() }; shoot("he-large") }

    @Test fun shotWatermark() {
        show { Column(Modifier.verticalScroll(rememberScrollState()).padding(Space.L)) { WatermarkControls(Watermark(text = "@onit", opacity = 0.8f)) {} } }
        shoot("watermark")
    }
}
