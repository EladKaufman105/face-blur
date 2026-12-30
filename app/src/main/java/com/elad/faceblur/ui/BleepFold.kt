package com.elad.faceblur.ui

import androidx.compose.material.icons.filled.Delete
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.elad.faceblur.edit.EditorController
import com.elad.faceblur.i18n.t
import com.elad.faceblur.i18n.tc

/** A bleeped word that no subtitle holds: [k] its place in the recording's words. */
internal data class OrphanWord(val k: Int, val text: String, val startMs: Long)

/**
 * The bleep settings, a collapsed section at the top of the subtitles list (the web's `.bleep-set`): what replaces a bleeped word, whether
 * the subtitles hide it too, clearing, and the bleeped words that no subtitle holds (each listed, restorable). Words are bleeped in the
 * lines themselves. [hint]: there are lines to tap.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BleepFold(
    count: Int,
    tone: Boolean,
    maskWords: Boolean,
    orphans: List<OrphanWord>,
    open: Boolean,
    onOpen: (Boolean) -> Unit,
    onTone: (Boolean) -> Unit,
    onMaskWords: (Boolean) -> Unit,
    onRestore: (Int) -> Unit,
    onRemoveOrphans: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
    hint: Boolean = true,
) {
    // What the closed section still says: how many, that the words show in the subtitles and that some have no subtitle (never out of view).
    val summary = listOfNotNull(
        when (count) {
            0 -> null
            1 -> t("מילה אחת")
            else -> tc(count, "%d מילים")
        },
        t("מוצגות בכתוביות").takeIf { count > 0 && !maskWords },
        t("%d בלי כתובית").format(orphans.size).takeIf { orphans.isNotEmpty() },
    ).joinToString(" · ")
    Fold(t("צפצוף\u200E"), open, { onOpen(!open) }, modifier.testTag(Tags.BLEEP_FOLD), value = summary.ifEmpty { null }) {
        if (hint) {
            Text(
                t("כדי לצפצף מילה: הקש על שורה בטקסט, ואז על המילה. היא תוחלף בצפצוף או בשקט."),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(Space.S)) {
            Caption(t("במקום המילה"))
            Segments(listOf(true to t("צפצוף"), false to t("שקט")), tone, onTone)
        }
        Row(
            Modifier.fillMaxWidth().testTag(Tags.BLEEP_MASK).toggleable(maskWords, role = Role.Switch, onValueChange = onMaskWords).heightIn(min = MinTouch),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(end = Space.S)) {
                Text(t("הסתר אותן גם בכתוביות"), style = MaterialTheme.typography.bodyMedium)
                Text("****", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = maskWords, onCheckedChange = null)
        }
        if (orphans.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(Space.S)) {
                Text(
                    if (orphans.size == 1) t("מילה מצופצפת אחת היא בלי כתובית, והיא נשארת מצופצפת בסאונד.")
                    else t("%d מילים מצופצפות הן בלי כתובית, והן נשארות מצופצפות בסאונד.").format(orphans.size),
                    style = MaterialTheme.typography.bodySmall,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (w in orphans) {
                        val label = t("החזר את המילה") + ": " + w.text
                        AssistChip(
                            onClick = { onRestore(w.k) },
                            label = { Text(w.text + "  " + ltr(mmss(w.startMs))) },
                            trailingIcon = { Icon(Icons.Filled.Close, null, Modifier.size(16.dp)) },
                            modifier = Modifier.heightIn(min = 44.dp).testTag(Tags.orphan(w.k)).semantics { contentDescription = label },
                        )
                    }
                }
                PanelActions {
                    ActionItem(Icons.Filled.Delete, t("הסר את הצפצופים האלה"), onRemoveOrphans, Modifier.testTag(Tags.ORPHANS_CLEAR), tint = Feature.SUBTITLES.tint)
                }
            }
        }
        if (count > 0) PanelActions {
            ActionItem(Icons.Filled.Delete, t("נקה"), onClear, Modifier.testTag(Tags.BLEEP_CLEAR), tint = Feature.SUBTITLES.tint)
        }
    }
}

/** How many words are bleeped (bleeps with no recognized word under them are still in the sound: counted by their stretches). */
internal fun bleepCount(ctrl: EditorController): Int = ctrl.model.bleepedSet().size.takeIf { it > 0 } ?: ctrl.model.bleeps.size

/** [BleepFold] on the editor's own words. */
@Composable
internal fun BleepSettings(ctrl: EditorController, modifier: Modifier = Modifier, hint: Boolean = true) {
    @Suppress("UNUSED_VARIABLE") val v = ctrl.version
    val a = ctrl.audio
    BleepWatch(ctrl)
    BleepFold(
        count = bleepCount(ctrl),
        tone = a.tone,
        maskWords = a.maskWords,
        orphans = ctrl.model.orphanWords().map { OrphanWord(it, ctrl.model.words[it].text.trim(), ctrl.model.words[it].t.startMs) },
        open = ctrl.bleepFoldOpen,
        onOpen = { ctrl.bleepFoldOpen = it },
        onTone = { ctrl.changeAudio(a.copy(tone = it)) },
        onMaskWords = { ctrl.changeAudio(a.copy(maskWords = it)) },
        onRestore = { ctrl.restoreBleep(it) },
        onRemoveOrphans = { ctrl.unbleepWords(ctrl.model.orphanWords()) },
        onClear = ctrl::clearBleeps,
        modifier = modifier,
        hint = hint,
    )
}

/** A bleeped word with no subtitle is never out of view: the section opens for it and is scrolled to. */
@Composable
internal fun BleepWatch(ctrl: EditorController) {
    val orphans by remember(ctrl) {
        derivedStateOf(structuralEqualityPolicy()) {
            ctrl.version
            ctrl.model.orphanWords()
        }
    }
    LaunchedEffect(orphans) {
        if (orphans.any { it !in ctrl.seenOrphans }) ctrl.showBleeps()
        ctrl.seenOrphans = orphans.toSet()
    }
}

/** [BleepSettings] in a page that scrolls as a whole (Subtitles > Create): a request to show it scrolls to it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun BleepSettingsInPage(ctrl: EditorController, modifier: Modifier = Modifier) {
    val requester = remember { BringIntoViewRequester() }
    LaunchedEffect(ctrl.bleepReveal) {
        if (ctrl.bleepReveal) {
            // (After the page is laid out.)
            // (Asked for once: a finger that takes over the scroll ends the request too.)
            try {
                withFrameNanos {}
                requester.bringIntoView()
            } finally {
                ctrl.bleepReveal = false
            }
        }
    }
    BleepSettings(ctrl, modifier.bringIntoViewRequester(requester), hint = false)
}
