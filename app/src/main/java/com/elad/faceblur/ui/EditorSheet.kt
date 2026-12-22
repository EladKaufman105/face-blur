package com.elad.faceblur.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawBehind
import android.content.Context
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import com.elad.faceblur.i18n.t
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// The phone editor's tool sheet: a pinned stage (top bar, video, transport, timeline, alert strip) and, under it, a tool sheet with
// three snaps (peek, half, full). The numbers are the web's (web/src/lib/sheet.ts) and docs/parity.md has them in one table; the one
// difference is that the web keeps a 4 px gap between the stage's rows and the app has none.
//
// The flag ([SheetFlag]): the beta build has the new editor on, the release has it off; Settings has a switch.

/** The three sizes of the tool sheet. */
internal enum class SheetSnap { PEEK, HALF, FULL }

/** How much of the timeline shows: today's, the open tool's lane under the ruler and the filmstrip, or the filmstrip with marks. */
internal enum class TlDensity { FULL, COMPACT, MINI }

/** The fixed sizes, in dp. */
internal object SheetSpec {
    const val TOP = 56f
    const val TRANSPORT = 48f
    /** The handle row: the grip and the Bigger / Smaller buttons, each a 44 dp touch target. */
    const val HANDLE = 44f
    const val GROUPS = 60f
    const val PEEK = 104f
    /**
     * The most the full timeline takes (the peek's): it is only as tall as its rows need ([timelineFull]: the ruler, the filmstrip, a lane for the subtitles and
     * one for the sounds where there are any, and one or two rows of blurs), so the video gets the rest. Also what the math assumes where it does not know the rows.
     */
    const val TL_FULL = 160f
    /** The full timeline's parts: the ruler and the filmstrip with their gaps, the subtitles' lane (22 and its gap 6), the sounds' lane (18 and 5), a blur row (28 and 4), the room at the foot of the rows (8) and the end (4). */
    private const val TL_HEAD = 16f + 2f + 44f
    private const val TL_SUBS_LANE = 28f
    private const val TL_SFX_LANE = 23f
    private const val TL_ROW = 32f
    private const val TL_PAD = 8f + 4f
    private fun timelineFixed(hasSubs: Boolean, hasSfx: Boolean) = TL_HEAD + (if (hasSubs) TL_SUBS_LANE else 0f) + (if (hasSfx) TL_SFX_LANE else 0f) + TL_PAD
    /** How many rows of blurs the full timeline shows: as many as there are (at least one), as many as fit whole under [TL_FULL] (the rest scroll), and never fewer than 2 where there are 2 (so the cap can be passed by up to a row). */
    fun timelineRows(hasSubs: Boolean, hasSfx: Boolean, rows: Int): Int = rows.coerceIn(1, max(2, ((TL_FULL - timelineFixed(hasSubs, hasSfx)) / TL_ROW).toInt()))
    /** The full timeline's height for what it holds: the subtitles' lane, the sounds' lane and [rows] rows of blurs. */
    fun timelineFull(hasSubs: Boolean, hasSfx: Boolean, rows: Int): Float = timelineFixed(hasSubs, hasSfx) + timelineRows(hasSubs, hasSfx, rows) * TL_ROW
    const val TL_COMPACT = 98f
    const val TL_MINI = 48f
    /** Under this height (after the keyboard) there is no half snap. */
    const val SHORT_H = 600f
    const val MARGIN = 6f
    /** An upright tablet (under 840 dp) gets the sheet and the strip no wider than this, centered. */
    const val MAX_WIDTH = 640f
    /** With the keyboard up, the sheet keeps this much (the handle and one field) as long as the strip and the video's minimum leave it. */
    const val KB_SHEET_MIN = 120f
    /** With the keyboard up the sheet keeps at least this much (the focused field), ahead of the video's keyboard minimum. */
    const val KB_SHEET_FLOOR = 56f
    /** What a strip keeps of its cap when a tall bar takes the rest: about a headline. */
    const val STRIP_FLOOR = 48f
    /** What the timeline keeps with the keyboard up while the strip says something about face blur: the strip scrolls before it takes this. */
    const val KB_TL_KEPT = 24f
    /** The most room the alert strip may take before it scrolls as a whole: with the keyboard up all but the sheet's floor; else all but the top bar, the transport and the sheet's peek. */
    fun alertMax(h: Float, kb: Boolean): Float = max(0f, if (kb) h - KB_SHEET_FLOOR else h - TOP - TRANSPORT - PEEK)
    /** The video's smallest height at the full snap, with the keyboard down. */
    fun videoMin(h: Float) = max(140f, 0.2f * h)
    /** With the keyboard up: clamp(72, 22% of what is left, 120). */
    fun videoKb(h: Float) = (0.22f * h).coerceIn(72f, 120f)
    fun timeline(d: TlDensity, full: Float = TL_FULL): Float = when (d) { TlDensity.FULL -> full; TlDensity.COMPACT -> TL_COMPACT; TlDensity.MINI -> TL_MINI }
}

