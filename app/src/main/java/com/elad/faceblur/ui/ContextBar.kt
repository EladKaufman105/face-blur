package com.elad.faceblur.ui

import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs
import androidx.compose.runtime.snapshotFlow
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.elad.faceblur.edit.EditorController
import com.elad.faceblur.i18n.t
import kotlin.math.floor
import kotlin.math.roundToInt

/** What the context bar shows: the selected thing's color and name, and what can be done with it. */
internal class ContextBarContent(
    val feature: Feature,
    val name: String,
    val actions: List<ContextAction>,
    /** A cut: the bar closes with a check mark (there is nothing to take back). */
    val cut: Boolean = false,
)

/** One thing to do with what's selected. */
internal class ContextAction(
    val label: String,
    val icon: ImageVector,
    val enabled: Boolean = true,
    val active: Boolean = false,
    val danger: Boolean = false,
    val onClick: () -> Unit,
)

/**
 * What can be done with the selected blur, subtitle or sound effect; [onProperties] opens all of
 * its settings (times, size, volume, text), in the timeline's place.
 */
internal fun contextActions(ctrl: EditorController, busy: Boolean, onProperties: () -> Unit): ContextBarContent? {
    // A cut the user tapped on the timeline: bring it back (undoable), or close the bar (the check mark).
    if (ctrl.cutBarOpen) return ContextBarContent(Feature.EDIT, t("קטע חתוך"), listOf(ContextAction(t("החזר"), EditorIcons.Undo, !busy) { ctrl.restoreCutBar() }), cut = true)
    val props = ContextAction(t("מאפיינים"), AppIcons.Tune, !busy) { ctrl.pauser(); onProperties() }
    ctrl.selectedSfx?.let {
        return ContextBarContent(Feature.SOUND, t("צליל"), listOf(
            props,
            ContextAction(t("השמע"), Icons.Filled.PlayArrow) { ctrl.playSelectedSfx() },
            ContextAction(t("העבר לכאן"), AppIcons.MoveHere) { ctrl.moveSelectedSfxHere() },
            ContextAction(t("מחק"), Icons.Filled.Delete, danger = true) { ctrl.deleteSelectedSfx() },
        ))
    }
    if (ctrl.selectedCue != null) {
        return ContextBarContent(Feature.SUBTITLES, t("כתובית"), listOf(
            props,
            ContextAction(t("ערוך טקסט"), Icons.Filled.Edit) { ctrl.pauser(); ctrl.cueEditor = true },
            ContextAction(t("פצל כאן"), EditorIcons.Cut) { ctrl.pauser(); ctrl.splitSelectedCue() },
            ContextAction(t("מזג"), AppIcons.MergeDown) { ctrl.mergeSelectedCue() },
            ContextAction(t("מחק"), Icons.Filled.Delete, danger = true) { ctrl.deleteSelectedCue() },
        ))
    }
    if (ctrl.selected != null) {
        return ContextBarContent(Feature.FACES, t("פנים"), listOf(
            props,
            ContextAction(t("פצל"), EditorIcons.Cut, !busy) { ctrl.splitSelected() },
            ContextAction(t("עקוב קדימה"), EditorIcons.TrackForward, !busy && ctrl.findFacesProgress == null) { ctrl.trackSelected(1) },
            ContextAction(t("עקוב אחורה"), EditorIcons.TrackBack, !busy && ctrl.findFacesProgress == null) { ctrl.trackSelected(-1) },
            ContextAction(t("מחק"), Icons.Filled.Delete, !busy, danger = true) { ctrl.deleteSelected() },
        ))
    }
    return null
}

/** The height the context bar takes over the timeline (with its margin). */
internal val ContextBarRoom: Dp = 72.dp

/**
 * A phone's bar for the selected clip, floating over the timeline's bottom edge: the groups stay
 * where they are, and nothing on the screen moves when something is selected.
 */
@Composable
internal fun ContextBar(ctrl: EditorController, busy: Boolean, onProperties: () -> Unit, modifier: Modifier = Modifier) {
    val content = contextActions(ctrl, busy, onProperties) ?: return
    ContextBar(content, onClose = ctrl::deselect, modifier = modifier)
}

