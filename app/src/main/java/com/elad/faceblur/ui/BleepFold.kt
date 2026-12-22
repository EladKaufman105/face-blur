package com.elad.faceblur.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.selection.toggleable
import com.elad.faceblur.edit.EditorController
import com.elad.faceblur.i18n.t

/**
 * The bleep settings, a collapsed section of Subtitles > Text (the web's `.bleep-set`): how many
 * words are bleeped, picking them, what replaces them and whether the subtitles hide them too.
 * [picking] null: there are no lines to pick words from (bleeps left after the subtitles went).
 */
@Composable
internal fun BleepFold(
    count: Int,
    tone: Boolean,
    maskWords: Boolean,
    picking: Boolean?,
    onPicking: (Boolean) -> Unit,
    onTone: (Boolean) -> Unit,
    onMaskWords: (Boolean) -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    // Picking words: the section that says so is open.
    LaunchedEffect(picking) { if (picking == true) open = true }
    // What the closed section still says: how many, and that the words show in the subtitles (never out of view).
    val summary = listOfNotNull(
        when (count) {
            0 -> null
            1 -> t("מילה אחת")
            else -> t("%d מילים").format(count)
        },
        t("מוצגות בכתוביות").takeIf { count > 0 && !maskWords },
    ).joinToString(" · ")
    Fold(t("צפצוף\u200E"), open, { open = !open }, modifier.testTag(Tags.BLEEP_FOLD), value = summary.ifEmpty { null }) {
        if (picking != null) {
            FilterChip(
                selected = picking,
                onClick = { onPicking(!picking) },
                label = { Text(t("בחר מילים")) },
                leadingIcon = { Icon(AppIcons.Mute, null, Modifier.size(18.dp)) },
                modifier = Modifier.heightIn(min = 44.dp).testTag(Tags.BLEEP_PICK),
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(Space.S)) {
            Caption(t("במקום המילה"))
            Segments(listOf(true to t("צפצוף"), false to t("שקט")), tone, onTone)
        }
        Row(
            Modifier.fillMaxWidth().toggleable(maskWords, role = Role.Switch, onValueChange = onMaskWords).heightIn(min = MinTouch),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(end = Space.S)) {
                Text(t("הסתר אותן גם בכתוביות"), style = MaterialTheme.typography.bodyMedium)
                Text("****", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = maskWords, onCheckedChange = null)
        }
        if (count > 0) TextButton(onClick = onClear) { Text(t("נקה")) }
    }
}

/** [BleepFold] on the editor's own words. */
@Composable
internal fun BleepSettings(ctrl: EditorController, picking: Boolean?, modifier: Modifier = Modifier) {
    val a = ctrl.audio
    BleepFold(
        // (Bleeps with no line over them are still in the sound: counted by their stretches.)
        count = ctrl.bleepedCount.takeIf { it > 0 } ?: ctrl.model.bleeps.size,
        tone = a.tone,
        maskWords = a.maskWords,
        picking = picking,
        onPicking = { ctrl.bleepMode = it },
        onTone = { ctrl.changeAudio(a.copy(tone = it)) },
        onMaskWords = { ctrl.changeAudio(a.copy(maskWords = it)) },
        onClear = ctrl::clearBleeps,
        modifier = modifier,
    )
}
