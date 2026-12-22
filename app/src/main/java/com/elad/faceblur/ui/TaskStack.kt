package com.elad.faceblur.ui

import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.layout.Spacer
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.elad.faceblur.edit.EditorTask
import com.elad.faceblur.edit.TaskGroup
import com.elad.faceblur.edit.TaskKind
import com.elad.faceblur.edit.TaskStop
import com.elad.faceblur.edit.taskPercent
import com.elad.faceblur.edit.taskSaid
import com.elad.faceblur.i18n.t
import kotlin.math.abs
import kotlin.math.max

// The strip of the background tasks under the video (as the web's TaskLine and TaskStack): one line, 48 dp, whatever runs.
// One task: its icon, the big percent, what it does and Cancel. Several: stacked cards in the same line, one in front.

/** The height of one card: the strip's, which never changes with the number of tasks. */
private val CARD_H = 48.dp

/** The dots' column at the stack's end (a touch target). */
private val PAGER_W = 44.dp

/** How far a finger moves before it is a swipe between the cards. */
private val SWIPE = 24.dp

/** The most tasks shown as dots; more are counted in numbers. */
private const val MAX_DOTS = 6

internal val TaskGroup.feature: Feature
    get() = when (this) {
        TaskGroup.FACES -> Feature.FACES
        TaskGroup.SUBS -> Feature.SUBTITLES
        TaskGroup.SOUND -> Feature.SOUND
        TaskGroup.PICTURE -> Feature.BACKGROUND
        TaskGroup.EDIT -> Feature.EDIT
    }

/** The strip's small text: 13, the smallest new text may be. */
private val STRIP_TEXT = 13.sp

/** The tasks, the leading one in front ([tasks] is sorted and not empty). */
@Composable
internal fun TaskStrip(tasks: List<EditorTask>, onStop: (TaskStop) -> Unit, modifier: Modifier = Modifier) {
    // The face detection alone is the strip's own "detecting" state (and keeps the status line's tags).
    val detecting = tasks.first().id == "detect"
    val shape = RoundedCornerShape(Radius.Card)
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = shape,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = Space.S, vertical = Space.XS)
            .testTag(if (detecting) Tags.STATUS_STRIP else Tags.TASK_STRIP)
            .semantics { if (detecting) stateDescription = "detecting" },
    ) {
        if (tasks.size == 1) {
            val task = tasks.first()
            Box {
                TaskLine(task, { task.stop?.let(onStop) }, Modifier.padding(start = Space.M, end = Space.S))
                Said(taskSaid(task))
            }
        } else {
            TaskStack(tasks, onStop)
        }
    }
}

/** What a screen reader is told as it changes (the visible numbers move too often to be read out). */
@Composable
private fun Said(text: String) {
    Box(Modifier.size(1.dp).testTag(Tags.TASK_SAID).semantics { contentDescription = text; liveRegion = LiveRegionMode.Polite })
}

/** From this font size on, the words take their own row under the icon, the percent and Cancel: nothing is squeezed or cut. */
private const val BIG_FONT = 1.3f

/**
 * One task as a line: the animated icon in its feature's color, the big percent (none when it has none), what it does, and Cancel.
 * At least a card high; at a large font it grows and the words wrap. [ghost]: only takes the room (see [TaskStack]): no tags, no actions.
 */
