package com.elad.faceblur.ui

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elad.faceblur.edit.ExportFaces
import com.elad.faceblur.i18n.I18n
import com.elad.faceblur.i18n.Lang
import com.elad.faceblur.i18n.t
import com.elad.faceblur.pipeline.ExportOptions
import com.elad.faceblur.pipeline.VideoInfo
import com.elad.faceblur.prefs.ThemeMode
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Pictures of the export sheet on a short phone (CI prints them first, ci/print-shots.py). */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
class ExportSheetShotsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val out = File("build/shots").also { it.mkdirs() }
    private val info = VideoInfo(Uri.EMPTY, "walk.mp4", 1080, 1920, 0, 20_000L, 8_000_000, false, 30f, null, "video/avc")

    @After fun reset() { I18n.lang = Lang.HE }

    private fun shot(
        name: String,
        lang: Lang = Lang.HE,
        light: Boolean = false,
        font: Float = 1f,
        audio: Boolean = false,
        open: Boolean = false,
        faces: ExportFaces = ExportFaces(5, 0),
    ) {
        I18n.lang = lang
        val body: @Composable () -> Unit = {
            Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxSize()) {
                ExportSheetBody(
                    info, ExportOptions(), {}, onExport = {}, hasSubs = true, hasTranslation = false, action = t("ייצא"),
                    audioOnly = audio, onAudioOnly = {}, noBlur = false, faces = faces,
                )
            }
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
        if (open) {
            rule.onNodeWithText(t("מתקדם")).performClick()
            rule.waitForIdle()
        }
        rule.onRoot().captureRoboImage(File(out, "00-0-0-0-0-0-0-0-export-$name.png").path)
    }

    @Test fun hebrew() = shot("a-he")
    @Test fun hebrewLarge() = shot("b-he-2x", font = 2f, faces = ExportFaces(4, 1, holes = 2))
    @Test fun russian() = shot("c-ru", Lang.RU, faces = ExportFaces(4, 1, holes = 2))
    @Test fun light() = shot("d-he-light", light = true, faces = ExportFaces(4, 1))
    @Test fun foldOpen() = shot("e-he-fold", open = true)
    @Test fun mp3() = shot("f-he-mp3", audio = true)
}
