package com.elad.faceblur.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.height
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elad.faceblur.edit.EditorPanel
import com.elad.faceblur.i18n.I18n
import com.elad.faceblur.i18n.Lang
import com.elad.faceblur.i18n.t
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Screenshots of the tool sheet (EditorSheet.kt) on the JVM (Robolectric + Roborazzi), for the owner to see before the
 * editor is rebuilt: the real sheet (handle row, group buttons, snaps, drag) around a MOCK stage (the video, the timeline and the
 * panels' content are drawn here, not the real editor, which needs a video and a device). The real editor shows the sheet with
 * the debug flag (files/sheet.flag), on a device. The PNGs go to app/build/sheet-shots/ and the measured heights to
 * heights.csv there (CI uploads both as an artifact).
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xhdpi")
class EditorSheetShotsTest {
    @get:Rule val rule = createComposeRule()

    private val out = File("build/sheet-shots").also { it.mkdirs() }

    @After fun reset() { I18n.lang = Lang.HE }

    private class Shot(val hebrew: Boolean, val state: SheetState, val group: ToolGroup, val keyboard: Boolean, val alert: Boolean, val heightDp: Int, val old: Boolean = false)

    // The content is set once per test (the rule allows it only once); each shot changes what it shows.
    private var shot by mutableStateOf(Shot(true, SheetState(SheetSnap.PEEK), ToolGroup.PRIVACY, false, false, 800))
    private var started = false
    private fun show(s: Shot) {
        I18n.lang = if (s.hebrew) Lang.HE else Lang.EN
        shot = s
        if (!started) { started = true; rule.setContent { Harness(shot) } }
        rule.mainClock.advanceTimeBy(1500)
        rule.waitForIdle()
    }

    private fun shoot(name: String, hebrew: Boolean, snap: SheetSnap, group: ToolGroup = ToolGroup.PRIVACY, keyboard: Boolean = false, alert: Boolean = false, heightDp: Int = 800) {
        show(Shot(hebrew, SheetState(snap), group, keyboard, alert, heightDp))
        val tag = "$name-${if (hebrew) "he" else "en"}-360x$heightDp"
        rule.onRoot().captureRoboImage(File(out, "$tag.png").path)
        fun h(t: String) = rule.onNodeWithTag(t).getBoundsInRoot().let { it.bottom.value - it.top.value }
        val sheet = h("sheet.sheet")
        val video = h("sheet.video")
        val tl = h("sheet.timeline")
        val tr = if (keyboard) 0f else h("sheet.transport")
        val al = h("sheet.alert")
        val vmin = sheetLayout((heightDp - 48).toFloat() - if (keyboard) 300f else 0f, al).videoMin
        val csv = File(out, "heights.csv")
        if (!csv.exists()) csv.writeText("state,lang,height_dp,sheet,video,transport,timeline,alert,videoMin\n")
        csv.appendText("$name,${if (hebrew) "he" else "en"},$heightDp,$sheet,$video,$tr,$tl,$al,$vmin\n")
        // Nothing overlaps: the timeline is above the sheet; the video keeps its minimum (the keyboard keeps 72).
        val tlBottom = rule.onNodeWithTag("sheet.timeline").getBoundsInRoot().bottom.value
        val sheetTop = rule.onNodeWithTag("sheet.sheet").getBoundsInRoot().top.value
        assertTrue("$tag: the timeline reaches the sheet", tlBottom <= sheetTop + 0.5f)
        if (snap != SheetSnap.PEEK || keyboard) assertTrue("$tag: the video is $video dp", video >= (if (keyboard) 72f else vmin) - 1f)
    }

    /** Today's phone layout (a mock built from the same pieces: video above, transport, a thin scrubber, the panel up to 372 dp in the timeline's place, the group bar at the foot). */
    private fun shootOld(name: String, hebrew: Boolean, group: ToolGroup?, keyboard: Boolean = false, alert: Boolean = false, heightDp: Int = 800) {
        show(Shot(hebrew, SheetState(SheetSnap.PEEK), group ?: ToolGroup.PRIVACY, keyboard, alert, heightDp, old = true).also { oldGroupOpen = group != null })
        val tag = "before-$name-${if (hebrew) "he" else "en"}-360x$heightDp"
        rule.onRoot().captureRoboImage(File(out, "$tag.png").path)
        fun h(t: String) = rule.onNodeWithTag(t).getBoundsInRoot().let { it.bottom.value - it.top.value }
        val csv = File(out, "heights-before.csv")
        if (!csv.exists()) csv.writeText("state,lang,height_dp,video,timeline_or_scrubber,panel,timeline_visible\n")
        csv.appendText("$name,${if (hebrew) "he" else "en"},$heightDp,${h("old.video")},${h("old.tl")},${if (group != null) h("old.panel") else 0f},${group == null}\n")
    }
    private var oldGroupOpen by mutableStateOf(false)

    @Test fun beforePeekNoPanel() { for (he in listOf(true, false)) shootOld("1-peek", he, null) }
    @Test fun beforePrivacy() { for (he in listOf(true, false)) shootOld("2-half-privacy", he, ToolGroup.PRIVACY) }
    @Test fun beforeSubtitles() { for (he in listOf(true, false)) shootOld("3-half-subtitles", he, ToolGroup.SUBTITLES) }
    @Test fun beforeSound() { for (he in listOf(true, false)) shootOld("4-half-sound", he, ToolGroup.SOUND) }
    @Test fun beforeKeyboard() { for (he in listOf(true, false)) shootOld("6-keyboard-subtitle", he, ToolGroup.SUBTITLES, keyboard = true) }
    @Test fun beforeAlert() { for (he in listOf(true, false)) shootOld("8-alert-half", he, ToolGroup.SOUND, alert = true) }

    @Test fun peek() { for (he in listOf(true, false)) shoot("1-peek", he, SheetSnap.PEEK) }
    @Test fun halfPrivacy() { for (he in listOf(true, false)) shoot("2-half-privacy", he, SheetSnap.HALF, ToolGroup.PRIVACY) }
    @Test fun halfSubtitles() { for (he in listOf(true, false)) shoot("3-half-subtitles", he, SheetSnap.HALF, ToolGroup.SUBTITLES) }
    @Test fun halfSound() { for (he in listOf(true, false)) shoot("4-half-sound", he, SheetSnap.HALF, ToolGroup.SOUND) }
    @Test fun fullSubtitles() { for (he in listOf(true, false)) shoot("5-full-subtitles", he, SheetSnap.FULL, ToolGroup.SUBTITLES) }
    @Test fun keyboardSubtitle() { for (he in listOf(true, false)) shoot("6-keyboard-subtitle", he, SheetSnap.HALF, ToolGroup.SUBTITLES, keyboard = true) }
    @Test fun alertHalf() { for (he in listOf(true, false)) shoot("7-alert-half", he, SheetSnap.HALF, ToolGroup.SOUND, alert = true) }
    @Test fun alertPeek() { for (he in listOf(true, false)) shoot("8-alert-peek", he, SheetSnap.PEEK, alert = true) }
    @Test fun shortScreenHasNoHalf() { for (he in listOf(true, false)) { shoot("9-short-peek", he, SheetSnap.PEEK, heightDp = 640); shoot("9-short-full", he, SheetSnap.FULL, ToolGroup.SUBTITLES, heightDp = 640) } }

    @Test fun aDragOnTheGroupsMovesTheSheetUp() {
        val state = SheetState(SheetSnap.PEEK)
        show(Shot(true, state, ToolGroup.PRIVACY, false, false, 800))
        rule.onNodeWithTag("sheet.groups").performTouchInput { swipeUp(startY = centerY, endY = centerY - 500f, durationMillis = 250) }
        rule.waitForIdle()
        assertTrue("the sheet did not open: ${state.snap}", state.snap != SheetSnap.PEEK)
    }

    @Test fun theBiggerAndSmallerButtonsStepThroughTheSnaps() {
        val state = SheetState(SheetSnap.PEEK)
        show(Shot(false, state, ToolGroup.PRIVACY, false, false, 800))
        rule.onNodeWithTag("sheet.bigger").performTouchInput { click() }
        assertEquals(SheetSnap.HALF, state.snap)
        rule.onNodeWithTag("sheet.bigger").performTouchInput { click() }
        assertEquals(SheetSnap.FULL, state.snap)
        rule.onNodeWithTag("sheet.smaller").performTouchInput { click() }
        assertEquals(SheetSnap.HALF, state.snap)
    }

    // ------------------------------------------------------------------ the mock stage and panels

    @Composable
    private fun Harness(shot: Shot) {
        val hebrew = shot.hebrew; val state = shot.state; val group = shot.group; val keyboard = shot.keyboard; val alert = shot.alert; val heightDp = shot.heightDp
        val dir = if (hebrew) LayoutDirection.Rtl else LayoutDirection.Ltr
        EditorTheme {
            CompositionLocalProvider(LocalLayoutDirection provides dir) {
                if (shot.old) { OldHarness(shot); return@CompositionLocalProvider }
                Column(Modifier.size(360.dp, heightDp.dp).background(Color.Black)) {
                    // The status bar and the navigation bar (about 48 dp together), and the keyboard when it is up.
                    Box(Modifier.fillMaxWidth().height(24.dp).background(Color(0xFF05060F)))
                    Box(Modifier.weight(1f).fillMaxWidth().background(MaterialTheme.colorScheme.background)) {
                        PhoneSheetLayout(
                            state = state,
                            keyboard = keyboard,
                            topBar = { MockTopBar() },
                            video = { m -> MockVideo(m) },
                            transport = { MockTransport() },
                            timeline = { d, _ -> MockTimeline(d, group) },
                            alert = { if (alert) MockAlert() },
                            groups = { SheetGroupRow(if (state.snap == SheetSnap.PEEK) null else group, setOf(ToolGroup.SUBTITLES, ToolGroup.PRIVACY)) { } },
                            body = { MockPanel(group) },
                        )
                    }
                    if (keyboard) Box(Modifier.fillMaxWidth().height(300.dp).background(Color(0xFF2A2C3C)), contentAlignment = Alignment.Center) { Text("keyboard", color = Color.LightGray) }
                    Box(Modifier.fillMaxWidth().height(24.dp).background(Color(0xFF05060F)))
                }
            }
        }
    }

    @Composable
    private fun OldHarness(shot: Shot) {
        val group = shot.group
        Column(Modifier.size(360.dp, shot.heightDp.dp).background(Color.Black)) {
            Box(Modifier.fillMaxWidth().height(24.dp).background(Color(0xFF05060F)))
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().background(MaterialTheme.colorScheme.background)) {
                // The heights are worked out here (the video takes what is left after the others, as in today's layout), so nothing depends on weights.
                val open = oldGroupOpen
                val below = if (open) 36.dp + minOf(428.dp, (maxHeight - 56.dp - 48.dp - 36.dp - 60.dp).coerceAtLeast(0.dp)) else 190.dp
                val videoH = (maxHeight - 56.dp - 48.dp - 60.dp - below).coerceAtLeast(0.dp)
                Column(Modifier.fillMaxSize()) {
                    MockTopBar()
                    Box(Modifier.fillMaxWidth().height(videoH).clip(RectangleShape).testTag("old.video")) {
                        MockVideo(Modifier.fillMaxSize())
                        if (shot.alert) Box(Modifier.align(Alignment.BottomCenter)) { MockAlert() }
                    }
                    MockTransport()
                    if (!open) Box(Modifier.fillMaxWidth().height(190.dp).clip(RectangleShape).testTag("old.tl")) { MockTimeline(TlDensity.FULL, group) }
                    else {
                        Box(Modifier.fillMaxWidth().height(36.dp).testTag("old.tl").padding(horizontal = Space.L), contentAlignment = Alignment.Center) { Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(Color.Gray)) }
                        Box(Modifier.fillMaxWidth().height(below - 36.dp).clip(RectangleShape).testTag("old.panel")) { MockPanel(group) }
                    }
                    SheetGroupRow(if (open) group else null, setOf(ToolGroup.SUBTITLES, ToolGroup.PRIVACY)) { }
                }
            }
            if (shot.keyboard) Box(Modifier.fillMaxWidth().height(300.dp).background(Color(0xFF2A2C3C)), contentAlignment = Alignment.Center) { Text("keyboard", color = Color.LightGray) }
            Box(Modifier.fillMaxWidth().height(24.dp).background(Color(0xFF05060F)))
        }
    }

    @Composable private fun MockTopBar() {
        Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = Space.XS), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, t("חזרה"), Modifier.padding(12.dp))
            Text(t("עריכה"), style = AppType.Title, modifier = Modifier.weight(1f))
            Button(onClick = {}) { Text(t("ייצוא")) }
        }
    }

    @Composable private fun MockVideo(m: Modifier) {
        Box(m.clip(RectangleShape).background(Color.Black), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxHeight().aspectRatio(9f / 16f)) {
                drawRect(Brush.verticalGradient(listOf(Color(0xFF2A7C80), Color(0xFF5A3CCB))))
                for ((cx, cy, r) in listOf(Triple(0.35f, 0.38f, 0.17f), Triple(0.68f, 0.56f, 0.15f), Triple(0.5f, 0.78f, 0.12f))) {
                    drawCircle(Color(0xFFFFCD46), r * size.width * 1.6f, Offset(cx * size.width, cy * size.height))
                    drawCircle(Color(0x66FFFFFF), r * size.width * 2.0f, Offset(cx * size.width, cy * size.height))
                }
            }
            Text("MOCK VIDEO", color = Color.White.copy(alpha = 0.5f), style = MaterialTheme.typography.labelSmall, modifier = Modifier.align(Alignment.TopStart).padding(8.dp))
        }
    }

    @Composable private fun MockTransport() {
        Box(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = Space.S)) {
            Text("0:06 / 0:20", style = MaterialTheme.typography.labelMedium, modifier = Modifier.align(Alignment.CenterStart))
            Icon(Icons.Filled.PlayArrow, null, Modifier.align(Alignment.Center).size(32.dp))
        }
    }

    /** The timeline in its three densities: full (every lane), compact (ruler, filmstrip and the open tool's lane), mini (filmstrip and thin marks). */
    @Composable private fun MockTimeline(d: TlDensity, group: ToolGroup) {
        Canvas(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerLow)) {
            val strip = Color(0xFF3C46A8)
            val amber = Color(0xFFE0A82E)
            val coral = Color(0xFFFF4D6D)
            val ruler = if (d == TlDensity.MINI) 0f else 16.dp.toPx()
            val stripH = when (d) { TlDensity.FULL -> 44.dp.toPx(); TlDensity.COMPACT -> 36.dp.toPx(); TlDensity.MINI -> 22.dp.toPx() }
            var y = 3.dp.toPx() + ruler
            if (d != TlDensity.MINI) for (i in 0 until 6) drawRect(Color.Gray, Offset(i * size.width / 5f, 3.dp.toPx()), Size(1.dp.toPx(), 8.dp.toPx()))
            var x = 0f
            while (x < size.width) { drawRect(strip, Offset(x, y), Size(30.dp.toPx(), stripH)); drawCircle(Color(0xFFFFCD46), 6.dp.toPx(), Offset(x + 15.dp.toPx(), y + stripH / 2)); x += 32.dp.toPx() }
            y += stripH + 4.dp.toPx()
            val showSubs = d == TlDensity.FULL || (d == TlDensity.COMPACT && (group == ToolGroup.SUBTITLES || group == ToolGroup.SOUND)) || d == TlDensity.MINI
            val showFaces = d == TlDensity.FULL || (d == TlDensity.COMPACT && group == ToolGroup.PRIVACY) || d == TlDensity.MINI
            val h = if (d == TlDensity.MINI) 3.dp.toPx() else 22.dp.toPx()
            if (showSubs) { for (i in 0 until 3) drawRoundRect(amber, Offset(20.dp.toPx() + i * 110.dp.toPx(), y), Size(100.dp.toPx(), h)); y += h + 2.dp.toPx() }
            if (showFaces) for (r in 0 until (if (d == TlDensity.FULL) 4 else if (d == TlDensity.COMPACT) 1 else 2)) {
                drawRoundRect(coral, Offset(10.dp.toPx() + r * 40.dp.toPx(), y), Size(200.dp.toPx(), if (d == TlDensity.MINI) 3.dp.toPx() else 14.dp.toPx())); y += (if (d == TlDensity.MINI) 5.dp.toPx() else 18.dp.toPx())
            }
            drawRect(Color.White, Offset(size.width / 2f, 0f), Size(2.dp.toPx(), size.height))
        }
    }

    /** The real alert strip with one alert (open it with a tap to read it whole). */
    @Composable private fun MockAlert() {
        AlertStrip(
            listOf(
                AlertItem(
                    "sound", t("שינוי הקול נכשל, ולכן אי אפשר לייצא"), strong = true,
                    body = {
                        Text(t("שינוי הקול נכשל, ולכן אי אפשר לייצא (כדי שהקול המקורי לא יישמר בטעות)"), style = MaterialTheme.typography.bodySmall)
                        Row { TextButton(onClick = {}) { Text(t("נסה שוב")) }; TextButton(onClick = {}) { Text(t("הסר את שינוי הקול")) } }
                    },
                ),
            ),
        )
    }

    /** The real panel header (the group's tools as tabs and "Done") over mock content: the real panels need a video and a controller. */
    @Composable private fun MockPanel(group: ToolGroup) {
        val tabs = when (group) {
            ToolGroup.PRIVACY -> listOf(EditorPanel.BLUR)
            ToolGroup.SUBTITLES -> listOf(EditorPanel.SUBTITLES, EditorPanel.LIST, EditorPanel.STYLE)
            ToolGroup.SOUND -> listOf(EditorPanel.VOICE)
            else -> listOf(EditorPanel.CUT)
        }
        val current = if (group == ToolGroup.SUBTITLES) EditorPanel.LIST else tabs.first()
        CompositionLocalProvider(LocalSidePanel provides true, LocalSheetPanel provides true, LocalPanelHide provides {}, LocalPanelTabs provides PanelTabs(tabs.map { it to panelLabel(it) }, current, MaterialTheme.colorScheme.primary) {}) {
            Column(Modifier.fillMaxSize()) {
                PanelHeader(panelLabel(current), MaterialTheme.colorScheme.primary, {})
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Space.L), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    when (group) {
                        ToolGroup.SUBTITLES -> for (i in 1..6) {
                            var text by remember { mutableStateOf(listOf("שלום לכולם, ברוכים הבאים", "זה סרטון לדוגמה", "עם כתוביות בעברית", "הפנים מטושטשות אוטומטית", "הכול קורה על המכשיר", "שום דבר לא עולה לרשת")[i - 1]) }
                            OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text("0:0$i") })
                        }
                        ToolGroup.SOUND -> {
                            Text(t("שינוי קול"), style = AppType.Heading)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { for (n in listOf("רגיל", "נמוך", "גבוה", "רובוט")) Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh) { Text(n, Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) } }
                            var v by remember { mutableStateOf(0.4f) }
                            Slider(v, { v = it })
                        }
                        else -> {
                            Text(t("טשטוש פנים"), style = AppType.Heading)
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { for (i in 0 until 4) Box(Modifier.size(68.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xFF3A2F6B)), contentAlignment = Alignment.Center) { Box(Modifier.size(40.dp).clip(CircleShape).background(Color(0xFFFFCD46))) } }
                            var s by remember { mutableStateOf(0.6f) }
                            Slider(s, { s = it })
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }
        }
    }
}