/**
 * The width of each action in [room] for [count] of them of at least [base]: they share the room
 * when they all fit, else a whole number of them and a bit over half of the next show (so it is
 * seen that the row goes on), as the web's (`CtxActs`).
 */
internal fun contextSlot(room: Float, count: Int, base: Float): Float {
    if (count <= 0) return room
    if (count * base <= room) return room / count
    val whole = floor(room / base - PEEK).coerceAtLeast(1f)
    return room / (whole + PEEK)
}

private const val PEEK = 0.55f

@Composable
internal fun ContextBar(content: ContextBarContent, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val bg = MaterialTheme.colorScheme.surfaceContainerHigh
    Surface(
        shape = RoundedCornerShape(Radius.Panel),
        color = bg,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(start = Space.S, end = Space.XS), verticalAlignment = Alignment.CenterVertically) {
            // The clip's name in its group's color (no stripe).
            Text(
                content.name,
                style = MaterialTheme.typography.labelMedium.copy(fontSize = 13.sp),
                color = content.feature.tint,
                maxLines = 1,
                modifier = Modifier.padding(start = Space.XS, end = Space.XS),
            )
            BoxWithConstraints(Modifier.weight(1f)) {
                val count = content.actions.size
                val slot = contextSlot(maxWidth.value, count, 72f).dp
                val scroll = rememberScrollState()
                val slotPx = with(LocalDensity.current) { slot.toPx() }
                // Left alone between two buttons, the row settles on one. One watcher, not keyed on the scrolling itself: its own glide
                // is a scroll too, and would restart it. At the far end the row stays (the last button is whole there).
                LaunchedEffect(scroll, slotPx) {
                    snapshotFlow { scroll.isScrollInProgress }.collect { moving ->
                        if (moving || scroll.value >= scroll.maxValue) return@collect
                        val target = ((scroll.value / slotPx).roundToInt() * slotPx).roundToInt().coerceAtMost(scroll.maxValue)
                        if (abs(target - scroll.value) <= 1) return@collect
                        try {
                            scroll.animateScrollTo(target, tween(Motion.STATE))
                        } catch (e: CancellationException) {
                            // A finger took the row over: the watcher goes on (and stops here only if the bar is gone).
                            coroutineContext.ensureActive()
                        }
                    }
                }
                val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
                Row(
                    Modifier
                        .fillMaxWidth()
                        // The end fades while there is more that way.
                        .drawWithContent {
                            drawContent()
                            if (scroll.canScrollForward) {
                                val w = 16.dp.toPx()
                                val x = if (rtl) 0f else size.width - w
                                val colors = if (rtl) listOf(bg, Color.Transparent) else listOf(Color.Transparent, bg)
                                drawRect(Brush.horizontalGradient(colors, startX = x, endX = x + w), Offset(x, 0f), Size(w, size.height))
                            }
                        }
                        .horizontalScroll(scroll),
                ) {
                    for (a in content.actions) ActionButton(a, content.feature, Modifier.width(slot))
                }
            }
            IconButton(onClick = onClose, modifier = Modifier.testTag(Tags.DESELECT)) {
                if (content.cut) Icon(Icons.Filled.Check, t("סיום")) else Icon(Icons.Filled.Close, t("סגור"))
            }
        }
    }
}

@Composable
private fun ActionButton(a: ContextAction, feature: Feature, modifier: Modifier) {
    val alpha = if (a.enabled) 1f else 0.38f
    val color = when {
        a.danger -> MaterialTheme.colorScheme.error
        a.active -> feature.tint
        else -> MaterialTheme.colorScheme.onSurface
    }.copy(alpha = alpha)
    val pill by animateColorAsState(if (a.active) feature.tint.copy(alpha = 0.14f) else Color.Transparent, tween(Motion.STATE), label = "action")
    Column(
        modifier
            .clip(RoundedCornerShape(Radius.Card))
            .background(pill)
            .clickable(enabled = a.enabled, role = Role.Button, onClick = a.onClick)
            .heightIn(min = 56.dp)
            .padding(vertical = Space.XS, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(a.icon, null, tint = color, modifier = Modifier.size(20.dp))
        Text(a.label, style = MaterialTheme.typography.labelMedium.copy(fontSize = 13.sp), color = color, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}
