package com.elad.faceblur.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.material3.ripple
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.indication
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.background
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.elad.faceblur.i18n.t
import kotlinx.coroutines.delay

private val WordChipHeight = 38.dp
private val WordTouch = 48.dp
private val BarHeight = 56.dp

/** One subtitle as its row of the list shows it (all that can change it, so an unchanged row is not drawn again). */
internal data class LineData(
    val id: Int,
    val startMs: Long,
    val text: String,
    val translation: String,
    val cutN: Int,
    val beepN: Int,
    /** The whole line is cut out of the video. */
    val gone: Boolean,
    /** A bleeped word of it may show (the mask warning). */
    val warn: Boolean,
    val translationHidden: Boolean,
    val speaker: Int,
    /** Old Persian, whose hidden translation can't be made again. */
    val persian: Boolean = false,
    /** The hidden translation says a bleeped word. */
    val says: Boolean = false,
    /** A new translation, or the check of this one, is on its way. */
    val coming: Boolean = false,
    /** Nothing can be approved for the hidden translation (a bleep over an unknown word). */
    val unknown: Boolean = false,
)

/** A spoken word of the open line, as its chip shows it. [k]: its place in the recording's words. */
internal data class WordData(val k: Int, val text: String, val cut: Boolean, val beeped: Boolean)

/** The open line. */
internal data class OpenLineData(
    val line: LineData,
    val spoken: String,
    val translation: String,
    val showTranslation: Boolean,
    /** The spoken text is English or Russian: it and its words run left to right. */
    val ltr: Boolean,
    val words: List<WordData>,
    /** The line's whole stretch is cut ("Bring back the whole line"). */
    val allCut: Boolean,
    val translate: com.elad.faceblur.edit.EditorController.LineTranslate = com.elad.faceblur.edit.EditorController.LineTranslate.HIDDEN,
    /** Why the translation is hidden in the video (null: it isn't). */
    val hidden: HiddenKind? = null,
)

/** What the open line's controls do. */
internal class LineActions(
    val onClose: () -> Unit,
    val onSeek: () -> Unit,
    val onCutLine: () -> Unit,
    val onTextFocus: () -> Unit,
    val onText: (spoken: String, translation: String) -> Unit,
    val onCutWord: (Int) -> Unit,
    /** Bleeps the word or takes its bleep off; true when it stays bleeped because a neighbour's bleep covers it. */
    val onBleepWord: (Int) -> Boolean,
    val onSplit: (caret: Int) -> Unit,
    val onMerge: () -> Unit,
    val onDelete: () -> Unit,
    val onTranslate: () -> Unit = {},
    val onApprove: () -> Unit = {},
)

/**
 * A subtitle as one compact row (the web's `LineRow`): its time, its text (two lines at most), the translation, and marks for the words cut
 * or bleeped in it and for the mask warning. No words and no text box: a tap opens the line ([OpenLine]).
 */
@Composable
internal fun LineRow(c: LineData, now: Boolean, onOpen: () -> Unit, modifier: Modifier = Modifier, speaker: (@Composable () -> Unit)? = null) {
    val colors = MaterialTheme.colorScheme
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.XS)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            speaker?.invoke()
            Surface(
                color = colors.surfaceContainerHigh,
                shape = RoundedCornerShape(Radius.Card),
                border = if (now) BorderStroke(2.dp, Feature.SUBTITLES.tint) else BorderStroke(1.dp, colors.outlineVariant),
                modifier = Modifier.weight(1f),
            ) {
                Row(
                    Modifier
                        .testTag(Tags.line(c.id))
                        .clickable(role = Role.Button, onClick = onOpen)
                        .semantics { expand { onOpen(); true } }
                        .heightIn(min = MinTouch)
                        .padding(horizontal = Space.M, vertical = Space.S),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Space.S),
                ) {
                    Text(ltr(mmss(c.startMs)), style = MaterialTheme.typography.labelMedium.tnum().copy(fontSize = 13.sp), color = colors.onSurfaceVariant, modifier = Modifier.widthIn(min = 36.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            c.text.ifBlank { "…" },
                            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp, textDirection = TextDirection.Content),
                            color = if (c.gone) colors.onSurfaceVariant else colors.onSurface,
                            textDecoration = if (c.gone) TextDecoration.LineThrough else null,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        // (One on its way is not shown here either.)
                        if (c.translation.isNotBlank() && !c.coming) {
                            Text(
                                c.translation,
                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, textDirection = TextDirection.Content),
                                color = colors.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                    LineMarks(c)
                }
            }
        }
        if (c.warn) MaskWarnText()
        if (c.translationHidden) HiddenTranslationText(hiddenKindOf(c.says, c.persian, c.coming, c.unknown))
    }
}

