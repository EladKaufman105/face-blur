package com.elad.faceblur.ui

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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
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
    /** The full timeline's height when it has no subtitle or sound lane (with them it is taller: see [timelineFullHeight]). */
    const val TL_FULL = 202f
    const val TL_COMPACT = 98f
    const val TL_MINI = 48f
    /** Under this height (after the keyboard) there is no half snap. */
    const val SHORT_H = 600f
    const val MARGIN = 6f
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
internal class SheetLayout(val peek: Float, val half: Float?, val full: Float, val videoMin: Float, val fixed: Float, val tlFull: Float, val h: Float) {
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
     * The timeline's density at a snap: peek the full one, half the compact one, full the mini one. With the video left under its minimum
     * (an alert strip with several lines, a short screen) the timeline gives way to the next one down.
     */
    fun density(sheetH: Float, snap: SheetSnap): TlDensity {
        val order = when (snap) {
            SheetSnap.PEEK -> listOf(TlDensity.FULL, TlDensity.COMPACT, TlDensity.MINI)
            SheetSnap.HALF -> listOf(TlDensity.COMPACT, TlDensity.MINI)
            SheetSnap.FULL -> listOf(TlDensity.MINI)
        }
        return order.firstOrNull { h - fixed - sheetH - SheetSpec.timeline(it, tlFull) >= videoMin } ?: TlDensity.MINI
    }
}

internal fun sheetLayout(h: Float, extra: Float, tlFull: Float = SheetSpec.TL_FULL): SheetLayout {
    val fixed = SheetSpec.TOP + SheetSpec.TRANSPORT + extra
    val vmin = SheetSpec.videoMin(h)
    val full = max(SheetSpec.PEEK, (h - fixed - vmin - SheetSpec.TL_MINI - SheetSpec.MARGIN).roundToInt().toFloat())
    val wanted = min(380f, max(260f, 0.42f * h))
    val room = h - fixed - vmin - SheetSpec.TL_COMPACT
    val half = if (h < SheetSpec.SHORT_H) null else min(wanted, room).roundToInt().toFloat()
    return SheetLayout(SheetSpec.PEEK, half?.takeIf { it > SheetSpec.PEEK + 24f && it < full - 24f }, full, vmin, fixed, tlFull, h)
}

/** With the keyboard up: the sheet is full, the groups and the transport are gone, the timeline is mini, the video keeps its keyboard minimum. */
internal class KeyboardLayout(val sheet: Float, val videoMin: Float)

internal fun keyboardLayout(h: Float, extra: Float): KeyboardLayout {
    val vmin = SheetSpec.videoKb(h)
    return KeyboardLayout(max(120f, (h - SheetSpec.TOP - vmin - SheetSpec.TL_MINI - extra).roundToInt().toFloat()), vmin)
}

internal fun densityOf(s: SheetSnap): TlDensity = when (s) {
    SheetSnap.PEEK -> TlDensity.FULL
    SheetSnap.HALF -> TlDensity.COMPACT
    SheetSnap.FULL -> TlDensity.MINI
}

/** The tools that are lists of things (the subtitles, the speakers, the bleep words) open at half at least. */
internal fun needsHalf(p: com.elad.faceblur.edit.EditorPanel): Boolean = p == com.elad.faceblur.edit.EditorPanel.LIST

/** The snap a tool opens at, kept for the session (half to begin with): the one the person last chose with a tool open. */
private var keptSnap = SheetSnap.HALF

/** The sheet's snap (kept through a rotation); the snap a tool opens at is kept for the session. */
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

    /** What a tool opens at: the kept snap, with a short screen's full for half, and half at least for the lists. */
    fun openSnap(layout: SheetLayout?, panel: com.elad.faceblur.edit.EditorPanel? = null): SheetSnap {
        val base = if (needsHalf(panel ?: com.elad.faceblur.edit.EditorPanel.BLUR) && keptSnap == SheetSnap.PEEK) SheetSnap.HALF else keptSnap
        return if (base == SheetSnap.HALF && layout != null && layout.half == null) SheetSnap.FULL else base
    }
}

