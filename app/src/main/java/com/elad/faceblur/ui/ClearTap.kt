package com.elad.faceblur.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import com.elad.faceblur.edit.EditorController

/**
 * A tap on an empty part of the editor (the black around the video, the room around the timeline) clears the selection. Only a tap:
 * one finger that did not move, was not held long, and that nothing inside (a button, the video, the timeline) took for itself.
 * While a mode waits for a tap on the video it does nothing. [ignore]: places that are not empty, read again when [key] changes.
 */
internal fun Modifier.clearSelectionOnTap(ctrl: EditorController, key: Any? = null, ignore: (Offset) -> Boolean = { false }): Modifier =
    pointerInput(ctrl, key) {
        awaitEachGesture {
            val down = awaitFirstDown()
            if (ctrl.addMode || ctrl.trackingProgress != null || ignore(down.position)) return@awaitEachGesture
            while (true) {
                val ev = awaitPointerEvent()
                val c = ev.changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                if (ev.changes.size > 1 || c.isConsumed || (c.position - down.position).getDistance() > viewConfiguration.touchSlop) return@awaitEachGesture
                if (!c.pressed) {
                    if (c.uptimeMillis - down.uptimeMillis < viewConfiguration.longPressTimeoutMillis) ctrl.deselect()
                    return@awaitEachGesture
                }
            }
        }
    }
