package com.elad.faceblur.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.elad.faceblur.edit.EditorController
import com.elad.faceblur.i18n.t
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sign

/** How long the notice stays. */
private const val NOTICE_MS = 6000L

/** How far a swipe goes before the notice is dismissed. */
private val DISMISS = 56.dp

/**
 * Where the notice may lie in the layouts without the tool sheet, from the bottom edge up: beside the tablet's rail and beside the
 * column of a tall video ([videoColumn], 0 when the video is not in a column of its own), above the phone's group bar ([groupBar]).
 */
internal fun Modifier.noticePlace(wide: Boolean, videoColumn: Dp, groupBar: Dp): Modifier =
    padding(start = if (wide) RailWidth + videoColumn else 0.dp, bottom = if (wide) 0.dp else groupBar).widthIn(max = 480.dp).padding(Space.S)

/** The notice's time runs from when it comes, also where it has no room to show (a small timeline, the keyboard): it never turns up late. */
@Composable
internal fun RerunNoticeTimer(ctrl: EditorController) {
    val toast = ctrl.rerunToast ?: return
    LaunchedEffect(toast) {
        delay(NOTICE_MS)
        if (ctrl.rerunToast === toast) ctrl.rerunToast = null
    }
}

/** "N faces found" with Undo, for as long as nothing else is edited. It floats at the bottom edge and moves nothing. */
@Composable
internal fun RerunNotice(ctrl: EditorController, modifier: Modifier = Modifier) {
    val toast = ctrl.rerunToast ?: return
    @Suppress("UNUSED_VARIABLE") val v = ctrl.version
    if (ctrl.model.version != toast.token) return
    NoticeToast(
        toast.text,
        onUndo = { ctrl.rerunToast = null; ctrl.undo() },
        onDismiss = { if (ctrl.rerunToast === toast) ctrl.rerunToast = null },
        modifier = modifier,
    )
}

/** A notice in its own color (the faces', not the timeline's), with Undo, an x, and a swipe either way to dismiss it (as the web's). */
@Composable
internal fun NoticeToast(text: String, onUndo: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val tint = Feature.FACES.tint
    val offset = remember(text) { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val reduced = reducedMotion()
    val dismiss = rememberUpdatedState(onDismiss)
    Surface(
        color = tint.copy(alpha = 0.24f).compositeOver(scheme.surfaceContainerHigh),
        contentColor = scheme.onSurface,
        shape = RoundedCornerShape(Radius.Card),
        border = BorderStroke(1.dp, tint.copy(alpha = 0.7f)),
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                translationX = offset.value
                alpha = (1f - abs(offset.value) / 240.dp.toPx()).coerceAtLeast(0.3f)
            }
            .pointerInput(text, reduced) {
                detectHorizontalDragGestures(
                    onDragEnd = {
                        val x = offset.value
                        scope.launch {
                            if (abs(x) >= DISMISS.toPx()) {
                                if (!reduced) offset.animateTo(sign(x) * size.width * 1.2f, tween(160))
                                dismiss.value()
                            } else {
                                if (reduced) offset.snapTo(0f) else offset.animateTo(0f, tween(160))
                            }
                        }
                    },
                    onDragCancel = { scope.launch { offset.snapTo(0f) } },
                ) { change, dx ->
                    change.consume()
                    scope.launch { offset.snapTo(offset.value + dx) }
                }
            }
            .testTag(Tags.RERUN_UNDO)
            .semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Row(Modifier.heightIn(min = MinTouch).padding(start = Space.M, end = Space.XS), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.S)) {
            Icon(ToolGroup.FACES.icon, null, tint = tint, modifier = Modifier.size(20.dp))
            Text(text, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
            TextButton(onClick = onUndo, modifier = Modifier.heightIn(min = MinTouch).testTag(Tags.NOTICE_UNDO)) {
                Text(t("בטל פעולה"), style = MaterialTheme.typography.labelLarge, color = scheme.onSurface, textDecoration = TextDecoration.Underline)
            }
            IconButton(onClick = onDismiss, modifier = Modifier.testTag(Tags.NOTICE_CLOSE)) {
                Box { Icon(Icons.Filled.Close, t("סגור"), Modifier.size(18.dp)) }
            }
        }
    }
}
