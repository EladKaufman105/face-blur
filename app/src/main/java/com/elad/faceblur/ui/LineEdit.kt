package com.elad.faceblur.ui

import androidx.compose.material3.ripple
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.indication
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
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

/** The open line's buttons hold little room of their own, so they sit in one row on a 360 dp phone (as the web's). */
private val TightButton = PaddingValues(horizontal = Space.S, vertical = Space.S)
private val WordChipHeight = 38.dp
private val WordTouch = 48.dp

/** Split, join and delete: tighter still, so the three share a row in English too. */
private val ToolButton = PaddingValues(horizontal = Space.XS, vertical = Space.S)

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
    val onQuick: (Boolean) -> Unit,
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
 * A line opened on its own (the web's `.clip.open`): its text and translation to edit, its spoken words as chips to cut or bleep,
 * a cut of the whole line, split, merge and delete. Editing the text never moves a word's time or its bleep.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
internal fun OpenLine(data: OpenLineData, quick: Boolean, actions: LineActions, modifier: Modifier = Modifier, speaker: (@Composable () -> Unit)? = null) {
    val colors = MaterialTheme.colorScheme
    val id = data.line.id
    var caret by remember(id) { mutableIntStateOf(-1) }
    Surface(
        color = colors.surfaceContainerHigh,
        shape = RoundedCornerShape(Radius.Card),
        border = BorderStroke(2.dp, colors.primary),
        modifier = modifier.fillMaxWidth().testTag(Tags.LINE_OPEN),
    ) {
        Column(Modifier.padding(Space.M), verticalArrangement = Arrangement.spacedBy(Space.S)) {
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(Space.XS)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LineButton(t("סגור"), Tags.LINE_CLOSE, actions.onClose)
                    Spacer(Modifier.size(Space.XS))
                    LineButton(ltr(mmss(data.line.startMs)), Tags.LINE_SEEK, actions.onSeek)
                    speaker?.invoke()
                }
                LineButton(
                    if (data.allCut) t("החזר את כל השורה") else t("חתוך את כל השורה"),
                    Tags.LINE_CUT,
                    actions.onCutLine,
                    filled = if (data.allCut) colors.error to colors.onError else null,
                ) { Icon(EditorIcons.Cut, null, Modifier.size(18.dp)) }
            }
            LineField(id, data.spoken, t("טקסט השורה"), Tags.LINE_TEXT, rtl = !data.ltr, actions.onTextFocus, { caret = it }) { actions.onText(it, data.translation) }
            if (data.showTranslation) {
                TranslationLabelRow(data.translate, actions.onTranslate)
                LineField(id, data.translation, t("תרגום"), Tags.LINE_TRANSLATION, rtl = null, actions.onTextFocus, {}) { actions.onText(data.spoken, it) }
            }
            data.hidden?.let { HiddenTranslation(it, actions.onApprove) }
            WordPicker(data, quick, actions)
            // Three equal buttons, the icon over the name (the web's `.p-trio`); one under the other where a word does not fit.
            PanelPair(wrap = true) {
                LineButton(t("פצל כאן"), Tags.LINE_SPLIT, { actions.onSplit(caret) }, padding = ToolButton, stacked = true) { Icon(EditorIcons.Cut, null, Modifier.size(20.dp)) }
                LineButton(t("חבר עם הבאה"), Tags.LINE_MERGE, actions.onMerge, padding = ToolButton, stacked = true) { Icon(AppIcons.MergeDown, null, Modifier.size(20.dp)) }
                LineButton(t("מחק"), Tags.LINE_DELETE, actions.onDelete, color = colors.error, padding = ToolButton, stacked = true) { Icon(Icons.Filled.Delete, null, Modifier.size(20.dp)) }
            }
        }
    }
}

/** The open line's text box; while it has focus it stays in view over the keyboard. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LineField(
    id: Int,
    text: String,
    label: String,
    tag: String,
    rtl: Boolean?,
    onFocus: () -> Unit,
    onCaret: (Int) -> Unit,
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
        background = MaterialTheme.colorScheme.surfaceContainerLowest,
        modifier = Modifier.bringIntoViewRequester(requester).testTag(tag).semantics { contentDescription = label }.heightIn(min = 56.dp),
        onChange = onChange,
    )
}

@Composable
private fun LineButton(
    text: String,
    tag: String,
    onClick: () -> Unit,
    color: Color = MaterialTheme.colorScheme.onSurface,
    filled: Pair<Color, Color>? = null,
    padding: PaddingValues = TightButton,
    modifier: Modifier = Modifier,
    /** The icon over the name (buttons that share a row). */
    stacked: Boolean = false,
    icon: (@Composable () -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    FilledTonalButton(
        onClick = onClick,
        contentPadding = padding,
        shape = PanelCorners,
        // A clear box on the card (whose tone is the theme's usual button tone): a fill and an outline.
        border = if (filled == null) BorderStroke(1.dp, colors.outline) else null,
        colors = ButtonDefaults.filledTonalButtonColors(containerColor = filled?.first ?: colors.outlineVariant, contentColor = filled?.second ?: color),
        modifier = modifier.testTag(tag).heightIn(min = MinTouch),
    ) {
        if (stacked) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                icon?.invoke()
                Text(text, textAlign = TextAlign.Center)
            }
        } else {
            if (icon != null) {
                icon()
                Spacer(Modifier.size(Space.XS))
            }
            Text(text, textAlign = TextAlign.Center)
        }
    }
}

