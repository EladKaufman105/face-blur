package com.elad.faceblur.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import com.elad.faceblur.edit.BlurFacts
import com.elad.faceblur.edit.BlurStatus
import com.elad.faceblur.edit.StripFix
import com.elad.faceblur.i18n.t

/**
 * Over the whole picture while the first search runs: nothing of the frame shows, so a raw frame is never taken for a protected one.
 * It takes the touches too (a tap on what can't be seen places nothing).
 */
@Composable
internal fun SearchingCover(modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } } }
            .testTag(Tags.SEARCHING_COVER),
        Alignment.Center,
    ) {
        Text(
            t("עדיין מחפש פנים · הנגינה תחזור בסיום"),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .padding(Space.M)
                .clip(RoundedCornerShape(Radius.Card))
                .background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = Space.M, vertical = Space.S)
                .semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

/** The preview shows the video without its blur (the blur view is off): said on the picture, in red. */
@Composable
internal fun OriginalNotice(modifier: Modifier = Modifier) {
    Text(
        t("מקור: הפנים לא מטושטשות"),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onError,
        textAlign = TextAlign.Center,
        modifier = modifier
            .padding(Space.S)
            .clip(RoundedCornerShape(Radius.Control))
            .background(MaterialTheme.colorScheme.error)
            .padding(horizontal = Space.S, vertical = Space.XS)
            .testTag(Tags.ORIGINAL_NOTICE),
    )
}

/** The status line's state as a gate of the alert strip (the sheet with the keyboard up): only what asks for something. */
internal fun blurGate(status: BlurStatus, onFix: (StripFix) -> Unit): StripAlert? {
    val (text, action, fix) = when (status) {
        is BlurStatus.Check -> Triple(status.text, status.action, status.fix)
        is BlurStatus.Blocked -> Triple(status.text, status.action, status.fix)
        else -> return null
    }
    return StripAlert(Tags.BLUR_GATE, text, action = action, onAction = { onFix(fix) }, actionInline = true, severe = status is BlurStatus.Blocked, gate = true, privacy = true)
}

/** The strip says something about face blur with the keyboard up (the gate, or the fast or selfie notice that stands for it): the timeline keeps its room under it. */
internal fun keepsTimelineUnderKeyboard(status: BlurStatus?, facts: BlurFacts, fastOrSelfie: Boolean): Boolean =
    status is BlurStatus.Check || status is BlurStatus.Blocked || (fastOrSelfie && facts.searched)
