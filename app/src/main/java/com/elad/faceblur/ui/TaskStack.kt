package com.elad.faceblur.ui

import androidx.compose.animation.core.animate
import kotlin.math.sin
import kotlin.math.PI
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.LayoutIdParentData
import androidx.compose.ui.layout.MeasurePolicy
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.elad.faceblur.edit.EditorTask
import com.elad.faceblur.edit.TaskGroup
import com.elad.faceblur.edit.TaskKind
import com.elad.faceblur.edit.TaskStop
import com.elad.faceblur.edit.taskPercent
import com.elad.faceblur.edit.taskSaid
import com.elad.faceblur.i18n.t
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

// The strip of the background tasks under the video (as the web's TaskLine and TaskStack): one line, 48 dp, whatever runs.
// One task: its icon, the big percent, what it does and Cancel. Several: a deck of such cards, the next one's edge under the front.

/** The least height of one card. */
private val CARD_H = 48.dp

/** How much of the next card shows below the front one, and how much more of the one after it. */
private val EDGE = 6.dp
private val EDGE_2 = 4.dp

/** Each card further down the deck is this much narrower at each side. */
private val EDGE_INSET = Space.S

/** How much of the card's height it has to go before letting go sends it away. */
private const val FAR = 0.4f

/**
 * The room between the card that leaves and the one that arrives: a card's way is its height and this. Shrunk as they are, they
 * show 8 dp between them at the most.
 */
internal val DECK_GAP = 5.5.dp

/** How much smaller two moving cards get, half way. */
private const val SHRINK = 0.05f

/** Past a card's way the finger moves the arriving card no more than this (never more than the gap between cards). */
private val RUBBER = 5.5.dp

/** A moving card goes out of sight just past the strip: this far above it, and under the edges. */
private val CUT = 4.dp

/** ... fading over this much, so that its words are not cut in a hard line. */
private val FADE_EDGE = 8.dp

/** Over this much of the way the edges of the cards underneath make way for the moving ones, and come back: not more than an edge shows, so the room between two moving cards never has one in it. */
private val EDGES_GO = EDGE

/** The spring a card settles with: critically damped (no overshoot), there in about 300 ms. */
private const val SETTLE = 600f

/** With motion reduced a card does not slide: the new one fades in over this long (ms). */
private const val FADE_MS = 150

/** A card's soft shadow. */
private val SHADOW = 3.dp

/** A release this fast (a second) sends the card away however short the drag. */
private val FLING = 400.dp

/** An offset under this (px) is a card at rest: it looks still, so it takes a tap and a swipe either way. */
private const val REST = 1f

/** A spring back ends once it is this close (px). */
private const val SETTLED = 0.5f

/** What the card underneath says, for the tests (no screen reader reads it). */
internal val TaskCardText = SemanticsPropertyKey<String>("TaskCardText")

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

/** Its line: two of them, or one under the percent, fit a card. */
private val STRIP_LINE = 18.sp

