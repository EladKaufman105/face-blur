package com.elad.faceblur.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elad.faceblur.i18n.I18n
import com.elad.faceblur.i18n.Lang
import com.elad.faceblur.i18n.t
import com.elad.faceblur.prefs.ThemeMode
import com.elad.faceblur.subs.SubFont
import com.elad.faceblur.subs.SubLanguages
import com.elad.faceblur.subs.SubtitleRenderer
import com.elad.faceblur.subs.SubtitleStyle
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** The language chips with Russian, and Russian subtitles as burned in, in every bundled font; CI prints the pictures. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
class RussianShotsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @After fun reset() { I18n.lang = Lang.HE }

    @Test
    fun languageChips() {
        I18n.lang = Lang.HE
        rule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                FaceBlurTheme(ThemeMode.DARK) {
                    Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxSize()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Caption(t("שפת הדיבור"))
                            ChoiceChips(speechLanguageOptions(), SubLanguages.RUSSIAN) {}
                            Caption(t("תרגום ל…"))
                            ChoiceChips(listOf<Pair<String?, String>>(null to t("אוטומטי")) + SubLanguages.TRANSLATION.map { it to languageName(it) }, SubLanguages.RUSSIAN) {}
                        }
                    }
                }
            }
        }
        File("build/shots").mkdirs()
        rule.onRoot().captureRoboImage("build/shots/00-0-russian-chips-he-360.png")
    }

    private val ru = "Привет всем! Ёжик, щука и объём"
    private val he = "שלום לכולם, ברוכים הבאים"
    private val w = 540
    private val row = 200

    @Test
    fun russianSubtitlesInEveryFont() {
        val renderer = SubtitleRenderer.get(ApplicationProvider.getApplicationContext<Context>())
        File("build/shots").mkdirs()
        for ((n, fonts) in SubFont.entries.chunked(6).withIndex()) {
            val sheet = Bitmap.createBitmap(w, row * fonts.size, Bitmap.Config.ARGB_8888)
            val c = Canvas(sheet)
            c.drawColor(Color.rgb(70, 90, 110))
            val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 20f }
            for ((i, f) in fonts.withIndex()) {
                val frame = Bitmap.createBitmap(w, row, Bitmap.Config.ARGB_8888)
                val style = SubtitleStyle().copy(font = f, position = 0.5f, size = 2.4f)
                // Two languages, as burned in with "both": Hebrew over Russian.
                renderer.draw(Canvas(frame), listOf(he, ru), 0, 2_000_000, 1_000_000, style, w, row)
                c.drawBitmap(frame, 0f, (i * row).toFloat(), null)
                c.drawText(f.name, 8f, (i * row + 22).toFloat(), label)
            }
            sheet.captureRoboImage("build/shots/00-0-russian-subtitle-fonts-$n.png")
        }
        // A font without Cyrillic draws Russian with the one bundled fallback: the same letters in Heebo, Assistant and Rubik at
        // the same weight, and not the system's. Letters only: spaces and punctuation are the primary font's own.
        fun width(f: SubFont) = Paint().apply { typeface = renderer.typeface(f, 800); textSize = 100f }.measureText("ЩёлочьОбъёмЁжик")
        assertEquals(width(SubFont.RUBIK), width(SubFont.HEEBO), 0f)
        assertEquals(width(SubFont.RUBIK), width(SubFont.ASSISTANT), 0f)
        assertNotEquals(Paint().apply { typeface = Typeface.DEFAULT_BOLD; textSize = 100f }.measureText("ЩёлочьОбъёмЁжик"), width(SubFont.HEEBO), 0f)
    }
}
