package com.elad.faceblur.ui

import android.content.Context
import android.content.pm.ApplicationInfo
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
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
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.layout.onSizeChanged
import com.elad.faceblur.i18n.t
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// DEMO of the phone editor's tool sheet (option A of the layout redesign): a pinned stage (top bar, video, transport,
// timeline) and, under it, a tool sheet with three snaps (peek, half, full). Behind a flag that is off by default and
// debug-only (see [SheetFlag]). The numbers are the web's (web/src/lib/sheet.ts); the one difference is that the web
// keeps a 4 px gap between the stage's rows and the app has none.

/** The three sizes of the tool sheet. */
internal enum class SheetSnap { PEEK, HALF, FULL }

/** How much of the timeline shows: today's, the open tool's lane under the ruler and the filmstrip, or the filmstrip with marks. */
internal enum class TlDensity { FULL, COMPACT, MINI }

/** The fixed sizes, in dp. */
internal object SheetSpec {
    const val TOP = 56f
    const val TRANSPORT = 48f
    const val HANDLE = 22f
    const val GROUPS = 60f
    const val PEEK = 82f
    const val TL_FULL = 190f
    const val TL_COMPACT = 98f
    const val TL_MINI = 48f
    /** With the keyboard up the video keeps this much. */
    const val VIDEO_KB = 72f
    /** Under this height (after the keyboard) there is no half snap. */
    const val SHORT_H = 600f
    const val MARGIN = 6f
    fun videoMin(h: Float) = max(140f, 0.2f * h)
}

/** The sheet's height at each snap for a stage [h] dp high (the keyboard already out of it) and an alert strip [alert] dp high. */
internal class SheetLayout(val peek: Float, val half: Float?, val full: Float, val videoMin: Float) {
    fun height(s: SheetSnap): Float = when (s) {
        SheetSnap.PEEK -> peek
        SheetSnap.HALF -> half ?: full
        SheetSnap.FULL -> full
    }

    fun snaps(): List<SheetSnap> = if (half == null) listOf(SheetSnap.PEEK, SheetSnap.FULL) else listOf(SheetSnap.PEEK, SheetSnap.HALF, SheetSnap.FULL)

    /** The snap nearest a height (the end of a drag, projected by the fling). */
    fun nearest(h: Float): SheetSnap = snaps().minByOrNull { abs(height(it) - h) } ?: SheetSnap.PEEK

    fun clamp(h: Float): Float = max(peek, min(full, h))
}

internal fun sheetLayout(h: Float, alert: Float): SheetLayout {
    val vmin = SheetSpec.videoMin(h)
    val fixed = SheetSpec.TOP + SheetSpec.TRANSPORT + alert
    val full = max(SheetSpec.PEEK, (h - fixed - vmin - SheetSpec.TL_MINI - SheetSpec.MARGIN).roundToInt().toFloat())
    val wanted = min(380f, max(260f, 0.42f * h))
    val room = h - fixed - vmin - SheetSpec.TL_COMPACT
    val half = if (h < SheetSpec.SHORT_H) null else min(wanted, room).roundToInt().toFloat()
    return SheetLayout(SheetSpec.PEEK, half?.takeIf { it > SheetSpec.PEEK + 24f && it < full - 24f }, full, vmin)
}

/** With the keyboard up: the sheet is full, the groups and the transport are gone, the timeline is mini, the video keeps 72. */
internal fun keyboardSheet(h: Float, alert: Float): Float =
    max(120f, (h - SheetSpec.TOP - SheetSpec.VIDEO_KB - SheetSpec.TL_MINI - alert).roundToInt().toFloat())

internal fun densityOf(s: SheetSnap): TlDensity = when (s) {
    SheetSnap.PEEK -> TlDensity.FULL
    SheetSnap.HALF -> TlDensity.COMPACT
    SheetSnap.FULL -> TlDensity.MINI
}

/** The sheet's snap, kept for the session (a rotation too). */
@Stable
internal class SheetState(initial: SheetSnap) {
    var snap by mutableStateOf(initial)
    /** Where the sheet was last open (the handle's tap goes back to it). */
    var lastOpen by mutableStateOf(SheetSnap.HALF)
    /** The height while a finger drags the sheet, in dp (null otherwise). */
    var dragging by mutableStateOf<Float?>(null)