@Composable
private fun TaskLine(task: EditorTask, onCancel: () -> Unit, modifier: Modifier = Modifier, ghost: Boolean = false) {
    val scheme = MaterialTheme.colorScheme
    val text = MaterialTheme.typography.labelLarge.copy(fontSize = STRIP_TEXT)
    val big = LocalDensity.current.fontScale >= BIG_FONT
    fun Modifier.tag(tag: String) = if (ghost) this else testTag(tag)
    val icon: @Composable () -> Unit = {
        if (ghost) Spacer(Modifier.size(24.dp)) else TaskIcon(task.kind, task.kind.group.feature.tint, Modifier.testTag(Tags.taskIcon(task.kind.name)))
    }
    val percent: @Composable () -> Unit = {
        taskPercent(task.progress)?.let {
            Text(ltr("$it%"), style = AppType.Title.tnum(), fontWeight = FontWeight.Bold, color = scheme.onSurface, maxLines = 1)
        }
    }
    val label: @Composable (Modifier) -> Unit = {
        Text(task.label, style = text, fontWeight = FontWeight.Bold, color = scheme.onSurface, modifier = it.tag(Tags.TASK_LABEL))
    }
    val hint: @Composable (Modifier, Int) -> Unit = { m, lines ->
        task.hint?.let { Text(it, style = text.tnum(), color = scheme.onSurfaceVariant, maxLines = lines, overflow = TextOverflow.Ellipsis, modifier = m.tag(Tags.TASK_HINT)) }
    }
    val cancel: @Composable () -> Unit = {
        if (task.stop != null) {
            Box(
                Modifier
                    .heightIn(min = CARD_H)
                    .widthIn(min = 44.dp)
                    .clip(RoundedCornerShape(Radius.Control))
                    .then(if (ghost) Modifier else Modifier.clickable(role = Role.Button, onClick = onCancel))
                    .padding(horizontal = Space.XS)
                    .tag(if (task.id == "detect") Tags.STATUS_FIX else Tags.TASK_CANCEL),
                contentAlignment = Alignment.Center,
            ) {
                Text(t("ביטול"), style = text, fontWeight = FontWeight.Bold, color = scheme.onSurface, textDecoration = TextDecoration.Underline, maxLines = 1)
            }
        }
    }
    if (big) {
        Column(modifier.fillMaxWidth().heightIn(min = CARD_H).padding(bottom = Space.XS), verticalArrangement = Arrangement.Center) {
            Row(Modifier.fillMaxWidth().heightIn(min = CARD_H), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.S)) {
                icon()
                percent()
                Spacer(Modifier.weight(1f))
                cancel()
            }
            label(Modifier)
            hint(Modifier, 2)
        }
    } else {
        Row(
            modifier.fillMaxWidth().heightIn(min = CARD_H),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.S),
        ) {
            icon()
            percent()
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(Space.S), verticalAlignment = Alignment.CenterVertically) {
                // The label comes first; the hint takes only what is left.
                label(Modifier)
                hint(Modifier.weight(1f, fill = false), 1)
            }
            cancel()
        }
    }
}

/**
 * Several tasks at once: stacked cards in the one line. A swipe (up, down or sideways) brings the next or the previous one, as do
 * the dots, the arrow keys and TalkBack's actions; each card has its own icon, percent, label and Cancel.
 */
