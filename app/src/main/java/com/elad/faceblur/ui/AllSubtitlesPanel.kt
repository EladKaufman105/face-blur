package com.elad.faceblur.ui

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.semantics.heading
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.State
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.elad.faceblur.edit.EditorController
import com.elad.faceblur.edit.SplitRule
import com.elad.faceblur.edit.Speakers
import com.elad.faceblur.subs.SubLanguages
import com.elad.faceblur.subs.SubtitleStyle
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import com.elad.faceblur.i18n.t
import com.elad.faceblur.i18n.tc
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** The items above the first line in the list. */
private const val LIST_HEAD = 1

private val WordChoices = listOf(1, 2, 3, 4, 5, 6, 8)
private val CharChoices = listOf(10, 15, 20, 25, 32, 42)

/**
 * How the subtitles are cut, after they're made: by spoken words (TikTok-style 1-3) or by
 * characters, up to whole sentences. Every change re-cuts from the whole sentences.
 */
@Composable
fun SplitControls(ctrl: EditorController) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.M)) {
        SplitControls(ctrl.split) { ctrl.changeSplit(it) }
        val t = ctrl.subTiming
        NoGapsSwitch(t.noGaps) { ctrl.changeTiming(ctrl.subTiming.copy(noGaps = it)) }
        TimingControls(t.shiftMs) { ctrl.changeTiming(ctrl.subTiming.copy(shiftMs = it)) }
    }
}

/**
 * The same choices on a plain value (a template's, where there is no video to cut yet). [endMargin]: the panel's margin at the row's
 * end, which the row of lengths scrolls over, to the panel's edge (0 inside a card).
 */
@Composable
fun SplitControls(split: SplitRule, endMargin: Dp = Space.L, onChange: (SplitRule) -> Unit) {
    var byChars by remember { mutableStateOf(split.chars > 0) }
    // Whole sentence first, then the lengths of the unit shown. The unit only changes what is listed: a length re-cuts, the unit doesn't.
    val rules = listOf(SplitRule()) + (if (byChars) CharChoices.map { SplitRule(chars = it) } else WordChoices.map { SplitRule(words = it) })
    val style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
    val bold = style.copy(fontWeight = FontWeight.ExtraBold)
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    fun widthOf(text: String) = with(density) { measurer.measure(text, bold, softWrap = false).size.width.toDp() }
    // Fixed widths, measured in the chosen one's weight: choosing changes no chip's size. All the numbers are as wide as each other.
    val sentenceWidth = maxOf(MinTouch, widthOf(t("משפט שלם")) + Space.M * 2)
    val numberLeast = maxOf(MinTouch, (WordChoices + CharChoices).maxOf { widthOf("$it") } + Space.M)
    val unitWidth = maxOf(widthOf(t("מילים")), widthOf(t("תווים"))) + Space.M + Space.XS + UNIT_ARROW + Space.XS
    BoxWithConstraints(Modifier.fillMaxWidth().testTag(Tags.SPLIT_CONTROL)) {
        // With large text there may be no room beside the unit for the whole sentence and a glimpse of the next: the unit goes above.
        val stacked = unitWidth + Space.S + sentenceWidth + Space.S + numberLeast / 2 > maxWidth
        // The row's edge cuts a number (at 0.4 to 0.75 of it), to show there is more to scroll to: the numbers widen only as much as that needs.
        val room = (if (stacked) maxWidth else maxWidth - unitWidth - Space.S) + endMargin - sentenceWidth - Space.S
        val whole = ((room - numberLeast * 0.4f) / (numberLeast + Space.S)).toInt().coerceAtLeast(0)
        // (With room for hardly one, that one is cut nearer its end, so that it isn't too wide.)
        val numberWidth = maxOf(numberLeast, (room - Space.S * whole) / (whole + if (whole > 0) 0.75f else 0.85f))
        val unit: @Composable () -> Unit = { SplitUnit(byChars, unitWidth, style) { byChars = it } }
        val row: @Composable (Modifier) -> Unit = { m ->
            LengthRow(rules, split, byChars, sentenceWidth, numberWidth, endMargin, style, m, onChange)
        }
        if (stacked) {
            Column(verticalArrangement = Arrangement.spacedBy(Space.S)) {
                unit()
                row(Modifier.fillMaxWidth())
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(Space.S), verticalAlignment = Alignment.CenterVertically) {
                unit()
                row(Modifier.weight(1f))
            }
        }
    }
}