/** The tasks, the leading one in front ([tasks] is sorted and not empty). */
@Composable
internal fun TaskStrip(tasks: List<EditorTask>, onStop: (TaskStop) -> Unit, modifier: Modifier = Modifier) {
    // The face detection alone is the strip's own "detecting" state (and keeps the status line's tags).
    val detecting = tasks.first().id == "detect"
    val outer = modifier
        .fillMaxWidth()
        .padding(horizontal = Space.S, vertical = Space.XS)
        .testTag(if (detecting) Tags.STATUS_STRIP else Tags.TASK_STRIP)
        .semantics { if (detecting) stateDescription = "detecting" }
    if (tasks.size == 1) {
        val task = tasks.first()
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = RoundedCornerShape(Radius.Card),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = outer,
        ) {
            Box {
                TaskLine(task, { task.stop?.let(onStop) }, Modifier.padding(start = Space.M, end = Space.S))
                Said(taskSaid(task))
            }
        }
    } else {
        Box(outer) { TaskDeck(tasks, onStop) }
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
 * The words are never cut: the hint takes a second line where both don't fit on one, and the card grows where even that is not enough
 * (a large font). [front]: the card in front, the only one with tags and a Cancel that acts. [moves]: its icon is animated.
 */
@Composable
private fun TaskLine(task: EditorTask, onCancel: () -> Unit, modifier: Modifier = Modifier, front: Boolean = true, moves: Boolean = true) {
    val scheme = MaterialTheme.colorScheme
    val text = MaterialTheme.typography.labelLarge.copy(fontSize = STRIP_TEXT, lineHeight = STRIP_LINE)
    val big = LocalDensity.current.fontScale >= BIG_FONT
    fun Modifier.tag(tag: String) = if (front) testTag(tag) else this
    val icon: @Composable () -> Unit = {
        TaskIcon(task.kind, task.kind.group.feature.tint, Modifier.tag(Tags.taskIcon(task.kind.name)), still = !moves || reducedMotion())
    }
    val percent: @Composable () -> Unit = {
        taskPercent(task.progress)?.let {
            Text(ltr("$it%"), style = AppType.Title.tnum(), fontWeight = FontWeight.Bold, color = scheme.onSurface, maxLines = 1)
        }
    }
    val label: @Composable (Modifier) -> Unit = {
        Text(task.label, style = text, fontWeight = FontWeight.Bold, color = scheme.onSurface, modifier = it.tag(Tags.TASK_LABEL))
    }
    val hint: @Composable (Modifier) -> Unit = { m ->
        task.hint?.let { Text(it, style = text.tnum(), color = scheme.onSurfaceVariant, modifier = m.tag(Tags.TASK_HINT)) }
    }
    val cancel: @Composable () -> Unit = {
        if (task.stop != null) {
            Box(
                Modifier
                    .heightIn(min = CARD_H)
                    .widthIn(min = 44.dp)
                    .clip(RoundedCornerShape(Radius.Control))
                    .then(if (front) Modifier.clickable(role = Role.Button, onClick = onCancel) else Modifier)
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
            hint(Modifier)
        }
    } else {
        Row(
            modifier.fillMaxWidth().heightIn(min = CARD_H),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.S),
        ) {
            Layout(
                content = {
                    Box(Modifier.layoutId(ICON)) { icon() }
                    Box(Modifier.layoutId(PERCENT)) { percent() }
                    label(Modifier.layoutId(LABEL))
                    hint(Modifier.layoutId(HINT))
                },
                modifier = Modifier.weight(1f),
                measurePolicy = TaskWords,
            )
            cancel()
        }
    }
}

private const val ICON = "icon"
private const val PERCENT = "percent"
private const val LABEL = "label"
private const val HINT = "hint"

/**
 * The icon, the percent, the label and its hint. One line where all fit whole. Else the hint takes its own line under them, from
 * the card's start (under the icon too), so it has the most room there is inside the same card.
 */
private object TaskWords : MeasurePolicy {
    private fun List<IntrinsicMeasurable>.part(id: String) = firstOrNull { (it.parentData as? LayoutIdParentData)?.layoutId == id }

    override fun MeasureScope.measure(measurables: List<Measurable>, constraints: Constraints): MeasureResult {
        val gap = Space.S.roundToPx()
        val width = constraints.maxWidth
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        fun find(id: String) = measurables.firstOrNull { it.layoutId == id }
        val icon = find(ICON)!!.measure(loose)
        val percent = find(PERCENT)!!.measure(loose)
        val start = icon.width + gap + if (percent.width > 0) percent.width + gap else 0
        val rest = (width - start).coerceAtLeast(0)
        val labelPart = find(LABEL)!!
        val hintPart = find(HINT)
        val oneLine = hintPart == null ||
            labelPart.maxIntrinsicWidth(Constraints.Infinity) + gap + hintPart.maxIntrinsicWidth(Constraints.Infinity) <= rest
        val label = labelPart.measure(loose.copy(maxWidth = rest))
        val hint = hintPart?.measure(loose.copy(maxWidth = if (oneLine) (rest - label.width - gap).coerceAtLeast(0) else width))
        val first = maxOf(icon.height, percent.height, label.height, if (oneLine) hint?.height ?: 0 else 0)
        val height = first + if (oneLine) 0 else hint?.height ?: 0
        return layout(width, constraints.constrainHeight(height)) {
            icon.placeRelative(0, (first - icon.height) / 2)
            percent.placeRelative(icon.width + gap, (first - percent.height) / 2)
            label.placeRelative(start, (first - label.height) / 2)
            if (oneLine) hint?.placeRelative(start + label.width + gap, (first - hint.height) / 2)
            else hint?.placeRelative(0, first)
        }
    }

    override fun IntrinsicMeasureScope.minIntrinsicHeight(measurables: List<IntrinsicMeasurable>, width: Int): Int = heightAt(measurables, width, Space.S.roundToPx())

    override fun IntrinsicMeasureScope.maxIntrinsicHeight(measurables: List<IntrinsicMeasurable>, width: Int): Int = heightAt(measurables, width, Space.S.roundToPx())

    private fun heightAt(parts: List<IntrinsicMeasurable>, width: Int, gap: Int): Int {
        val icon = parts.part(ICON)!!
        val percent = parts.part(PERCENT)!!
        val label = parts.part(LABEL)!!
        val hint = parts.part(HINT)
        val iconW = icon.maxIntrinsicWidth(Constraints.Infinity)
        val percentW = percent.maxIntrinsicWidth(Constraints.Infinity)
        val rest = (width - iconW - gap - if (percentW > 0) percentW + gap else 0).coerceAtLeast(0)
        val oneLine = hint == null ||
            label.maxIntrinsicWidth(Constraints.Infinity) + gap + hint.maxIntrinsicWidth(Constraints.Infinity) <= rest
        val first = maxOf(icon.maxIntrinsicHeight(iconW), percent.maxIntrinsicHeight(percentW), label.maxIntrinsicHeight(rest))
        return if (oneLine) first else first + (hint?.maxIntrinsicHeight(width) ?: 0)
    }
}

/**
 * Where the deck stands, up and down only, like a stack of widgets. [y] is the front card's offset; the card joined to it on the
 * side it came from ([underId]) is there before the front card has moved a pixel, so no moment is empty. A card that is sent
 * away is the back one at once: the offset is counted from the arriving card, the picture stays as it was, and every motion left
 * is that card settling at 0. So a new finger can take over wherever the cards are.
 */
private class DeckState(first: String, now: List<String>) {
    var ids by mutableStateOf(now)
    var curId by mutableStateOf(first)
    var y by mutableFloatStateOf(0f)

    /** Past a card's way: how far the arriving card gives. */
    var rub by mutableFloatStateOf(0f)
    var held by mutableStateOf(false)
    /** How far a card goes to make way for the next (px): its height and the gap. */
    var travel = 0f

    /** Reduced motion: the card that fades out over the new front one, and how much of it is left. */
    var fading by mutableStateOf<String?>(null)
    var fade by mutableFloatStateOf(0f)

    /** The card the front one came from, on the side ([leftSide]) it went to: joined to it while it settles. */
    private var left by mutableStateOf<String?>(null)
    private var leftSide = 0f

    /** Grows when the card a finger holds is taken from under it: that finger's gesture is over. */
    var gesture = 0
    private var job: Job? = null

    /** A finger is on the deck or a card is moving. */
    val busy: Boolean get() = held || y != 0f || rub != 0f || fading != null

    private fun neighbour(step: Int): String {
        val at = ids.indexOf(curId).coerceAtLeast(0)
        return ids[((at + step) % ids.size + ids.size) % ids.size]
    }

    /** The card joined to the front one: below it (the next) once it moved up, above it (the previous) once it moved down. */
    fun underId(): String {
        val side = sign(y)
        return left?.takeIf { side == leftSide && it in ids && it != curId } ?: neighbour(if (y > 0f) -1 else 1)
    }

    /** Where the middle of the card [id] is from where the front one rests; null when it isn't on screen. */
    fun place(id: String): Float? {
        val moving = y != 0f
        val under = if (moving) underId() else null
        val at = when (id) {
            curId -> y
            under -> y - sign(y) * travel
            else -> return null
        }
        // Past the way, only the card that has arrived gives.
        val arriving = if (!moving) curId else if (abs(y) >= travel) under else null
        return if (id == arriving) at + rub else at
    }

    /** How far down among the edges a card [place]d there is: 0 in the strip's place (or above), 1 where the next card starts. */
    fun low(place: Float, height: Float): Float =
        if (travel > height / 2) ((place - height / 2) / (travel - height / 2)).coerceIn(0f, 1f) else 0f

    /** The list of tasks changed: a front card whose task ended makes way for the card that was joined to it, else the next. */
    fun sync(now: List<String>) {
        if (now == ids) return
        if (curId !in now) {
            val old = ids
            val at = old.indexOf(curId).coerceAtLeast(0)
            val under = if (y != 0f) underId().takeIf { it in now } else null
            curId = under ?: (1 until old.size).map { old[(at + it) % old.size] }.firstOrNull { it in now } ?: now.first()
            rest()
            gesture++
        }
        ids = now
    }

    fun stop() {
        job?.cancel()
        job = null
        fading = null
    }

    private fun rest() {
        stop()
        left = null
        y = 0f
        rub = 0f
    }

    /** The finger is [to] from where the card rests. One card a gesture: past its way only the arriving card gives a little. */
    fun finger(to: Float, rubber: Float) {
        y = to.coerceIn(-travel, travel)
        val over = abs(to) - travel
        rub = if (over > 0f) sign(to) * rubber * (1f - 1f / (over / (2 * rubber) + 1f)) else 0f
    }

    /** [to] is the front card from now on; [offset] is where it is, so that nothing on screen moves. */
    private fun turn(to: String, offset: Float) {
        left = curId
        leftSide = sign(offset)
        curId = to
        y = offset
    }

    /** The front card goes home from where it is, on a soft spring that does not pass it, keeping the finger's [velocity]. */
    private fun settle(scope: CoroutineScope, velocity: Float) {
        stop()
        val most = sqrt(SETTLE) * abs(y)
        val v = if (-sign(y) * velocity > most) -sign(y) * most else velocity
        job = scope.launch {
            if (rub != 0f) launch { animate(rub, 0f, animationSpec = spring(1f, SETTLE, SETTLED)) { value, _ -> rub = value } }
            if (y != 0f) animate(y, 0f, v, spring(1f, SETTLE, SETTLED)) { value, _ -> y = value }
            left = null
        }
    }

    /** Reduced motion: [to] is in front at once, the card before it fading away over it. Nothing slides. */
    private fun crossfade(scope: CoroutineScope, to: String) {
        val from = curId
        rest()
        curId = to
        fade = 1f
        fading = from
        job = scope.launch {
            val start = withFrameMillis { it }
            while (fade > 0f) withFrameMillis { fade = (1f - (it - start).toFloat() / FADE_MS).coerceAtLeast(0f) }
            fading = null
        }
    }

    /** [to] takes the front, arriving from below ([forward]) or from above (the keys, TalkBack, a task that comes to lead). */
    fun go(to: String, forward: Boolean, scope: CoroutineScope, still: Boolean) {
        rest()
        if (to == curId) return
        if (still || travel <= 0f) {
            crossfade(scope, to)
            return
        }
        turn(to, if (forward) travel else -travel)
        settle(scope, 0f)
    }

    fun next(scope: CoroutineScope, still: Boolean) = go(neighbour(1), true, scope, still)

    fun previous(scope: CoroutineScope, still: Boolean) = go(neighbour(-1), false, scope, still)

    /**
     * The finger let go at [velocity] (down is positive): past [FAR] of the card, or flung on, the card leaves; else it springs
     * back. [sends] is false when the gesture was taken away (the system, a scroll): it only springs back.
     */
    fun release(velocity: Float, fling: Float, sends: Boolean, scope: CoroutineScope, still: Boolean) {
        val side = sign(y)
        val onward = velocity * side
        if (sends && y != 0f && (onward > fling || (abs(y) > travel * FAR && onward > -fling))) {
            val to = underId()
            if (still) {
                crossfade(scope, to)
                return
            }
            turn(to, y - side * travel)
        } else if (still) {
            rest()
            return
        }
        settle(scope, velocity)
    }
}

/**
 * Several tasks at once: a deck. The front card is as wide as the strip; the next one really lies under it, a slim edge of it
 * showing below (two edges from three tasks on). Every card is a whole one: its own surface, outline, corners and soft shadow.
 * Up and down only: the front card and the one that follows it move with the finger, a little apart and a little smaller on the
 * way (up brings the next from below, where its edge showed, down the previous from above), round and round. A sideways drag is not the
 * deck's. The up and down arrow keys and TalkBack's actions do the same.
 */
@Composable
private fun TaskDeck(cards: List<EditorTask>, onStop: (TaskStop) -> Unit) {
    val ids = cards.map { it.id }
    var saved by rememberSaveable { mutableStateOf(ids.first()) }
    val deck = remember { DeckState(saved.takeIf { it in ids } ?: ids.first(), ids) }
    deck.sync(ids)
    SideEffect { saved = deck.curId }
    val scope = rememberCoroutineScope()
    val still = rememberUpdatedState(reducedMotion())
    val n = cards.size
    val i = cards.indexOfFirst { it.id == deck.curId }.coerceAtLeast(0)
    val cur = cards[i]
    // A face detection coming to lead (it blocks the export) is brought to the front, but never from under a finger or a moving card;
    // another change of the lead leaves the card the person looks at.
    var lead by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(cards.first().id) {
        val first = cards.first()
        if (first.kind == TaskKind.FACES || first.kind == TaskKind.ENGINE) lead = first.id
    }
    val busy by remember { derivedStateOf { deck.busy } }
    LaunchedEffect(lead, busy) {
        val to = lead ?: return@LaunchedEffect
        if (!deck.busy) {
            lead = null
            if (to in deck.ids) deck.go(to, true, scope, still.value)
        }
    }
    val under by remember { derivedStateOf { deck.underId() } }
    val position = t("משימה %d מתוך %d").format(i + 1, n)
    var focused by remember { mutableStateOf(false) }
    // The front card while something in it (its Cancel) has the keyboard's focus. That goes with the card when another comes to
    // the front, so the deck takes it.
    var focusedIn by remember { mutableStateOf<String?>(null) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(deck.curId) {
        if (focusedIn != null && focusedIn != deck.curId) {
            focusedIn = null
            focus.requestFocus()
        }
    }
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(Radius.Card)
    val gap = with(LocalDensity.current) { DECK_GAP.toPx() }
    val edges = min(n - 1, 2)
    val depth = if (edges == 2) EDGE + EDGE_2 else EDGE
    Box(
        Modifier
            .fillMaxWidth()
            .testTag(Tags.TASK_STACK)
            .onKeyEvent {
                if (it.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (it.key) {
                    Key.DirectionDown -> deck.next(scope, still.value)
                    Key.DirectionUp -> deck.previous(scope, still.value)
                    Key.MoveHome -> deck.go(deck.ids.first(), false, scope, still.value)
                    Key.MoveEnd -> deck.go(deck.ids.last(), true, scope, still.value)
                    else -> return@onKeyEvent false
                }
                true
            }
            .focusRequester(focus)
            .onFocusChanged {
                focused = it.isFocused
                if (it.hasFocus && !it.isFocused) focusedIn = deck.curId
                // (Gone with a change of card: noted for the effect above. Else the focus moved elsewhere.)
                else if (it.isFocused || deck.curId == focusedIn) focusedIn = null
            }
            .then(if (focused) Modifier.border(2.dp, scheme.onSurface, shape) else Modifier)
            .focusable()
            .semantics {
                contentDescription = t("משימות ברקע")
                stateDescription = position
                customActions = listOf(
                    CustomAccessibilityAction(t("המשימה הבאה (%d מתוך %d)").format(i + 1, n)) { deck.next(scope, still.value); true },
                    CustomAccessibilityAction(t("המשימה הקודמת (%d מתוך %d)").format(i + 1, n)) { deck.previous(scope, still.value); true },
                )
            },
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        // A card that is settling is caught where it is.
                        deck.stop()
                        deck.held = true
                        val gesture = deck.gesture
                        if (abs(deck.y) < REST) {
                            deck.y = 0f
                            deck.rub = 0f
                        }
                        val base = deck.y
                        // Where the drag was recognized: the card starts from there, so it does not jump by the slop.
                        var from = 0f
                        val speed = VelocityTracker().apply { addPosition(down.uptimeMillis, down.position) }
                        var dragging = false
                        var released = false
                        try {
                            while (true) {
                                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                // Someone else took the gesture (a scroll, the tap on Cancel), or the card is gone.
                                if (change.isConsumed || deck.gesture != gesture) break
                                speed.addPosition(change.uptimeMillis, change.position)
                                val d = change.position - down.position
                                val slop = viewConfiguration.touchSlop
                                if (!dragging && max(abs(d.x), abs(d.y)) > slop) {
                                    // Sideways is not the deck's: left to whoever wants it.
                                    if (abs(d.x) > abs(d.y)) break
                                    dragging = true
                                    from = d.y.coerceIn(-slop, slop)
                                }
                                if (dragging) {
                                    change.consume()
                                    deck.finger(base + d.y - from, RUBBER.toPx())
                                }
                                if (!change.pressed) { released = true; break }
                            }
                        } finally {
                            deck.held = false
                            if (deck.gesture == gesture && (deck.y != 0f || deck.rub != 0f)) {
                                deck.release(
                                    velocity = if (dragging) speed.calculateVelocity().y else 0f,
                                    fling = FLING.toPx(),
                                    sends = released,
                                    scope = scope,
                                    still = still.value,
                                )
                            }
                        }
                    }
                },
        ) {
            // The edges of the cards further down, the deepest first: they make way while cards move over them.
            for (k in edges downTo 1) {
                val drop = if (k == 2) EDGE + EDGE_2 else EDGE
                Box(
                    Modifier
                        .matchParentSize()
                        .padding(start = EDGE_INSET * k, end = EDGE_INSET * k, top = drop, bottom = depth - drop)
                        .graphicsLayer { alpha = 1f - (min(abs(deck.y), deck.travel - abs(deck.y)) / EDGES_GO.toPx()).coerceIn(0f, 1f) }
                        .clip(shape)
                        .background(scheme.surfaceContainer)
                        .border(1.dp, scheme.outlineVariant, shape)
                        .testTag(Tags.taskEdge(k)),
                )
            }
            // Every card lies in the same place, as high as the highest, so a change of the front one moves nothing around the deck.
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(bottom = depth)
                    .height(IntrinsicSize.Max)
                    .testTag(Tags.TASK_VIEW)
                    .onSizeChanged { deck.travel = it.height + gap }
                    .drawWithContent {
                        if (deck.y == 0f) {
                            drawContent()
                            return@drawWithContent
                        }
                        // A moving card goes out of sight just past the strip, not at its own bounds: fading, above and below.
                        val out = CUT.toPx()
                        val seen = Rect(-EDGE_INSET.toPx(), -out, size.width + EDGE_INSET.toPx(), size.height + depth.toPx())
                        val canvas = drawContext.canvas
                        canvas.saveLayer(seen, Paint())
                        canvas.clipRect(seen)
                        drawContent()
                        val part = FADE_EDGE.toPx() / seen.height
                        // (The fade comes with the way, as the edges go: a card that barely moved is as bright as one at rest.)
                        val solid = Color.Black.copy(alpha = 1f - (min(abs(deck.y), deck.travel - abs(deck.y)) / EDGES_GO.toPx()).coerceIn(0f, 1f))
                        drawRect(
                            Brush.verticalGradient(0f to solid, part to Color.Black, 1f - part to Color.Black, 1f to solid, startY = seen.top, endY = seen.bottom),
                            topLeft = seen.topLeft,
                            size = seen.size,
                            blendMode = BlendMode.DstIn,
                        )
                        canvas.restore()
                    },
            ) {
                for (card in cards) {
                    key(card.id) {
                        val front = card.id == deck.curId
                        val beneath = !front && card.id == under
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .fillMaxHeight()
                                .zIndex(if (card.id == deck.fading) 2f else if (front) 1f else 0f)
                                .graphicsLayer {
                                    val place = deck.place(card.id)
                                    if (card.id == deck.fading) {
                                        alpha = deck.fade
                                    } else if (place == null) {
                                        alpha = 0f
                                    } else {
                                        // A little smaller half way, and narrower down where the edges show.
                                        val small = 1f - SHRINK * sin(PI.toFloat() * if (deck.travel > 0f) abs(deck.y) / deck.travel else 0f)
                                        translationY = place
                                        scaleX = small * (1f - 2 * EDGE_INSET.toPx() * deck.low(place, size.height) / size.width)
                                        scaleY = small
                                    }
                                    shadowElevation = SHADOW.toPx()
                                    this.shape = shape
                                    clip = true
                                }
                                // The surface: the edge's tone where the card comes up from among them.
                                .drawBehind {
                                    val place = deck.place(card.id) ?: 0f
                                    drawRect(lerp(scheme.surfaceContainerHigh, scheme.surfaceContainer, deck.low(place, size.height)))
                                }
                                .border(1.dp, scheme.outlineVariant, shape)
                                .then(
                                    when {
                                        front -> Modifier.testTag(Tags.TASK_FRONT)
                                        beneath -> Modifier.testTag(Tags.TASK_UNDER).clearAndSetSemantics {
                                            this[TaskCardText] = listOfNotNull(card.label, card.hint).joinToString("\n")
                                        }
                                        else -> Modifier.clearAndSetSemantics {}
                                    },
                                ),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            TaskLine(
                                card,
                                // (Only the front card at rest: a drag, or a card on its way, never stops a task.)
                                { if (card.id == deck.curId && abs(deck.y) < REST) card.stop?.let(onStop) },
                                Modifier.padding(start = Space.M, end = Space.S),
                                front = front,
                                moves = front || beneath,
                            )
                        }
                    }
                }
                Said(taskSaid(cur))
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