/**
 * The sheet's height at each snap for a stage [h] dp high (the keyboard already out of it). [extra]: the room the stage's other parts take
 * (the alert strip, the selected clip's bar), so the snaps shrink to fit them. [tlFull]: the full timeline's height.
 */
internal class SheetLayout(
    val peek: Float, val half: Float?, val full: Float, val videoMin: Float, val fixed: Float, val tlFull: Float, val h: Float,
    /** The mini timeline's height: [SheetSpec.TL_MINI], less when the strip and the video minimum leave no more (the timeline gives way last). */
    val miniH: Float = SheetSpec.TL_MINI,
) {
    /** A timeline density's height in this layout. */
    fun timeline(d: TlDensity): Float = if (d == TlDensity.MINI) miniH else SheetSpec.timeline(d, tlFull)

    fun height(s: SheetSnap): Float = when (s) {
        SheetSnap.PEEK -> peek
        SheetSnap.HALF -> half ?: full
        SheetSnap.FULL -> full
    }

    fun snaps(): List<SheetSnap> = if (half == null) listOf(SheetSnap.PEEK, SheetSnap.FULL) else listOf(SheetSnap.PEEK, SheetSnap.HALF, SheetSnap.FULL)

    /** The snap nearest a height (the end of a drag, projected by the fling). */
    fun nearest(h: Float): SheetSnap = snaps().minByOrNull { abs(height(it) - h) } ?: SheetSnap.PEEK

    fun clamp(h: Float): Float = max(peek, min(full, h))

    /**
     * The sheet's one position: 0 at peek, 1 at half, 2 at full (with no half, peek is 0 and full 2). The sheet's height, the timeline's
     * height and with them the video's (what is left) are all read off this one number, so they move together and never apart.
     */
    fun position(s: SheetSnap): Float = when (s) {
        SheetSnap.PEEK -> 0f
        SheetSnap.HALF -> if (half == null) 2f else 1f
        SheetSnap.FULL -> 2f
    }

    /** The snap whose position is nearest [pos]. */
    fun snapAt(pos: Float): SheetSnap = snaps().minByOrNull { abs(position(it) - pos) } ?: SheetSnap.PEEK

    /** [value] of each snap, joined by straight lines over the position. */
    private fun along(pos: Float, value: (SheetSnap) -> Float): Float {
        val s = snaps()
        val p = pos.coerceIn(0f, 2f)
        for (i in 1 until s.size) {
            val a = position(s[i - 1])
            val b = position(s[i])
            if (p <= b) return value(s[i - 1]) + (value(s[i]) - value(s[i - 1])) * ((p - a) / (b - a))
        }
        return value(s.last())
    }

    /** The sheet's height at a position. */
    fun heightAt(pos: Float): Float = along(pos) { height(it) }

    /** The position of a sheet height (a finger dragging: the inverse of [heightAt]). */
    fun positionOf(h: Float): Float {
        val s = snaps()
        val c = clamp(h)
        for (i in 1 until s.size) {
            val lo = height(s[i - 1])
            val hi = height(s[i])
            if (c <= hi) return if (hi - lo < 0.001f) position(s[i]) else position(s[i - 1]) + (position(s[i]) - position(s[i - 1])) * ((c - lo) / (hi - lo))
        }
        return position(s.last())
    }

    /** The timeline's height at a position: the density of each snap, joined by straight lines (so it glides with the sheet instead of stepping). */
    fun timelineAt(pos: Float): Float = along(pos) { timeline(density(height(it), it)) }

    /**
     * The timeline's density at a snap: peek the full one, half the compact one, full the mini one. With the video left under its minimum
     * (an alert strip with several lines, a short screen) the timeline gives way to the next one down.
     */
    fun density(sheetH: Float, snap: SheetSnap): TlDensity {
        val order = when (snap) {
            SheetSnap.PEEK -> listOf(TlDensity.FULL, TlDensity.COMPACT, TlDensity.MINI)
            SheetSnap.HALF -> listOf(TlDensity.COMPACT, TlDensity.MINI)
            SheetSnap.FULL -> listOf(TlDensity.MINI)
        }
        return order.firstOrNull { h - fixed - sheetH - timeline(it) >= videoMin } ?: TlDensity.MINI
    }
}