@Composable
internal fun rememberSheetState(initial: SheetSnap = SheetSnap.PEEK): SheetState {
    val saved = rememberSaveable { mutableStateOf(initial.name) }
    val state = remember { SheetState(SheetSnap.valueOf(saved.value)) }
    saved.value = state.snap.name
    return state
}

/** True while the on-screen keyboard is up. (The editor's root already pads for it with safeDrawing: nothing here pads twice.) */
@Composable
internal fun imeVisible(): Boolean = WindowInsets.ime.getBottom(LocalDensity.current) > 0

/** One alert in the strip: a line that is always there, and what it says in full (with its buttons) when it is tapped. */
internal class AlertItem(
    val id: String,
    val line: String,
    val strong: Boolean = false,
    /** A test tag for the line (the older notices keep theirs). */
    val tag: String? = null,
    /** A button that is always in the line (Stop, Cancel, Undo): what it does is not for a tap to open first. */
    val action: Pair<String, () -> Unit>? = null,
    /** What the alert says in full; null when the line says it all. */
    val body: (@Composable () -> Unit)? = null,
)

/** The timeline's lane that belongs to the open tool (the compact timeline shows only that one). */
internal enum class TlLane { BLUR, SUBS, SFX }

/**
 * The alert strip: between the timeline and the sheet, with its own room, whatever the sheet's snap and the keyboard. Each alert is one
 * line; a tap opens it (one at a time, so the strip stays short). It never folds away and never scrolls: these are privacy alerts and
 * failures (the people background that blocks the export, the detection notices when the video is small).
 */
@Composable
internal fun AlertStrip(items: List<AlertItem>, modifier: Modifier = Modifier) {
    if (items.isEmpty()) return
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    val ids = items.joinToString { it.id }
    LaunchedEffect(ids) { if (open != null && items.none { it.id == open }) open = null }
    Column(modifier.fillMaxWidth().padding(horizontal = Space.S, vertical = Space.XS).testTag(Tags.ALERT_STRIP), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(Space.XS)) {
        for (a in items) {
            val on = open == a.id
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, if (a.strong) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth().testTag(Tags.alert(a.id)),
            ) {
                Column {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 36.dp)
                            .then(if (a.body != null) Modifier.clickable(onClickLabel = if (on) t("כווץ") else t("הרחב"), role = Role.Button) { open = if (on) null else a.id } else Modifier)
                            .padding(start = Space.M, end = if (a.action != null) Space.XS else Space.M, top = Space.XS, bottom = Space.XS),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            a.line,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Bold,
                            color = if (a.strong) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).then(if (a.tag != null) Modifier.testTag(a.tag) else Modifier),
                        )
                        a.action?.let { (label, act) -> TextButton(onClick = act) { Text(label) } }
                        if (a.body != null) {
                            Icon(
                                if (on) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                                null,
                                Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (on && a.body != null) {
                        Column(
                            Modifier.fillMaxWidth().padding(start = Space.M, end = Space.M, bottom = Space.S).testTag(Tags.alertBody(a.id)),
                            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(Space.XS),
                        ) { a.body.invoke() }
                    }
                }
            }
        }
    }
}

