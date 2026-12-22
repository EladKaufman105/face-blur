package com.elad.faceblur.ui

import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.TextStyle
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
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.elad.faceblur.edit.EditorController
import com.elad.faceblur.edit.SplitRule
import com.elad.faceblur.edit.Speakers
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
import androidx.activity.compose.BackHandler
import kotlinx.coroutines.launch

/** The items above the first line in the list. */
private const val LIST_HEAD = 1

private val WordChoices = listOf(1, 2, 3, 4, 5, 6, 8)
private val CharChoices = listOf(10, 15, 20, 25, 32, 42)

/**
 * How the subtitles are cut, after they're made: by spoken words (TikTok-style 1-3) or by
 * characters, up to whole sentences. Every change re-cuts from the whole sentences.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SplitControls(ctrl: EditorController) = SplitControls(ctrl.split) { ctrl.changeSplit(it) }

/** The same choices on a plain value (a template's, where there is no video to cut yet). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SplitControls(split: SplitRule, onChange: (SplitRule) -> Unit) {
    var byChars by remember { mutableStateOf(split.chars > 0) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Caption(t("חלוקת הכתוביות"))
            Spacer(Modifier.weight(1f))
            Box(Modifier.width(180.dp)) {
                Segments(listOf(false to t("מילים"), true to t("תווים")), byChars) { byChars = it }
            }
        }
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val choices = if (byChars) CharChoices else WordChoices
            for (n in choices) {
                val rule = if (byChars) SplitRule(chars = n) else SplitRule(words = n)
                FilterChip(
                    selected = split == rule,
                    onClick = { onChange(rule) },
                    label = { Text(if (byChars) t("עד %d").format(n) else ltr("$n")) },
                )
            }
            FilterChip(
                selected = split.isSentence,
                onClick = { onChange(SplitRule()) },
                label = { Text(t("משפט שלם")) },
            )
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
            ctrl.model.cues.firstOrNull { ms >= it.startMs && ms < it.endMs }?.id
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
                item(key = "add") {
                    FilledTonalButton(
                        onClick = {
                            val id = ctrl.addCueHere(dialog = false)
                            // The new line is not selected on the timeline: the list is where it is edited.
                            ctrl.selectCue(null)
                            val i = ctrl.model.cues.sortedBy { it.startMs }.indexOfFirst { it.id == id }
                            if (i >= 0) scope.launch { show(i) }
                        },
                        modifier = Modifier.heightIn(min = MinTouch).testTag(Tags.LINE_ADD),
                    ) {
                        Icon(Icons.Filled.Add, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(t("הוסף כתובית כאן"))
                    }
                }
                item(key = "tools") {
                    Column(verticalArrangement = Arrangement.spacedBy(Space.S)) {
                        FilterChip(
                            selected = findOpen,
                            onClick = { findOpen = !findOpen },
                            label = { Text(t("חפש והחלף")) },
                            leadingIcon = { Icon(Icons.Filled.Search, null, Modifier.size(18.dp)) },
                            modifier = Modifier.heightIn(min = 44.dp),
                        )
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
    Column(Modifier.fillMaxWidth().padding(top = Space.S), verticalArrangement = Arrangement.spacedBy(Space.S)) {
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
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.S)) {
            FilledTonalButton(onClick = saveSrt, enabled = !busy, modifier = Modifier.heightIn(min = MinTouch).testTag(Tags.SRT_SAVE)) {
                Text(if (shows) t("שמור כתוביות (SRT, בלי הסתרה)") else t("שמור כתוביות (SRT)"))
            }
            if (bleeped && !shows) {
                TextButton(onClick = saveEditCopy, enabled = !busy, modifier = Modifier.heightIn(min = MinTouch).testTag(Tags.SRT_EDIT)) {
                    Text(t("הורד SRT") + " " + t("(בלי הסתרה, לעריכה)"), color = MaterialTheme.colorScheme.onSurfaceVariant, textDecoration = TextDecoration.Underline)
                }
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
        startMs = c.startMs,
        text = c.srcText.trim(),
        translation = c.otherText,
        cutN = words.count { m.wordCut(it) },
        beepN = words.count { it in bleeped },
        gone = m.lineGone(c),
        warn = ctrl.audio.maskWords && m.analysis(c).warn,
        translationHidden = ctrl.translationHidden(c),
        speaker = c.speaker,
    )
}

/** The open line [id] (null: it is gone). */
internal fun openLineData(ctrl: EditorController, id: Int): OpenLineData? {
    val line = lineData(ctrl, id) ?: return null
    val m = ctrl.model
    val c = m.cue(id) ?: return null
    val bleeped = m.bleepedSet()
    val english = c.src == "en" || (c.src == "" && c.he.isBlank() && c.en.isNotBlank())
    return OpenLineData(
        line = line,
        spoken = c.srcText,
        translation = c.otherText,
        showTranslation = ctrl.hasTranslation,
        english = english,
        words = c.wi.orEmpty().filter { it in m.words.indices }.map { WordData(it, m.words[it].text.trim(), m.wordCut(it), it in bleeped) },
        allCut = m.lineCut(c),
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
            onSeek = { ctrl.model.cue(id)?.let { seekToLine(ctrl, it.startMs) } },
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
        )
    }
    OpenLine(
        d,
        ctrl.quickBleep,
        actions,
        speaker = if (speakers > 1) ({ SpeakerButton(d.line.speaker, style) { ctrl.setSpeaker(id, it) } }) else null,
    )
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
            FilledTonalButton(onClick = {
                val n = ctrl.replaceInSubtitles(find, repl)
                result = if (n == 0) t("לא נמצא") else t("הוחלפו %d").format(n)
            }, enabled = find.isNotEmpty()) { Text(t("החלף הכל")) }
        }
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
                .background(background ?: colors.surfaceContainerHigh)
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