/**
 * The strip and the sheet's peek (the groups row) win, then the video's minimum. What is left is for the sheet and the timeline; the sheet gives way first (its full snap is what
 * is left, down to its peek), then the timeline (the mini one shrinks to what remains, down to nothing). Never more than the room.
 */
internal fun sheetLayout(h: Float, extra: Float, tlFull: Float = SheetSpec.TL_FULL): SheetLayout {
    val fixed = SheetSpec.TOP + SheetSpec.TRANSPORT + extra
    // The groups row (the peek) comes before the video's minimum: the video gives way to it, so an opened alert or a capped strip never takes the sheet under its peek.
    val vmin = min(SheetSpec.videoMin(h), max(0f, h - fixed - SheetSpec.PEEK))
    val room = max(0f, h - fixed - vmin)
    val wantFull = room - SheetSpec.TL_MINI - SheetSpec.MARGIN
    val full: Float
    val miniH: Float
    if (wantFull >= SheetSpec.PEEK) {
        full = wantFull.roundToInt().toFloat()
        miniH = SheetSpec.TL_MINI
    } else {
        full = min(SheetSpec.PEEK, room)
        miniH = max(0f, min(SheetSpec.TL_MINI, room - full - SheetSpec.MARGIN))
    }
    val peek = min(SheetSpec.PEEK, full)
    val wanted = min(380f, max(260f, 0.42f * h))
    val halfRoom = room - SheetSpec.TL_COMPACT
    val half = if (h < SheetSpec.SHORT_H) null else min(wanted, halfRoom).roundToInt().toFloat()
    return SheetLayout(peek, half?.takeIf { it > peek + 24f && it < full - 24f }, full, vmin, fixed, tlFull, h, miniH)
}

/**
 * With the keyboard up: the sheet is full (its header, the groups and the transport are gone), the timeline is mini. What gives way, last to
 * first: the alert strip (it scrolls as a whole when it alone is too tall: [SheetSpec.alertMax]), the sheet's floor ([SheetSpec.KB_SHEET_FLOOR]:
 * the focused field), the video's keyboard minimum, the top bar; then what is left goes to the sheet (up to [SheetSpec.KB_SHEET_MIN], then the mini
 * timeline). [top] is the top bar's height, [videoMin] the video's.
 */
internal class KeyboardLayout(val sheet: Float, val videoMin: Float, val timeline: Float, val top: Float)

internal fun keyboardLayout(h: Float, extra: Float, keepTimeline: Boolean = false): KeyboardLayout {
    var left = max(0f, h - extra - SheetSpec.KB_SHEET_FLOOR)
    val video = min(SheetSpec.videoKb(h), left)
    left -= video
    // While the strip says something about face blur, the timeline is not what gives way: its room comes before the top bar and the sheet's own.
    val kept = if (keepTimeline) min(SheetSpec.TL_MINI, left) else 0f
    left -= kept
    // The top bar goes whole or stays whole (never a part of it).
    val top = if (left >= SheetSpec.TOP) SheetSpec.TOP else 0f
    left -= top
    val more = max(min(left, SheetSpec.KB_SHEET_MIN - SheetSpec.KB_SHEET_FLOOR), left - SheetSpec.TL_MINI)
    left -= more
    return KeyboardLayout((SheetSpec.KB_SHEET_FLOOR + more).roundToInt().toFloat(), video, if (keepTimeline) kept else min(SheetSpec.TL_MINI, left), top)
}

internal fun densityOf(s: SheetSnap): TlDensity = when (s) {
    SheetSnap.PEEK -> TlDensity.FULL
    SheetSnap.HALF -> TlDensity.COMPACT
    SheetSnap.FULL -> TlDensity.MINI
}

/** The snap a tool opens at, kept for the session (half to begin with): the one the person last chose with a tool open. */
private var keptSnap = SheetSnap.HALF

