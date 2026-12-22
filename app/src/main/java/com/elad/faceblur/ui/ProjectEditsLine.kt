package com.elad.faceblur.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** A round chip of the edits' line, and the icon in it (the web's sizes). */
private val EditChip: Dp = 26.dp
private val EditIcon: Dp = 16.dp

private fun pillIcon(k: PillKind): ImageVector? = when (k) {
    PillKind.UNFINISHED -> AppIcons.ShieldAlert
    PillKind.BLURS -> AppIcons.Face
    PillKind.SUBS -> AppIcons.Subtitles
    PillKind.BLEEPED -> AppIcons.Waveform
    PillKind.VOICE -> AppIcons.Mic
    PillKind.SOUNDS -> AppIcons.Music
    PillKind.BACKGROUND -> AppIcons.Background
    PillKind.CUTS -> AppIcons.Cut
    PillKind.NONE -> null
}

@Composable
private fun pillColor(k: PillKind): Color = when (k) {
    // (The web's colors, Projects.tsx: each pill in its tool's.)
    PillKind.UNFINISHED -> MaterialTheme.colorScheme.warn
    PillKind.BLURS -> Feature.FACES.tint
    PillKind.SUBS, PillKind.BLEEPED -> Feature.SUBTITLES.tint
    PillKind.VOICE, PillKind.SOUNDS -> Feature.SOUND.tint
    PillKind.BACKGROUND -> Feature.BACKGROUND.tint
    PillKind.CUTS -> Feature.EDIT.tint
    PillKind.NONE -> MaterialTheme.colorScheme.onSurfaceVariant
}

/** The soft ground of a label or a chip: a solid mix of its color. */
@Composable
private fun soft(color: Color): Color = color.copy(alpha = 0.14f).compositeOver(MaterialTheme.colorScheme.surfaceContainerLow)

/** One label: icon and word, on a solid mix of its color (it may lie over a picture, where it may wrap; [oneLine] for the edits' line). */
@Composable
internal fun Pill(spec: PillSpec, modifier: Modifier = Modifier, oneLine: Boolean = false) {
    val color = pillColor(spec.kind)
    Row(
        modifier
            .clip(RoundedCornerShape(Radius.Panel))
            .background(soft(color))
            .padding(horizontal = Space.M - 2.dp, vertical = if (oneLine) 0.dp else Space.XS),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.XS),
    ) {
        pillIcon(spec.kind)?.let { Icon(it, null, Modifier.size(14.dp), tint = color) }
        Text(
            spec.text,
            color = color,
            style = AppType.Body.copy(fontSize = 13.sp, lineHeight = 17.sp).tnum(),
            fontWeight = FontWeight.SemiBold,
            maxLines = if (oneLine) 1 else Int.MAX_VALUE,
            overflow = TextOverflow.Ellipsis,
            // (In the one line the text takes what it needs, and is cut only when the line has no more.)
            modifier = if (oneLine) Modifier else Modifier.weight(1f, fill = false),
        )
    }
}

/** An edit as its icon alone, in its color, on a round chip. Not a button: the card's description says the words. */
@Composable
private fun IconChip(kind: PillKind) {
    val color = pillColor(kind)
    Box(Modifier.size(EditChip).clip(CircleShape).background(soft(color)).testTag(Tags.editChip(kind)), Alignment.Center) {
        pillIcon(kind)?.let { Icon(it, null, Modifier.size(EditIcon), tint = color) }
    }
}

/** How many of the items (from the first) fit in [room]; when not all of them, room is left for the "+N" of [more] pixels. */
internal fun editsThatFit(widths: List<Int>, gap: Int, more: Int, room: Int): Int {
    if (widths.sum() + gap * (widths.size - 1) <= room) return widths.size
    var used = 0
    var n = 0
    while (n < widths.size && used + widths[n] + gap + more <= room) {
        used += widths[n] + gap
        n++
    }
    return n
}

/**
 * What a project has, on exactly one line, so that every card is as tall as the next: an icon for
 * each edit ([worded]: the large card's words with their numbers). An unfinished face detection is
 * first, in words, and never left out; what doesn't fit is counted in a "+N" (where the warning
 * leaves no room even for that, the warning stays whole and alone).
 */
@Composable
internal fun EditsLine(pills: List<PillSpec>, modifier: Modifier = Modifier, worded: Boolean = false) {
    val density = LocalDensity.current
    // The same on every card; it grows only with a very large system font.
    val height = with(density) { maxOf(EditChip.roundToPx(), 17.sp.roundToPx()) }
    val moreWidth = with(density) { maxOf(EditChip.roundToPx(), 24.sp.roundToPx()) }
    val gap = with(density) { Space.XS.roundToPx() }
    SubcomposeLayout(modifier.fillMaxWidth().testTag(Tags.HOME_EDITS_LINE)) { constraints ->
        val room = constraints.maxWidth
        val warning = pills.firstOrNull()?.kind == PillKind.UNFINISHED
        val items = pills.mapIndexed { i, pill ->
            subcompose(i) { Edit(pill, worded) }.first().measure(Constraints(maxWidth = room, maxHeight = height))
        }
        val shown = maxOf(if (warning) 1 else 0, editsThatFit(items.map { it.width }, gap, moreWidth, room))
        val used = items.take(shown).sumOf { it.width + gap }
        val more = if (shown < items.size && used + moreWidth <= room) {
            subcompose("more") { MoreChip(items.size - shown) }.first().measure(Constraints.fixed(moreWidth, height))
        } else {
            null
        }
        layout(room, height) {
            var x = 0
            for (item in items.take(shown) + listOfNotNull(more)) {
                item.placeRelative(x, (height - item.height) / 2)
                x += item.width + gap
            }
        }
    }
}

@Composable
private fun Edit(pill: PillSpec, worded: Boolean) {
    when {
        pill.kind == PillKind.NONE -> Text(
            pill.text,
            style = AppType.Body.copy(fontSize = 13.sp, lineHeight = 17.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        worded || pill.kind == PillKind.UNFINISHED -> Pill(pill, Modifier.height(EditChip).testTag(Tags.editChip(pill.kind)), oneLine = true)
        else -> IconChip(pill.kind)
    }
}

@Composable
private fun MoreChip(count: Int) {
    Box(Modifier.clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest).testTag(Tags.HOME_EDITS_MORE), Alignment.Center) {
        Text(ltr("+$count"), style = AppType.Body.copy(fontSize = 13.sp, lineHeight = 17.sp).tnum(), color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
}