private val UNIT_ARROW = 20.dp
private val ROW_FADE = 16.dp

/** Words or characters: a button that names the unit and opens a menu of the two. */
@Composable
private fun SplitUnit(byChars: Boolean, width: Dp, style: TextStyle, onPick: (Boolean) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val name = if (byChars) t("תווים") else t("מילים")
    Box {
        Row(
            Modifier
                .width(width)
                .heightIn(min = MinTouch)
                .testTag(Tags.SPLIT_BY)
                .clip(PanelChipCorners)
                .background(colors.surfaceContainerHigh)
                .clickable(role = Role.DropdownList) { open = true }
                .semantics { contentDescription = t("חלוקת הכתוביות") + ": " + name }
                .padding(start = Space.M, end = Space.XS),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(name, style = style, color = colors.onSurface, maxLines = 1, softWrap = false, modifier = Modifier.weight(1f))
            Icon(Icons.Filled.KeyboardArrowDown, null, Modifier.size(UNIT_ARROW), tint = colors.onSurfaceVariant)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for ((chars, label) in listOf(false to t("מילים"), true to t("תווים"))) {
                DropdownMenuItem(
                    text = { Text(label) },
                    trailingIcon = if (chars == byChars) ({ Icon(Icons.Filled.Check, null, Modifier.size(18.dp)) }) else null,
                    onClick = { open = false; onPick(chars) },
                    modifier = Modifier.testTag(Tags.splitUnit(chars)).semantics { selected = chars == byChars },
                )
            }
        }
    }
}

/** What a chip says to a screen reader: its number alone doesn't name the unit. */
private fun lengthName(rule: SplitRule): String = when {
    rule.isSentence -> t("משפט שלם")
    rule.chars > 0 -> tc(rule.chars, "עד %d תווים")
    rule.words == 1 -> t("עד מילה אחת")
    else -> tc(rule.words, "עד %d מילים")
}

/**
 * The lengths of a subtitle in one row that scrolls sideways, over [endMargin] to the panel's edge. An edge with more
 * beyond it fades. The chosen one (a fill and a 2 dp border, as the app's other choices) is in view when the row appears and when the
 * unit changes; choosing moves nothing.
 */