/** The sheet's snap (kept through a rotation and a recreated activity: see [rememberSheetState]); the snap a tool opens at is kept for the session. */
@Stable
internal class SheetState(initial: SheetSnap) {
    var snap by mutableStateOf(initial)
    /** The height while a finger drags the sheet, in dp (null otherwise). */
    var dragging by mutableStateOf<Float?>(null)

    /** A snap the person chose (or a tool opening): an open one is kept for the session. */
    fun set(s: SheetSnap) {
        snap = s
        if (s != SheetSnap.PEEK) keptSnap = s
    }

    /** What a tool opens at: the kept snap (only ever half or full, so every tool, the lists too, opens at half at least), and on a short screen, with no half, full. */
    fun openSnap(layout: SheetLayout?): SheetSnap {
        val base = keptSnap
        return if (base == SheetSnap.HALF && layout != null && layout.half == null) SheetSnap.FULL else base
    }

    companion object {
        /** The snap only: a drag in flight does not outlive a rotation. */
        val Saver: androidx.compose.runtime.saveable.Saver<SheetState, String> = androidx.compose.runtime.saveable.Saver(
            save = { it.snap.name },
            restore = { SheetState(SheetSnap.valueOf(it)) },
        )
    }
}

@Composable
internal fun rememberSheetState(initial: SheetSnap = SheetSnap.PEEK): SheetState =
    rememberSaveable(saver = SheetState.Saver) { SheetState(initial) }

/** True while the on-screen keyboard is up. (The editor's root already pads for it with safeDrawing: nothing here pads twice.) */
@Composable
internal fun imeVisible(): Boolean = WindowInsets.ime.getBottom(LocalDensity.current) > 0

/** True while the keyboard is up inside the tool sheet: a panel's header (its tabs and Done) is not drawn, the field has the room. */
internal val LocalSheetKeyboard = androidx.compose.runtime.staticCompositionLocalOf { false }

/** The timeline's height a notice needs to sit over it. */
private const val NOTICE_ROOM = 56f

/** True inside the phone's tool sheet: the video shows no message of its own (the alert strip says them all). */
internal val LocalSheetEditor = androidx.compose.runtime.staticCompositionLocalOf { false }

/** The timeline's lane that belongs to the open tool (the compact timeline shows only that one). */
internal enum class TlLane { BLUR, SUBS, SFX, SOUND }

/**
 * The phone editor's pinned stage and tool sheet. Top to bottom, nothing over anything: the top bar, the video (what is left, at least its
 * minimum), the transport, the timeline (three densities), what takes its own room ([stageExtra]: the selected clip's bar; [alert]: the
 * alert strip, only with an alert), the sheet (a handle row with "Bigger" and "Smaller", the five groups, then the open group's panel).
 * The groups and the sheet's body follow the reading direction; the vertical gestures and the chevrons never mirror.
 */
