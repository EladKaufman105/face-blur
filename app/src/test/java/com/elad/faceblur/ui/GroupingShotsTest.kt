package com.elad.faceblur.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elad.faceblur.i18n.I18n
import com.elad.faceblur.i18n.Lang
import com.elad.faceblur.prefs.ThemeMode
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The grouping switch (Settings, Models) and the faces list's line while the grouping model waits for Wi-Fi. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
class GroupingShotsTest {
    @get:Rule val rule = createComposeRule()

    @After fun reset() { I18n.lang = Lang.HE }

    private fun show(hebrew: Boolean = true, theme: ThemeMode = ThemeMode.DARK, content: @Composable () -> Unit) {
        I18n.lang = if (hebrew) Lang.HE else Lang.EN
        rule.setContent {
            FaceBlurTheme(theme) {
                CompositionLocalProvider(LocalLayoutDirection provides if (hebrew) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) { content() }
                }
            }
        }
    }

    @Composable
    private fun Both() {
        var on by remember { mutableStateOf(true) }
        Column(Modifier.padding(Space.L), verticalArrangement = Arrangement.spacedBy(Space.L)) {
            IdentitySwitch(on, { on = it })
            IdentitySwitch(false, {})
            GroupingWaitsForWifi()
        }
    }

    private fun shot(name: String) = rule.onRoot().captureRoboImage("build/shots/$name.png")

    @Test fun darkHe() { show { Both() }; shot("31-grouping-he-360x640") }

    @Test fun darkEn() { show(hebrew = false) { Both() }; shot("32-grouping-en-360x640") }

    @Test fun lightHe() { show(theme = ThemeMode.LIGHT) { Both() }; shot("33-grouping-he-light-360x640") }

    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    @Test fun tallHe() { show { Both() }; shot("34-grouping-he-412x915") }

    @Test fun theSwitchIsOneTouchTargetThatTurns() {
        show {
            var on by remember { mutableStateOf(true) }
            IdentitySwitch(on, { on = it })
        }
        val node = rule.onNodeWithTag(Tags.IDENTITY_SWITCH)
        val b = node.getBoundsInRoot()
        assertTrue((b.bottom - b.top).value >= 48f)
        node.assertIsOn()
        node.performClick()
        node.assertIsOff()
    }
}
