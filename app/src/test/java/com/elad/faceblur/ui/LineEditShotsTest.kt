package com.elad.faceblur.ui

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elad.faceblur.i18n.I18n
import com.elad.faceblur.i18n.Lang
import com.elad.faceblur.i18n.t
import com.elad.faceblur.pipeline.ExportOptions
import com.elad.faceblur.pipeline.VideoInfo
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Screenshots of the subtitles list (lines, the open line, the bleeps section), the cut tab's way to it, the speech model and speaker
 * choices and the export sheet's bleep line, from the real composables. CI prints them in the android job's log (ci/print-shots.py).
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
class LineEditShotsTest {
    @get:Rule val rule = createComposeRule()

    private val out = File("build/shots").also { it.mkdirs() }

    @After fun reset() { I18n.lang = Lang.HE }

    private enum class Scene { LINES, OPEN, WORD, FOLD, SPEECH, CUT, EXPORT, TABLET }

    private var scene by mutableStateOf(Scene.LINES)
    private var hebrew by mutableStateOf(true)
    private var started = false

    private fun show(s: Scene, he: Boolean) {
        I18n.lang = if (he) Lang.HE else Lang.EN
        scene = s
        hebrew = he
        if (!started) {
            started = true
            rule.setContent {
                CompositionLocalProvider(LocalLayoutDirection provides if (hebrew) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                    androidx.compose.runtime.key(hebrew, scene) { Screen(scene) }
                }
            }
        }
        rule.waitForIdle()
    }

    private fun shoot(s: Scene, size: String) {
        for (he in listOf(true, false)) {
            show(s, he)
            if (s == Scene.WORD) {
                rule.onNodeWithTag(Tags.word(2)).performScrollTo().performClick()
                rule.waitForIdle()
            }
            rule.onRoot().captureRoboImage(File(out, "line-${s.name.lowercase()}-${if (he) "he" else "en"}-$size.png").path)
        }
    }

    @Test fun lines() = shoot(Scene.LINES, "360")
    @Test fun open() = shoot(Scene.OPEN, "360")
    @Test fun word() = shoot(Scene.WORD, "360")
    @Test fun fold() = shoot(Scene.FOLD, "360")
    @Test fun speech() = shoot(Scene.SPEECH, "360")
    @Test fun cut() = shoot(Scene.CUT, "360")
    @Test fun export() = shoot(Scene.EXPORT, "360")

    @Test @Config(qualifiers = "w412dp-h915dp-xhdpi")
    fun linesTall() = shoot(Scene.LINES, "412")

    @Test @Config(qualifiers = "w412dp-h915dp-xhdpi")
    fun wordTall() = shoot(Scene.WORD, "412")

    @Test @Config(qualifiers = "w412dp-h915dp-xhdpi")
    fun speechTall() = shoot(Scene.SPEECH, "412")

    @Test @Config(qualifiers = "w1280dp-h800dp-mdpi")
    fun tablet() = shoot(Scene.TABLET, "1280")

    // ------------------------------------------------------------------ the drawn screens

    private fun line(id: Int, ms: Long, he: String, en: String, cut: Int = 0, beep: Int = 0, gone: Boolean = false, warn: Boolean = false) =
        LineData(id, ms, he, en, cut, beep, gone, warn, translationHidden = warn, speaker = 0)

    private fun sampleLines() = listOf(
        line(1, 1_000, "שלום לכולם, ברוכים הבאים לסרטון הזה שבו נדבר על כמה דברים", "Hello everyone, welcome to this video"),
        line(2, 4_200, "היום נצלם את החצר", "Today we film the yard", cut = 1, beep = 1),
        line(3, 9_000, "הקטע הזה לא בסרטון", "This part is not in the video", cut = 4, gone = true),
        line(4, 12_500, "ואז דנה אמרה את הקוד", "Then they said the code", beep = 1, warn = true),
        line(5, 17_000, "תודה ולהתראות", "Thanks, bye"),
    )