    fun set(s: SheetSnap) {
        snap = s
        if (s != SheetSnap.PEEK) lastOpen = s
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

/**
 * The phone editor's pinned stage and tool sheet. Top to bottom, nothing over anything: the top bar, the video (what is
 * left, at least its minimum), the transport, the timeline (three densities), the alert strip (only with an alert), the
 * sheet (a handle row with "Bigger" and "Smaller", the six groups, then the open group's panel).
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
) {
    val density = LocalDensity.current
    BoxWithConstraints(modifier.fillMaxSize().testTag("sheet.root")) {
        val h = maxHeight.value
        val alertH = remember { mutableFloatStateOf(0f) }
        val layout = sheetLayout(h, alertH.floatValue)
        val snapNow = if (layout.half == null && state.snap == SheetSnap.HALF) SheetSnap.FULL else state.snap
        val target = when {
            keyboard -> keyboardSheet(h, alertH.floatValue)
            state.dragging != null -> layout.clamp(state.dragging!!)
            else -> layout.height(snapNow)
        }
        // A drag follows the finger as it is; a snap glides.
        val sheetH by animateFloatAsState(target, if (state.dragging != null) snap<Float>() else tween<Float>(Motion.PANEL), label = "sheet")
        val dens = when {
            keyboard -> TlDensity.MINI
            state.dragging != null -> densityOf(layout.nearest(state.dragging!!))
            else -> densityOf(snapNow)
        }
        val tlH = when (dens) { TlDensity.FULL -> SheetSpec.TL_FULL; TlDensity.COMPACT -> SheetSpec.TL_COMPACT; TlDensity.MINI -> SheetSpec.TL_MINI }
        val videoMin = if (keyboard) SheetSpec.VIDEO_KB else layout.videoMin

        Column(Modifier.fillMaxSize()) {
            topBar()
            Box(Modifier.weight(1f).fillMaxWidth().heightIn(min = videoMin.dp).testTag("sheet.video")) { video(Modifier.fillMaxSize()) }
            if (!keyboard) Box(Modifier.testTag("sheet.transport")) { transport() }
            Box(Modifier.fillMaxWidth().height(tlH.dp).clipToBounds().testTag("sheet.timeline")) { timeline(dens, tlH.dp) }
            Box(
                Modifier.fillMaxWidth().testTag("sheet.alert").onSizeChanged { alertH.floatValue = with(density) { it.height.toDp().value } },
            ) { alert() }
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

/** The handle row: a grip (a tap goes between peek and the last open size) and the "Bigger" and "Smaller" buttons. */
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
                .size(width = 120.dp, height = SheetSpec.HANDLE.dp)
                .clip(RoundedCornerShape(8.dp))
                .clickable(role = Role.Button) {
                    state.set(if (snapNow == SheetSnap.PEEK) (if (state.lastOpen == SheetSnap.HALF && layout.half == null) SheetSnap.FULL else state.lastOpen) else SheetSnap.PEEK)
                }
                .semantics {
                    contentDescription = sizeLabel
                    stateDescription = name
                    customActions = listOf(
                        CustomAccessibilityAction(t("הגדל")) { step(1); true },
                        CustomAccessibilityAction(t("הקטן")) { step(-1); true },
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
            .size(width = 34.dp, height = SheetSpec.HANDLE.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (enabled) 1f else 0.35f))
    }
}

/** The six groups as the sheet's header row (the same buttons as the tablet's rail and the old group bar). */
@Composable
internal fun SheetGroupRow(current: ToolGroup?, on: Set<ToolGroup>, enabled: Boolean = true, onGroup: (ToolGroup) -> Unit) {
    Row(Modifier.fillMaxSize().padding(horizontal = Space.XS), verticalAlignment = Alignment.CenterVertically) {
        for (g in ToolGroup.entries) GroupButton(g, on = g in on, current = g == current, enabled = enabled, modifier = Modifier.weight(1f)) { onGroup(g) }
    }
}

/**
 * The demo's flag: debuggable builds only, and only with a file `files/sheet.flag` in the app's data
 * (`adb shell run-as com.elad.faceblur touch files/sheet.flag`; remove it to turn the demo off).
 */
internal object SheetFlag {
    fun enabled(context: Context): Boolean =
        (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0 && File(context.filesDir, "sheet.flag").exists()
}