@Composable
internal fun PhoneSheetLayout(
    state: SheetState,
    keyboard: Boolean,
    topBar: @Composable () -> Unit,
    video: @Composable (Modifier) -> Unit,
    transport: @Composable () -> Unit,
    timeline: @Composable (TlDensity, Dp) -> Unit,
    alert: @Composable () -> Unit,
    groups: @Composable () -> Unit,
    body: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    /** The status line right under the video (with the keyboard up it gives its room, as the transport does). */
    status: @Composable () -> Unit = {},
    /** The full timeline's height now (it is taller with a subtitle or a sound lane). */
    tlFull: Dp = SheetSpec.TL_FULL.dp,
    stageExtra: @Composable () -> Unit = {},
    /** Called when the sheet comes to rest at peek (the panel it showed while closing is gone for good). */
    onRestAtPeek: () -> Unit = {},
    /** A notice that floats over the bottom and moves nothing: just above the sheet where only the timeline is there, else at the bottom edge. */
    notice: @Composable (Modifier) -> Unit = {},
    /** With the keyboard up, the strip says something about face blur: the timeline keeps its room under it. */
    keyboardKeepsTimeline: Boolean = false,
    /** The grabber's color: the open group's (unspecified: the outline). */
    gripColor: androidx.compose.ui.graphics.Color = androidx.compose.ui.graphics.Color.Unspecified,
) {
    val density = LocalDensity.current
    BoxWithConstraints(modifier.fillMaxSize().testTag("sheet.root")) {
        val h = maxHeight.value
        val extraH = remember { mutableFloatStateOf(0f) }
        // The strip's and the selected clip's bar's heights (the bar is under the strip, outside its scroll: its height comes out of the strip's cap, as on the web).
        val stripH = remember { mutableFloatStateOf(0f) }
        val barH = remember { mutableFloatStateOf(0f) }
        // The status line's (one row until it is measured, so the first frame does not jump).
        val statusH = remember { mutableFloatStateOf(SheetSpec.TRANSPORT) }
        val layout = sheetLayout(h, extraH.floatValue + statusH.floatValue, tlFull.value)
        val snapNow = if (layout.half == null && state.snap == SheetSnap.HALF) SheetSnap.FULL else state.snap
        val kb = if (keyboard) keyboardLayout(h, extraH.floatValue, keyboardKeepsTimeline) else null
        val reduced = reducedMotion()
        // ONE animated number drives the whole stage: the sheet's position (0 peek, 1 half, 2 full). The sheet's height and the timeline's are
        // read off it ([SheetLayout.heightAt], [SheetLayout.timelineAt]) and the video is what is left, so the three move together in one glide.
        // (Before, the sheet's height was animated but the timeline's height stepped at once with its density, and the animation was retargeted
        // whenever the alert strip's measured height changed; the video, the transport row and the sheet each moved on their own clock.)
        // The target is the snap's position, which does not depend on the strip's height: a strip that comes in or goes does not restart it.
        // A drag follows the finger as it is; a snap glides (not at all with reduced motion).
        val dragging = state.dragging
        val posTarget = if (dragging != null) layout.positionOf(dragging) else layout.position(snapNow)
        val pos by animateFloatAsState(posTarget, if (dragging != null || reduced) snap<Float>() else tween<Float>(Motion.PANEL), label = "sheetPos")
        // The keyboard is one more number on the same path: 0 with the sheet's snap, 1 with the keyboard's layout (kept while it goes back out).
        val kbHold = remember { arrayOfNulls<KeyboardLayout>(1) }
        if (kb != null) kbHold[0] = kb
        val kbRef = kb ?: kbHold[0]
        val kbMix by animateFloatAsState(if (kb != null) 1f else 0f, if (reduced) snap<Float>() else tween<Float>(Motion.PANEL), label = "sheetKb")
        val mix = if (kbRef == null) 0f else kbMix
        val sheetH = lerp(layout.heightAt(pos), kbRef?.sheet ?: 0f, mix)
        // With the keyboard up the timeline is the keyboard layout's at once (easing it down over the glide squeezed the alert strip for a moment); it eases only on the way out.
        val tlH = if (kb != null) kb.timeline else lerp(layout.timelineAt(pos), kbRef?.timeline ?: 0f, mix)
        // The timeline's content changes density halfway, where its height is halfway too (clipped to its box: no jump).
        val dens = if (kb != null) TlDensity.MINI else layout.snapAt(pos).let { layout.density(layout.height(it), it) }
        // The body is laid out at the height it is going to have, so it does not remeasure on every frame of the glide; the sheet reveals it.
        // With the keyboard: the sheet's height (no handle row, no groups). Without it: the taller of the snap's height and the current one, less the handle row and the groups.
        val bodyFinal = (if (kb != null) max(kb.sheet, sheetH) else (max(layout.height(snapNow), sheetH) - SheetSpec.HANDLE - SheetSpec.GROUPS)).coerceAtLeast(0f)
        val closing = snapNow == SheetSnap.PEEK && dragging == null && (pos > 0.001f || keyboard)
        // The panel that is going: its field gives up focus (and the keyboard goes), and it takes no touch.
        val focus = androidx.compose.ui.platform.LocalFocusManager.current
        // Only a focus inside the sheet's body is dropped ([FocusManager.clearFocus] is window-wide: a field outside the sheet keeps its focus).
        var bodyHasFocus by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
        androidx.compose.runtime.LaunchedEffect(closing) { if (closing && bodyHasFocus) focus.clearFocus() }
        // The sheet is at rest at peek: the panel that was closing is not needed any more (the caller drops it, so the next opening does not draw it for a frame).
        val restAtPeek = snapNow == SheetSnap.PEEK && dragging == null && pos <= 0.001f && !closing && !keyboard
        androidx.compose.runtime.LaunchedEffect(restAtPeek) { if (restAtPeek) onRestAtPeek() }
        val topNow = kb?.top ?: SheetSpec.TOP
        // The video's minimum gives way where the strip and the rest leave no more: it is never forced past what the stage has.
        val videoMin = kb?.videoMin ?: min(layout.videoMin, max(0f, h - SheetSpec.TOP - SheetSpec.TRANSPORT - tlH - extraH.floatValue - statusH.floatValue - sheetH))
        val stripMax = SheetSpec.alertMax(h, keyboard)
        val alertMaxBase = if (!keyboard || !keyboardKeepsTimeline) stripMax
            else min(stripMax, max(SheetSpec.STRIP_FLOOR, h - SheetSpec.KB_SHEET_FLOOR - SheetSpec.videoKb(h) - SheetSpec.KB_TL_KEPT))
        // (A tall bar on a short screen with the keyboard up leaves the strip a floor: its first headline.)
        val alertMaxDp = max(alertMaxBase - barH.floatValue - (if (keyboard) 0f else statusH.floatValue), min(alertMaxBase, SheetSpec.STRIP_FLOOR))

        // The notice never covers the group buttons (the sheet's header) nor a warning: at peek it lies over the timeline, above
        // the sheet and the alert strip (not at all where the timeline has no room for it); with the sheet open, over the panel's bottom edge.
        val noticeLift = when {
            snapNow != SheetSnap.PEEK -> Space.S
            // (Between the timeline and the sheet are the alert strip and the selected clip's bar: the notice stays above them.)
            tlH >= NOTICE_ROOM -> (sheetH + extraH.floatValue).dp + Space.S
            else -> null
        }
        Column(Modifier.fillMaxSize()) {
            // The top bar gives way last, whole (with the keyboard up, after the video, and only where the strip and the sheet's floor leave it no room).
            if (topNow >= SheetSpec.TOP) topBar()
            Box(Modifier.weight(1f).fillMaxWidth().heightIn(min = videoMin.dp).testTag("sheet.video")) { video(Modifier.fillMaxSize()) }
            if (!keyboard) {
                Box(Modifier.fillMaxWidth().testTag("sheet.status").onSizeChanged { statusH.floatValue = with(density) { it.height.toDp().value } }) { status() }
                Box(Modifier.testTag("sheet.transport")) { transport() }
            }
            Box(Modifier.fillMaxWidth().height(tlH.dp).clipToBounds().testTag("sheet.timeline")) { timeline(dens, tlH.dp) }
            // The alert strip: no height when it has nothing to show. A headline is never cut: where the strip alone is taller than the room it
            // may have ([alertMaxDp]: the cap less the selected clip's bar under it) it scrolls as a whole. The strip's scroll and viewport are read
            // by [AlertStrip]: an alert that comes in is brought into view there. The strip's room and the bar's are what the sheet counts.
            val stripScroll = androidx.compose.foundation.rememberScrollState()
            val strip = remember(stripScroll) { StripScroll(stripScroll) }
            Box(
                Modifier
                    .align(Alignment.CenterHorizontally)
                    .widthIn(max = SheetSpec.MAX_WIDTH.dp)
                    .fillMaxWidth()
                    .heightIn(max = alertMaxDp.dp)
                    .testTag("sheet.alert")
                    .onGloballyPositioned { strip.viewport = it }
                    .onSizeChanged { stripH.floatValue = with(density) { it.height.toDp().value }; extraH.floatValue = stripH.floatValue + barH.floatValue },
            ) {
                Column(Modifier.fillMaxWidth().verticalScroll(stripScroll)) {
                    androidx.compose.runtime.CompositionLocalProvider(LocalSheetKeyboard provides keyboard, LocalStripScroll provides strip, LocalStripCap provides alertMaxDp) {
                        alert()
                    }
                }
            }
            // The selected clip's bar: under the strip, whole (never in its scroll, where it could sit below the fold).
            Box(
                Modifier
                    .align(Alignment.CenterHorizontally)
                    .widthIn(max = SheetSpec.MAX_WIDTH.dp)
                    .fillMaxWidth()
                    .onSizeChanged { barH.floatValue = with(density) { it.height.toDp().value }; extraH.floatValue = stripH.floatValue + barH.floatValue },
            ) {
                androidx.compose.runtime.CompositionLocalProvider(LocalSheetKeyboard provides keyboard) { stageExtra() }
            }
            // The sheet: its header (the handle row and the groups) is dragged; its body only scrolls.
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = RoundedCornerShape(topStart = Radius.Sheet, topEnd = Radius.Sheet),
                modifier = Modifier.align(Alignment.CenterHorizontally).widthIn(max = SheetSpec.MAX_WIDTH.dp).fillMaxWidth().height(sheetH.dp).testTag("sheet.sheet"),
            ) {
                Column(Modifier.fillMaxSize()) {
                    val drag = rememberDraggableState { dy ->
                        // Up is bigger: a finger moving up has a negative dy.
                        val now = state.dragging ?: layout.height(snapNow)
                        state.dragging = layout.clamp(now - with(density) { dy.toDp().value })
                    }
                    Column(
                        Modifier.draggable(
                            state = drag,
                            orientation = Orientation.Vertical,
                            enabled = !keyboard,
                            onDragStopped = { velocity ->
                                // Where the sheet would stop if it went on at the speed it was let go with (180 ms ahead).
                                val now = state.dragging ?: layout.height(snapNow)
                                val ahead = -with(density) { velocity.toDp().value } * 0.18f
                                val to = layout.nearest(layout.clamp(now + ahead))
                                state.dragging = null
                                state.set(to)
                            },
                        ),
                    ) {
                        // (With the keyboard up the handle row and the panel's header give way: the field takes the sheet.)
                        if (!keyboard) HandleRow(state, layout, snapNow, keyboard, gripColor)
                        if (!keyboard) Box(Modifier.fillMaxWidth().height(SheetSpec.GROUPS.dp).testTag("sheet.groups")) { groups() }
                    }
                    // The body stays while the sheet glides down to peek (pos > 0), so closing is the reverse of opening.
                    if (snapNow != SheetSnap.PEEK || keyboard || pos > 0.001f) Box(Modifier.weight(1f).fillMaxWidth().clipToBounds().testTag("sheet.body")) {
                        Box(
                            Modifier.onFocusChanged { bodyHasFocus = it.hasFocus }.focusGroup().then(
                                if (closing) Modifier.pointerInput(Unit) {
                                    awaitPointerEventScope { while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() } }
                                } else Modifier,
                            ).then(if (closing) Modifier.clearAndSetSemantics { } else Modifier).layout { m, c ->
                                val hf = max(c.maxHeight, with(density) { bodyFinal.dp.roundToPx() })
                                val p = m.measure(c.copy(minHeight = hf, maxHeight = hf))
                                this.layout(c.maxWidth, c.maxHeight) { p.place(0, 0) }
                            },
                        ) {
                            androidx.compose.runtime.CompositionLocalProvider(LocalSheetKeyboard provides keyboard, LocalSheetClosing provides closing) { body() }
                        }
                    }
                }
            }
        }
        if (!keyboard && noticeLift != null) {
            notice(Modifier.align(Alignment.BottomCenter).widthIn(max = SheetSpec.MAX_WIDTH.dp).padding(start = Space.S, end = Space.S, bottom = noticeLift))
        }
    }
}

