package com.elad.faceblur.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.elad.faceblur.edit.BlurFacts
import com.elad.faceblur.edit.DownloadFact
import com.elad.faceblur.edit.EditorController
import com.elad.faceblur.edit.EditorTask
import com.elad.faceblur.edit.StripFix
import com.elad.faceblur.edit.TaskFacts
import com.elad.faceblur.edit.TaskStop
import com.elad.faceblur.edit.blurStatusOf
import com.elad.faceblur.i18n.t
import com.elad.faceblur.edit.saidByTheNotices
import com.elad.faceblur.edit.taskPercent
import com.elad.faceblur.edit.tasksOf
import com.elad.faceblur.models.ModelDownloads
import com.elad.faceblur.models.ModelStore
import com.elad.faceblur.subs.SubtitleEngine
import kotlinx.coroutines.delay
import com.elad.faceblur.models.Job as ModelJob

/** The sound shows as a task only once it takes this long, so a slider moved never makes the strip flicker. */
private const val SOUND_SLOW_MS = 700L

/** Every task running in an open video, and what each one's Cancel does. */
private class RunningTasks(val list: List<EditorTask>, val stop: (TaskStop) -> Unit)

@Composable
private fun runningTasks(ctrl: EditorController, facts: BlurFacts): RunningTasks {
    val context = LocalContext.current
    val store = remember(context) { ModelStore.get(context) }
    val downloading = store.statuses.values.firstOrNull { it.job is ModelJob.Downloading || it.job is ModelJob.Verifying }
    val soundBusy = ctrl.soundBusy
    var soundSlow by remember { mutableStateOf(false) }
    LaunchedEffect(soundBusy) {
        soundSlow = false
        if (soundBusy) {
            delay(SOUND_SLOW_MS)
            soundSlow = true
        }
    }
    val subs = ctrl.subsProgress
    val subsEta = rememberEta()
    // No estimate for a wait, or for the language pack's download.
    val subsLeft = subs?.takeIf { it.first != SubtitleEngine.Stage.PACK && !ctrl.subsWaitForFaces }?.let { etaText(subsEta.remainingMs(it.first, it.second)) }
    val speakersEta = rememberEta()
    val speakersLeft = ctrl.speakersProgress?.let { etaText(speakersEta.remainingMs("speakers", it)) }
    val tasks: List<EditorTask> = tasksOf(
        TaskFacts(
            detecting = facts.detecting,
            detectWaitsForSpeech = ctrl.detectWaitsForSpeech,
            comparing = ctrl.peopleProgress,
            tracking = ctrl.trackingProgress,
            template = ctrl.templateJob != null,
            templateStep = ctrl.templateStep,
            people = ctrl.segmentProgress,
            motion = ctrl.stabilizeProgress,
            subtitles = ctrl.subsProgress?.first,
            subtitlesProgress = ctrl.subsProgress?.second ?: 0f,
            chunks = ctrl.subsChunks,
            subtitlesWaitForFaces = ctrl.subsWaitForFaces,
            speakers = ctrl.speakersProgress,
            subtitlesLeft = subsLeft,
            speakersLeft = speakersLeft,
            detectWaitsForPeople = ctrl.detectWaitsForPeople,
            detectWaitsForFollow = ctrl.detectWaitsForFollow,
            // (What a tap started shows at once, as the panel says it does; only the background decode waits.)
            sound = ctrl.loudnessBusy || ctrl.cutBusy || (soundBusy && soundSlow),
            download = downloading?.job?.let { j ->
                if (j is ModelJob.Downloading) DownloadFact(j.done, j.total) else DownloadFact(checking = true)
            },
        ),
        size = { modelSize(it) },
    )
    return RunningTasks(tasks) { stop ->
        if (stop == TaskStop.DOWNLOAD) downloading?.let { ModelDownloads.get(context).cancel(it.pack.id) } else ctrl.stopTask(stop)
    }
}

/** The strip under the editor's video: what face blur is doing, and every background task. */
@Composable
internal fun EditorStatusStrip(ctrl: EditorController, facts: BlurFacts, onFix: (StripFix) -> Unit) {
    val running = runningTasks(ctrl, facts)
    val lighter = ctrl.session.settings.fast || ctrl.session.settings.selfie
    StatusStrip(
        blurStatusOf(facts),
        onFix,
        tasks = running.list,
        onStop = running.stop,
        hideStatus = saidByTheNotices(facts, lighter),
        okDone = facts.okDone,
    )
}

/**
 * With the keyboard up the strip under the video has no room: every running task that can be stopped keeps its Cancel in the alert
 * strip. [detectionSaid]: face blur's own gate is there and says the detection (never twice).
 */
@Composable
internal fun taskAlerts(ctrl: EditorController, facts: BlurFacts, detectionSaid: Boolean): List<StripAlert> {
    val running = runningTasks(ctrl, facts)
    return running.list.filter { !(detectionSaid && it.id == "detect") }.mapNotNull { task ->
        val stop = task.stop ?: return@mapNotNull null
        val tag = Tags.taskAlert(task.id)
        val headline = taskPercent(task.progress)?.let { "${task.label} \u2066$it%\u2069" } ?: task.label
        // (Told by one name: a percent that moves is no new arrival.)
        StripAlert(tag, headline, action = t("ביטול"), onAction = { running.stop(stop) }, actionInline = true, ident = tag)
    }
}