@Composable
private fun TaskStack(cards: List<EditorTask>, onStop: (TaskStop) -> Unit) {
    var curId by rememberSaveable { mutableStateOf(cards.first().id) }
    val i = cards.indexOfFirst { it.id == curId }.coerceAtLeast(0)
    val cur = cards[i]
    val n = cards.size
    // A face detection coming to lead (it blocks the export) is brought to the front; another change leaves the card the person looks at.
    LaunchedEffect(cards.first().id) {
        val lead = cards.first()
        if (lead.kind == TaskKind.FACES || lead.kind == TaskKind.ENGINE) curId = lead.id
    }
    fun go(to: Int) { curId = cards[to.coerceIn(0, n - 1)].id }
    fun next() { curId = cards[(i + 1) % n].id }
    fun previous() { curId = cards[(i + n - 1) % n].id }
    // A card that ended is still drawn while it slides out.
    val seen = remember { HashMap<String, EditorTask>() }
    for (c in cards) seen[c.id] = c
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val now = rememberUpdatedState(Triple(i, n, rtl))
    val move = rememberUpdatedState<(Int) -> Unit> { go(it) }
    val drag = remember { mutableFloatStateOf(0f) }
    val reduced = reducedMotion()
    val position = t("משימה %d מתוך %d").format(i + 1, n)
    var focused by remember { mutableStateOf(false) }
    val outline = MaterialTheme.colorScheme.onSurface
    // One box as high as the tallest card (a card high, more at a large font), so a swipe never changes the strip's height.
    Box(
        Modifier
            .fillMaxWidth()
            .testTag(Tags.TASK_STACK)
            .onKeyEvent {
                if (it.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (it.key) {
                    Key.DirectionDown, if (rtl) Key.DirectionLeft else Key.DirectionRight -> go(i + 1)
                    Key.DirectionUp, if (rtl) Key.DirectionRight else Key.DirectionLeft -> go(i - 1)
                    Key.MoveHome -> go(0)
                    Key.MoveEnd -> go(n - 1)
                    else -> return@onKeyEvent false
                }
                true
            }
            .onFocusChanged { focused = it.isFocused }
            .then(if (focused) Modifier.border(2.dp, outline, RoundedCornerShape(Radius.Card)) else Modifier)
            .focusable()
            .semantics {
                contentDescription = t("משימות ברקע")
                stateDescription = position
                customActions = listOf(
                    CustomAccessibilityAction(t("המשימה הבאה (%d מתוך %d)").format(i + 1, n)) { next(); true },
                    CustomAccessibilityAction(t("המשימה הקודמת (%d מתוך %d)").format(i + 1, n)) { previous(); true },
                )
            },
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .padding(end = PAGER_W)
                .clipToBounds()
                .testTag(Tags.TASK_VIEW)
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        var dx = 0f
                        var dy = 0f
                        var dragging = false
                        var released = false
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            // Someone else took the gesture (a scroll around the strip, or the tap on Cancel): no swipe.
                            if (change.isConsumed) break
                            dx = change.position.x - down.position.x
                            dy = change.position.y - down.position.y
                            if (!dragging && max(abs(dx), abs(dy)) > viewConfiguration.touchSlop) dragging = true
                            if (dragging) {
                                change.consume()
                                val (at, count, _) = now.value
                                // The card follows the finger, and resists where there is no card to go to.
                                val edge = (dy < 0 && at == count - 1) || (dy > 0 && at == 0)
                                val h = CARD_H.toPx()
                                drag.floatValue = if (abs(dy) >= abs(dx)) dy.coerceIn(-h, h) * (if (edge) 0.25f else 1f) else 0f
                            }
                            if (!change.pressed) { released = true; break }
                        }
                        drag.floatValue = 0f
                        val vertical = abs(dy) >= abs(dx)
                        val d = if (vertical) dy else dx
                        if (dragging && released && abs(d) >= SWIPE.toPx()) {
                            val (at, _, mirrored) = now.value
                            // Up (or toward the line's start sideways) is the next card, as a stack of pages.
                            val forward = if (vertical) d < 0 else if (mirrored) d > 0 else d < 0
                            move.value(if (forward) at + 1 else at - 1)
                        }
                    }
                },
        ) {
            // (Unseen: they only give the box its height.)
            for (c in cards) TaskLine(c, {}, Modifier.padding(start = Space.M).alpha(0f).clearAndSetSemantics {}, ghost = true)
            AnimatedContent(
                cur.id,
                transitionSpec = {
                    val forward = cards.indexOfFirst { it.id == targetState } > cards.indexOfFirst { it.id == initialState }
                    val ms = if (reduced) 0 else 220
                    (slideInVertically(tween(ms)) { if (forward) it else -it } + fadeIn(tween(ms))) togetherWith
                        (slideOutVertically(tween(ms)) { if (forward) -it else it } + fadeOut(tween(ms / 2)))
                },
                modifier = Modifier.matchParentSize().graphicsLayer { translationY = drag.floatValue },
                label = "task",
            ) { id ->
                val card = cards.firstOrNull { it.id == id } ?: seen[id]
                if (card != null) {
                    // The card going out says nothing and stops nothing.
                    TaskLine(
                        card,
                        { if (id == cur.id) card.stop?.let(onStop) },
                        Modifier.padding(start = Space.M).then(if (id == cur.id) Modifier else Modifier.clearAndSetSemantics {}),
                    )
                }
            }
            Said(taskSaid(cur))
        }
        Box(Modifier.matchParentSize()) {
        Box(
            Modifier
                .align(Alignment.CenterEnd)
                .width(PAGER_W)
                .fillMaxHeight()
                .clip(RoundedCornerShape(Radius.Card))
                .clickable(role = Role.Button) { next() }
                .testTag(Tags.TASK_PAGER)
                .semantics { contentDescription = t("המשימה הבאה (%d מתוך %d)").format(i + 1, n) },
            contentAlignment = Alignment.Center,
        ) {
            val tint = cur.kind.group.feature.tint
            if (n <= MAX_DOTS) {
                Column(verticalArrangement = Arrangement.spacedBy(Space.XS)) {
                    for (k in 0 until n) {
                        val on = k == i
                        Box(
                            Modifier
                                .size(6.dp)
                                .graphicsLayer { if (on) { scaleX = 1.35f; scaleY = 1.35f } }
                                .clip(CircleShape)
                                .background(if (on) tint else tint.copy(alpha = 0.35f)),
                        )
                    }
                }
            } else {
                Text(ltr("${i + 1}/$n"), style = MaterialTheme.typography.labelMedium.tnum(), fontWeight = FontWeight.Bold, color = tint)
            }
        }
        }
    }
}

/** True where the strip under the video shows the tasks: the panels only point to it. */
internal val LocalTaskStrip = androidx.compose.runtime.staticCompositionLocalOf { false }

/** What a panel says in place of its own progress bar. */
@Composable
internal fun TaskPointer(modifier: Modifier = Modifier) {
    Text(
        t("ההתקדמות מוצגת מתחת לסרטון"),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.testTag(Tags.TASK_POINTER),
    )
}
