package com.elad.faceblur.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.elad.faceblur.i18n.t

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

/** One label: icon and word, on a solid mix of its color. Its words wrap; only the large card's worded edits are held to [oneLine] (never the warning). */
@Composable
internal fun Pill(spec: PillSpec, modifier: Modifier = Modifier, oneLine: Boolean = false) {
    val color = pillColor(spec.kind)
    Row(
        modifier
            .clip(RoundedCornerShape(Radius.Panel))
            .background(soft(color))
            .padding(horizontal = Space.M - 2.dp, vertical = if (oneLine) 0.dp else 2.dp),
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
 * What a project has, on one line: an icon for each edit ([worded]: the large card's words with
 * their numbers). An unfinished face detection is first, in words, and never left out nor cut: a
 * list row ([row]) says it shorter ("Faces not blurred"), and where even that doesn't fit it wraps
 * to a second line. What doesn't fit beside it is counted in a "+N" (where the warning leaves no
 * room even for that, it stays alone).
 *
 * Every row is one height: while any row on screen has the warning, each row keeps its place
 * ([reserve]: how much wider this row is than the narrowest one, a folder's, so that all of them
 * measure the warning at one width and keep one height).
 */
@Composable
internal fun EditsLine(pills: List<PillSpec>, modifier: Modifier = Modifier, worded: Boolean = false, row: Boolean = false, reserve: Dp? = null) {
    val density = LocalDensity.current
    // The same on every card; it grows only with a very large system font.
    val base = with(density) { maxOf(EditChip.roundToPx(), 17.sp.roundToPx()) }
    val moreWidth = with(density) { maxOf(EditChip.roundToPx(), 24.sp.roundToPx()) }
    val gap = with(density) { Space.XS.roundToPx() }
    val short = t("הפנים לא טושטשו")
    val none = t("עדיין בלי עריכות")
    SubcomposeLayout(modifier.fillMaxWidth().testTag(Tags.HOME_EDITS_LINE)) { constraints ->
        val room = constraints.maxWidth
        val warning = pills.firstOrNull()?.kind == PillKind.UNFINISHED
        val items = pills.mapIndexed { i, pill ->
            val spec = if (row && pill.kind == PillKind.UNFINISHED) pill.copy(text = short) else pill
            subcompose(i) { Edit(spec, worded) }.first().measure(Constraints(maxWidth = room))
        }
        // The warning's height in the narrowest row: only measured, never placed or read.
        val kept = if (reserve == null) 0 else subcompose("reserve") {
            Pill(PillSpec(PillKind.UNFINISHED, short), Modifier.clearAndSetSemantics {}.heightIn(min = EditChip))
        }.first().measure(Constraints(maxWidth = (room - reserve.roundToPx()).coerceAtLeast(0))).height
        // "No edits yet" can be taller than a chip with very large text: its height is every line's.
        val text = subcompose("text") { Edit(PillSpec(PillKind.NONE, none), false, Modifier.clearAndSetSemantics {}) }.first().measure(Constraints(maxWidth = room)).height
        val height = maxOf(base, text, kept, items.maxOfOrNull { it.height } ?: 0)
        val shown = maxOf(if (warning) 1 else 0, editsThatFit(items.map { it.width }, gap, moreWidth, room))
        val used = items.take(shown).sumOf { it.width + gap }
        val more = if (shown < items.size && used + moreWidth <= room) {
            subcompose("more") { MoreChip(items.size - shown) }.first().measure(Constraints.fixed(moreWidth, base))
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
private fun Edit(pill: PillSpec, worded: Boolean, modifier: Modifier = Modifier) {
    when {
        pill.kind == PillKind.NONE -> Text(
            pill.text,
            modifier,
            style = AppType.Body.copy(fontSize = 13.sp, lineHeight = 17.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        // The warning is a privacy alert: its words wrap, never cut.
        pill.kind == PillKind.UNFINISHED -> Pill(pill, Modifier.heightIn(min = EditChip).testTag(Tags.editChip(pill.kind)))
        worded -> Pill(pill, Modifier.heightIn(min = EditChip).testTag(Tags.editChip(pill.kind)), oneLine = true)
        else -> IconChip(pill.kind)
    }
}

/**
 * The warning on a small card's picture (a square of [side]), in words, never cut: where the full
 * words don't fit it (a very large font on a narrow phone), the list's shorter ones without the icon.
 */
@Composable
internal fun PictureWarning(spec: PillSpec, side: Dp, modifier: Modifier = Modifier) {
    val measurer = rememberTextMeasurer()
    val style = AppType.Body.copy(fontSize = 13.sp, lineHeight = 17.sp).tnum().copy(fontWeight = FontWeight.SemiBold)
    val density = LocalDensity.current
    val fits = with(density) {
        // The pill's margin, padding, icon and the gap after it.
        val width = (side - Space.S * 2 - (Space.M - 2.dp) * 2 - 14.dp - Space.XS).roundToPx()
        val height = (side - Space.S * 2 - 4.dp).roundToPx()
        width > 0 && spec.text.split(' ').all { measurer.measure(it, style, softWrap = false).size.width <= width } &&
            measurer.measure(spec.text, style, constraints = Constraints(maxWidth = width)).size.height <= height
    }
    if (fits) {
        Pill(spec, modifier.padding(Space.S).testTag(Tags.HOME_PICTURE_WARNING))
    } else {
        val color = pillColor(spec.kind)
        Text(
            t("הפנים לא טושטשו"),
            color = color,
            style = style,
            modifier = modifier.padding(Space.XS).clip(RoundedCornerShape(Radius.Control)).background(soft(color))
                .padding(horizontal = Space.XS, vertical = 2.dp).testTag(Tags.HOME_PICTURE_WARNING),
        )
    }
}

@Composable
private fun MoreChip(count: Int) {
    Box(Modifier.clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest).testTag(Tags.HOME_EDITS_MORE), Alignment.Center) {
        Text(ltr("+$count"), style = AppType.Body.copy(fontSize = 13.sp, lineHeight = 17.sp).tnum(), color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
}
