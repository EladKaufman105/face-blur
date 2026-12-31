package com.elad.faceblur.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.elad.faceblur.edit.EditModel
import com.elad.faceblur.edit.EditorController
import com.elad.faceblur.edit.EditorController.LineTranslate
import com.elad.faceblur.edit.Speakers
import com.elad.faceblur.edit.Subtitles
import com.elad.faceblur.i18n.t
import com.elad.faceblur.subs.SubtitleStyle

/** A word of the split card: small and close, so a long sentence stays short. */
private val ChipHeight = 38.dp
private val ChipGap = 6.dp

/** What the subtitle editor shows. */
internal data class CueEditorData(
    /** "0:12.4 – 0:15.1". */
    val times: String,
    val spoken: String,
    val translation: String,
    val showTranslation: Boolean,
    val translate: LineTranslate,
    val hidden: HiddenKind?,
    /** Why the translation asked for here didn't come. */
    val failed: String?,
    /** Why a split was refused. */
    val refused: String? = null,
    val speaker: Int,
    val hasPrevious: Boolean,
    val hasNext: Boolean,
)

internal class CueEditorActions(
    val onSpoken: (String) -> Unit,
    val onTranslation: (String) -> Unit,
    val onTranslate: () -> Unit,
    val onApprove: () -> Unit,
    val onSpeaker: (Int) -> Unit,
    val onSplit: (Int) -> Unit,
    val onMerge: (previous: Boolean) -> Unit,
    val onCancel: () -> Unit,
    val onSave: () -> Unit,
)

/**
 * Edit the selected subtitle's text (and its translation, if there are translations), its speaker, split it or merge it. The dialog
 * holds a draft: Save keeps it in one undo step, Cancel leaves the subtitle as it was. A split or a merge saves the draft first.
 */
@Composable
fun CueEditorDialog(ctrl: EditorController, style: SubtitleStyle = SubtitleStyle()) {
    val c = ctrl.selectedCue
    if (c == null) {
        LaunchedEffect(Unit) { ctrl.cueEditor = false }
        return
    }
    // Only what the person changed is kept here: a field left alone shows the subtitle's own text (a translation asked for on the
    // line or in the panel may arrive while this is open), and Save writes nothing over it.
    var typedSpoken by remember(c.id) { mutableStateOf<String?>(null) }
    var typedTranslation by remember(c.id) { mutableStateOf<String?>(null) }
    var refused by remember(c.id) { mutableStateOf<String?>(null) }
    var fill by remember(c.id) { mutableStateOf<EditModel.Fill?>(null) }
    var approved by remember(c.id) { mutableStateOf<String?>(null) }
    var speaker by remember(c.id) { mutableStateOf<Int?>(null) }
    var failed by remember(c.id) { mutableStateOf<String?>(null) }
    var run by remember(c.id) { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    // A translation still on its way when the editor closes has nowhere to go.
    DisposableEffect(c.id) { onDispose { run?.cancel() } }

    fun spoken() = typedSpoken ?: c.srcText
    fun translation() = typedTranslation ?: c.otherText
    fun draft() = EditModel.LineDraft(c.id, typedSpoken?.trim() ?: c.srcText, typedTranslation?.trim() ?: c.otherText, fill, approved, speaker)

    @Suppress("UNUSED_VARIABLE") val v = ctrl.version
    val showTranslation = ctrl.hasTranslation
    val draft = draft()
    val hidden = if (showTranslation) ctrl.model.withDraft(draft) { hiddenKind(ctrl, it) } else null
    val order = ctrl.model.cues.sortedBy { it.startMs }.map { it.id }
    val at = ctrl.shown(c)

    val dismiss = {
        ctrl.cueEditor = false
        // A new subtitle left empty isn't kept.
        if (c.he.isBlank() && c.en.isBlank()) ctrl.deleteSelectedCue()
    }
    val actions = CueEditorActions(
        onSpoken = { typedSpoken = it; approved = null; failed = null; refused = null },
        onTranslation = { typedTranslation = it; approved = null; failed = null; refused = null },
        onTranslate = {
            val from = spoken() to translation()
            failed = null
            refused = null
            run = ctrl.translateDraft(draft()) { got, why ->
                // Dropped when the text or the translation changed meanwhile: the button stays.
                if (got != null && from == spoken() to translation()) {
                    fill = got
                    typedTranslation = got.parts[c.id].orEmpty()
                    approved = null
                }
                failed = why
            }
        },
        onApprove = { refused = null; approved = ctrl.model.withDraft(draft().copy(approved = null)) { ctrl.model.approvalStamp(it) } },
        onSpeaker = { speaker = it; refused = null },
        onSplit = { k ->
            // (A refusal is said in the editor's own line: the screen's notice is behind it.)
            if (ctrl.saveAndSplit(draft(), k)) ctrl.cueEditor = false else refused = ctrl.notice.also { ctrl.notice = null }
        },
        onMerge = { previous ->
            ctrl.cueEditor = false
            ctrl.saveAndMerge(draft(), previous)
        },
        onCancel = dismiss,
        onSave = {
            ctrl.cueEditor = false
            if (spoken().isBlank() && translation().isBlank()) ctrl.deleteSelectedCue() else ctrl.saveLine(draft())
        },
    )
    val data = CueEditorData(
        times = ltr(timecode(ctrl.cueRelUs(at.startMs))) + " – " + ltr(timecode(ctrl.cueRelUs(at.endMs))),
        spoken = spoken(),
        translation = translation(),
        showTranslation = showTranslation,
        translate = ctrl.lineTranslate(c.id, draft),
        hidden = hidden,
        failed = failed,
        refused = refused,
        speaker = (speaker ?: c.speaker).coerceAtLeast(1),
        hasPrevious = order.indexOf(c.id) > 0,
        hasNext = order.indexOf(c.id) in 0 until order.lastIndex,
    )
    Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        CueEditorCard(data, style, actions, Modifier.safeDrawingPadding().imePadding().padding(Space.S))
    }
}