/**
 * The spoken words of the open line as chips (the web's `WordPicker`): a tap chooses a word, then it is cut from the video (or brought
 * back) or bleeped (or the bleep taken off). "Quick bleep" turns every tap into a bleep, to hide several words fast. The words are the
 * recording's: what the text was edited to does not change them.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun WordPicker(data: OpenLineData, quick: Boolean, actions: LineActions) {
    val colors = MaterialTheme.colorScheme
    if (data.words.isEmpty()) {
        Text(t("אין כאן מילים מזוהות. אפשר לחתוך את כל השורה."), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        return
    }
    val id = data.line.id
    var chosen by remember(id) { mutableStateOf<Int?>(null) }
    var stuck by remember(id) { mutableStateOf(false) }
    val word = data.words.firstOrNull { it.k == chosen }
    val requester = remember { BringIntoViewRequester() }
    // The actions of a word just chosen are shown (the sheet is short).
    LaunchedEffect(word?.k) { if (word != null) requester.bringIntoView() }
    Column(verticalArrangement = Arrangement.spacedBy(Space.S)) {
        // A narrow screen with large text: beside the button the hint would be a column of a few letters, so it goes above it.
        val narrow = LocalConfiguration.current.screenWidthDp / LocalDensity.current.fontScale < 300f
        val hint: @Composable (Modifier) -> Unit = { modifier ->
            Text(
                if (quick) t("צפצוף מהיר: כל נגיעה במילה מצפצפת אותה או מבטלת את הצפצוף.") else t("בחר מילה כדי לחתוך אותה מהסרטון או לצפצף אותה. עריכת הטקסט לא משנה את המילים ולא את הצפצופים."),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                modifier = modifier,
            )
        }
        val toggle: @Composable () -> Unit = {
            Surface(
                color = if (quick) colors.secondaryContainer else Color.Transparent,
                contentColor = if (quick) colors.onSecondaryContainer else colors.onSurface,
                shape = PanelCorners,
                border = BorderStroke(if (quick) 2.dp else 1.dp, if (quick) colors.onSurface else colors.outline),
            ) {
                Row(
                    Modifier
                        .testTag(Tags.QUICK_BLEEP)
                        .toggleable(quick, role = Role.Switch) { actions.onQuick(it); chosen = null; stuck = false }
                        .heightIn(min = MinTouch)
                        .padding(horizontal = Space.M),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Space.XS),
                ) {
                    if (quick) Icon(Icons.Filled.Check, null, Modifier.size(18.dp))
                    Text("♪ " + t("צפצוף מהיר"), style = MaterialTheme.typography.labelLarge, maxLines = 1)
                }
            }
        }
        if (narrow) {
            hint(Modifier.fillMaxWidth())
            toggle()
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.S)) {
                hint(Modifier.weight(1f))
                toggle()
            }
        }
        CompositionLocalProvider(LocalLayoutDirection provides if (data.ltr) LayoutDirection.Ltr else LayoutDirection.Rtl) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (w in data.words) {
                    WordChip(w, chosen == w.k && !quick) {
                        if (quick) {
                            stuck = actions.onBleepWord(w.k)
                        } else {
                            stuck = false
                            chosen = if (chosen == w.k) null else w.k
                        }
                    }
                }
            }
        }
        if (word != null && !quick) {
            PanelPair(Modifier.bringIntoViewRequester(requester)) {
                LineButton(
                    if (word.cut) t("החזר לסרטון") else t("חתוך מהסרטון"),
                    Tags.ACT_CUT,
                    { actions.onCutWord(word.k) },
                    filled = if (word.cut) colors.error to colors.onError else null,
                ) { Icon(EditorIcons.Cut, null, Modifier.size(18.dp)) }
                LineButton(
                    "♪ " + if (word.beeped) t("בטל צפצוף") else t("צפצף"),
                    Tags.ACT_BEEP,
                    { stuck = actions.onBleepWord(word.k) },
                    filled = if (word.beeped) colors.primary to colors.onPrimary else null,
                )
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
            contentColor = if (w.cut) colors.onError else colors.onSurface,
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
                    // A bleeped word is underlined in the bleeps' color (the web's `.word.beep`).
                    .drawBehind {
                        if (w.beeped) {
                            val h = 3.dp.toPx()
                            drawRect(amber, Offset(0f, size.height - h), Size(size.width, h))
                        }
                    }
                    .heightIn(min = WordChipHeight)
                    .widthIn(min = WordChipHeight)
                    .padding(horizontal = Space.M),
                contentAlignment = Alignment.Center,
            ) {
                Text(w.text, style = MaterialTheme.typography.bodyMedium, textDecoration = if (w.cut) TextDecoration.LineThrough else null)
            }
        }
    }
}
