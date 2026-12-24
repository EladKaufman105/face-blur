package com.elad.faceblur.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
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
 * Over the whole picture where no frame may show: after a search until the frame with its blurs is drawn ([preparing]), and when the
 * player failed during a search. It takes the touches too (a tap on what can't be seen places nothing).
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

/**
 * On the video's stage for the whole of a first search, playing too: what is on screen is the video as it is, so it is never taken for a
 * protected one. A dark pill that takes no touches. [small] and [short] are for a stage with little room: smaller letters, and only that
 * the faces aren't blurred yet (see [NotYetBlurred], which chooses them by what fits).
 */
@Composable
internal fun NotYetBlurredNotice(modifier: Modifier = Modifier, small: Boolean = false, short: Boolean = false) {
    Text(
        notYetText(short),
        style = notYetStyle(small),
        color = Color.White,
        textAlign = TextAlign.Center,
        modifier = modifier
            .clip(RoundedCornerShape(Radius.Card))
            .background(NoticeDark)
            .padding(horizontal = NotYetPadX, vertical = notYetPadY(small))
            .semantics { liveRegion = LiveRegionMode.Polite }
            .testTag(Tags.NOT_YET_BLURRED),
    )
}

/** One sentence, its first half alone when [short]. */
private fun notYetText(short: Boolean): String = t("הפנים עוד לא טושטשו · הטשטוש יופיע בסיום").let { if (short) it.substringBefore(" · ") else it }

@Composable
private fun notYetStyle(small: Boolean) = if (small) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelLarge

private val NotYetPadX = 12.dp
private fun notYetPadY(small: Boolean) = if (small) 2.dp else Space.S

/**
 * Everything that shares the stage's top and foot during a first search, in one layout that puts each after the other by its measured
 * size. The label comes first at its edge (the top; the foot when the subtitles are at the top, [subtitlesAtTop]) and is measured
 * first, so nothing is ever over it: [top] (the guides' menu, and in full screen the message) and [foot] (the messages and the add hint)
 * follow it from their own edges. Where the stage is too small for all of it they are pushed off its far edge; the label stays whole,
 * in smaller letters and, if need be, shortened. In full screen ([full]) it all keeps clear of the exit button and the bar.
 */
@Composable
internal fun NotYetBlurred(
    full: Boolean = false,
    subtitlesAtTop: Boolean = false,
    modifier: Modifier = Modifier,
    top: @Composable () -> Unit = {},
    foot: @Composable () -> Unit = {},
) {
    val measurer = rememberTextMeasurer()
    val large = notYetStyle(false)
    val small = notYetStyle(true)
    SubcomposeLayout(
        modifier
            .fillMaxSize()
            .then(if (full) Modifier.windowInsetsPadding(WindowInsets.safeDrawing).padding(top = FullBarRoom, bottom = FullFootRoom) else Modifier)
            .clipToBounds(),
    ) { c ->
        val w = c.maxWidth
        val h = c.maxHeight
        val gap = Space.XS.roundToPx()
        // (In full screen the bars' own room is the margin.)
        val edge = if (full) 0 else Space.S.roundToPx()
        // The full-screen button's corner (none in full screen).
        val button = if (full) 0 else StageButtonRoom.roundToPx()

        /** The biggest letters and the fullest words that are whole in [width] on this stage, and the pill's height with them. */
        fun fit(width: Int): Triple<Boolean, Boolean, Int> {
            fun height(isSmall: Boolean, short: Boolean): Int {
                val text = measurer.measure(
                    AnnotatedString(notYetText(short)), if (isSmall) small else large,
                    constraints = Constraints(maxWidth = (width - 2 * NotYetPadX.roundToPx()).coerceAtLeast(1)),
                )
                return text.size.height + 2 * notYetPadY(isSmall).roundToPx()
            }
            val ways = buildList {
                if (h >= ShortStage.roundToPx()) add(false to false)
                add(true to false)
                add(true to true)
            }
            val way = ways.firstOrNull { height(it.first, it.second) <= h } ?: ways.last()
            return Triple(way.first, way.second, height(way.first, way.second))
        }
        // From its own edge: at the foot it stands over the button's corner where there is room for that.
        fun inset(height: Int) = (if (subtitlesAtTop && !full) button else edge).coerceAtMost((h - height).coerceAtLeast(0))
        var width = (w - 2 * Space.S.roundToPx()).coerceAtLeast(1)
        var way = fit(width)
        // Level with the button (a short stage): narrower, clear of it.
        val upper = if (subtitlesAtTop) h - inset(way.third) - way.third else inset(way.third)
        if (button > 0 && upper + way.third > h - button) {
            width = (w - 2 * button).coerceAtLeast(1)
            way = fit(width)
        }
        val (isSmall, short, _) = way
        val label = subcompose("label") { NotYetBlurredNotice(small = isSmall, short = short) }.first().measure(Constraints(maxWidth = width))
        // In full screen each takes no more than what is left, so it is cut at its end and never reaches the bars; on the stage it
        // keeps its size, and what does not fit goes off the far edge.
        var left = (h - label.height - gap).coerceAtLeast(0)
        fun measured(slot: String, content: @Composable () -> Unit) = subcompose(slot, content).map {
            val p = it.measure(Constraints(maxWidth = w, maxHeight = if (full) left else Constraints.Infinity))
            left = (left - p.height - gap).coerceAtLeast(0)
            p
        }
        val tops = measured("top", top)
        val feet = measured("foot", foot)
        layout(w, h) {
            // Counted from the label's edge.
            val near = if (subtitlesAtTop) feet.asReversed() else tops
            val far = if (subtitlesAtTop) tops.asReversed() else feet.asReversed()
            fun put(p: Placeable, from: Int) = p.placeRelative((w - p.width) / 2, if (subtitlesAtTop) h - from - p.height else from)
            var at = inset(label.height)
            put(label, at)
            at += label.height + gap
            for (p in near) {
                put(p, at)
                at += p.height + gap
            }
            // The other edge's: from that edge, but never before what is already there.
            var other = maxOf(at, h - far.sumOf { it.height + gap } + gap)
            for (p in far.asReversed()) {
                put(p, other)
                other += p.height + gap
            }
        }
    }
}

private val NoticeDark = Color(0xCC000000)
/** Under this much room the label starts in small letters. */
private val ShortStage = 120.dp
/** The full screen's bars: the exit button's at the top, play and seek at the foot. */
private val FullBarRoom = 64.dp
private val FullFootRoom = 72.dp
/** The full-screen button on the stage's lower corner. */
private val StageButtonRoom = 48.dp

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
