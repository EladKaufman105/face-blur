package com.elad.faceblur.ui

import androidx.compose.ui.unit.Density
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elad.faceblur.edit.BlurStatus
import com.elad.faceblur.edit.EditorTask
import com.elad.faceblur.edit.StripFix
import com.elad.faceblur.edit.TaskKind
import com.elad.faceblur.edit.TaskStop
import com.elad.faceblur.edit.detectionTask
import com.elad.faceblur.i18n.I18n
import com.elad.faceblur.i18n.Lang
import com.elad.faceblur.i18n.t
import com.elad.faceblur.prefs.ThemeMode
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The strip of the background tasks, its cards and icons, the "faces found" notice and the progress card's lines. Pictures go to app/build/shots. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
@OptIn(ExperimentalTestApi::class)
class TaskStripTest {
    @get:Rule val rule = createComposeRule()

    @After fun reset() { I18n.lang = Lang.HE }

    /** [still]: the animations are off (as the system's "remove animations"), so the test clock runs by itself. */
    private fun show(hebrew: Boolean = true, still: Boolean = true, theme: ThemeMode = ThemeMode.DARK, content: @Composable () -> Unit) {
        I18n.lang = if (hebrew) Lang.HE else Lang.EN
        if (!still) rule.mainClock.autoAdvance = false
        rule.setContent {
            FaceBlurTheme(theme) {
                CompositionLocalProvider(
                    LocalLayoutDirection provides if (hebrew) LayoutDirection.Rtl else LayoutDirection.Ltr,
                    LocalReducedMotion provides still,
                ) {
                    Surface(color = MaterialTheme.colorScheme.background) { content() }
                }
            }
        }
    }

    private fun shot(name: String) = rule.onRoot().captureRoboImage("build/shots/$name.png")

    private fun task(kind: TaskKind, label: String, progress: Float? = 0.42f, stop: TaskStop? = TaskStop.SUBTITLES, id: String = kind.name, hint: String? = null) =
        EditorTask(id, kind, label, progress, hint, stop)

    /** Every kind with its real words, in the language of the screen. */
    private fun everyKind(): List<EditorTask> = listOf(
        task(TaskKind.ENGINE, t("טוען את מנוע הזיהוי…"), null),
        task(TaskKind.FACES, t("מזהה פנים…")),
        task(TaskKind.FOLLOW, t("עוקב אחרי הפנים…")),
        task(TaskKind.TEMPLATE, t("מחיל את התבנית…"), null),
        task(TaskKind.BACKGROUND, t("מזהה אנשים…")),
        task(TaskKind.MOTION, t("מודד את תנועת המצלמה…")),
        task(TaskKind.SPEECH, t("מזהה דיבור…")),
        task(TaskKind.TRANSLATE, t("מתרגם…")),
        task(TaskKind.SPEAKERS, t("מזהה דוברים…")),
        task(TaskKind.SOUND, t("מעבד את הקול…"), null, stop = null),
        task(TaskKind.DOWNLOAD, t("מוריד את המודל…")),
    )

    private val three = listOf(
        task(TaskKind.SPEECH, "speech", 0.3f, id = "a"),
        task(TaskKind.SOUND, "sound", null, stop = null, id = "b"),
        task(TaskKind.DOWNLOAD, "download", 0.3f, TaskStop.DOWNLOAD, id = "c"),
    )

    private fun label(): String = rule.onNodeWithTag(Tags.TASK_LABEL, useUnmergedTree = true).fetchSemanticsNode()
        .config[SemanticsProperties.Text].joinToString { it.text }

    private fun said(): String = rule.onNodeWithTag(Tags.TASK_SAID, useUnmergedTree = true).fetchSemanticsNode()
        .config[SemanticsProperties.ContentDescription].first()

    // ------------------------------------------------------------------ one task

