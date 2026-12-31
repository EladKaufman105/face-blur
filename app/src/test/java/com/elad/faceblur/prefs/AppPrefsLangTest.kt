package com.elad.faceblur.prefs

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elad.faceblur.i18n.I18n
import com.elad.faceblur.i18n.Lang
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The language of a first launch, of an update and of a saved choice. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AppPrefsLangTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val sp get() = app.getSharedPreferences("faceblur", Context.MODE_PRIVATE)

    @After fun reset() { I18n.lang = Lang.HE }

    private fun phone(language: String) = RuntimeEnvironment.setQualifiers("+$language")

    private fun times(installed: Long, updated: Long) = shadowOf(app.packageManager).getInternalMutablePackageInfo(app.packageName).run {
        firstInstallTime = installed
        lastUpdateTime = updated
    }

    private fun newInstall(language: String, expected: Lang) {
        times(1000, 1000)
        phone(language)
        assertEquals(expected, AppPrefs(app).lang)
        assertEquals(expected, I18n.lang)
        assertEquals(expected.name, sp.getString("lang", null))
    }

    @Test fun newInstallOnAHebrewPhone() = newInstall("iw-rIL", Lang.HE)

    @Test fun newInstallOnAnArabicPhone() = newInstall("ar-rEG", Lang.AR)

    @Test fun newInstallOnARussianPhone() = newInstall("ru-rRU", Lang.RU)

    @Test fun newInstallOnAnEnglishPhone() = newInstall("en-rUS", Lang.EN)

    @Test fun newInstallInAnotherLanguage() = newInstall("fr-rFR", Lang.EN)

    private fun ran(name: String) = java.io.File(app.filesDir, name).mkdirs()

    @Test fun anUpdateWithoutAChoiceStaysHebrew() {
        times(1000, 2000)
        ran("models")
        phone("en-rUS")
        assertEquals(Lang.HE, AppPrefs(app).lang)
        assertEquals("HE", sp.getString("lang", null))
    }

    @Test fun anUpdateBeforeTheFirstOpenTakesThePhonesLanguage() {
        times(1000, 2000)
        // A library's own file is not a run of the app.
        java.io.File(app.filesDir, "profileInstalled").writeText("x")
        phone("ru-rRU")
        assertEquals(Lang.RU, AppPrefs(app).lang)
        assertEquals("RU", sp.getString("lang", null))
    }

    @Test fun savedSettingsWithoutAChoiceStayHebrew() {
        times(1000, 1000)
        phone("ar-rEG")
        sp.edit().putString("theme_mode", "LIGHT").commit()
        assertEquals(Lang.HE, AppPrefs(app).lang)
    }

    @Test fun aSavedChoiceWins() {
        times(1000, 1000)
        phone("ar-rEG")
        sp.edit().putString("lang", "EN").commit()
        assertEquals(Lang.EN, AppPrefs(app).lang)
    }

    @Test fun theFirstDecisionHolds() {
        newInstall("ar-rEG", Lang.AR)
        times(1000, 2000)
        ran("models")
        phone("en-rUS")
        assertEquals(Lang.AR, AppPrefs(app).lang)
    }

    @Test fun aServiceReadsTheSavedChoiceAndDecidesNothing() {
        AppPrefs.applySavedLang(app)
        assertEquals(Lang.HE, I18n.lang)
        assertEquals(null, sp.getString("lang", null))
        sp.edit().putString("lang", "AR").commit()
        AppPrefs.applySavedLang(app)
        assertEquals(Lang.AR, I18n.lang)
    }
}