@Composable
private fun LengthRow(
    rules: List<SplitRule>,
    split: SplitRule,
    byChars: Boolean,
    sentenceWidth: Dp,
    numberWidth: Dp,
    endMargin: Dp,
    style: TextStyle,
    modifier: Modifier,
    onChange: (SplitRule) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val scroll = rememberScrollState()
    var viewport by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    LaunchedEffect(byChars) {
        snapshotFlow { viewport > 0 && scroll.maxValue != Int.MAX_VALUE }.first { it }
        // (A frame on, the other unit's row is laid out.)
        withFrameNanos { }
        val i = rules.indexOfFirst { if (it.isSentence) split.isSentence else it == split }
        if (i < 0) {
            scroll.scrollTo(0)
        } else {
            with(density) {
                // From the row's start.
                val widths = rules.map { (if (it.isSentence) sentenceWidth else numberWidth).roundToPx() }
                val start = widths.take(i).sum() + i * Space.S.roundToPx()
                val end = start + widths[i]
                val fade = ROW_FADE.roundToPx()
                val from = scroll.value
                val seen = start >= from + (if (from > 0) fade else 0) && end <= from + viewport - (if (from < scroll.maxValue) fade else 0)
                if (!seen) scroll.scrollTo((start + end - viewport) / 2)
            }
        }
    }
    Box(
        modifier
            // The row runs on over the panel's end margin, to its edge.
            .layout { measurable, constraints ->
                val wide = constraints.maxWidth + endMargin.roundToPx()
                val row = measurable.measure(constraints.copy(minWidth = wide, maxWidth = wide))
                layout(constraints.maxWidth, row.height) { row.placeRelative(0, 0) }
            }
            .testTag(Tags.SPLIT_ROW)
            .onSizeChanged { viewport = it.width }
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                // The start is the right side in Hebrew.
                val left = if (rtl) scroll.canScrollForward else scroll.canScrollBackward
                val right = if (rtl) scroll.canScrollBackward else scroll.canScrollForward
                val w = ROW_FADE.toPx()
                if (left) {
                    drawRect(Brush.horizontalGradient(listOf(Color.Transparent, Color.Black), 0f, w), size = Size(w, size.height), blendMode = BlendMode.DstIn)
                }
                if (right) {
                    drawRect(Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), size.width - w, size.width), Offset(size.width - w, 0f), Size(w, size.height), blendMode = BlendMode.DstIn)
                }
            },
    ) {
        Row(
            Modifier
                .horizontalScroll(scroll)
                .padding(end = endMargin)
                .selectableGroup()
                .semantics { contentDescription = t("חלוקת הכתוביות") },
            horizontalArrangement = Arrangement.spacedBy(Space.S),
        ) {
            for (rule in rules) {
                val on = if (rule.isSentence) split.isSentence else split == rule
                val name = lengthName(rule)
                key(rule) {
                    Surface(
                        shape = PanelChipCorners,
                        color = if (on) colors.surfaceContainerHighest else Color.Transparent,
                        border = BorderStroke(if (on) 2.dp else 1.dp, if (on) colors.onSurface else colors.outline),
                        modifier = Modifier
                            .testTag(Tags.length(rule.words, rule.chars))
                            // (So the press ripple keeps to the chip's round corners.)
                            .clip(PanelChipCorners)
                            .selectable(selected = on, role = Role.Checkbox) { onChange(rule) }
                            .semantics { contentDescription = name },
                    ) {
                        Box(
                            Modifier.width(if (rule.isSentence) sentenceWidth else numberWidth).heightIn(min = MinTouch).padding(vertical = Space.S),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                if (rule.isSentence) name else ltr("${if (rule.chars > 0) rule.chars else rule.words}"),
                                style = style,
                                fontWeight = if (on) FontWeight.ExtraBold else FontWeight.Bold,
                                color = if (on) colors.onSurface else colors.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * The one page that edits subtitle words (Subtitles > Text, the web's list): a lazy list of compact lines; a tap opens one line alone,
 * to edit its text, cut and bleep its words, split, merge or delete it. The bleep settings and saving the SRT are at its top.
 * Each line reads only what it shows, so typing and playing draw again only the lines that change.
 */
@Composable
fun AllSubtitlesPanel(ctrl: EditorController, modifier: Modifier = Modifier, style: SubtitleStyle = SubtitleStyle()) {
    val ids by remember(ctrl) {
        derivedStateOf(structuralEqualityPolicy()) {
            ctrl.version
            ctrl.model.cues.sortedBy { it.startMs }.map { it.id }
        }
    }
    val nowId = remember(ctrl) {
        derivedStateOf {
            ctrl.version
            val ms = ctrl.nowMs
            ctrl.shownCueAt(ms)?.id
        }
    }
    val speakers by remember(ctrl) {
        derivedStateOf {
            ctrl.version
            ctrl.model.cues.maxOfOrNull { it.speaker } ?: 0
        }
    }
    val openWarned by remember(ctrl) {
        derivedStateOf {
            ctrl.version
            val c = ctrl.openLineId?.let { ctrl.model.cue(it) }
            if (c != null && ctrl.audio.maskWords && ctrl.model.analysis(c).warn) c.id else null
        }
    }
    var findOpen by remember { mutableStateOf(false) }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val reduced = reducedMotion()
    val saveSrt = rememberSrtSave(ctrl)
    val saveEditCopy = rememberSrtEditCopy(ctrl)
    suspend fun show(index: Int) {
        if (reduced) list.scrollToItem(index + LIST_HEAD) else list.animateScrollToItem(index + LIST_HEAD)
    }
    // Bleeped words with no subtitle are never out of view; a request for the bleep settings scrolls to the top, where they are.
    BleepWatch(ctrl)
    LaunchedEffect(ctrl.bleepReveal) {
        if (ctrl.bleepReveal) {
            try {
                list.scrollToItem(0)
            } finally {
                ctrl.bleepReveal = false
            }
        }
    }
    // Back closes the open line first, then the panel.
    BackHandler(enabled = ctrl.openLineId != null) { ctrl.openLineId = null }
    // The header already says the list's name, unless it shows the group's tabs instead.
    val titled = (LocalPanelTabs.current?.tabs?.size ?: 0) > 1
    // The open line is gone (deleted, undone): nothing stays open. No line left at all: the panel that makes them.
    LaunchedEffect(ids) {
        ctrl.openLineId?.let { if (it !in ids) ctrl.openLineId = null }
        if (ids.isEmpty()) ctrl.subsSheet = true
    }
    // An opened line comes into view (when it opens or is asked for again: not as the text is typed).
    LaunchedEffect(ctrl.openLineId, ctrl.lineReveal) {
        val i = ids.indexOf(ctrl.openLineId)
        if (i >= 0) show(i)
    }
    // Follow the playback (not away from a line being edited).
    LaunchedEffect(nowId.value, ctrl.playing) {
        val i = ids.indexOf(nowId.value)
        if (ctrl.playing && i >= 0 && ctrl.openLineId == null) show(i)
    }
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth()) {
            PanelHeader(t("הטקסט"), Feature.SUBTITLES.tint, { ctrl.listEditor = false })
            openWarned?.let { OpenLineWarning(it, Modifier.padding(horizontal = Space.L, vertical = Space.XS)) }
            LazyColumn(
                Modifier.fillMaxWidth().weight(1f).testTag(Tags.LINE_LIST),
                state = list,
                contentPadding = PaddingValues(start = Space.L, end = Space.L, bottom = Space.L),
                verticalArrangement = Arrangement.spacedBy(Space.S),
            ) {
                // One item above the lines, so the list's own actions scroll away with them (LIST_HEAD).
                item(key = "head") {
                    ListHead(ctrl, ids.size, titled, saveSrt, saveEditCopy)
                }
                items(ids, key = { it }, contentType = { "line" }) { id ->
                    if (ctrl.openLineId == id) OpenLineItem(ctrl, id, style, speakers) else LineItem(ctrl, id, style, speakers, nowId)
                }
                item(key = "tools") {
                    // Space.M between the blocks (and from the last line: the list's Space.S and this).
                    Column(Modifier.padding(top = Space.XS), verticalArrangement = Arrangement.spacedBy(Space.M)) {
                        PanelActions {
                            ActionItem(
                                Icons.Filled.Add, t("הוסף כתובית כאן"),
                                {
                                    val id = ctrl.addCueHere(dialog = false)
                                    // The new line is not selected on the timeline: the list is where it is edited.
                                    ctrl.selectCue(null)
                                    val i = ctrl.model.cues.sortedBy { it.startMs }.indexOfFirst { it.id == id }
                                    if (i >= 0) scope.launch { show(i) }
                                },
                                Modifier.testTag(Tags.LINE_ADD), tint = Feature.SUBTITLES.tint,
                            )
                            ActionItem(Icons.Filled.Search, t("חפש והחלף"), { findOpen = !findOpen }, opens = !findOpen, on = findOpen, tint = Feature.SUBTITLES.tint)
                        }
                        if (findOpen) FindReplace(ctrl)
                        SplitControls(ctrl)
                        if (!ctrl.subsBusy) SrtImportButton(ctrl)
                    }
                }
            }
        }
    }
}

/** The list's top: its name and count, what a tap does, the bleep settings and saving the SRT. */
@Composable
private fun ListHead(ctrl: EditorController, count: Int, titled: Boolean, saveSrt: () -> Unit, saveEditCopy: () -> Unit) {
    val anyWords by remember(ctrl) {
        derivedStateOf {
            ctrl.version
            ctrl.model.words.isNotEmpty() || ctrl.model.bleeps.isNotEmpty()
        }
    }
    val bleeped by remember(ctrl) {
        derivedStateOf {
            ctrl.version
            ctrl.model.bleeps.isNotEmpty()
        }
    }
    val shows by remember(ctrl) {
        derivedStateOf {
            ctrl.version
            ctrl.srtShowsBleeps
        }
    }
    ListTop(count, titled, shows, bleeped, ctrl.subsBusy, saveSrt, saveEditCopy) { if (anyWords) BleepSettings(ctrl) }
}

/**
 * [ListHead] on plain values. [shows]: the SRT shows the bleeped words (said on its button); [bleeped]: words are bleeped, so a masked
 * file has stars and a copy for editing is offered.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ListTop(
    count: Int,
    /** The list's name is shown here (the panel's header shows tabs instead). */
    titled: Boolean,
    shows: Boolean,
    bleeped: Boolean,
    busy: Boolean,
    saveSrt: () -> Unit,
    saveEditCopy: () -> Unit,
    bleeps: @Composable () -> Unit,
) {
    // The gap over it is the header's; Space.M between its blocks, and to the first line (the list's Space.S and this).
    Column(Modifier.fillMaxWidth().padding(bottom = Space.XS), verticalArrangement = Arrangement.spacedBy(Space.M)) {
        if (titled) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(t("הטקסט"), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f).semantics { heading() })
                Text(ltr("$count"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Space.S), verticalAlignment = Alignment.CenterVertically) {
            Text(t("הקש על שורה כדי לערוך אותה, לחתוך או לצפצף מילים."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            if (!titled) Text(ltr("$count"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        bleeps()
        // The subtitles as .srt files now, without exporting: the masked file, and quietly (when words are bleeped) a copy for editing.
        PanelActions {
            ActionItem(
                AppIcons.Download, if (shows) t("שמור כתוביות (SRT, בלי הסתרה)") else t("שמור כתוביות (SRT)"), saveSrt,
                Modifier.testTag(Tags.SRT_SAVE), enabled = !busy, tint = Feature.SUBTITLES.tint,
            )
            if (bleeped && !shows) {
                ActionItem(
                    AppIcons.Download, t("שמור SRT לעריכה, בלי הסתרה"), saveEditCopy, Modifier.testTag(Tags.SRT_EDIT),
                    enabled = !busy, tint = Feature.SUBTITLES.tint,
                )
            }
        }
    }
}

/** What [LineRow] shows of subtitle [id] (null: it is gone). */
internal fun lineData(ctrl: EditorController, id: Int): LineData? {
    ctrl.version
    val m = ctrl.model
    val c = m.cue(id) ?: return null
    val bleeped = m.bleepedSet()
    val words = c.wi.orEmpty()
    return LineData(
        id = c.id,
        startMs = ctrl.shown(c).startMs,
        text = c.srcText.trim(),
        translation = c.otherText,
        cutN = words.count { m.wordCut(it) },
        beepN = words.count { it in bleeped },
        gone = m.lineGone(c),
        warn = ctrl.audio.maskWords && m.analysis(c).warn,
        translationHidden = ctrl.translationHidden(c),
        speaker = c.speaker,
        persian = ctrl.translationHidden(c) && ctrl.isPersian(c),
        says = ctrl.translationHidden(c) && m.translationSaysBleeped(c),
        coming = ctrl.translationHidden(c) && c.group in ctrl.autoTranslate.coming,
        unknown = ctrl.translationHidden(c) && m.approvalStamp(c).isEmpty(),
    )
}

/** The open line [id] (null: it is gone). */
internal fun openLineData(ctrl: EditorController, id: Int): OpenLineData? {
    val line = lineData(ctrl, id) ?: return null
    val m = ctrl.model
    val c = m.cue(id) ?: return null
    val bleeped = m.bleepedSet()
    return OpenLineData(
        line = line,
        spoken = c.srcText,
        translation = c.otherText,
        showTranslation = ctrl.hasTranslation,
        ltr = c.spokenLtr,
        words = c.wi.orEmpty().filter { it in m.words.indices }.map { WordData(it, m.words[it].text.trim(), m.wordCut(it), it in bleeped) },
        allCut = m.lineCut(c),
        translate = ctrl.lineTranslate(id),
        hidden = hiddenKind(ctrl, c),
    )
}

private fun seekToLine(ctrl: EditorController, startMs: Long) = ctrl.seek(ctrl.frameAt(ctrl.cueRelUs(startMs + 10)))

@Composable
private fun LineItem(ctrl: EditorController, id: Int, style: SubtitleStyle, speakers: Int, nowId: State<Int?>) {
    val data by remember(ctrl, id) { derivedStateOf(structuralEqualityPolicy()) { lineData(ctrl, id) } }
    val now by remember(nowId, id) { derivedStateOf { nowId.value == id } }
    val c = data ?: return
    LineRow(
        c,
        now,
        onOpen = {
            ctrl.openLineId = id
            if (!now) seekToLine(ctrl, c.startMs)
        },
        // Who says it, once there is more than one.
        speaker = if (speakers > 1) ({ SpeakerButton(c.speaker, style) { ctrl.setSpeaker(id, it) } }) else null,
    )
}

@Composable
private fun OpenLineItem(ctrl: EditorController, id: Int, style: SubtitleStyle, speakers: Int) {
    val data by remember(ctrl, id) { derivedStateOf(structuralEqualityPolicy()) { openLineData(ctrl, id) } }
    val d = data ?: return
    val actions = remember(ctrl, id) {
        LineActions(
            onClose = { ctrl.openLineId = null },
            onSeek = { ctrl.model.cue(id)?.let { seekToLine(ctrl, ctrl.shown(it).startMs) } },
            onCutLine = { ctrl.toggleCutLine(id) },
            onTextFocus = ctrl::beginTextEdit,
            onText = { spoken, translation -> ctrl.typeCueText(id, spoken, translation) },
            onCutWord = ctrl::toggleCutRecorded,
            onBleepWord = { ctrl.toggleBleepWord(it) },
            onQuick = { ctrl.quickBleep = it },
            onSplit = { ctrl.splitCueAtCaret(id, it) },
            onMerge = { ctrl.mergeCueWithNext(id) },
            onDelete = {
                ctrl.openLineId = null
                ctrl.deleteCue(id)
            },
            onTranslate = { ctrl.translateLine(id) },
            onApprove = { ctrl.approveTranslation(id) },
        )
    }
    Column(verticalArrangement = Arrangement.spacedBy(Space.S)) {
        LooseTimesNotice(ctrl)
        OpenLine(
            d,
            ctrl.quickBleep,
            actions,
            speaker = if (speakers > 1) ({ SpeakerButton(d.line.speaker, style) { ctrl.setSpeaker(id, it) } }) else null,
        )
    }
}

@Composable
private fun FindReplace(ctrl: EditorController) {
    var find by remember { mutableStateOf("") }
    var repl by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { CueField(find, t("חפש"), rtl = null) { find = it; result = null } }
            Box(Modifier.weight(1f)) { CueField(repl, t("החלף ב…"), rtl = null) { repl = it; result = null } }
        }
        PanelButton(t("החלף הכל"), {
            val n = ctrl.replaceInSubtitles(find, repl)
            result = if (n == 0) t("לא נמצא") else t("הוחלפו %d").format(n)
        }, Modifier.fillMaxWidth(), enabled = find.isNotEmpty())
        result?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary) }
    }
}

/** Who says a subtitle: a dot in the speaker's color; tap to choose. */
@Composable
fun SpeakerButton(speaker: Int, style: SubtitleStyle, onChange: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val s = speaker.coerceAtLeast(1)
    Box {
        Box(
            Modifier
                .size(40.dp)
                .clip(CircleShape)
                .clickable { open = true }
                .semantics { contentDescription = t("דובר %d").format(s) },
            contentAlignment = Alignment.Center,
        ) { SpeakerDot(s, style, 24.dp) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (n in 1..Speakers.MAX) {
                DropdownMenuItem(
                    text = { Text(t("דובר %d").format(n)) },
                    leadingIcon = { SpeakerDot(n, style, 20.dp) },
                    trailingIcon = if (n == s) ({ Icon(Icons.Filled.Check, null, Modifier.size(18.dp)) }) else null,
                    onClick = { open = false; onChange(n) },
                )
            }
        }
    }
}

/** A speaker's color with its number on it. */
@Composable
fun SpeakerDot(n: Int, style: SubtitleStyle, size: androidx.compose.ui.unit.Dp) {
    val c = Color(style.speakerColor(n))
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .background(c)
            .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            "$n",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = if (c.luminance() > 0.5f) Color.Black else Color.White,
        )
    }
}

/** Whether [text] reads right to left by its first letter; null: it has none. */
internal fun isRtlByFirstLetter(text: String): Boolean? =
    text.firstOrNull { it.isLetter() }?.let { SubLanguages.isRtlText(it.toString()) }

/**
 * A compact text field that follows outside changes (undo, find and replace) without
 * moving the cursor while typing. [rtl] null: by the text.
 */
@Composable
internal fun CueField(
    text: String,
    hint: String,
    rtl: Boolean?,
    modifier: Modifier = Modifier,
    onFocus: () -> Unit = {},
    onCaret: (Int) -> Unit = {},
    onFocusState: (Boolean) -> Unit = {},
    textStyle: TextStyle? = null,
    background: Color? = null,
    onChange: (String) -> Unit,
) {
    var value by remember { mutableStateOf(TextFieldValue(text)) }
    // (By its first letter: an English translation under a Hebrew screen starts on the left, with its period at its end.)
    @Suppress("NAME_SHADOWING") val rtl = rtl ?: isRtlByFirstLetter(text)
    LaunchedEffect(text) {
        if (value.text != text) value = TextFieldValue(text, TextRange(text.length))
    }
    val colors = MaterialTheme.colorScheme
    val dir = when (rtl) {
        true -> LayoutDirection.Rtl
        false -> LayoutDirection.Ltr
        null -> LocalLayoutDirection.current
    }
    CompositionLocalProvider(LocalLayoutDirection provides dir) {
        val style = textStyle ?: MaterialTheme.typography.bodyMedium
        BasicTextField(
            value = value,
            onValueChange = { nv ->
                value = nv
                onCaret(nv.selection.start)
                if (nv.text != text) onChange(nv.text)
            },
            textStyle = style.copy(
                color = colors.onSurface,
                textDirection = if (rtl == null) TextDirection.Content else if (rtl) TextDirection.Rtl else TextDirection.Ltr,
            ),
            cursorBrush = SolidColor(colors.primary),
            modifier = modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(Radius.Control))
                .background(background ?: if (LocalOnCard.current) raisedColor else colors.surfaceContainerHigh)
                .onFocusChanged {
                    onFocusState(it.isFocused)
                    if (it.isFocused) onFocus()
                }
                .padding(horizontal = 10.dp, vertical = 8.dp),
            decorationBox = { inner ->
                Box {
                    if (value.text.isEmpty()) {
                        Text(hint, style = style, color = colors.onSurfaceVariant.copy(alpha = 0.6f))
                    }
                    inner()
                }
            },
        )
    }
}