    private fun wholeLabels(hebrew: Boolean) {
        var now by mutableStateOf<EditorTask?>(null)
        show(hebrew) { now?.let { StatusStrip(BlurStatus.Off, onFix = {}, tasks = listOf(it)) } }
        val kinds = everyKind()
        for (task in kinds) {
            rule.runOnIdle { now = task }
            rule.waitForIdle()
            val out = mutableListOf<TextLayoutResult>()
            rule.onNodeWithTag(Tags.TASK_LABEL, useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(out) }
            assertFalse("cut: ${task.label}", out.first().isLineEllipsized(0))
            rule.onNodeWithTag(Tags.taskIcon(task.kind.name), useUnmergedTree = true).assertExists()
            val strip = rule.onNodeWithTag(Tags.TASK_STRIP).getBoundsInRoot()
            assertEquals("one row: ${task.label}", 48f, (strip.bottom - strip.top).value, 1f)
        }
    }

    @Test fun everyLabelIsWholeInHebrew() = wholeLabels(true)

    @Test fun everyLabelIsWholeInEnglish() = wholeLabels(false)

    @Test fun cancelStopsItsTaskAndTheSoundHasNone() {
        val stopped = mutableListOf<TaskStop>()
        var now by mutableStateOf(three[2])
        show { StatusStrip(BlurStatus.Off, onFix = {}, tasks = listOf(now), onStop = { stopped += it }) }
        val cancel = rule.onNodeWithTag(Tags.TASK_CANCEL).getBoundsInRoot()
        assertTrue("a touch target", (cancel.bottom - cancel.top).value >= 44f && (cancel.right - cancel.left).value >= 44f)
        rule.onNodeWithTag(Tags.TASK_CANCEL).performClick()
        assertEquals(listOf(TaskStop.DOWNLOAD), stopped)
        rule.runOnIdle { now = three[1] }
        rule.onAllNodesWithTag(Tags.TASK_CANCEL).assertCountEquals(0)
    }

    @Test fun aDetectionIsStoppedThroughTheLinesOwnFix() {
        var fixed: StripFix? = null
        show { StatusStrip(BlurStatus.Detecting(0.4f, preparing = false), onFix = { fixed = it }) }
        rule.onNodeWithTag(Tags.STATUS_FIX).performClick()
        assertEquals(StripFix.STOP, fixed)
    }

    @Test fun aWarningStaysAndCalmStatesMakeWay() {
        var status by mutableStateOf<BlurStatus>(BlurStatus.Check("check me", "go", StripFix.OPEN_FACES))
        show { StatusStrip(status, onFix = {}, tasks = listOf(three[0])) }
        rule.onNodeWithTag(Tags.STATUS_STRIP).assertExists()
        rule.onNodeWithTag(Tags.TASK_STRIP).assertExists()
        rule.runOnIdle { status = BlurStatus.Blocked("blocked", "fix", StripFix.DETECT) }
        rule.onNodeWithTag(Tags.STATUS_STRIP).assertExists()
        for (calm in listOf(BlurStatus.Off, BlurStatus.Ok(1, 1))) {
            rule.runOnIdle { status = calm }
            rule.onAllNodesWithTag(Tags.STATUS_STRIP).assertCountEquals(0)
            rule.onNodeWithTag(Tags.TASK_STRIP).assertExists()
        }
    }

    // ------------------------------------------------------------------ several tasks

    @Test fun severalTasksAreCardsInOneLine() {
        val stopped = mutableListOf<TaskStop>()
        var tasks by mutableStateOf(three.take(1))
        show { StatusStrip(BlurStatus.Off, onFix = {}, tasks = tasks, onStop = { stopped += it }) }
        val one = rule.onNodeWithTag(Tags.TASK_STRIP).getBoundsInRoot()
        rule.runOnIdle { tasks = three }
        val many = rule.onNodeWithTag(Tags.TASK_STRIP).getBoundsInRoot()
        assertEquals("the height never changes", (one.bottom - one.top).value, (many.bottom - many.top).value, 0.5f)
        assertEquals("speech", label())
        val view = { rule.onNodeWithTag(Tags.TASK_VIEW, useUnmergedTree = true) }
        // Up: the next; down: back; sideways toward the line's end (right, in Hebrew): the next.
        view().performTouchInput { swipeUp() }
        assertEquals("sound", label())
        view().performTouchInput { swipeDown() }
        assertEquals("speech", label())
        view().performTouchInput { swipeRight() }
        assertEquals("sound", label())
        // The dots go on to the next; each card stops its own task.
        rule.onNodeWithTag(Tags.TASK_PAGER).performClick()
        assertEquals("download", label())
        rule.onNodeWithTag(Tags.TASK_CANCEL).performClick()
        assertEquals(listOf(TaskStop.DOWNLOAD), stopped)
        rule.onNodeWithTag(Tags.TASK_PAGER).performClick()
        assertEquals("speech", label())
        assertEquals("speech \u206630%\u2069", said())
    }

