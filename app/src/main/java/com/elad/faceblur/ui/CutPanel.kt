package com.elad.faceblur.ui

import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.elad.faceblur.edit.EditorController
import com.elad.faceblur.i18n.t

/**
 * Cutting stretches out of the video: pauses and filler sounds automatically, or a stretch by
 * hand (words and lines are cut in the subtitles list, which "by the text" opens). Nothing is lost:
 * every cut can be put back, and the player jumps over them.
 */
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

                Text(t("שתיקה מעל"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Segments(listOf(500L, 800L, 1200L).map { it to ltr("%.1f".format(it / 1000f)) + t(" שנ׳") }, pause) { pause = it }
                PanelPrimary(t("הסר שתיקות"), { ctrl.cutSilences(pause) }, enabled = !ctrl.cutBusy)
                if (ctrl.cutBusy) TaskPointer()

                // A cut by hand that has begun: end it here, or drop it.
                val start = ctrl.cutStartMs
                if (start != null) {
                    PanelPair {
                        PanelButton(
                            t("סיים כאן (%.1f שנ׳)").format(kotlin.math.abs(ctrl.nowMs - start) / 1000f),
                            { ctrl.endCutHere() }, on = true, tint = Feature.EDIT.tint,
                        )
                        PanelButton(t("ביטול"), { ctrl.cutStartMs = null })
                    }
                    Text(t("הזז את ציר הזמן לסוף הקטע ולחץ \"סיים כאן\"."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                val tint = Feature.EDIT.tint
                PanelActions {
                    ActionItem(AppIcons.Waveform, t("הסר \"אממ\" ו\"אה\""), { ctrl.cutFillers() }, enabled = !ctrl.cutBusy && ctrl.model.cues.isNotEmpty(), tint = tint)
                    if (start == null) ActionItem(EditorIcons.Cut, t("התחל חיתוך כאן"), { ctrl.startCutHere() }, tint = tint)
                    if (ctrl.cutHere != null) ActionItem(AppIcons.Undo, t("החזר את הקטע כאן"), { ctrl.restoreCutHere() }, tint = tint)
                    if (ctrl.cutCount > 0) ActionItem(AppIcons.Undo, t("החזר הכל"), { ctrl.clearCuts() }, tint = tint)
                }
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
    PanelActions {
        if (!hasCues) {
            ActionItem(
                AppIcons.Subtitles, t("צור כתוביות"), onMakeSubtitles,
                note = t("כדי לחתוך לפי הטקסט צריך קודם כתוביות: הן מסמנות מתי כל מילה נאמרת."), opens = true, tint = Feature.EDIT.tint,
            )
        } else {
            ActionItem(
                AppIcons.ListLines, t("פתח את רשימת הכתוביות"), onOpenLines, Modifier.testTag(Tags.CUT_OPEN_LIST),
                note = t("לחיתוך או לצפצוף של מילה או של שורה: פתח את רשימת הכתוביות, הקש על שורה ואז על מילה."), opens = true, tint = Feature.EDIT.tint,
            )
        }
    }
}