/** Tests set this to choose reduced motion (null: ask the system). */
internal val LocalReducedMotion = androidx.compose.runtime.staticCompositionLocalOf<Boolean?> { null }

/** True while the tool sheet glides down to peek (or sits at peek with the keyboard still up): the panel in it is the last one, only for the eye. */
internal val LocalSheetClosing = androidx.compose.runtime.staticCompositionLocalOf { false }

/** True when the system asks for no animation (the animator duration scale is 0). */
@Composable
internal fun reducedMotion(): Boolean {
    LocalReducedMotion.current?.let { return it }
    val context = androidx.compose.ui.platform.LocalContext.current
    return remember(context) {
        runCatching { android.provider.Settings.Global.getFloat(context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }.getOrDefault(false)
    }
}

/** The handle row: a grip (a tap goes between peek and the snap kept for the session) and the "Bigger" and "Smaller" buttons, all at least 44 dp. */
@Composable
private fun HandleRow(state: SheetState, layout: SheetLayout, snapNow: SheetSnap, keyboard: Boolean, gripColor: androidx.compose.ui.graphics.Color) {
    val snaps = layout.snaps()
    val step: (Int) -> Unit = { d ->
        val i = snaps.indexOf(snapNow)
        state.set(snaps[(i + d).coerceIn(0, snaps.size - 1)])
    }
    val name = when (snapNow) { SheetSnap.PEEK -> t("מכווץ"); SheetSnap.HALF -> t("חצי"); SheetSnap.FULL -> t("מלא") }
    val sizeLabel = t("גודל לוח הכלים") + ": " + name
    Box(Modifier.fillMaxWidth().height(SheetSpec.HANDLE.dp)) {
        Box(
            Modifier
                .align(Alignment.Center)
                .size(width = 140.dp, height = SheetSpec.HANDLE.dp)
                .clip(RoundedCornerShape(8.dp))
                // Up and Down change the snap, Home is peek, End is full (a keyboard, a switch device).
                .onKeyEvent { e ->
                    if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                    when (e.key) {
                        Key.DirectionUp -> { step(1); true }
                        Key.DirectionDown -> { step(-1); true }
                        Key.MoveHome -> { state.set(SheetSnap.PEEK); true }
                        Key.MoveEnd -> { state.set(SheetSnap.FULL); true }
                        else -> false
                    }
                }
                .clickable(role = Role.Button) {
                    state.set(if (snapNow == SheetSnap.PEEK) state.openSnap(layout) else SheetSnap.PEEK)
                }
                .semantics {
                    contentDescription = sizeLabel
                    stateDescription = name
                    customActions = listOf(
                        CustomAccessibilityAction(t("הרחב")) { step(1); true },
                        CustomAccessibilityAction(t("כווץ")) { step(-1); true },
                    )
                }
                .testTag("sheet.grip"),
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.size(width = 36.dp, height = 4.dp).clip(RoundedCornerShape(2.dp)).background(gripColor.takeOrElse { MaterialTheme.colorScheme.outline }))
        }
        if (!keyboard) {
            Row(Modifier.align(Alignment.CenterEnd).padding(end = Space.XS)) {
                SizeButton(Icons.Filled.KeyboardArrowDown, t("הקטן"), snapNow != SheetSnap.PEEK, Modifier.testTag("sheet.smaller")) { step(-1) }
                SizeButton(Icons.Filled.KeyboardArrowUp, t("הגדל"), snapNow != SheetSnap.FULL, Modifier.testTag("sheet.bigger")) { step(1) }
            }
        }
    }
}