    private fun openData(warn: Boolean) = OpenLineData(
        line = line(2, 4_200, "היום נצלם את החצר האחורית", "Today we film the back yard", cut = 1, beep = 1, warn = warn),
        spoken = "היום נצלם את החצר האחורית",
        translation = "Today we film the back yard",
        showTranslation = true,
        ltr = false,
        words = listOf(
            WordData(0, "היום", cut = false, beeped = false), WordData(1, "נצלם", cut = true, beeped = false),
            WordData(2, "את", cut = false, beeped = false), WordData(3, "החצר", cut = false, beeped = true),
            WordData(4, "האחורית", cut = false, beeped = false),
        ),
        allCut = false,
    )

    private val actions = LineActions({}, {}, {}, {}, { _, _ -> }, {}, { false }, {}, {}, {})

    @Composable
    private fun Bleeps(open: Boolean) = BleepFold(
        count = 2, tone = true, maskWords = true, orphans = if (open) listOf(OrphanWord(9, "סיסמה", 21_000)) else emptyList(),
        open = open, onOpen = {}, onTone = {}, onMaskWords = {}, onRestore = {}, onRemoveOrphans = {}, onClear = {},
    )

    @Composable
    private fun Top(bleepsOpen: Boolean) = ListTop(
        5, titled = false, findOpen = false, onAdd = {}, onFind = {}, find = {},
        bleeps = { Bleeps(open = bleepsOpen) },
        split = { Fold(t("חלוקה ותזמון"), false, {}, value = t("משפט שלם")) {} },
    )

    @Composable
    private fun Panel(title: String, content: @Composable () -> Unit) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                PanelHeader(title, Feature.SUBTITLES.tint, {})
                Column(
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Space.L, vertical = Space.S),
                    verticalArrangement = Arrangement.spacedBy(Space.S),
                ) { content() }
            }
        }
    }

    @Composable
    private fun Lines() = Panel(t("הטקסט")) {
        Top(bleepsOpen = false)
        sampleLines().forEach { LineRow(it, now = it.id == 2, onOpen = {}) }
    }

    @Composable
    private fun Screen(s: Scene) {
        EditorTheme {
            when (s) {
                Scene.LINES -> Lines()
                Scene.OPEN -> Panel(t("הטקסט")) {
                    OpenLineWarning(2)
                    OpenLine(openData(warn = true), actions)
                    LineRow(sampleLines()[2], now = false, onOpen = {})
                }
                Scene.WORD -> Panel(t("הטקסט")) {
                    OpenLine(openData(warn = false), actions)
                }
                Scene.FOLD -> Panel(t("הטקסט")) {
                    Top(bleepsOpen = true)
                }
                Scene.SPEECH -> Panel(t("כתוביות")) {
                    OptionRows(
                        t("מודל זיהוי דיבור"),
                        listOf(
                            OptionRow("he", t("עברית (ivrit.ai)"), ltr("574 MB"), t("מותאם לעברית ומבין גם אנגלית.")),
                            OptionRow("any", t("רב-לשוני"), t("במכשיר"), t("מזהה כל שפה לבד, או לפי הבחירה: עברית, ערבית, אנגלית ורוסית. פחות מדויק בעברית.")),
                        ),
                        "he", { "model.$it" }, {},
                    )
                    Caption(t("כמה מדברים בסרטון?"))
                    SpeakerCountChips(null, 6, {})
                }
                Scene.CUT -> Panel(t("חיתוך")) {
                    CutByText(hasCues = true, onOpenLines = {}, onMakeSubtitles = {})
                }
                Scene.EXPORT -> Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxSize()) {
                    ExportSheetBody(
                        info = VideoInfo(Uri.EMPTY, "walk.mp4", 1080, 1920, 0, 23_000, 8_000_000, false, 30f, null),
                        options = ExportOptions(), onChange = {}, onExport = {}, hasSubs = true, hasTranslation = true,
                        action = t("ייצוא"), onEditWatermark = null, onSaveTemplate = null, audioOnly = false, onAudioOnly = null, noBlur = false,
                        bleeped = 2, bleepShown = false, onOpenBleeps = {},
                    )
                }
                Scene.TABLET -> Row(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(1f).fillMaxHeight().background(Color.Black)) { Text("", color = Color.White) }
                    Box(Modifier.width(360.dp).fillMaxHeight()) { Lines() }
                }
            }
        }
    }
}
