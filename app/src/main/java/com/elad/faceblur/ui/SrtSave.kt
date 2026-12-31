package com.elad.faceblur.ui

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
        AskSheet(
            if (askMask > 0) t("לשמור SRT שאולי חושף מילה מצופצפת?") else t("לשמור SRT בלי הסתרה?"),
            onDismiss = { ctrl.srtAsk = null },
            leave = Answer(t("ביטול")) { ctrl.srtAsk = null },
            go = Answer(t("שמור"), Tags.SRT_SAVE_YES) { startSrtSave(ctrl, context) },
            danger = true,
            text = if (askMask > 0) maskSrtText(askMask) else t("קובץ ה-SRT יכלול את המילים המצופצפות כפי שהן. אל תפרסם אותו."),
        )
    }
    if (ctrl.srtWaiting) {
        // At once: a sheet that slid away first would let the wait end, and the file be saved, after it was cancelled.
        AskSheet(null, onDismiss = { ctrl.cancelSrt() }, leave = Answer(t("ביטול")) { ctrl.cancelSrt() }, atOnce = true) {
            Text(t("מחכה לתרגום…"), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag(Tags.SRT_WAITING))
        }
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
        AskSheet(
            t("לשמור SRT בלי הסתרה?"),
            onDismiss = { ask = false },
            leave = Answer(t("ביטול")) { ask = false },
            go = Answer(t("שמור"), Tags.SRT_SAVE_YES) {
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
            danger = true,
            text = t("קובץ ה-SRT יכלול את המילים המצופצפות כפי שהן. אל תפרסם אותו."),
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
    AskSheet(if (result.first) t("קובצי ה-SRT נשמרו") else t("ה-SRT לא נשמר"), onClose, Answer(t("סגור"), onClick = onClose)) {
        Text(result.second, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag(Tags.SRT_SAVE_RESULT))
    }
}

/** What the question before saving the SRT says when subtitles may show a bleeped word. */
private fun maskSrtText(n: Int): String =
    if (n == 1) t("בכתובית אחת מופיעה מילה שאולי היא המילה המצופצפת, ולכן היא עלולה להיראות גם בקובץ ה-SRT. בדוק אותה לפני ששומרים. אל תפרסם את הקובץ.")
    else t("ב-%d כתוביות מופיעה מילה שאולי היא המילה המצופצפת, ולכן היא עלולה להיראות גם בקובץ ה-SRT. בדוק אותן לפני ששומרים. אל תפרסם את הקובץ.").format(n)
