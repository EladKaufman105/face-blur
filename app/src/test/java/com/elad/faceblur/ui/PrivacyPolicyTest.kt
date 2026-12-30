package com.elad.faceblur.ui

import android.app.Application
import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elad.faceblur.i18n.I18n
import com.elad.faceblur.i18n.Lang
import com.elad.faceblur.prefs.ThemeMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowToast

/** Settings' "Privacy policy" row and the page it opens. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xhdpi")
class PrivacyPolicyTest {
    @get:Rule val rule = createComposeRule()
    private val app = ApplicationProvider.getApplicationContext<Application>()

    @Before fun english() { I18n.lang = Lang.EN }
    @After fun reset() { I18n.lang = Lang.HE }

    @Test
    fun theRowIsInSettings() {
        var opened = 0
        rule.setContent {
            FaceBlurTheme {
                SettingsFrame("Settings", wide = false, onBack = {}) {
                    SettingsBody(SettingsState(Lang.EN, ThemeMode.DARK, "Asked every time", "1.4.0"), SettingsActions(onPrivacy = { opened++ }))
                }
            }
        }
        rule.onNodeWithText("Privacy policy").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Privacy policy").performClick()
        assertEquals(1, opened)
    }

    @Test
    fun theBetaOpensTheBetaSitesPage() {
        val site = "https://eladkaufman.com/face-blur/"
        assertEquals(site + "privacy/", privacyUrl("com.elad.faceblur", Lang.HE))
        assertEquals(site + "privacy/#en", privacyUrl("com.elad.faceblur", Lang.EN))
        assertEquals(site + "privacy/#ar", privacyUrl("com.elad.faceblur", Lang.AR))
        assertEquals(site + "privacy/#ru", privacyUrl("com.elad.faceblur", Lang.RU))
        assertEquals(site + "beta/privacy/", privacyUrl("com.elad.faceblur.labs", Lang.HE))
        // Any other id (Google Play's) has the release's page.
        assertEquals(site + "privacy/", privacyUrl("com.eladkaufman.onit", Lang.HE))
    }

    @Test
    fun itOpensInTheBrowser() {
        openPrivacyPolicy(NewTask(app), Lang.HE)
        val sent = shadowOf(app).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, sent.action)
        assertEquals(privacyUrl(app.packageName, Lang.HE), sent.dataString)
    }

    @Test
    fun withNoBrowserItSaysTheAddress() {
        shadowOf(app).checkActivities(true)
        openPrivacyPolicy(NewTask(app), Lang.EN)
        assertEquals("No browser found. The address: " + privacyUrl(app.packageName, Lang.EN), ShadowToast.getTextOfLatestToast())
    }

    /** The application context starts activities only in a new task (the screen's own context needs no such flag). */
    private class NewTask(base: android.content.Context) : android.content.ContextWrapper(base) {
        override fun startActivity(intent: Intent) = super.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
