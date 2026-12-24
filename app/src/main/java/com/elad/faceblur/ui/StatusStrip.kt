package com.elad.faceblur.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.IconButton
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.elad.faceblur.edit.BlurStatus
import com.elad.faceblur.edit.EditorTask
import com.elad.faceblur.edit.TaskStop
import com.elad.faceblur.edit.detectionTask
import com.elad.faceblur.edit.sortedTasks
import com.elad.faceblur.edit.StripFix
import com.elad.faceblur.edit.detectingText
import com.elad.faceblur.i18n.t
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign

/**
 * What stands right under the video: every background task in one strip ([TaskStrip]; a face detection leads it) and the line that
 * says what face blur is doing ([StatusLine]). A warning is never hidden by a task; "off" and "protected" make way for one.
 */
@Composable
internal fun StatusStrip(
    status: BlurStatus,
    onFix: (StripFix) -> Unit,
    modifier: Modifier = Modifier,
    tasks: List<EditorTask> = emptyList(),
    onStop: (TaskStop) -> Unit = { if (it == TaskStop.DETECTION) onFix(StripFix.STOP) },
    /** The line's own words are said elsewhere (see saidByTheNotices): only the tasks show. */
    hideStatus: Boolean = false,
    /** The "protected" line was thrown away (see [BlurFacts.okDone]): no other state is ever hidden by it. */
    okDone: Boolean = false,
) {
    val detect = status as? BlurStatus.Detecting
    val all = if (detect != null && tasks.none { it.id == "detect" }) {
        sortedTasks(tasks + detectionTask(if (detect.preparing) 0f else detect.progress))
    } else {
        tasks
    }
    val line = !hideStatus && detect == null && !(all.isNotEmpty() && (status == BlurStatus.Off || status is BlurStatus.Ok)) &&
        !(okDone && status is BlurStatus.Ok)
    Column(modifier) {
        if (all.isNotEmpty()) TaskStrip(all, onStop)
        if (line) StatusLine(status, onFix, okDone)
    }
}

/**
 * One line right under the video, never over it: what face blur is doing now, one state at a time, with at most one button.
 * (As the web app's `StatusStrip`.) The text wraps and is never cut.
 */
