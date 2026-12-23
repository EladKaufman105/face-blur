package com.elad.faceblur.ui

import kotlin.math.max
import kotlin.math.sign
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.InputMode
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.swipeLeft
import kotlin.math.abs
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

    private fun node(tag: String) = rule.onNodeWithTag(tag, useUnmergedTree = true)
    private fun bounds(tag: String) = node(tag).getUnclippedBoundsInRoot()
    private fun height(tag: String = Tags.TASK_STRIP) = rule.onNodeWithTag(tag).getBoundsInRoot().let { (it.bottom - it.top).value }
    private fun under(): String = node(Tags.TASK_UNDER).fetchSemanticsNode().config[TaskCardText]

    private fun action(index: Int) {
        val actions = rule.onNodeWithTag(Tags.TASK_STACK).fetchSemanticsNode().config[SemanticsActions.CustomActions]
        rule.runOnIdle { actions[index].action() }
        rule.waitForIdle()
    }

    private fun next() = action(0)
    private fun previous() = action(1)

    @Test fun severalTasksAreADeckWithOneHeight() {
        val stopped = mutableListOf<TaskStop>()
        var tasks by mutableStateOf(three.take(1))
        show { StatusStrip(BlurStatus.Off, onFix = {}, tasks = tasks, onStop = { stopped += it }) }
        val one = height()
        assertEquals("one task: as ever", 48f, one, 0.5f)
        rule.onAllNodesWithTag(Tags.taskEdge(1), useUnmergedTree = true).assertCountEquals(0)
        rule.runOnIdle { tasks = three.take(2) }
        assertEquals("one edge", one + 6f, height(), 0.5f)
        rule.onAllNodesWithTag(Tags.taskEdge(2), useUnmergedTree = true).assertCountEquals(0)
        rule.runOnIdle { tasks = three }
        assertEquals("two edges", one + 10f, height(), 0.5f)
        val front = bounds(Tags.TASK_VIEW)
        val first = bounds(Tags.taskEdge(1))
        val second = bounds(Tags.taskEdge(2))
        assertEquals("6 dp of the next card show", 6f, (first.bottom - front.bottom).value, 0.5f)
        assertEquals(4f, (second.bottom - first.bottom).value, 0.5f)
        assertTrue("narrower at both sides", first.left > front.left && first.right < front.right && second.left > first.left && second.right < first.right)
        assertEquals("speech", label())
        val view = { node(Tags.TASK_VIEW) }
        // Up: the next; down: back; sideways is not the deck's.
        view().performTouchInput { swipeUp() }
        assertEquals("sound", label())
        view().performTouchInput { swipeDown() }
        assertEquals("speech", label())
        view().performTouchInput { swipeRight() }
        assertEquals("speech", label())
        view().performTouchInput { swipeLeft() }
        assertEquals("speech", label())
        assertEquals("the height never changes", one + 10f, height(), 0.5f)
        // Each card stops its own task.
        previous()
        assertEquals("download", label())
        rule.onNodeWithTag(Tags.TASK_CANCEL).performClick()
        assertEquals(listOf(TaskStop.DOWNLOAD), stopped)
        next()
        assertEquals("speech", label())
        assertEquals("speech \u206630%\u2069", said())
    }

    private fun circle(count: Int) {
        val tasks = three.take(count)
        val names = tasks.map { it.label }
        show { StatusStrip(BlurStatus.Off, onFix = {}, tasks = tasks) }
        val view = { node(Tags.TASK_VIEW) }
        for (k in 1..count + 1) {
            view().performTouchInput { swipeUp() }
            assertEquals("forward $k", names[k % count], label())
        }
        var at = (count + 1) % count
        for (k in 1..count + 1) {
            view().performTouchInput { swipeDown() }
            at = (at + count - 1) % count
            assertEquals("back $k", names[at], label())
        }
        // With two, up and down both lead to the other one.
        if (count == 2) {
            val front = label()
            view().performTouchInput { swipeUp() }
            val other = label()
            assertTrue(other != front)
            view().performTouchInput { swipeUp() }
            view().performTouchInput { swipeDown() }
            assertEquals(other, label())
        }
    }

    @Test fun twoTasksGoRoundBothWays() = circle(2)

    @Test fun threeTasksGoRoundBothWays() = circle(3)

    @Test fun talkBackAndTheArrowKeysMoveBetweenCards() {
        show { StatusStrip(BlurStatus.Off, onFix = {}, tasks = three) }
        next()
        assertEquals("sound", label())
        previous()
        assertEquals("speech", label())
        previous()
        assertEquals("download", label())
        rule.onNodeWithTag(Tags.TASK_STACK).performSemanticsAction(SemanticsActions.RequestFocus)
        rule.onNodeWithTag(Tags.TASK_STACK).performKeyInput { pressKey(Key.DirectionDown) }
        assertEquals("speech", label())
        rule.onNodeWithTag(Tags.TASK_STACK).performKeyInput { pressKey(Key.DirectionUp) }
        assertEquals("download", label())
        rule.onNodeWithTag(Tags.TASK_STACK).performKeyInput { pressKey(Key.MoveHome) }
        assertEquals("speech", label())
        rule.onNodeWithTag(Tags.TASK_STACK).performKeyInput { pressKey(Key.MoveEnd) }
        assertEquals("download", label())
    }

    @Test fun aDetectionThatComesToLeadIsBroughtToTheFront() {
        var tasks by mutableStateOf(three)
        show { StatusStrip(BlurStatus.Off, onFix = {}, tasks = tasks) }
        next()
        assertEquals("sound", label())
        rule.runOnIdle { tasks = listOf(detectionTask(0.5f)) + three }
        rule.waitForIdle()
        assertEquals(t("מזהה פנים…"), label())
    }

    @Test fun aDetectionNeverTakesTheCardFromUnderAFinger() {
        var tasks by mutableStateOf(three)
        show { StatusStrip(BlurStatus.Off, onFix = {}, tasks = tasks) }
        node(Tags.TASK_VIEW).performTouchInput { down(center); moveBy(Offset(0f, -height * 0.6f)) }
        rule.runOnIdle { tasks = listOf(detectionTask(0.5f)) + three }
        rule.waitForIdle()
        assertEquals("speech", label())
        val slop = node(Tags.TASK_VIEW).fetchSemanticsNode().layoutInfo.viewConfiguration.touchSlop
        // (Back to where the card rests: the finger stops the slop short of where it began.)
        node(Tags.TASK_VIEW).performTouchInput { advanceEventTime(400); moveBy(Offset(0f, height * 0.6f - slop)); advanceEventTime(400); up() }
        rule.waitForIdle()
        assertEquals("then it comes", t("מזהה פנים…"), label())
    }

    // ------------------------------------------------------------------ the deck while it moves

    private val words = listOf(
        task(TaskKind.SPEECH, "speech recognition", 0.3f, id = "a", hint = "a hint of speech"),
        task(TaskKind.SOUND, "sound processing of the whole video here", null, stop = null, id = "b"),
        task(TaskKind.DOWNLOAD, "model download", 0.3f, TaskStop.DOWNLOAD, id = "c", hint = "12 / 90 MB"),
    )

    private fun text(t: EditorTask) = listOfNotNull(t.label, t.hint).joinToString("\n")

    /** Where [tag] is drawn (dp): its own box as moved and shrunk. */
    private fun drawn(tag: String): androidx.compose.ui.geometry.Rect {
        val at = node(tag).fetchSemanticsNode().layoutInfo.coordinates
        val from = at.localToRoot(Offset.Zero)
        val to = at.localToRoot(Offset(at.size.width.toFloat(), at.size.height.toFloat()))
        val d = rule.density.density
        return androidx.compose.ui.geometry.Rect(from.x / d, from.y / d, to.x / d, to.y / d)
    }

    /** How far the middle of [tag] is from where the front card rests (dp). */
    private fun off(tag: String): Float = drawn(tag).center.y - bounds(Tags.TASK_VIEW).let { (it.top + it.bottom).value / 2 }

    /** A card's way (dp): the height of the cards and the gap between them. */
    private fun travel(): Float = bounds(Tags.TASK_VIEW).let { (it.bottom - it.top).value } + DECK_GAP.value

    /**
     * The cards' area is cards, but for the room between two of them: in every column (clear of the corners and of what a card
     * that shrank leaves at its sides) the screen behind shows in one stretch of 8 dp at the most, and nowhere else. Returns how
     * many pixels between [from] and [to] (parts of the height) are drawn over the cards' tones, and notes the widest gap.
     */
    private fun covered(name: String, from: Float = 0f, to: Float = 1f): Int {
        val file = java.io.File("build/deck-frames/$name.png")
        rule.onRoot().captureRoboImage(file.path)
        val image = android.graphics.BitmapFactory.decodeFile(file.path)
        val area = bounds(Tags.TASK_VIEW)
        val density = image.width / rule.onRoot().getBoundsInRoot().right.value
        val aside = (Radius.Card.value + 0.03f * (area.right - area.left).value) * density
        val left = (area.left.value * density + aside).toInt()
        val right = (area.right.value * density - aside).toInt()
        val top = (area.top.value * density).toInt() + 1
        val bottom = (area.bottom.value * density).toInt() - 1
        // (Behind the cards is the darkest there is: a card, its outline and its words are all lighter.)
        fun bare(p: Int) = android.graphics.Color.red(p) <= 13 && android.graphics.Color.green(p) <= 15 && android.graphics.Color.blue(p) <= 31
        fun faint(p: Int) = android.graphics.Color.red(p) <= 16 && android.graphics.Color.green(p) <= 19 && android.graphics.Color.blue(p) <= 37
        val tones = listOf(0xFF1B1F3A.toInt(), 0xFF12152A.toInt(), 0xFF2A2F52.toInt())
        fun near(a: Int, b: Int) = abs(android.graphics.Color.red(a) - android.graphics.Color.red(b)) +
            abs(android.graphics.Color.green(a) - android.graphics.Color.green(b)) +
            abs(android.graphics.Color.blue(a) - android.graphics.Color.blue(b))
        var drawn = 0
        gap = 0f
        for (x in left until right) {
            var first = -1
            var last = -1
            var count = 0
            for (y in top until bottom) {
                val p = image.getPixel(x, y)
                if (bare(p)) {
                    if (first < 0) first = y
                    last = y
                    count++
                } else {
                    val part = (y - top).toFloat() / (bottom - top)
                    if (part >= from && part <= to && tones.all { near(p, it) > 40 }) drawn++
                }
            }
            if (count > 0) {
                // (An edge on its way back may show faintly in the gap; anything brighter would split it.)
                for (y in first..last) assertTrue("$name: bare in two places at column $x, row ${y - top}", faint(image.getPixel(x, y)))
                val span = last - first + 1
                assertTrue("$name: ${span / density} dp bare at column $x", span <= 8.5f * density)
            }
            gap = max(gap, count / density)
        }
        return drawn
    }

    /** The widest gap [covered] saw last (dp). */
    private var gap = 0f

    private fun slop() = node(Tags.TASK_VIEW).fetchSemanticsNode().layoutInfo.viewConfiguration.touchSlop

    @Test fun aDragUpOrDownMovesTwoWholeCardsAGapApart() {
        show { StatusStrip(BlurStatus.Off, onFix = {}, tasks = words) }
        val area = bounds(Tags.TASK_VIEW)
        val height = (area.bottom - area.top).value
        val extent = travel()
        val density = rule.density.density
        val slop = slop() / density
        var at = 0f
        fun moveTo(dp: Float) {
            val px = dp * density
            node(Tags.TASK_VIEW).performTouchInput { moveBy(Offset(0f, px - at)) }
            at = px
            rule.waitForIdle()
        }
        node(Tags.TASK_VIEW).performTouchInput { down(center) }
        // (Within the slop nothing moves.)
        moveTo(slop * 0.5f)
        assertEquals(0f, off(Tags.TASK_FRONT), 0.1f)
        // The drag is recognized at the slop, the way the finger set out (down, here): the card starts from there, so the finger
        // is that much ahead of it. Back and forth with the finger down, both sides of where it began, and past a whole way.
        for (part in listOf(0.5f, 0.25f, 0.75f, 1f, 1.6f, 0.5f, 0.1f, -0.25f, -0.5f, -0.75f, -1f, -2f, -0.3f, 0.6f)) {
            moveTo(part * extent + slop)
            val name = "v${(part * 100).toInt()}"
            // Up is the next card, from below; down the previous one, from above.
            val up = part < 0
            assertEquals("follows at $part", text(words[if (up) 1 else 2]), under())
            val front = drawn(Tags.TASK_FRONT)
            val beneath = drawn(Tags.TASK_UNDER)
            val offset = part.coerceIn(-1f, 1f) * extent
            assertEquals("one to one from the start at $part", offset, off(Tags.TASK_FRONT), 1f)
            assertEquals("a way apart at $part", offset + if (up) extent else -extent, off(Tags.TASK_UNDER), 7f)
            if (abs(part) < 1f) {
                // Two whole cards, a little smaller, apart by the gap.
                val between = if (up) beneath.top - front.bottom else front.top - beneath.bottom
                assertTrue("$between dp between them at $part", between >= 5f && between <= 8.5f)
                for (card in listOf(front, beneath)) assertTrue("shrunk at $part: $card", card.height < height - 0.2f && card.height > height * 0.94f)
            } else {
                assertTrue("the one that left is out of sight", front.bottom <= area.top.value + 0.5f || front.top >= area.bottom.value - 0.5f)
                assertTrue("the arriving card at $part", abs(off(Tags.TASK_UNDER)) <= 6f)
                assertEquals(height, beneath.height, 0.5f)
            }
            assertEquals("the front card's words stay its own", "speech recognition", label())
            assertTrue("$name: words", covered(name) > 40)
            // (The gap is there to see once both cards are far enough in.)
            if (abs(part) in 0.25f..0.75f) assertTrue("$name: no gap seen ($gap)", gap >= 4.5f)
        }
        node(Tags.TASK_VIEW).performTouchInput { cancel() }
        rule.waitForIdle()
        assertEquals("taken away: it goes back", "speech recognition", label())
        assertEquals(0f, off(Tags.TASK_FRONT), 0.5f)
    }

    @Test fun aLongDragHeldShowsTheArrivedCardBothWaysAndGoesOneCard() {
        show { StatusStrip(BlurStatus.Off, onFix = {}, tasks = words) }
        fun edges() = listOf(bounds(Tags.taskEdge(1)), bounds(Tags.taskEdge(2)))
        val rest = edges()
        for ((way, want) in listOf(-1 to words[1], 1 to words[0])) {
            node(Tags.TASK_VIEW).performTouchInput { down(center); repeat(10) { moveBy(Offset(0f, way * 15.dp.toPx())) } }
            rule.waitForIdle()
            // The arriving card stays in its place, however far the finger goes.
            assertTrue("held $way: ${off(Tags.TASK_UNDER)}", abs(off(Tags.TASK_UNDER)) <= 6f)
            assertEquals(text(want), under())
            assertTrue("held $way: words", covered("held$way") > 40)
            assertEquals("the edges stay", rest, edges())
            node(Tags.TASK_VIEW).performTouchInput { up() }
            rule.waitForIdle()
            assertEquals("one card a gesture", want.label, label())
            assertEquals(0f, off(Tags.TASK_FRONT), 0.5f)
        }
    }

    @Test fun aSidewaysDragDoesNothingAndIsNotTaken() {
        var taken = false
        show {
            Box(
                Modifier.pointerInput(Unit) {
                    awaitPointerEventScope { while (true) if (awaitPointerEvent(PointerEventPass.Final).changes.any { it.isConsumed }) taken = true }
                },
            ) { StatusStrip(BlurStatus.Off, onFix = {}, tasks = words) }
        }
        val area = bounds(Tags.TASK_VIEW)
        for (way in listOf(1, -1)) {
            node(Tags.TASK_VIEW).performTouchInput { down(center); repeat(8) { moveBy(Offset(way * width * 0.06f, if (it == 0) 0f else 2.dp.toPx())) } }
            rule.waitForIdle()
            assertEquals(area.left.value, bounds(Tags.TASK_FRONT).left.value, 0.1f)
            assertEquals(area.top.value, bounds(Tags.TASK_FRONT).top.value, 0.1f)
            node(Tags.TASK_VIEW).performTouchInput { up() }
            rule.waitForIdle()
            assertEquals("speech recognition", label())
        }
        assertTrue("a sideways drag was taken", !taken)
    }

    @Test fun lettingGoInTheMiddleReturnsAndPastFortyPercentSends() {
        show { StatusStrip(BlurStatus.Off, onFix = {}, tasks = words) }
        val extent = travel() * rule.density.density
        val slop = slop()
        fun drag(part: Float) {
            node(Tags.TASK_VIEW).performTouchInput {
                down(center)
                moveBy(Offset(0f, extent * part + sign(part) * slop))
                advanceEventTime(500)
                moveBy(Offset(0f, 0f))
                up()
            }
            rule.waitForIdle()
        }
        drag(-0.36f)
        assertEquals("speech recognition", label())
        drag(0.36f)
        assertEquals("speech recognition", label())
        drag(-0.44f)
        assertEquals("sound processing of the whole video here", label())
        drag(0.44f)
        assertEquals("speech recognition", label())
    }

    @Test fun aShortFastFlickSendsTheCardAndTheSameWaySlowlyDoesNot() {
        show { StatusStrip(BlurStatus.Off, onFix = {}, tasks = words) }
        fun drag(millis: Long, step: Float) {
            node(Tags.TASK_VIEW).performTouchInput {
                val by = step.dp.toPx()
                down(center)
                // (The time of a move is all of it: the injection adds none of its own.)
                repeat(4) { moveBy(Offset(0f, by), delayMillis = millis) }
                up()
            }
            rule.waitForIdle()
        }
        // The slop and 16 dp: with the slop taken off it, less than the card has to go.
        val step = (slop() / rule.density.density + 16f) / 4
        drag(200, -step)
        assertEquals("speech recognition", label())
        drag(10, -step)
        assertEquals("sound processing of the whole video here", label())
        drag(200, step)
        assertEquals("sound processing of the whole video here", label())
        drag(10, step)
        assertEquals("speech recognition", label())
        // A card past the mark and flung back toward where it began stays.
        val slop = slop()
        val extent = travel() * rule.density.density
        node(Tags.TASK_VIEW).performTouchInput {
            down(center)
            moveBy(Offset(0f, -(extent + slop)))
            repeat(4) { moveBy(Offset(0f, 5.dp.toPx()), delayMillis = 10) }
            up()
        }
        rule.waitForIdle()
        assertEquals("speech recognition", label())
    }


    private fun frames(count: Int, name: String, check: () -> Unit = {}) {
        repeat(count) {
            rule.mainClock.advanceTimeByFrame()
            covered("$name-$it")
            check()
        }
    }

    /** A drag that takes the card [part] of its way, held or let go at rest (no fling). */
    private fun pull(part: Float, release: Boolean = true) {
        val slop = slop()
        val extent = travel() * rule.density.density
        node(Tags.TASK_VIEW).performTouchInput {
            down(center)
            moveBy(Offset(0f, extent * part + sign(part) * slop))
            advanceEventTime(500)
            moveBy(Offset(0f, 0f))
            if (release) up()
        }
    }

    @Test fun aCardSettlesJoinedInAboutAThirdOfASecondAndANewDragTakesOverWhereItIs() {
        val stopped = mutableListOf<TaskStop>()
        show(still = false) { StatusStrip(BlurStatus.Off, onFix = {}, tasks = words, onStop = { stopped += it }) }
        rule.mainClock.advanceTimeBy(100)
        val extent = travel()
        val edges = listOf(bounds(Tags.taskEdge(1)), bounds(Tags.taskEdge(2)))
        // Sent up: the next card rises to its place, the one that left just above it, and never passes it.
        pull(-0.8f)
        var last = extent
        frames(6, "rise") {
            val front = off(Tags.TASK_FRONT)
            assertTrue("it went back or passed: $last then $front", front <= last + 0.1f && front >= -0.1f)
            last = front
            assertEquals("sound processing of the whole video here", label())
            if (front > 0.5f && front < extent - 0.5f) {
                assertEquals(text(words[0]), under())
                assertEquals(front - extent, off(Tags.TASK_UNDER), 7f)
            }
            assertEquals(edges, listOf(bounds(Tags.taskEdge(1)), bounds(Tags.taskEdge(2))))
        }
        assertTrue("still on its way", last > 0.5f)
        // A new finger takes it from where it is.
        node(Tags.TASK_VIEW).performTouchInput { down(center) }
        rule.mainClock.advanceTimeByFrame()
        assertEquals("no jump", last, off(Tags.TASK_FRONT), 3f)
        val caught = off(Tags.TASK_FRONT)
        frames(3, "held")
        assertEquals("it holds still", caught, off(Tags.TASK_FRONT), 0.1f)
        val slop = slop() / rule.density.density
        node(Tags.TASK_VIEW).performTouchInput { moveBy(Offset(0f, -(extent * 0.9f + slop).dp.toPx())) }
        rule.mainClock.advanceTimeByFrame()
        assertEquals(caught - extent * 0.9f, off(Tags.TASK_FRONT), 1f)
        assertEquals(text(words[2]), under())
        covered("taken-over")
        node(Tags.TASK_VIEW).performTouchInput { advanceEventTime(500); moveBy(Offset(0f, 0f)); up() }
        frames(4, "second")
        assertEquals("model download", label())
        rule.mainClock.advanceTimeBy(350)
        assertEquals(0f, off(Tags.TASK_FRONT), 0.05f)
        assertTrue("no drag stopped anything", stopped.isEmpty())
    }

    @Test fun aCardThatSpringsBackTakesATapAsSoonAsItLooksStill() {
        val stopped = mutableListOf<TaskStop>()
        show(still = false) { StatusStrip(BlurStatus.Off, onFix = {}, tasks = words, onStop = { stopped += it }) }
        rule.mainClock.advanceTimeBy(100)
        pull(-0.3f)
        var frames = 0
        do {
            rule.mainClock.advanceTimeByFrame()
            covered("back-$frames")
            assertTrue("still ${off(Tags.TASK_FRONT)} off after $frames frames", ++frames < 30)
        } while (abs(off(Tags.TASK_FRONT)) * rule.density.density >= 1f)
        rule.onNodeWithTag(Tags.TASK_CANCEL).performTouchInput { down(center); up() }
        rule.mainClock.advanceTimeBy(100)
        assertEquals(listOf(TaskStop.SUBTITLES), stopped)
        pull(-0.3f)
        rule.mainClock.advanceTimeBy(350)
        assertEquals(0f, off(Tags.TASK_FRONT), 0.01f)
        assertEquals("speech recognition", label())
    }

    @Test fun withMotionReducedTheNewCardFadesInAndNothingSlides() {
        show { StatusStrip(BlurStatus.Off, onFix = {}, tasks = words) }
        rule.mainClock.autoAdvance = false
        fun picture(): ByteArray {
            covered("fade")
            return java.io.File("build/deck-frames/fade.png").readBytes()
        }
        next()
        rule.mainClock.advanceTimeByFrame()
        assertEquals("sound processing of the whole video here", label())
        val early = picture()
        for (k in 1..5) {
            rule.mainClock.advanceTimeByFrame()
            assertEquals("nothing slides", 0f, off(Tags.TASK_FRONT), 0.05f)
            covered("fade-$k")
        }
        val middle = picture()
        rule.mainClock.advanceTimeBy(300)
        val end = picture()
        assertTrue("a cross-fade, not a cut", !early.contentEquals(middle) && !middle.contentEquals(end))
        // And a swipe let go does the same.
        pull(-0.8f)
        rule.mainClock.advanceTimeByFrame()
        assertEquals("model download", label())
        assertEquals(0f, off(Tags.TASK_FRONT), 0.05f)
    }

    @Test fun aTaskThatEndsWhileTheDeckMovesLeavesNoBlank() {
        var tasks by mutableStateOf(words)
        show { StatusStrip(BlurStatus.Off, onFix = {}, tasks = tasks) }
        fun hold(part: Float) {
            node(Tags.TASK_VIEW).performTouchInput { down(center); moveBy(Offset(0f, height * part)) }
            rule.waitForIdle()
        }
        // The joined card ends: the other one is there instead.
        hold(-0.8f)
        assertEquals(text(words[1]), under())
        rule.runOnIdle { tasks = listOf(words[0], words[2]) }
        rule.waitForIdle()
        assertEquals(text(words[2]), under())
        covered("under-ended")
        node(Tags.TASK_VIEW).performTouchInput { cancel() }
        rule.runOnIdle { tasks = words }
        rule.waitForIdle()
        // The dragged card ends: the one that was joined to it is the front one, at rest, and that finger does no more.
        hold(-0.8f)
        rule.runOnIdle { tasks = listOf(words[1], words[2]) }
        rule.waitForIdle()
        assertEquals("sound processing of the whole video here", label())
        assertEquals(0f, off(Tags.TASK_FRONT), 0.5f)
        covered("front-ended")
        node(Tags.TASK_VIEW).performTouchInput { moveBy(Offset(0f, -height * 0.9f)); up() }
        rule.waitForIdle()
        assertEquals("sound processing of the whole video here", label())
        // A front card ending at rest: the next one.
        rule.runOnIdle { tasks = words }
        rule.waitForIdle()
        assertEquals("sound processing of the whole video here", label())
        rule.runOnIdle { tasks = listOf(words[0], words[2]) }
        rule.waitForIdle()
        assertEquals("model download", label())
        // Down to one task: the plain line.
        rule.runOnIdle { tasks = listOf(words[0]) }
        rule.waitForIdle()
        assertEquals("speech recognition", label())
        rule.onAllNodesWithTag(Tags.TASK_STACK).assertCountEquals(0)
        assertEquals(48f, height(), 0.5f)
    }

    @Test fun onlyTheFrontCardCancelsAndADragNeverDoes() {
        val stopped = mutableListOf<TaskStop>()
        val tasks = listOf(words[0], words[2])
        show { StatusStrip(BlurStatus.Off, onFix = {}, tasks = tasks, onStop = { stopped += it }) }
        rule.onAllNodesWithTag(Tags.TASK_CANCEL).assertCountEquals(1)
        // (The shortest of them is only just a drag: under the slop it would be a tap.)
        val card = rule.density.run { 48.dp.toPx() }
        for (by in listOf(slop() + 2f, card * 0.9f, -card * 0.9f)) {
            rule.onNodeWithTag(Tags.TASK_CANCEL).performTouchInput { down(center); moveBy(Offset(0f, by)); advanceEventTime(500); up() }
            rule.waitForIdle()
            rule.onAllNodesWithTag(Tags.TASK_CANCEL).assertCountEquals(1)
        }
        assertTrue("a drag from Cancel stopped a task: $stopped", stopped.isEmpty())
        val front = label()
        rule.onNodeWithTag(Tags.TASK_CANCEL).performClick()
        assertEquals(listOf(if (front == words[0].label) TaskStop.SUBTITLES else TaskStop.DOWNLOAD), stopped)
    }

    @Test fun theKeyboardsFocusStaysOnTheDeckWhenCancelsCardLeaves() {
        lateinit var input: InputModeManager
        show {
            input = LocalInputModeManager.current
            StatusStrip(BlurStatus.Off, onFix = {}, tasks = three)
        }
        rule.runOnIdle { input.requestInputMode(InputMode.Keyboard) }
        rule.onNodeWithTag(Tags.TASK_CANCEL).performSemanticsAction(SemanticsActions.RequestFocus)
        rule.onNodeWithTag(Tags.TASK_CANCEL).assertIsFocused()
        rule.onNodeWithTag(Tags.TASK_CANCEL).performKeyInput { pressKey(Key.DirectionDown) }
        rule.waitForIdle()
        assertEquals("sound", label())
        rule.onNodeWithTag(Tags.TASK_STACK).assertIsFocused()
        rule.onNodeWithTag(Tags.TASK_STACK).performKeyInput { pressKey(Key.DirectionDown) }
        assertEquals("download", label())
    }

    /** The longest words each kind can have, with the longest hints. */
    private fun longest(): List<EditorTask> {
        val part = t("קטע %d/%d").format(48, 48)
        val minutes = t("נותרו כ-%d:%02d דקות").format(128, 50)
        val seconds = t("נותרו כ-%d שניות").format(55)
        val few = t("עוד כמה שניות")
        val speech = listOf("$part · $minutes", "$part · $seconds", "$part · $few")
        var n = 0
        fun one(kind: TaskKind, label: String, hint: String? = null, progress: Float? = 0.99f, stop: TaskStop? = TaskStop.SUBTITLES) =
            task(kind, label, progress, stop, id = "l${n++}", hint = hint)
        return everyKind() + speech.map { one(TaskKind.SPEECH, t("מזהה דיבור…"), it) } + listOf(
            one(TaskKind.SPEECH, t("מכין את הקול…"), minutes),
            one(TaskKind.TRANSLATE, t("מתרגם…"), minutes),
            one(TaskKind.TRANSLATE, t("מוריד את חבילת השפה…"), progress = null),
            one(TaskKind.SPEAKERS, t("מזהה דוברים…"), minutes),
            one(TaskKind.FACES, t("משווה פנים…")),
            one(TaskKind.ENGINE, t("מחכה לסיום זיהוי הדיבור…"), progress = null),
            one(TaskKind.ENGINE, t("מחכה לסיום זיהוי האנשים…"), progress = null),
            one(TaskKind.ENGINE, t("מחכה לסיום המעקב אחרי הפנים…"), progress = null),
            one(TaskKind.SPEECH, t("מחכה לסיום זיהוי הפנים…"), progress = null),
            one(TaskKind.TEMPLATE, t("מחיל את התבנית…"), t("יוצר כתוביות"), null),
            one(TaskKind.TEMPLATE, t("מחיל את התבנית…"), t("מעבד את הסאונד"), null),
            one(TaskKind.DOWNLOAD, t("מוריד את המודל…"), "\u2066888.8 MB / 888.8 MB\u2069"),
            one(TaskKind.DOWNLOAD, t("בודק את המודל…"), progress = null),
        )
    }

    private fun wholeWords(hebrew: Boolean) {
        var now by mutableStateOf<List<EditorTask>>(emptyList())
        show(hebrew) { if (now.isNotEmpty()) StatusStrip(BlurStatus.Off, onFix = {}, tasks = now) }
        val other = task(TaskKind.SOUND, "x", null, stop = null, id = "other")
        for (one in longest()) {
            for (list in listOf(listOf(one), listOf(one, other))) {
                rule.runOnIdle { now = list }
                rule.waitForIdle()
                if (list.size > 1 && label() != one.label) next()
                val what = "${one.label} / ${one.hint} (${list.size})"
                whole(Tags.TASK_LABEL, what)
                if (one.hint != null) whole(Tags.TASK_HINT, what)
                assertEquals("one height: $what", if (list.size == 1) 48f else 54f, height(), 0.5f)
            }
        }
    }

    @Test fun everyLabelAndHintIsWholeInHebrew() = wholeWords(true)

    @Test fun everyLabelAndHintIsWholeInEnglish() = wholeWords(false)

    private fun deckShots(hebrew: Boolean, width: Int, theme: ThemeMode = ThemeMode.DARK) {
        var now by mutableStateOf<List<EditorTask>>(emptyList())
        show(hebrew, theme = theme) {
            val part = t("קטע %d/%d").format(2, 5)
            val all = listOf(
                task(TaskKind.SPEECH, t("מזהה דיבור…"), 0.63f, id = "a", hint = "$part · ${t("עוד כמה שניות")}"),
                task(TaskKind.FACES, t("מזהה פנים…"), 0.92f, TaskStop.DETECTION, id = "b"),
                task(TaskKind.DOWNLOAD, t("מוריד את המודל…"), 0.3f, TaskStop.DOWNLOAD, id = "c", hint = "\u206612 MB / 90 MB\u2069"),
            )
            Column(Modifier.fillMaxSize().padding(top = Space.S), verticalArrangement = Arrangement.spacedBy(Space.S)) {
                for (count in now.indices) StatusStrip(BlurStatus.Off, onFix = {}, tasks = all.take(count + 1))
                if (now.isEmpty()) StatusStrip(BlurStatus.Check(t("לבדיקה: הזיהוי חלקי, כדאי לעבור על הפנים"), t("בדוק"), StripFix.OPEN_FACES), onFix = {}, tasks = all)
            }
        }
        val tag = "${if (hebrew) "he" else "en"}-$width${if (theme == ThemeMode.LIGHT) "-light" else ""}"
        rule.runOnIdle { now = three }
        shot("00-deck-rest-$tag")
        rule.runOnIdle { now = emptyList() }
        rule.waitForIdle()
        val view = node(Tags.TASK_VIEW)
        // The cards start where the drag is recognized: the slop comes on top of the way shown.
        val slop = slop()
        var at = 0f
        view.performTouchInput { down(center) }
        for (part in listOf(25, 50, 75, -25, -50, -75)) {
            view.performTouchInput { val px = this.height * part / 100f + slop; moveBy(Offset(0f, px - at)); at = px }
            rule.waitForIdle()
            shot("00-deck-drag${if (part > 0) "a" else "b"}${abs(part)}-$tag")
        }
    }

    @Test fun deckShotsHe() = deckShots(true, 360)

    @Test fun deckShotsLight() = deckShots(true, 360, ThemeMode.LIGHT)

    @Test fun deckShotsEn() = deckShots(false, 360)

    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    @Test fun deckShotsWideHe() = deckShots(true, 412)

    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    @Test fun deckShotsWideEn() = deckShots(false, 412)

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
        val first = height()
        whole(Tags.TASK_LABEL, "the stack at $scale")
        shot("00-task-stack-font${(scale * 10).toInt()}-en-360x640")
        next()
        assertEquals("the height never changes", first, height(), 0.5f)
        whole(Tags.TASK_LABEL, "the second card at $scale")
    }

    @Test fun largeFontStack() = largeStack(1.5f)

    @Test fun largestFontStack() = largeStack(2f)

    @Test fun fontStack13() = largeStack(1.3f)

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