    @Test fun talkBackAndTheArrowKeysMoveBetweenCards() {
        show { StatusStrip(BlurStatus.Off, onFix = {}, tasks = three) }
        fun actions() = rule.onNodeWithTag(Tags.TASK_STACK).fetchSemanticsNode().config[SemanticsActions.CustomActions]
        rule.runOnIdle { assertNotNull(actions()[0].action()) }
        assertEquals("sound", label())
        rule.runOnIdle { actions()[1].action() }
        assertEquals("speech", label())
        rule.onNodeWithTag(Tags.TASK_STACK).performSemanticsAction(SemanticsActions.RequestFocus)
        rule.onNodeWithTag(Tags.TASK_STACK).performKeyInput { pressKey(Key.DirectionDown) }
        assertEquals("sound", label())
        rule.onNodeWithTag(Tags.TASK_STACK).performKeyInput { pressKey(Key.DirectionUp) }
        assertEquals("speech", label())
    }

    @Test fun aDetectionThatComesToLeadIsBroughtToTheFront() {
        var tasks by mutableStateOf(three)
        show { StatusStrip(BlurStatus.Off, onFix = {}, tasks = tasks) }
        rule.onNodeWithTag(Tags.TASK_PAGER).performClick()
        assertEquals("sound", label())
        rule.runOnIdle { tasks = listOf(detectionTask(0.5f)) + three }
        assertEquals(t("מזהה פנים…"), label())
    }

    // ------------------------------------------------------------------ icons

