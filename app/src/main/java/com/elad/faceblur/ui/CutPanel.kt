package com.elad.faceblur.ui

import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.elad.faceblur.edit.EditorController
import com.elad.faceblur.i18n.t

/**
 * Cutting stretches out of the video: pauses and filler sounds automatically, or a stretch by
 * hand (words and lines are cut in the subtitles list, which "by the text" opens). Nothing is lost:
 * every cut can be put back, and the player jumps over them.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CutPanel(ctrl: EditorController) {
    @Suppress("UNUSED_VARIABLE") val v = ctrl.version
    var pause by remember { mutableLongStateOf(800L) }
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth()) {
            // Undo and redo are in the editor's top bar, always in view.
            PanelHeader(t("חיתוך"), Feature.EDIT.tint, { ctrl.cutPanel = false; ctrl.cutStartMs = null })
            Column(
                Modifier
                    .fillMaxWidth()
                    .then(panelBody(340.dp))
                    .verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val totalMs = (ctrl.timeOf(ctrl.frameCount - 1) + ctrl.frameUs) / 1000
                Text(
                    if (ctrl.cutCount == 0) {
                        t("עדיין לא נחתך כלום. חיתוך לא מוחק מהמקור, ואפשר להחזיר כל קטע.")
                    } else {
                        t("נחתכו %d קטעים · הסרטון %s במקום %s").format(ctrl.cutCount, ltr(mmss(totalMs - ctrl.cutTotalMs + 500)), ltr(mmss(totalMs + 500)))
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )

                Caption(t("אוטומטי"))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(t("שתיקה מעל"), style = MaterialTheme.typography.bodySmall)
                    for (ms in listOf(500L, 800L, 1200L)) {
                        FilterChip(selected = pause == ms, onClick = { pause = ms }, label = { Text(ltr("%.1f".format(ms / 1000f)) + t(" שנ׳")) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = { ctrl.cutSilences(pause) }, enabled = !ctrl.cutBusy) { Text(t("הסר שתיקות")) }
                    FilledTonalButton(onClick = { ctrl.cutFillers() }, enabled = !ctrl.cutBusy && ctrl.model.cues.isNotEmpty()) { Text(t("הסר \"אממ\" ו\"אה\"")) }
                    if (ctrl.cutBusy) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 3.dp)
                }

                Caption(t("ידני"))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    val start = ctrl.cutStartMs
                    if (start == null) {
                        FilledTonalButton(onClick = { ctrl.startCutHere() }) { Text(t("התחל חיתוך כאן")) }
                    } else {
                        Button(onClick = { ctrl.endCutHere() }) {
                            Text(t("סיים כאן (%.1f שנ׳)").format(kotlin.math.abs(ctrl.nowMs - start) / 1000f))
                        }
                        TextButton(onClick = { ctrl.cutStartMs = null }) { Text(t("ביטול")) }
                    }
                }
                if (ctrl.cutStartMs != null) {
                    Text(t("הזז את ציר הזמן לסוף הקטע ולחץ \"סיים כאן\"."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (ctrl.cutHere != null) TextButton(onClick = { ctrl.restoreCutHere() }) { Text(t("החזר את הקטע כאן")) }
                    if (ctrl.cutCount > 0) TextButton(onClick = { ctrl.clearCuts() }) { Text(t("החזר הכל")) }
                }

                HorizontalDivider()
                Caption(t("לפי הטקסט"))
                CutByText(
                    hasCues = ctrl.model.cues.isNotEmpty(),
                    onOpenLines = { ctrl.cutStartMs = null; ctrl.openLineId = null; ctrl.listEditor = true },
                    onMakeSubtitles = { ctrl.cutPanel = false; ctrl.subsSheet = true },
                )
            }
        }
    }
}

/**
 * Cutting by the text is done in the one page that edits words, the subtitles list: this only opens it (the web's `.cut-lines`).
 */
@Composable
internal fun CutByText(hasCues: Boolean, onOpenLines: () -> Unit, onMakeSubtitles: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (!hasCues) {
            Text(
                t("כדי לחתוך לפי הטקסט צריך קודם כתוביות: הן מסמנות מתי כל מילה נאמרת."),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FilledTonalButton(onClick = onMakeSubtitles) { Text(t("צור כתוביות")) }
        } else {
            Text(
                t("לחיתוך או לצפצוף של מילה או של שורה: פתח את רשימת הכתוביות, הקש על שורה ואז על מילה."),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FilledTonalButton(onClick = onOpenLines, modifier = Modifier.heightIn(min = MinTouch).testTag(Tags.CUT_OPEN_LIST)) { Text(t("פתח את רשימת הכתוביות")) }
        }
    }
}