@Composable
private fun SizeButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .size(44.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (enabled) 1f else 0.35f))
    }
}

/** The five groups as the sheet's header row (the same buttons as the tablet's rail and the old group bar). */
@Composable
internal fun SheetGroupRow(current: ToolGroup?, on: Set<ToolGroup>, enabled: Boolean = true, counts: Map<ToolGroup, Int> = emptyMap(), busy: Set<ToolGroup> = emptySet(), onGroup: (ToolGroup) -> Unit) {
    // A hairline between the groups and the open one's tabs, as the web's.
    val line = MaterialTheme.colorScheme.outlineVariant
    Row(
        Modifier.fillMaxSize()
            .drawBehind { if (current != null) drawLine(line, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx()) }
            .selectableGroup()
            .padding(horizontal = Space.XS),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (g in ToolGroup.entries) GroupButton(g, on = g in on, current = g == current, enabled = enabled, modifier = Modifier.weight(1f), count = counts[g] ?: 0, busy = g in busy) { onGroup(g) }
    }
}

/** Inside the phone's tool sheet: a panel's header says "Done" (it goes to peek), as on a phone's old layout, and its tabs never scroll sideways. */
internal val LocalSheetPanel = androidx.compose.runtime.staticCompositionLocalOf { false }

/**
 * The new phone editor's flag: ONIT Beta has it on, the release off; Settings has a switch ([com.elad.faceblur.prefs.AppPrefs.sheetEditor], which
 * keeps it in the same preference). The tests set it with [set].
 */
internal object SheetFlag {
    private const val KEY = "editor_sheet"

    private fun prefs(context: Context) = context.getSharedPreferences("faceblur", Context.MODE_PRIVATE)

    fun default(context: Context): Boolean = context.packageName.endsWith(".labs")

    fun enabled(context: Context): Boolean = prefs(context).let { if (it.contains(KEY)) it.getBoolean(KEY, false) else default(context) }

    fun set(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(KEY, on).apply()
    }
}