@Composable
private fun LineMarks(c: LineData) {
    if (c.cutN == 0 && c.beepN == 0 && !c.warn) return
    val colors = MaterialTheme.colorScheme
    Row(horizontalArrangement = Arrangement.spacedBy(Space.XS), verticalAlignment = Alignment.CenterVertically) {
        if (c.cutN > 0) Mark(colors.error, colors.onError, cutWordsText(c.cutN), "${c.cutN}", icon = true)
        if (c.beepN > 0) Mark(Feature.SUBTITLES.tint, Feature.SUBTITLES.onTint, bleepedWordsText(c.beepN), "♪ ${c.beepN}")
        if (c.warn) Mark(colors.primary, colors.onPrimary, t("בדוק את הכתובית"), "!")
    }
}

private fun cutWordsText(n: Int): String = if (n == 1) t("מילה אחת נחתכה") else t("%d מילים נחתכו").format(n)

private fun bleepedWordsText(n: Int): String = if (n == 1) t("מילה אחת מצופצפת") else t("%d מילים מצופצפות").format(n)

@Composable
private fun Mark(color: Color, on: Color, description: String, text: String, icon: Boolean = false) {
    Surface(color = color, contentColor = on, shape = RoundedCornerShape(50), modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = description }) {
        Row(Modifier.padding(horizontal = Space.S, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            if (icon) Icon(EditorIcons.Cut, null, Modifier.size(14.dp))
            Text(ltr(text), style = MaterialTheme.typography.labelMedium.copy(fontSize = 13.sp), fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun MaskWarnText() {
    Text(
        t("מופיעה מילה שאולי היא המילה המצופצפת, ולכן היא עלולה להיראות. בדוק אותה: תקן את הטקסט, או צפצף את המילה שוב."),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(horizontal = Space.XS).semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Composable
private fun HiddenTranslationText(kind: HiddenKind) {
    Text(
        hiddenText(kind),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = Space.XS),
    )
}

/**
 * The open line's mask warning, held above what scrolls (the web's sticky `.open-warn`), so no keyboard, tab row or scroll hides it:
 * one short line, the whole of it after a tap.
 */
@Composable
internal fun OpenLineWarning(id: Int, modifier: Modifier = Modifier) {
    var full by remember(id) { mutableStateOf(false) }
    val long = t("מופיעה מילה שאולי היא המילה המצופצפת, ולכן היא עלולה להיראות. בדוק אותה: תקן את הטקסט, או צפצף את המילה שוב.")
    Surface(
        color = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
        shape = RoundedCornerShape(Radius.Control),
        modifier = modifier.fillMaxWidth().testTag(Tags.LINE_WARN),
    ) {
        Text(
            if (full) long else t("מילה מצופצפת עלולה להיראות. תקן את הטקסט או צפצף שוב."),
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp),
            maxLines = if (full) Int.MAX_VALUE else 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .clickable { full = !full }
                .semantics {
                    liveRegion = LiveRegionMode.Assertive
                    contentDescription = long
                }
                .padding(horizontal = Space.S, vertical = Space.S),
        )
    }
}

/**
 * A line opened on its own (the web's `.clip.open`): its text and translation in one box, its spoken words as chips, and one bar of
 * actions that follows what is chosen: the line's (split, merge, cut, delete) or a chosen word's (cut, bleep). Editing the text never
 * moves a word's time or its bleep.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
internal fun OpenLine(data: OpenLineData, actions: LineActions, modifier: Modifier = Modifier, speaker: (@Composable () -> Unit)? = null) {
    val colors = MaterialTheme.colorScheme
    val id = data.line.id
    var caret by remember(id) { mutableIntStateOf(-1) }
    var chosen by remember(id) { mutableStateOf<Int?>(null) }
    var stuck by remember(id) { mutableStateOf(false) }
    val word = data.words.firstOrNull { it.k == chosen }
    val bar = remember { BringIntoViewRequester() }
    // The actions of a word just chosen are shown (the sheet is short).
    LaunchedEffect(word?.k) { if (word != null) bar.bringIntoView() }
    Surface(
        color = colors.surfaceContainerHigh,
        shape = RoundedCornerShape(Radius.Card),
        border = BorderStroke(2.dp, Feature.SUBTITLES.tint),
        modifier = modifier.fillMaxWidth().testTag(Tags.LINE_OPEN),
    ) {
        Column(Modifier.padding(start = Space.M, end = Space.M, top = Space.XS, bottom = Space.M), verticalArrangement = Arrangement.spacedBy(Space.S)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                // The line's time: a tap plays from there.
                val play = t("נגן מכאן")
                Row(
                    Modifier
                        .testTag(Tags.LINE_SEEK)
                        .clip(PanelCorners)
                        .clickable(onClickLabel = play, role = Role.Button, onClick = actions.onSeek)
                        .heightIn(min = MinTouch)
                        .widthIn(min = MinTouch)
                        .padding(horizontal = Space.XS),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Space.XS),
                ) {
                    Icon(Icons.Filled.PlayArrow, null, Modifier.size(16.dp), tint = colors.onSurfaceVariant)
                    Text(ltr(mmss(data.line.startMs)), style = MaterialTheme.typography.labelLarge.tnum(), color = colors.onSurfaceVariant)
                }
                speaker?.invoke()
                Spacer(Modifier.weight(1f))
                SmallButton(t("סיום"), actions.onClose, Modifier.testTag(Tags.LINE_CLOSE))
            }
            // The two texts, one box. A tap into them lets the chosen word go (seen before the field takes it), so "split here" is there at once.
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.Control)).background(colors.surfaceContainerLowest)
                    .pointerInput(id) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            if (waitForUpOrCancellation(PointerEventPass.Initial) != null) chosen = null
                        }
                    },
            ) {
                LineField(id, data.spoken, t("טקסט השורה"), Tags.LINE_TEXT, rtl = !data.ltr, onFocus = actions.onTextFocus, onCaret = { caret = it }) {
                    actions.onText(it, data.translation)
                }
                if (data.showTranslation) {
                    HorizontalDivider()
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TranslateIconButton(data.translate, actions.onTranslate, Modifier.padding(start = Space.XS))
                        LineField(
                            id, data.translation, t("תרגום"), Tags.LINE_TRANSLATION, rtl = null, dim = data.hidden != null,
                            modifier = Modifier.weight(1f), onFocus = actions.onTextFocus,
                        ) { actions.onText(data.spoken, it) }
                    }
                }
            }
            data.hidden?.let { HiddenTranslation(it, actions.onApprove, boxed = true) }
            if (data.words.isEmpty()) {
                Text(t("אין כאן מילים מזוהות. אפשר לחתוך את כל השורה."), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            } else {
                CompositionLocalProvider(LocalLayoutDirection provides if (data.ltr) LayoutDirection.Ltr else LayoutDirection.Rtl) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (w in data.words) {
                            WordChip(w, chosen == w.k) {
                                stuck = false
                                chosen = if (chosen == w.k) null else w.k
                            }
                        }
                    }
                }
                if (word == null) {
                    Text(t("הקש על מילה כדי לחתוך או לצפצף"), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
            }
            ActionBar(Modifier.bringIntoViewRequester(bar)) {
                if (word != null) {
                    BarAction(if (word.cut) t("החזר לסרטון") else t("חתוך מילה"), Tags.ACT_CUT, { actions.onCutWord(word.k) }) {
                        Icon(EditorIcons.Cut, null, Modifier.size(20.dp))
                    }
                    BarAction(if (word.beeped) t("בטל צפצוף") else t("צפצף"), Tags.ACT_BEEP, { stuck = actions.onBleepWord(word.k) }) {
                        Text("♪", style = MaterialTheme.typography.titleMedium, modifier = Modifier.clearAndSetSemantics {})
                    }
                } else {
                    BarAction(t("פצל כאן"), Tags.LINE_SPLIT, { actions.onSplit(caret) }) { Icon(AppIcons.SplitLine, null, Modifier.size(20.dp)) }
                    BarAction(t("מזג עם הבאה"), Tags.LINE_MERGE, actions.onMerge) { Icon(AppIcons.MergeDown, null, Modifier.size(20.dp)) }
                    BarAction(if (data.allCut) t("החזר שורה") else t("חתוך שורה"), Tags.LINE_CUT, actions.onCutLine) {
                        Icon(EditorIcons.Cut, null, Modifier.size(20.dp))
                    }
                    BarAction(t("מחק"), Tags.LINE_DELETE, actions.onDelete, color = colors.error) { Icon(Icons.Filled.Delete, null, Modifier.size(20.dp)) }
                }
            }
            if (stuck) {
                Text(
                    t("המילה מצופצפת כי הצפצוף של מילה סמוכה מכסה אותה."),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.primary,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        }
    }
}

/**
 * The open line's one bar: equal parts with a hairline between them, the icon over the name. Where the names don't fit one row
 * (large text, a narrow screen) it is two rows of two.
 */
@Composable
private fun ActionBar(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Layout(
        content,
        modifier
            .fillMaxWidth()
            .clip(PanelCorners)
            .background(colors.outline)
            .border(1.dp, colors.outline, PanelCorners)
            .padding(1.dp),
    ) { cells, constraints ->
        val gap = 1.dp.roundToPx()
        val width = constraints.maxWidth
        val wants = cells.map { it.maxIntrinsicWidth(Constraints.Infinity) }
        // As equal as they can be: the widest name decides whether they share one row.
        val fits = wants.sum() + gap * (cells.size - 1) <= width
        // Too long for one row: two by two, and one under another where a word of a name would not fit half the row.
        val mins = cells.map { it.minIntrinsicWidth(Constraints.Infinity) }
        val rows = if (fits) listOf(cells.indices.toList()) else cells.indices.chunked(2).flatMap { pair ->
            if (pair.sumOf { mins[it] } + gap * (pair.size - 1) <= width) listOf(pair) else pair.map { listOf(it) }
        }
        var y = 0
        val placed = ArrayList<Triple<Placeable, Int, Int>>()
        for (row in rows) {
            val room = width - gap * (row.size - 1)
            val share = room / row.size
            val own = row.map { wants[it] }
            // Equal where every name fits its share; else each what it needs (in full, or its longest word) and the rest shared.
            val low = row.map { mins[it] }
            val widths = when {
                own.all { it <= share } -> List(row.size) { share }
                own.sum() <= room -> own.map { it + (room - own.sum()) / row.size }
                low.all { it <= share } -> List(row.size) { share }
                else -> low.map { it + (room - low.sum()) / row.size }
            }
            val last = room - widths.dropLast(1).sum()
            val all = widths.dropLast(1) + last
            val height = row.indices.maxOf { cells[row[it]].maxIntrinsicHeight(all[it]) }
            var x = 0
            row.indices.forEach { i ->
                placed += Triple(cells[row[i]].measure(Constraints.fixed(all[i], height)), x, y)
                x += all[i] + gap
            }
            y += height + gap
        }
        layout(width, y - gap) { placed.forEach { (p, x, top) -> p.placeRelative(x, top) } }
    }
}

@Composable
private fun BarAction(text: String, tag: String, onClick: () -> Unit, color: Color = MaterialTheme.colorScheme.onSurface, icon: @Composable () -> Unit) {
    Column(
        Modifier
            .testTag(tag)
            .background(MaterialTheme.colorScheme.outlineVariant)
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = BarHeight)
            .padding(horizontal = Space.XS, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
    ) {
        CompositionLocalProvider(LocalContentColor provides color) {
            icon()
            Text(text, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        }
    }
}

/** One of the open line's two texts; while it has focus it stays in view over the keyboard. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LineField(
    id: Int,
    text: String,
    label: String,
    tag: String,
    rtl: Boolean?,
    modifier: Modifier = Modifier,
    dim: Boolean = false,
    onFocus: () -> Unit,
    onCaret: (Int) -> Unit = {},
    onChange: (String) -> Unit,
) {
    val requester = remember { BringIntoViewRequester() }
    var focused by remember(id) { mutableStateOf(false) }
    val keyboard = imeVisible()
    // (After the keyboard has taken its room.)
    LaunchedEffect(focused, keyboard) {
        if (focused) {
            delay(300)
            requester.bringIntoView()
        }
    }
    CueField(
        text,
        label,
        rtl = rtl,
        onFocus = onFocus,
        onCaret = onCaret,
        onFocusState = { focused = it },
        textStyle = MaterialTheme.typography.bodyLarge,
        textColor = if (dim) MaterialTheme.colorScheme.onSurfaceVariant else null,
        background = Color.Transparent,
        modifier = modifier.bringIntoViewRequester(requester).testTag(tag).semantics { contentDescription = label }.heightIn(min = MinTouch),
        onChange = onChange,
    )
}

@Composable
private fun WordChip(w: WordData, chosen: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val amber = Feature.SUBTITLES.tint
    val shape = RoundedCornerShape(Radius.Control)
    val state = listOfNotNull(cutWordsText(1).takeIf { w.cut }, bleepedWordsText(1).takeIf { w.beeped }).joinToString(", ")
    // Compact, close chips, as the subtitle window's, each in a target of a finger's size; the chosen one has a thick ring, a
    // bleeped one the bleeps' color all round it.
    val press = remember { MutableInteractionSource() }
    Box(
        Modifier
            .testTag(Tags.word(w.k))
            .selectable(selected = chosen, interactionSource = press, indication = null, role = Role.Button, onClick = onClick)
            .semantics { if (state.isNotEmpty()) stateDescription = state }
            .heightIn(min = WordTouch)
            .widthIn(min = WordTouch),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            color = if (w.cut) colors.error else colors.outlineVariant,
            // A bleeped word is in the bleeps' color, its name and its ring (the web's `.word.beep`).
            contentColor = if (w.cut) colors.onError else if (w.beeped) amber else colors.onSurface,
            shape = shape,
            border = BorderStroke(
                if (chosen || w.beeped) 2.dp else 1.dp,
                if (chosen) colors.onSurface else if (w.beeped) amber else if (w.cut) colors.error else colors.outline,
            ),
        ) {
            Box(
                Modifier
                    .clip(shape)
                    .indication(press, ripple())
                    .heightIn(min = WordChipHeight)
                    .widthIn(min = WordChipHeight)
                    .padding(horizontal = Space.M),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    w.text, style = MaterialTheme.typography.bodyMedium, fontWeight = if (w.beeped) FontWeight.Bold else null,
                    textDecoration = if (w.cut) TextDecoration.LineThrough else null,
                )
            }
        }
    }
}