/**
 * The phone editor's pinned stage and tool sheet. Top to bottom, nothing over anything: the top bar, the video (what is left, at least its
 * minimum), the transport, the timeline (three densities), what takes its own room ([stageExtra]: the selected clip's bar; [alert]: the
 * alert strip, only with an alert), the sheet (a handle row with "Bigger" and "Smaller", the six groups, then the open group's panel).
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
    /** The full timeline's height now (it is taller with a subtitle or a sound lane). */
    tlFull: Dp = SheetSpec.TL_FULL.dp,
    stageExtra: @Composable () -> Unit = {},
) {
    val density = LocalDensity.current
    BoxWithConstraints(modifier.fillMaxSize().testTag("sheet.root")) {
        val h = maxHeight.value
        val extraH = remember { mutableFloatStateOf(0f) }
        val layout = sheetLayout(h, extraH.floatValue, tlFull.value)
        val snapNow = if (layout.half == null && state.snap == SheetSnap.HALF) SheetSnap.FULL else state.snap
        val kb = if (keyboard) keyboardLayout(h, extraH.floatValue) else null
        val target = when {
            kb != null -> kb.sheet
            state.dragging != null -> layout.clamp(state.dragging!!)
            else -> layout.height(snapNow)
        }
        val reduced = reducedMotion()
        // A drag follows the finger as it is; a snap glides (not at all with reduced motion).
        val sheetH by animateFloatAsState(target, if (state.dragging != null || reduced) snap<Float>() else tween<Float>(Motion.PANEL), label = "sheet")
        val dens = when {
            kb != null -> TlDensity.MINI
            state.dragging != null -> layout.density(target, layout.nearest(state.dragging!!))
            else -> layout.density(target, snapNow)
        }
        val tlH = SheetSpec.timeline(dens, layout.tlFull)
        val videoMin = kb?.videoMin ?: layout.videoMin

        Column(Modifier.fillMaxSize()) {
            topBar()
            Box(Modifier.weight(1f).fillMaxWidth().heightIn(min = videoMin.dp).testTag("sheet.video")) { video(Modifier.fillMaxSize()) }
            if (!keyboard) Box(Modifier.testTag("sheet.transport")) { transport() }
            Box(Modifier.fillMaxWidth().height(tlH.dp).clipToBounds().testTag("sheet.timeline")) { timeline(dens, tlH.dp) }
            // The selected clip's bar and the alert strip: no height when they have nothing to show.
            Column(
                Modifier.fillMaxWidth().testTag("sheet.alert").onSizeChanged { extraH.floatValue = with(density) { it.height.toDp().value } },
            ) {
                stageExtra()
                alert()
            }
            // The sheet: its header (the handle row and the groups) is dragged; its body only scrolls.
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
                tonalElevation = 3.dp,
                modifier = Modifier.fillMaxWidth().height(sheetH.dp).testTag("sheet.sheet"),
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
                        HandleRow(state, layout, snapNow, keyboard)
                        if (!keyboard) Box(Modifier.fillMaxWidth().height(SheetSpec.GROUPS.dp).testTag("sheet.groups")) { groups() }
                    }
                    if (snapNow != SheetSnap.PEEK || keyboard) Box(Modifier.weight(1f).fillMaxWidth().clipToBounds().testTag("sheet.body")) { body() }
                }
            }
        }
    }
}

/** True when the system asks for no animation (the animator duration scale is 0). */
@Composable
internal fun reducedMotion(): Boolean {
    val context = androidx.compose.ui.platform.LocalContext.current
    return remember(context) {
        runCatching { android.provider.Settings.Global.getFloat(context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }.getOrDefault(false)
    }
}

/** The handle row: a grip (a tap goes between peek and the snap kept for the session) and the "Bigger" and "Smaller" buttons, all at least 44 dp. */
@Composable
private fun HandleRow(state: SheetState, layout: SheetLayout, snapNow: SheetSnap, keyboard: Boolean) {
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
            Box(Modifier.size(width = 36.dp, height = 4.dp).clip(RoundedCornerShape(2.dp)).background(MaterialTheme.colorScheme.outline))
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

/** The six groups as the sheet's header row (the same buttons as the tablet's rail and the old group bar). */
@Composable
internal fun SheetGroupRow(current: ToolGroup?, on: Set<ToolGroup>, enabled: Boolean = true, onGroup: (ToolGroup) -> Unit) {
    Row(Modifier.fillMaxSize().padding(horizontal = Space.XS), verticalAlignment = Alignment.CenterVertically) {
        for (g in ToolGroup.entries) GroupButton(g, on = g in on, current = g == current, enabled = enabled, modifier = Modifier.weight(1f)) { onGroup(g) }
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