@Composable
private fun StatusLine(status: BlurStatus, onFix: (StripFix) -> Unit, okDone: Boolean, modifier: Modifier = Modifier) {
    // What can be thrown away: "protected", and a notice with a close button (which the throw does the same as).
    val away = when {
        status is BlurStatus.Ok -> StripFix.CLOSE_OK
        status is BlurStatus.Check && status.closable -> StripFix.CLOSE_CHECK
        else -> null
    }
    val swipe = swipeAway(
        key = away?.let { "$it ${(status as? BlurStatus.Check)?.let { c -> "${c.fix} ${c.places}" }}" },
        folds = status is BlurStatus.Ok || okDone,
        onGone = { away?.let(onFix) },
    )
    val scheme = MaterialTheme.colorScheme
    val (text, action, fix) = when (status) {
        BlurStatus.Off -> Triple(t("טשטוש כבוי"), t("הפעל"), StripFix.DETECT)
        is BlurStatus.Detecting -> Triple(detectingText(status), t("ביטול"), StripFix.STOP)
        is BlurStatus.Ok -> Triple(t("מוגן: %d מתוך %d פנים מטושטשות").format(status.blurred, status.total), null, null)
        is BlurStatus.Check -> Triple(status.text, status.action, status.fix)
        is BlurStatus.Blocked -> Triple(status.text, status.action, status.fix)
    }
    val tint = when (status) {
        is BlurStatus.Ok -> Feature.FACES.tint
        is BlurStatus.Check -> scheme.warn
        is BlurStatus.Blocked -> scheme.error
        is BlurStatus.Detecting -> Feature.FACES.tint
        BlurStatus.Off -> scheme.onSurfaceVariant
    }
    val kind = when (status) {
        BlurStatus.Off -> "off"
        is BlurStatus.Detecting -> "detecting"
        is BlurStatus.Ok -> "ok"
        is BlurStatus.Check -> "check"
        is BlurStatus.Blocked -> "blocked"
    }
    Surface(
        color = scheme.surfaceContainerHigh,
        shape = RoundedCornerShape(Radius.Card),
        // A state that asks for something is outlined in its color, as on the web.
        border = if (status is BlurStatus.Check || status is BlurStatus.Blocked) BorderStroke(1.dp, tint) else null,
        modifier = modifier.fillMaxWidth().then(swipe.modifier).padding(horizontal = Space.S, vertical = Space.XS).testTag(Tags.STATUS_STRIP).semantics { stateDescription = kind },
    ) {
        Row(
            Modifier.heightIn(min = MinTouch).padding(start = Space.M, end = Space.XS),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.S),
        ) {
            Box(Modifier.size(20.dp), Alignment.Center) {
                when (status) {
                    is BlurStatus.Detecting ->
                        if (status.preparing) CircularProgressIndicator(Modifier.size(18.dp), color = tint, strokeWidth = 2.dp)
                        else CircularProgressIndicator(progress = { status.progress }, modifier = Modifier.size(18.dp), color = tint, strokeWidth = 2.dp)
                    BlurStatus.Off -> Icon(AppIcons.FacesLine, null, tint = tint, modifier = Modifier.size(20.dp))
                    is BlurStatus.Ok -> Icon(AppIcons.ShieldLine, null, tint = tint, modifier = Modifier.size(20.dp))
                    is BlurStatus.Check -> Icon(AppIcons.WarnLine, null, tint = tint, modifier = Modifier.size(20.dp))
                    is BlurStatus.Blocked -> Icon(AppIcons.ShieldAlertLine, null, tint = tint, modifier = Modifier.size(20.dp))
                }
            }
            // While it runs, how far it is stands out (and is not read over and over: the change of state is what is announced).
            val percent = (status as? BlurStatus.Detecting)?.takeIf { !it.preparing }?.let { (it.progress * 100).toInt().coerceIn(0, 99) }
            if (percent != null) Text("\u2066$percent%\u2069", style = MaterialTheme.typography.titleLarge, color = scheme.onSurface)
            Text(
                if (percent != null) t("מזהה פנים…") else text,
                style = MaterialTheme.typography.labelLarge,
                color = scheme.onSurface,
                modifier = Modifier
                    .weight(1f)
                    .padding(vertical = Space.S)
                    .semantics { liveRegion = if (status is BlurStatus.Blocked) LiveRegionMode.Assertive else LiveRegionMode.Polite },
            )
            if (action != null && fix != null) {
                TextButton(
                    onClick = { onFix(fix) },
                    modifier = Modifier.heightIn(min = MinTouch).testTag(Tags.STATUS_FIX).then(
                        if (status == BlurStatus.Off) Modifier.semantics { contentDescription = t("הפעל טשטוש פנים") } else Modifier,
                    ),
                ) { StripAction(action) }
            }
            if (away != null) {
                // (On a notice the button acts at once, as it always has; "protected" folds its room first.)
                IconButton(onClick = { if (away == StripFix.CLOSE_OK) swipe.close() else onFix(away) }, modifier = Modifier.size(MinTouch).testTag(Tags.STATUS_CLOSE)) {
                    Icon(Icons.Filled.Close, t("סגור"), tint = scheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}

/** How far of its width the status line has to go, before letting go sends it away; or a fling this fast (a second). */
private const val FAR_X = 0.35f
private val FLING_X = 400.dp

private class SwipeAway(val modifier: Modifier, val close: () -> Unit)

/**
 * The status line thrown away sideways, either way (right to left as left to right): it follows the finger and fades; far enough or
 * flung it goes ([onGone]), else it springs back. Up and down, and a tap, are never its. [key] names what the line says now (null: it
 * can't be thrown): a change of it ends a drag or a slide under way, so what is said next is never moved or hidden by it. [folds]:
 * nothing takes the line's place, so its room closes too. With motion reduced it is just gone.
 */
@Composable
private fun swipeAway(key: String?, folds: Boolean, onGone: () -> Unit): SwipeAway {
    var x by remember(key) { mutableFloatStateOf(0f) }
    var fold by remember(key) { mutableFloatStateOf(0f) }
    // Once let go: the side it leaves to (0: it fades where it is).
    var side by remember(key) { mutableStateOf<Float?>(null) }
    var width by remember { mutableIntStateOf(1) }
    var held by remember { mutableStateOf<String?>(null) }
    var back by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    val still = reducedMotion()
    val now by rememberUpdatedState(key)
    val gone by rememberUpdatedState(onGone)
    val fling = with(LocalDensity.current) { FLING_X.toPx() }
    LaunchedEffect(key, side) {
        val to = side ?: return@LaunchedEffect
        if (!still) {
            animate(x, to * width, animationSpec = tween(Motion.CONTENT)) { v, _ -> x = v }
            if (folds) animate(0f, 1f, animationSpec = tween(Motion.STATE)) { v, _ -> fold = v }
        }
        gone()
        // (Seen only if the line is still there after all: it stands whole again.)
        side = null
        x = 0f
        fold = 0f
    }
    val drag = rememberDraggableState { if (held == now && side == null) x += it }
    val modifier = Modifier
        .layout { measurable, constraints ->
            val p = measurable.measure(constraints)
            width = p.width.coerceAtLeast(1)
            layout(p.width, (p.height * (1f - fold)).roundToInt()) { p.place(0, 0) }
        }
        .draggable(
            drag,
            Orientation.Horizontal,
            enabled = key != null,
            onDragStarted = {
                back?.cancel()
                held = now
            },
            onDragStopped = { velocity ->
                val at = x
                val to = sign(at)
                if (held != now || side != null || to == 0f) return@draggable
                val onward = velocity * to
                if (onward > fling || (abs(at) > width * FAR_X && onward > -fling)) side = to
                else if (still) x = 0f
                else back = scope.launch { animate(at, 0f, animationSpec = tween(Motion.STATE)) { v, _ -> x = v } }
            },
        )
        .graphicsLayer {
            translationX = x
            alpha = 1f - maxOf(abs(x) / width, fold).coerceIn(0f, 1f)
        }
    return SwipeAway(modifier) { if (key != null && side == null) side = 0f }
}

/** The line's one action, as the web draws it: in the text's color, bold and underlined. */
@Composable
internal fun StripAction(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold, textDecoration = TextDecoration.Underline),
        color = MaterialTheme.colorScheme.onSurface,
    )
}