    @Composable
    private fun Icons() {
        Column(Modifier.fillMaxSize().padding(Space.L), verticalArrangement = Arrangement.spacedBy(Space.S)) {
            for (row in TaskKind.entries.chunked(3)) {
                Row(horizontalArrangement = Arrangement.spacedBy(Space.XL)) {
                    for (k in row) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            TaskIcon(k, k.group.feature.tint, size = 72.dp)
                            Text(k.name, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }
    }

    @Test fun iconsMove() {
        show(still = false) { Icons() }
        for ((i, at) in listOf(100L, 500L, 500L).withIndex()) {
            rule.mainClock.advanceTimeBy(at)
            shot("00-task-icons-${i + 1}")
        }
    }

    private fun picture(name: String): ByteArray {
        val file = java.io.File("build/icon-frames/$name.png")
        rule.onRoot().captureRoboImage(file.path)
        return file.readBytes()
    }

    @Test fun anIconMovesAndStandsStillWithAnimationsOff() {
        var still by mutableStateOf(false)
        rule.mainClock.autoAdvance = false
        rule.setContent { FaceBlurTheme(ThemeMode.DARK) { TaskIcon(TaskKind.FACES, Feature.FACES.color, size = 72.dp, still = still) } }
        rule.mainClock.advanceTimeBy(200)
        val a = picture("moving-1")
        rule.mainClock.advanceTimeBy(600)
        assertFalse("it moves", a.contentEquals(picture("moving-2")))
        rule.runOnIdle { still = true }
        rule.mainClock.advanceTimeBy(100)
        val c = picture("still-1")
        rule.mainClock.advanceTimeBy(700)
        assertTrue("it stands still", c.contentEquals(picture("still-2")))
    }

    @Test fun keyframes() {
        assertEquals(0f, keyframe(0f, 0f to 0f, 1f to 1f), 0.001f)
        assertEquals(0.5f, keyframe(0.5f, 0f to 0f, 1f to 1f), 0.01f)
        assertEquals(1f, keyframe(0.5f, 0f to 0.3f, 0.4f to 1f, 0.6f to 1f, 1f to 0.3f), 0.001f)
        assertEquals(0.5f, phase(100, 1000, delay = -400), 0.001f)
        assertEquals(0.9f, phase(100, 1000, delay = 200), 0.001f)
    }

    // ------------------------------------------------------------------ the notice

    @Test fun theNoticeIsUndoneClosedOrSwipedAway() {
        var undone = 0
        var gone = 0
        show { NoticeToast(t("נמצאו %d פנים").format(2), onUndo = { undone++ }, onDismiss = { gone++ }) }
        rule.onNodeWithTag(Tags.NOTICE_UNDO).performClick()
        assertEquals(1, undone)
        rule.onNodeWithTag(Tags.NOTICE_CLOSE).performClick()
        assertEquals(1, gone)
        rule.onNodeWithTag(Tags.RERUN_UNDO).performTouchInput { swipeRight() }
        rule.waitForIdle()
        assertEquals(2, gone)
    }

    // ------------------------------------------------------------------ large fonts

    private var fontScale by mutableStateOf(1f)

    @Composable
    private fun Scaled(content: @Composable () -> Unit) {
        val d = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(d.density, fontScale), content = content)
    }

    /** Every character of the tagged text is drawn. */
    private fun whole(tag: String, what: String) {
        val out = mutableListOf<TextLayoutResult>()
        rule.onNodeWithTag(tag, useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(out) }
        val r = out.first()
        assertEquals("the whole text: $what", r.layoutInput.text.length, r.getLineEnd(r.lineCount - 1, visibleEnd = true))
        for (line in 0 until r.lineCount) {
            assertFalse("cut: $what", r.isLineEllipsized(line))
            assertTrue("fits: $what", r.getLineRight(line) - r.getLineLeft(line) <= r.size.width + 1f)
        }
        assertTrue("tall enough: $what", r.getLineBottom(r.lineCount - 1) <= r.size.height + 1f)
    }

    private fun largeLines(hebrew: Boolean, scale: Float) {
        fontScale = scale
        var now by mutableStateOf<EditorTask?>(null)
        show(hebrew) { Scaled { now?.let { StatusStrip(BlurStatus.Off, onFix = {}, tasks = listOf(it)) } } }
        for (task in everyKind()) {
            rule.runOnIdle { now = task }
            rule.waitForIdle()
            whole(Tags.TASK_LABEL, "${task.label} at $scale")
            if (task.stop != null) {
                val cancel = rule.onNodeWithTag(Tags.TASK_CANCEL).getBoundsInRoot()
                val strip = rule.onNodeWithTag(Tags.TASK_STRIP).getBoundsInRoot()
                assertTrue("Cancel inside the strip", cancel.left >= strip.left && cancel.right <= strip.right && (cancel.right - cancel.left).value >= 44f)
            }
        }
    }

    @Test fun largeFontHe() { largeLines(true, 1.5f); shot("00-task-font15-he-360x640") }

    @Test fun largestFontHe() { largeLines(true, 2f); shot("00-task-font2-he-360x640") }

    @Test fun largestFontEn() = largeLines(false, 2f)

    private fun largeStack(scale: Float) {
        fontScale = scale
        val tasks = listOf(
            task(TaskKind.SPEECH, "Recognizing speech in the video…", 0.3f, id = "a", hint = "part 2/5 · about 2:30 left"),
            task(TaskKind.SOUND, "sound", null, stop = null, id = "b"),
            task(TaskKind.DOWNLOAD, "download", 0.3f, TaskStop.DOWNLOAD, id = "c"),
        )
        show(hebrew = false) { Scaled { StatusStrip(BlurStatus.Off, onFix = {}, tasks = tasks) } }
        fun height() = rule.onNodeWithTag(Tags.TASK_STRIP).getBoundsInRoot().let { (it.bottom - it.top).value }
        val first = height()
        whole(Tags.TASK_LABEL, "the stack at $scale")
        shot("00-task-stack-font${(scale * 10).toInt()}-en-360x640")
        rule.onNodeWithTag(Tags.TASK_PAGER).performClick()
        assertEquals("the height never changes", first, height(), 0.5f)
        whole(Tags.TASK_LABEL, "the second card at $scale")
    }

    @Test fun largeFontStack() = largeStack(1.5f)

    @Test fun largestFontStack() = largeStack(2f)

    private fun largeCard(hebrew: Boolean, scale: Float, name: String) {
        fontScale = scale
        show(hebrew) { Scaled { ProgressCard() } }
        shot(name)
        whole(Tags.WORK_TIME, "time at $scale")
        whole(Tags.WORK_NOTE, "note at $scale")
    }

    @Test fun largeFontCard() = largeCard(true, 1.5f, "00-export-card-font15-he-360x640")

    @Test fun largestFontCard() = largeCard(false, 2f, "00-export-card-font2-en-360x640")

    // ------------------------------------------------------------------ pictures

    @Composable
    private fun Gallery() {
        Column(Modifier.fillMaxSize()) {
            for (task in everyKind()) StatusStrip(BlurStatus.Off, onFix = {}, tasks = listOf(task))
        }
    }

    @Test fun kindsHe() { show { Gallery() }; shot("00-task-kinds-he-360x640") }

    @Test fun kindsEn() { show(hebrew = false) { Gallery() }; shot("00-task-kinds-en-360x640") }

    /** The phone editor with several tasks under the video, a warning next to them, and the notice at the bottom. */
    @Composable
    private fun Phone(warning: Boolean, alert: Dp = 0.dp, bar: Dp = 0.dp) {
        val scheme = MaterialTheme.colorScheme
        val tasks = listOf(
            task(TaskKind.SPEECH, t("מזהה דיבור…"), 0.3f, hint = t("קטע %d/%d").format(2, 5)),
            task(TaskKind.SOUND, t("מעבד את הקול…"), null, stop = null),
            task(TaskKind.DOWNLOAD, t("מוריד את המודל…"), 0.3f, TaskStop.DOWNLOAD),
        )
        PhoneSheetLayout(
            state = SheetState(SheetSnap.PEEK),
            keyboard = false,
            topBar = { Box(Modifier.fillMaxWidth().height(56.dp).background(scheme.surface)) },
            video = { m -> Box(m.fillMaxWidth().stageCard().background(scheme.surfaceContainerLow)) },
            transport = { Box(Modifier.fillMaxWidth().height(48.dp).background(scheme.surface)) },
            timeline = { _, _ -> Box(Modifier.fillMaxSize().stageCard().background(scheme.surfaceContainerHigh)) },
            alert = { if (alert > 0.dp) Box(Modifier.fillMaxWidth().height(alert).testTag("test.alert")) },
            stageExtra = { if (bar > 0.dp) Box(Modifier.fillMaxWidth().height(bar).testTag("test.bar")) },
            groups = { SheetGroupRow(null, setOf(ToolGroup.SOUND), busy = setOf(ToolGroup.SUBTITLES)) {} },
            body = { Text("") },
            status = {
                val status = if (warning) BlurStatus.Check(t("לבדיקה: הזיהוי חלקי, כדאי לעבור על הפנים"), t("בדוק"), StripFix.OPEN_FACES) else BlurStatus.Off
                StatusStrip(status, onFix = {}, tasks = tasks)
            },
            notice = { m -> NoticeToast(t("נמצאו %d פנים").format(2), {}, {}, m) },
        )
    }

    private fun phone(name: String, hebrew: Boolean, warning: Boolean = false) {
        show(hebrew) { Phone(warning) }
        rule.onNodeWithTag(Tags.GROUP_BUSY, useUnmergedTree = true).assertExists()
        shot(name)
    }

    /** At peek the notice lies over the timeline: never over a warning in the alert strip, nor over the selected clip's bar. */
    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    @Test fun theNoticeNeverCoversAnAlertOrTheClipBar() {
        show { Phone(warning = false, alert = 64.dp, bar = 56.dp) }
        rule.waitForIdle()
        val notice = rule.onNodeWithTag(Tags.RERUN_UNDO).getBoundsInRoot()
        for (tag in listOf("test.alert", "test.bar")) {
            val box = rule.onNodeWithTag(tag, useUnmergedTree = true).getBoundsInRoot()
            assertTrue("$tag $box under the notice $notice", notice.bottom <= box.top || notice.top >= box.bottom)
        }
    }

    /** A tablet with a tall video: its column ends with the warnings at the screen's bottom edge, and the notice lies beside it (both reading directions). */
    @Config(qualifiers = "w1280dp-h800dp-land-mdpi")
    @Test fun theNoticeLiesBesideATallVideosWarnings() {
        for (column in listOf(414.dp, 536.dp)) {
            // (One content per test: the rule sets it once.)
            tallColumn = column
            if (column == 414.dp) show {
                Box(Modifier.fillMaxSize()) {
                    Row(Modifier.fillMaxSize()) {
                        Box(Modifier.width(RailWidth))
                        Column(Modifier.width(tallColumn).fillMaxHeight(), verticalArrangement = Arrangement.Bottom) {
                            Box(Modifier.fillMaxWidth().height(80.dp).testTag("test.alert"))
                        }
                    }
                    NoticeToast(t("נמצאו %d פנים").format(2), {}, {}, Modifier.align(Alignment.BottomCenter).noticePlace(true, tallColumn, 0.dp))
                }
            }
            rule.waitForIdle()
            val notice = rule.onNodeWithTag(Tags.RERUN_UNDO).getBoundsInRoot()
            val alert = rule.onNodeWithTag("test.alert", useUnmergedTree = true).getBoundsInRoot()
            assertTrue("$alert under the notice $notice", notice.left >= alert.right || notice.right <= alert.left)
        }
    }

    private var tallColumn by mutableStateOf(0.dp)

    @Test fun phoneHe() = phone("00-task-phone-he-360x640", true)

    @Test fun phoneEn() = phone("00-task-phone-en-360x640", false)

    @Test fun phoneWarningHe() = phone("00-task-warning-he-360x640", true, warning = true)

    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    @Test fun phoneTallHe() = phone("00-task-phone-he-412x915", true, warning = true)

    @Config(qualifiers = "w1280dp-h800dp-land-mdpi")
    @Test fun tabletHe() {
        show {
            Row(Modifier.fillMaxSize()) {
                GroupBar(ToolGroup.SUBTITLES, emptySet(), emptyMap(), enabled = true, vertical = true, busy = setOf(ToolGroup.SUBTITLES)) {}
                Column(Modifier.weight(1f)) {
                    Box(Modifier.fillMaxWidth().weight(1f).background(MaterialTheme.colorScheme.surfaceContainerLow))
                    StatusStrip(BlurStatus.Off, onFix = {}, tasks = three)
                    Box(Modifier.fillMaxWidth().height(200.dp))
                }
            }
        }
        shot("00-task-tablet-he-1280x800")
    }

    @Composable
    private fun ProgressCard() {
        Column(Modifier.fillMaxSize().padding(horizontal = Space.XL, vertical = Space.L), verticalArrangement = Arrangement.Bottom) {
            SectionCard {
                Column(verticalArrangement = Arrangement.spacedBy(Space.M)) {
                    WorkHeader(AppIcons.Download, MaterialTheme.colorScheme.primary, t("מייצא"), 2_000, 16_000, 5) {}
                    WorkBar(0.05f)
                    KeepOpenRow {}
                }
            }
        }
    }

    private fun card(name: String, hebrew: Boolean, theme: ThemeMode = ThemeMode.DARK) {
        show(hebrew, theme = theme) { ProgressCard() }
        shot(name)
        for (tag in listOf(Tags.WORK_TIME, Tags.WORK_NOTE)) {
            val out = mutableListOf<TextLayoutResult>()
            rule.onNodeWithTag(tag, useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(out) }
            assertEquals("one line: $tag", 1, out.first().lineCount)
            val line = out.first()
            assertEquals("the whole text: $tag", line.layoutInput.text.length, line.getLineEnd(0, visibleEnd = true))
            assertTrue("fits: $tag", line.getLineRight(0) - line.getLineLeft(0) <= line.size.width + 1f)
        }
    }

    @Test fun cardHe() = card("00-export-card-he-360x640", true)

    @Test fun cardEn() = card("00-export-card-en-360x640", false)

    @Test fun cardLight() = card("00-export-card-he-light-360x640", true, ThemeMode.LIGHT)
}