/** The editor itself: the header, what scrolls, and Cancel and Save always in reach under it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CueEditorCard(data: CueEditorData, style: SubtitleStyle, actions: CueEditorActions, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Surface(
        color = colors.surfaceContainer,
        contentColor = colors.onSurface,
        shape = RoundedCornerShape(Radius.Sheet),
        modifier = modifier.widthIn(max = 420.dp).fillMaxWidth().testTag(Tags.CUE_EDITOR),
    ) {
        Column(Modifier.padding(horizontal = Space.L, vertical = Space.M), verticalArrangement = Arrangement.spacedBy(Space.M)) {
            FlowRow(Modifier.fillMaxWidth().padding(horizontal = Space.XS), horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(Space.XS)) {
                Text(t("עריכת כתובית"), style = MaterialTheme.typography.titleLarge)
                // (A range reads from its start to its end, also in a right-to-left language, as in the web app.)
                Text(data.times, style = MaterialTheme.typography.labelMedium.tnum().copy(textDirection = TextDirection.Ltr), color = colors.onSurfaceVariant)
            }
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Space.S)) {
                MenuCard {
                    Text(t("טקסט"), style = MaterialTheme.typography.titleSmall)
                    DraftField(data.spoken, t("טקסט"), Tags.CUE_TEXT, actions.onSpoken)
                }
                if (data.showTranslation) {
                    MenuCard {
                        TranslationLabelRow(data.translate, actions.onTranslate)
                        DraftField(data.translation, t("תרגום"), Tags.CUE_TRANSLATION, actions.onTranslation)
                        data.failed?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = colors.primary) }
                        data.hidden?.let { HiddenTranslation(it, actions.onApprove, boxed = true) }
                    }
                }
                MenuCard { Speaker(data.speaker, style, actions.onSpeaker) }
                SplitCard(data.spoken, actions.onSplit)
                data.refused?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = colors.primary, modifier = Modifier.testTag(Tags.CUE_REFUSED)) }
                PanelPair(wrap = true) {
                    PanelButton(t("מזג עם הקודמת"), { actions.onMerge(true) }, enabled = data.hasPrevious, onCard = true)
                    PanelButton(t("מזג עם הבאה"), { actions.onMerge(false) }, enabled = data.hasNext, onCard = true)
                }
            }
            PanelPair {
                OutlinedButton(onClick = actions.onCancel, shape = PanelCorners, modifier = Modifier.heightIn(min = MinTouch).testTag(Tags.CUE_CANCEL)) {
                    Text(t("ביטול"), style = MaterialTheme.typography.titleSmall, color = colors.onSurface, textAlign = TextAlign.Center)
                }
                Button(onClick = actions.onSave, shape = PanelCorners, modifier = Modifier.heightIn(min = MinTouch).testTag(Tags.CUE_SAVE)) {
                    Text(t("שמור"), style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center)
                }
            }
        }
    }
}

@Composable
private fun DraftField(text: String, label: String, tag: String, onChange: (String) -> Unit) {
    CueField(
        text,
        label,
        rtl = null,
        textStyle = MaterialTheme.typography.bodyLarge,
        background = MaterialTheme.colorScheme.surfaceContainerLowest,
        modifier = Modifier.testTag(tag).semantics { contentDescription = label }.heightIn(min = MinTouch),
        onChange = onChange,
    )
}

/** The label and the six dots on one row where they fit, the dots under it where they don't. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Speaker(speaker: Int, style: SubtitleStyle, onChange: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val touch = min(MinTouch, maxWidth / Speakers.MAX)
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Box(Modifier.height(MinTouch), contentAlignment = Alignment.CenterStart) {
                Text(t("דובר"), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
            }
            Row {
                for (n in 1..Speakers.MAX) {
                    val on = speaker == n
                    Box(
                        Modifier
                            .width(touch)
                            .height(MinTouch)
                            .clickable(role = Role.RadioButton) { onChange(n) }
                            .semantics {
                                contentDescription = t("דובר %d").format(n)
                                selected = on
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier.width(36.dp).height(36.dp).border(if (on) 2.dp else 0.dp, if (on) colors.onSurface else Color.Transparent, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) { SpeakerDot(n, style, 26.dp) }
                    }
                }
            }
        }
    }
}

/** The draft's words: a tap on one starts a new subtitle there, at its own time. Cutting and bleeping words are in the list. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SplitCard(spoken: String, onSplit: (Int) -> Unit) {
    val words = Subtitles.words(spoken)
    if (words.isEmpty()) return
    val colors = MaterialTheme.colorScheme
    val rtl = isRtlByFirstLetter(spoken) ?: (LocalLayoutDirection.current == LayoutDirection.Rtl)
    Surface(color = colors.surfaceContainerHigh, shape = RoundedCornerShape(Radius.Card), border = if (colors.isLight) BorderStroke(1.dp, colors.outlineVariant) else null, modifier = Modifier.fillMaxWidth().testTag(Tags.CUE_SPLIT)) {
        Column(Modifier.padding(Space.M), verticalArrangement = Arrangement.spacedBy(Space.S)) {
            Text(t("פיצול: הקש על המילה שתתחיל כתובית חדשה"), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
            CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(ChipGap), verticalArrangement = Arrangement.spacedBy(ChipGap)) {
                    words.forEachIndexed { i, w ->
                        // (A plain box, not a Material chip: a chip takes 48 dp of room, which is what left the gaps.)
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(Radius.Control))
                                .background(colors.outlineVariant.copy(alpha = if (i > 0) 1f else 0.4f))
                                .clickable(enabled = i > 0, role = Role.Button) { onSplit(i) }
                                .heightIn(min = ChipHeight)
                                .widthIn(min = ChipHeight)
                                .padding(horizontal = Space.M),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(w, style = MaterialTheme.typography.bodyMedium, color = if (i > 0) colors.onSurface else colors.onSurface.copy(alpha = 0.4f))
                        }
                    }
                }
            }
        }
    }
}
