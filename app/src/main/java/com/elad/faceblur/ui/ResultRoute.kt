package com.elad.faceblur.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import com.elad.faceblur.UiState
import com.elad.faceblur.edit.EditorController

private fun send(context: Context, uri: Uri, mime: String) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = mime
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    runCatching { context.startActivity(Intent.createChooser(send, null)) }
}

/** False when no app on the device opens the file. */
internal fun openFile(context: Context, uri: Uri, mime: String): Boolean {
    val view = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, mime)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    return runCatching { context.startActivity(view) }.isSuccess
}

/** The result screen on the app's background, inside the system bars. */
@Composable
private fun ResultSurface(content: @Composable (Modifier) -> Unit) {
    Surface(color = MaterialTheme.colorScheme.background) { content(Modifier.windowInsetsPadding(WindowInsets.safeDrawing)) }
}

/** A tablet on its side: the video beside its column (a tablet held upright reads as a phone). */
@Composable
private fun sideBySide(): Boolean {
    val c = LocalConfiguration.current
    return isWide() && c.screenWidthDp > c.screenHeightDp
}

@Composable
internal fun DoneRoute(s: UiState.Done, srtCtrl: EditorController?, onEdit: () -> Unit, onHome: () -> Unit, onNew: () -> Unit, backEnabled: Boolean = true) {
    val context = LocalContext.current
    val uri = s.result.uri
    val hasWords = srtCtrl != null && srtCtrl.model.cues.isNotEmpty()
    // The subtitles as .srt files (the hidden words as in the video, the times of the cut video): always offered when there are subtitles.
    val saveSrt = if (srtCtrl != null && hasWords) rememberSrtSave(srtCtrl) else null
    if (srtCtrl != null) SrtSaveDialogs(srtCtrl)
    val playback = rememberResultPlayback(uri, s.info.aspect)
    ResultSurface { modifier ->
        ResultScreen(
            videoResult(s, hasWords),
            canEdit = s.canEdit,
            actions = ResultActions(
                onBack = if (s.canEdit) onEdit else onHome,
                onShare = { send(context, uri, "video/mp4") },
                onOpen = { openFile(context, uri, "video/mp4") },
                onSaveSrt = saveSrt,
                onNew = onNew,
                onHome = onHome,
            ),
            modifier = modifier,
            wide = sideBySide(),
            aspect = playback.aspect,
            backEnabled = backEnabled,
        ) { ResultVideo(playback, it) }
    }
}

@Composable
internal fun AudioDoneRoute(s: UiState.AudioDone, onEdit: () -> Unit, onHome: () -> Unit, onNew: () -> Unit, backEnabled: Boolean = true) {
    val context = LocalContext.current
    val playback = rememberResultPlayback(s.result.uri, 1f)
    ResultSurface { modifier ->
        ResultScreen(
            ResultView.Audio(s.result.name, s.result.bytes),
            canEdit = s.canEdit,
            actions = ResultActions(
                onBack = if (s.canEdit) onEdit else onHome,
                onShare = { send(context, s.result.uri, "audio/mpeg") },
                onNew = onNew,
                onHome = onHome,
            ),
            modifier = modifier,
            wide = sideBySide(),
            backEnabled = backEnabled,
        ) {
            // A sound that can't be played here: no player (it is saved all the same).
            if (!playback.failed) AudioControls(playback.playing, playback.positionMs, playback.durationMs, playback::toggle, playback::seek, Modifier.fillMaxWidth())
        }
    }
}

/** An export that failed: the edits are all there; go back, or try again. */
@Composable
internal fun FailedExportRoute(s: UiState.Failed, onEdit: () -> Unit, onRetry: () -> Unit, backEnabled: Boolean = true) {
    ResultSurface { modifier ->
        ResultScreen(
            ResultView.Failed(s.message, s.details, s.retry),
            canEdit = true,
            actions = ResultActions(onBack = onEdit, onRetry = onRetry),
            modifier = modifier,
            backEnabled = backEnabled,
        )
    }
}
