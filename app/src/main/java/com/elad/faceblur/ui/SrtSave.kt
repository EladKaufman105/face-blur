package com.elad.faceblur.ui

import android.content.Context
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import com.elad.faceblur.edit.EditorController
import com.elad.faceblur.i18n.t
import com.elad.faceblur.subs.Srt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * "Save SRT now": the subtitles as .srt files in Download/ONIT, without exporting the video. They
 * are the files the export saves (one per language, the same hidden words and the cut video's
 * times), named by the video. When bleeped words would be in them as they are (hiding them in
 * the subtitles is switched off) it asks first. Says what was saved, or that it failed.
 *
 * Returns what starts it (for a button or a row). The save is the controller's, and its dialogs are [SrtSaveDialogs]: it goes on
 * when the panel that started it is closed.
 */
@Composable
internal fun rememberSrtSave(ctrl: EditorController): () -> Unit {
    val context = LocalContext.current.applicationContext
    return {
        ctrl.askSrt()
        if (ctrl.srtAsk == null) startSrtSave(ctrl, context)
    }
}

private fun startSrtSave(ctrl: EditorController, context: Context) =
    ctrl.saveSrtNow(ctrl.maskGate(), ::translationsLeftText) { name, files -> writeSrt(context, name, files) }

/** The question before the save, the wait for translations on their way, and what was saved. Placed once per screen. */
@Composable
internal fun SrtSaveDialogs(ctrl: EditorController) {
    val context = LocalContext.current.applicationContext
    ctrl.srtAsk?.let { askMask ->
        AlertDialog(
            onDismissRequest = { ctrl.srtAsk = null },
            title = { Text(if (askMask > 0) t("לשמור SRT שאולי חושף מילה מצופצפת?") else t("לשמור SRT בלי הסתרה?")) },
            text = { Text(if (askMask > 0) maskSrtText(askMask) else t("קובץ ה-SRT יכלול את המילים המצופצפות כפי שהן. אל תפרסם אותו.")) },
            confirmButton = {
                TextButton(onClick = { startSrtSave(ctrl, context) }, modifier = Modifier.testTag(Tags.SRT_SAVE_YES)) {
                    Text(t("שמור"), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { ctrl.srtAsk = null }) { Text(t("ביטול")) } },
        )
    }
    if (ctrl.srtWaiting) {
        AlertDialog(
            onDismissRequest = { ctrl.cancelSrt() },
            text = { Text(t("מחכה לתרגום…"), modifier = Modifier.testTag(Tags.SRT_WAITING)) },
            confirmButton = { TextButton(onClick = { ctrl.cancelSrt() }) { Text(t("ביטול")) } },
        )
    }
    ctrl.srtResult?.let { SrtResultDialog(it) { ctrl.srtResult = null } }
}

/**
 * "Download SRT (unmasked, for editing)": every word as typed, at its own time. Offered quietly beside the masked file when words are
 * bleeped, and it always asks first. Its name says what it is.
 */
@Composable
internal fun rememberSrtEditCopy(ctrl: EditorController): () -> Unit {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var ask by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    if (ask) {
        AlertDialog(
            onDismissRequest = { ask = false },
            title = { Text(t("לשמור SRT בלי הסתרה?")) },
            text = { Text(t("קובץ ה-SRT יכלול את המילים המצופצפות כפי שהן. אל תפרסם אותו.")) },
            confirmButton = {
                TextButton(
                    onClick = {
                        ask = false
                        val files = ctrl.srtEditFiles()
                        if (files.isEmpty()) {
                            result = false to t("אין טקסט בכתוביות לשמירה.")
                        } else {
                            val base = ctrl.srtBaseName + "-unmasked"
                            saving = true
                            scope.launch {
                                result = writeSrt(context, base, files)
                                saving = false
                            }
                        }
                    },
                    modifier = Modifier.testTag(Tags.SRT_SAVE_YES),
                ) { Text(t("שמור"), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { ask = false }) { Text(t("ביטול")) } },
        )
    }
    result?.let { SrtResultDialog(it) { result = null } }
    return { if (!saving) ask = true }
}

/** Writes the files; what to say after. */
private suspend fun writeSrt(context: Context, base: String, files: List<Srt.SrtFile>): Pair<Boolean, String> {
    val names = withContext(Dispatchers.IO) {
        files.mapNotNull { f ->
            runCatching { Srt.save(context, base, f) }.getOrNull()?.let { uri -> Srt.savedName(context, uri) ?: "$base.${f.tag}.srt" }
        }
    }
    return if (names.isEmpty()) {
        false to t("לא ניתן לשמור את קובצי ה-SRT.")
    } else {
        true to t("נשמר ב-Download/ONIT:") + "\n" + names.joinToString("\n") { ltr(it) }
    }
}

@Composable
private fun SrtResultDialog(result: Pair<Boolean, String>, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(if (result.first) t("קובצי ה-SRT נשמרו") else t("ה-SRT לא נשמר")) },
        text = { Text(result.second, modifier = Modifier.testTag(Tags.SRT_SAVE_RESULT)) },
        confirmButton = { TextButton(onClick = onClose) { Text(t("סגור")) } },
    )
}

/** What the question before saving the SRT says when subtitles may show a bleeped word. */
private fun maskSrtText(n: Int): String =
    if (n == 1) t("בכתובית אחת מופיעה מילה שאולי היא המילה המצופצפת, ולכן היא עלולה להיראות גם בקובץ ה-SRT. בדוק אותה לפני ששומרים. אל תפרסם את הקובץ.")
    else t("ב-%d כתוביות מופיעה מילה שאולי היא המילה המצופצפת, ולכן היא עלולה להיראות גם בקובץ ה-SRT. בדוק אותן לפני ששומרים. אל תפרסם את הקובץ.").format(n)
