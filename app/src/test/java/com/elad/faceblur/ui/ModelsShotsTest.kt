package com.elad.faceblur.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elad.faceblur.i18n.I18n
import com.elad.faceblur.i18n.Lang
import com.elad.faceblur.i18n.t
import com.elad.faceblur.models.ModelStore
import com.elad.faceblur.models.PackId
import com.elad.faceblur.prefs.ThemeMode
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.RandomAccessFile

/** Settings > Models with the translation packs (one installed, two to download); CI prints the pictures. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xhdpi")
class ModelsShotsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @After fun reset() { I18n.lang = Lang.HE }

    @Test
    fun translationPacksInSettings() {
        val store = ModelStore.get(ApplicationProvider.getApplicationContext<Context>())
        // The Hebrew pack as installed: files of the registry's sizes (only a use hashes them).
        for (f in store.registry[PackId.TRANSLATE_HE].files) RandomAccessFile(store.file(f.name).apply { parentFile!!.mkdirs() }, "rw").use { it.setLength(f.size) }
        assertTrue(store.markInstalled(PackId.TRANSLATE_HE))
        try {
            I18n.lang = Lang.HE
            rule.setContent {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    FaceBlurTheme(ThemeMode.DARK) {
                        Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxSize()) {
                            Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) { ModelsSettingsContent() }
                        }
                    }
                }
            }
            File("build/shots").mkdirs()
            rule.onRoot().captureRoboImage("build/shots/00-0-models-he-360-top.png")
            rule.onNodeWithText(t("תרגום פרסית ↔ אנגלית")).performScrollTo()
            rule.waitForIdle()
            rule.onRoot().captureRoboImage("build/shots/00-0-models-he-360-translation.png")
        } finally {
            store.delete(PackId.TRANSLATE_HE)
        }
    }
}
