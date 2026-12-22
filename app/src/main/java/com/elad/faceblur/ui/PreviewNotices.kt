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
import com.elad.faceblur.edit.detectingText
import com.elad.faceblur.i18n.t

/**
 * Over the whole picture while the first search runs: nothing of the frame shows, so a raw frame is never taken for a protected one.
 * It takes the touches too (a tap on what can't be seen places nothing).
 */
@Composable
internal fun SearchingCover(modifier: Modifier = Modifier, /** The search is over; the frame with its blurs is not drawn yet. */ preparing: Boolean = false) {
    Box(
        modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } } }
            .testTag(Tags.SEARCHING_COVER),
        Alignment.Center,
    ) {
        Text(
            if (preparing) t("התמונה נטענת…") else t("עדיין מחפש פנים · הנגינה תחזור בסיום"),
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

/** Over a frame the running search has not finished with (drawn as dark blocks): why nothing of it shows. */
@Composable
internal fun SearchingHere(modifier: Modifier = Modifier) {
    Text(
        t("עדיין מחפש פנים כאן"),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurface,
        textAlign = TextAlign.Center,
        modifier = modifier
            .padding(Space.M)
            .clip(RoundedCornerShape(Radius.Card))
            .background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = Space.M, vertical = Space.S)
            .semantics { liveRegion = LiveRegionMode.Polite }
            .testTag(Tags.SEARCHING_HERE),
    )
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

/**
 * What face blur's status line says while it has no room of its own, as a privacy gate of the strip: what asks for something
 * (Check, Blocked) and a detection that is running (the video is not protected yet). Off and protected may hide.
 */
internal fun blurGate(status: BlurStatus, onFix: (StripFix) -> Unit): StripAlert? {
    val (text, action, fix) = when (status) {
        is BlurStatus.Detecting -> Triple(detectingText(status), t("ביטול"), StripFix.STOP)
        is BlurStatus.Check -> Triple(status.text, status.action, status.fix)
        is BlurStatus.Blocked -> Triple(status.text, status.action, status.fix)
        else -> return null
    }
    // (A detection's percent in the headline is no new arrival: it is told by one name.)
    val ident = if (status is BlurStatus.Detecting) "${Tags.BLUR_GATE}#detecting" else null
    return StripAlert(Tags.BLUR_GATE, text, action = action, onAction = { onFix(fix) }, actionInline = true, severe = status is BlurStatus.Blocked, gate = true, privacy = true, ident = ident)
}

/** The strip says something about face blur with the keyboard up (the gate, or the fast or selfie notice that stands for it): the timeline keeps its room under it. */
internal fun keepsTimelineUnderKeyboard(status: BlurStatus?, facts: BlurFacts, fastOrSelfie: Boolean): Boolean =
    status is BlurStatus.Detecting || status is BlurStatus.Check || status is BlurStatus.Blocked || (fastOrSelfie && facts.searched)
