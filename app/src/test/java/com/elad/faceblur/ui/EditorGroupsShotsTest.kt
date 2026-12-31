package com.elad.faceblur.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elad.faceblur.analysis.DetectMode
import com.elad.faceblur.audio.VoiceFx
import com.elad.faceblur.effects.BlurMode
import com.elad.faceblur.i18n.I18n
import com.elad.faceblur.i18n.Lang
import com.elad.faceblur.i18n.t
import com.elad.faceblur.prefs.ThemeMode
import com.elad.faceblur.template.Platform
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Screenshots of the editor's look (the five groups, their tabs, the top bar, the bars over the video
 * and the panels' new parts), from the real composables; the video and the timeline are drawn blocks.
 * CI prints them in the android job's log (ci/print-shots.py).
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
class EditorGroupsShotsTest {
    @get:Rule val rule = createComposeRule()

    private val out = File("build/shots").also { it.mkdirs() }

    @After fun reset() { I18n.lang = Lang.HE }

    private enum class Scene { FACES, CLEANUP, VOICE, BLEEP, PICTURE, CUE_BAR, BLUR_BAR, GUIDES, DETECTION }

    private var scene by mutableStateOf(Scene.FACES)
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
                    androidx.compose.runtime.key(hebrew, scene) { if (scene == Scene.DETECTION) Detection() else Phone(scene) }
                }
            }
        }
        rule.waitForIdle()
    }

    private fun shoot(s: Scene, size: String) {
        for (he in listOf(true, false)) {
            show(s, he)
            rule.onRoot().captureRoboImage(File(out, "${s.name.lowercase()}-${if (he) "he" else "en"}-$size.png").path)
        }
    }

    @Test fun faces() = shoot(Scene.FACES, "360")
    @Test fun cleanup() = shoot(Scene.CLEANUP, "360")
    @Test fun voice() = shoot(Scene.VOICE, "360")
    @Test fun bleep() = shoot(Scene.BLEEP, "360")
    @Test fun picture() = shoot(Scene.PICTURE, "360")
    @Test fun cueBar() = shoot(Scene.CUE_BAR, "360")
    @Test fun blurBar() = shoot(Scene.BLUR_BAR, "360")
    @Test fun guides() = shoot(Scene.GUIDES, "360")
    @Test fun detection() = shoot(Scene.DETECTION, "360")

    @Test @Config(qualifiers = "w412dp-h915dp-xhdpi")
    fun cleanupTall() = shoot(Scene.CLEANUP, "412")

    @Test @Config(qualifiers = "w412dp-h915dp-xhdpi")
    fun cueBarTall() = shoot(Scene.CUE_BAR, "412")

    @OptIn(ExperimentalRoborazziApi::class)
    @Test fun menu() {
        for (he in listOf(true, false)) {
            show(Scene.FACES, he)
            rule.onNodeWithTag(Tags.TOP_MORE).performClick()
            rule.waitForIdle()
            captureScreenRoboImage(File(out, "menu-${if (he) "he" else "en"}-360.png").path)
        }
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-mdpi")
    fun tablet() {
        rule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) { Tablet() }
        }
        rule.waitForIdle()
        rule.onRoot().captureRoboImage(File(out, "tablet-he-1280.png").path)
    }

    // ------------------------------------------------------------------ the drawn screens

    private fun barState(wide: Boolean = false) = TopBarState(title = "walk", canUndo = true, canRedo = false, guidesOn = false, blurView = true, hasBlurs = true, template = true, wide = wide)

    @Composable
    private fun Bar(wide: Boolean = false) = EditorTopBar(barState(wide), {}, {}, {}, {}, {}, {}, {})

    @Composable
    private fun Video(modifier: Modifier, content: @Composable BoxScope.() -> Unit = {}) {
        // The real card of the phone's stage (`stageCard`); the picture in it is a block.
        Box(modifier.stageCard().fillMaxWidth().background(Color.Black), contentAlignment = Alignment.TopCenter) {
            Box(Modifier.align(Alignment.Center).size(90.dp, 160.dp).background(Color(0xFF39404F)))
            content()
        }
    }

    private fun groupFor(s: Scene) = when (s) {
        Scene.CLEANUP, Scene.VOICE -> ToolGroup.SOUND
        Scene.BLEEP, Scene.CUE_BAR -> ToolGroup.SUBTITLES
        Scene.PICTURE -> ToolGroup.PICTURE
        else -> ToolGroup.FACES
    }

    @Composable
    private fun Header(group: ToolGroup, tab: Int) {
        val tabs = tabsOf(group, hasCues = true)
        CompositionLocalProvider(
            LocalSidePanel provides true, LocalSheetPanel provides true, LocalPanelHide provides {},
            LocalPanelTabs provides PanelTabs(tabs, tabs.getOrNull(tab), group.tint) {},
        ) { PanelHeader(group.label, group.tint, {}) }
    }

    @Composable
    private fun Body(s: Scene) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Space.L, vertical = Space.S),
            verticalArrangement = Arrangement.spacedBy(Space.M),
        ) {
            when (s) {
                Scene.CLEANUP -> CleanupTab(denoise = 2, enhance = true, loud = false, gainDb = 0f, measuring = false, {}, {}, {})
                Scene.VOICE -> VoiceTab(VoiceFx.NONE) {}
                Scene.BLEEP, Scene.CUE_BAR -> {
                    BleepFold(2, tone = true, maskWords = s == Scene.BLEEP, orphans = emptyList(), open = true, {}, {}, {}, {}, {}, {})
                    Text("0:01  שלום לכולם, ברוכים הבאים")
                }
                Scene.PICTURE -> Segments(listOf(0 to t("מקור"), 1 to "9:16", 2 to "1:1", 3 to "4:5"), 1) {}
                else -> {
                    Fold(t("עיצוב הטשטוש: סגנון, עוצמה וגודל"), open = true, onToggle = {}, value = t("טשטוש")) {
                        BlurLookControls(BlurMode.BLUR, 0.6f, 1.6f, {}, {}, {})
                    }
                }
            }
        }
    }

    private fun contextFor(s: Scene): ContextBarContent? = when (s) {
        Scene.CUE_BAR -> ContextBarContent(
            Feature.SUBTITLES, t("כתובית"),
            listOf(
                ContextAction(t("מאפיינים"), AppIcons.Tune) {}, ContextAction(t("ערוך טקסט"), EditorIcons.TextFormat) {},
                ContextAction(t("פצל כאן"), EditorIcons.Cut) {}, ContextAction(t("מזג"), AppIcons.MergeDown) {},
                ContextAction(t("מחק"), androidx.compose.material.icons.Icons.Filled.Delete, danger = true) {},
            ),
        )
        Scene.BLUR_BAR -> ContextBarContent(
            Feature.FACES, t("פנים"),
            listOf(
                ContextAction(t("מאפיינים"), AppIcons.Tune) {}, ContextAction(t("פצל"), EditorIcons.Cut) {},
                ContextAction(t("עקוב קדימה"), EditorIcons.TrackForward) {}, ContextAction(t("עקוב אחורה"), EditorIcons.TrackBack) {},
                ContextAction(t("מחק"), androidx.compose.material.icons.Icons.Filled.Delete, danger = true) {},
            ),
        )
        else -> null
    }

    /** The phone editor with its tool sheet (the real sheet, groups, tabs and bars). */
    @Composable
    private fun Phone(s: Scene) {
        val group = groupFor(s)
        val open = s != Scene.BLUR_BAR && s != Scene.GUIDES
        EditorTheme {
            Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
                PhoneSheetLayout(
                    state = SheetState(if (open) SheetSnap.HALF else SheetSnap.PEEK),
                    keyboard = false,
                    topBar = { Bar() },
                    video = { m ->
                        Video(m) {
                            if (s == Scene.GUIDES) SafeZoneBar(Platform.TIKTOK, {}, false, {}, {}, Modifier.align(Alignment.TopCenter).padding(top = SafeChooserTop))
                        }
                    },
                    transport = { Box(Modifier.fillMaxWidth().height(48.dp).background(MaterialTheme.colorScheme.surfaceContainerLow)) },
                    timeline = { _, _ -> Box(Modifier.fillMaxSize().stageCard().background(MaterialTheme.colorScheme.surfaceContainerHigh)) },
                    alert = {},
                    stageExtra = { contextFor(s)?.let { ContextBar(it, {}, Modifier.padding(horizontal = Space.S, vertical = Space.XS)) } },
                    gripColor = if (open) group.tint else Color.Unspecified,
                    groups = { SheetGroupRow(if (open) group else null, setOf(ToolGroup.SUBTITLES, ToolGroup.SOUND), counts = mapOf(ToolGroup.SOUND to 2)) {} },
                    body = {
                        Column(Modifier.fillMaxSize()) {
                            Header(group, if (s == Scene.VOICE) 1 else if (s == Scene.BLEEP || s == Scene.CUE_BAR) 1 else 0)
                            Body(s)
                        }
                    },
                )
            }
        }
    }

    /** The detection's choice as the Ready screen has it, on the light theme. */
    @Composable
    private fun Detection() {
        FaceBlurTheme(ThemeMode.LIGHT) {
            Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
                Column(Modifier.padding(Space.L)) { DetectionControls(DetectMode.EXTENDED, 0.4f, {}, {}) }
            }
        }
    }

    @Composable
    private fun Tablet() {
        EditorTheme {
            Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
                Row {
                    GroupBar(ToolGroup.SOUND, setOf(ToolGroup.SOUND), mapOf(ToolGroup.SOUND to 2), enabled = true, vertical = true) {}
                    Column(Modifier.weight(1f)) {
                        Bar(wide = true)
                        Video(Modifier.weight(1f))
                    }
                    Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.width(380.dp)) {
                        Column {
                            Header(ToolGroup.SOUND, 0)
                            Body(Scene.CLEANUP)
                        }
                    }
                }
            }
        }
    }
}
