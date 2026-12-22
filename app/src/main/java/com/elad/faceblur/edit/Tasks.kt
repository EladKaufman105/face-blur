package com.elad.faceblur.edit

import com.elad.faceblur.i18n.t
import com.elad.faceblur.subs.SubtitleEngine

/*
 * The editor's background tasks in one list, so one strip under the video shows them all. Pure: the order and what each task says are
 * tested on their own. The kinds, their order and their words are the web app's (web/src/lib/tasks.ts and where it calls useTask).
 */

/** The feature (the editor's group) a task belongs to: the strip takes its color. */
enum class TaskGroup { FACES, SUBS, SOUND, PICTURE, EDIT }

/** What a task is: it picks the icon and the color. Declared in the order they lead in (what blocks the export first, then what the person waits for). */
enum class TaskKind(val group: TaskGroup) {
    ENGINE(TaskGroup.FACES),
    FACES(TaskGroup.FACES),
    FOLLOW(TaskGroup.FACES),
    TEMPLATE(TaskGroup.EDIT),
    BACKGROUND(TaskGroup.PICTURE),
    MOTION(TaskGroup.PICTURE),
    SPEECH(TaskGroup.SUBS),
    TRANSLATE(TaskGroup.SUBS),
    SPEAKERS(TaskGroup.SUBS),
    SOUND(TaskGroup.SOUND),
    DOWNLOAD(TaskGroup.SUBS),
}

/** What a task's Cancel stops. */
enum class TaskStop { DETECTION, GROUPING, TRACKING, TEMPLATE, PEOPLE, MOTION, SUBTITLES, SPEAKERS, DOWNLOAD }

/**
 * @param progress 0..1, or null when there is no percent (no number shows and the icon keeps moving).
 * @param hint a second, smaller text when there is room, never needed to understand the task.
 * @param stop what Cancel does; null: the task cannot be stopped and shows no Cancel.
 * @param waiting it waits for another job (low-memory devices run one heavy job at a time): never the lead while another task runs.
 */
data class EditorTask(
    val id: String,
    val kind: TaskKind,
    val label: String,
    val progress: Float? = null,
    val hint: String? = null,
    val stop: TaskStop? = null,
    val waiting: Boolean = false,
)

/** The tasks, the leading one first. */
fun sortedTasks(list: List<EditorTask>): List<EditorTask> = list.sortedWith(compareBy<EditorTask> { if (it.waiting) 1 else 0 }.thenBy { it.kind.ordinal })

/** A model being downloaded ([checking]: its file is being verified). */
data class DownloadFact(val done: Long = 0, val total: Long = 0, val checking: Boolean = false)

/** What runs in an open video now; null or false: that job does not run. */
data class TaskFacts(
    val detecting: Float? = null,
    val detectWaitsForSpeech: Boolean = false,
    val comparing: Float? = null,
    val tracking: Float? = null,
    val template: Boolean = false,
    val templateStep: String? = null,
    val people: Float? = null,
    val motion: Float? = null,
    val subtitles: SubtitleEngine.Stage? = null,
    val subtitlesProgress: Float = 0f,
    /** The chunk (from 0) of how many, for a long video. */
    val chunks: Pair<Int, Int>? = null,
    val subtitlesWaitForFaces: Boolean = false,
    val speakers: Float? = null,
    /** The time left, in words, where it can be told (subtitles, speakers). */
    val subtitlesLeft: String? = null,
    val speakersLeft: String? = null,
    val detectWaitsForPeople: Boolean = false,
    val detectWaitsForFollow: Boolean = false,
    val sound: Boolean = false,
    val download: DownloadFact? = null,
)

/**
 * The face detection's task: it loads its engine first (no percent), then searches. While it waits for another job it does not lead
 * (the job it waits for does: a blur being followed keeps its own card in front).
 */
fun detectionTask(progress: Float, waitsForSpeech: Boolean = false, waitsForPeople: Boolean = false, waitsForFollow: Boolean = false): EditorTask {
    val preparing = progress <= 0f
    return EditorTask(
        "detect",
        if (preparing) TaskKind.ENGINE else TaskKind.FACES,
        when {
            preparing && waitsForSpeech -> t("מחכה לסיום זיהוי הדיבור…")
            preparing && waitsForPeople -> t("מחכה לסיום זיהוי האנשים…")
            preparing && waitsForFollow -> t("מחכה לסיום המעקב אחרי הפנים…")
            preparing -> t("טוען את מנוע הזיהוי…")
            else -> t("מזהה פנים…")
        },
        progress = if (preparing) null else progress.coerceIn(0f, 1f),
        stop = TaskStop.DETECTION,
        waiting = preparing && (waitsForSpeech || waitsForPeople || waitsForFollow),
    )
}

private fun subtitlesTask(f: TaskFacts, stage: SubtitleEngine.Stage): EditorTask {
    val p = f.subtitlesProgress.coerceIn(0f, 1f)
    fun task(kind: TaskKind, label: String, progress: Float?, hint: String? = null, waiting: Boolean = false) =
        EditorTask("subtitles", kind, label, progress, hint, TaskStop.SUBTITLES, waiting)
    if (f.subtitlesWaitForFaces) return task(TaskKind.SPEECH, t("מחכה לסיום זיהוי הפנים…"), null, waiting = true)
    return when (stage) {
        SubtitleEngine.Stage.AUDIO -> task(TaskKind.SPEECH, t("מכין את הקול…"), p.takeIf { it > 0f }, f.subtitlesLeft)
        SubtitleEngine.Stage.SPEECH -> task(
            TaskKind.SPEECH, t("מזהה דיבור…"), p,
            listOfNotNull(f.chunks?.takeIf { it.second > 1 }?.let { t("קטע %d/%d").format((it.first + 1).coerceAtMost(it.second), it.second) }, f.subtitlesLeft)
                .joinToString(" · ").ifEmpty { null },
        )
        SubtitleEngine.Stage.PACK -> task(TaskKind.TRANSLATE, t("מוריד את חבילת השפה…"), null)
        SubtitleEngine.Stage.TRANSLATE -> task(TaskKind.TRANSLATE, t("מתרגם…"), p, f.subtitlesLeft)
    }
}

/** Every task that runs, the leading one first. [size] writes a byte count ("12 MB"). */
fun tasksOf(f: TaskFacts, size: (Long) -> String = { it.toString() }): List<EditorTask> {
    val list = mutableListOf<EditorTask>()
    f.detecting?.let { list += detectionTask(it, f.detectWaitsForSpeech, f.detectWaitsForPeople, f.detectWaitsForFollow) }
    f.comparing?.let { list += EditorTask("compare", TaskKind.FACES, t("משווה פנים…"), it, stop = TaskStop.GROUPING) }
    f.tracking?.let { list += EditorTask("follow", TaskKind.FOLLOW, t("עוקב אחרי הפנים…"), it, stop = TaskStop.TRACKING) }
    if (f.template) list += EditorTask("template", TaskKind.TEMPLATE, t("מחיל את התבנית…"), hint = f.templateStep, stop = TaskStop.TEMPLATE)
    f.people?.let { list += EditorTask("people", TaskKind.BACKGROUND, t("מזהה אנשים…"), it, stop = TaskStop.PEOPLE) }
    f.motion?.let { list += EditorTask("motion", TaskKind.MOTION, t("מודד את תנועת המצלמה…"), it, stop = TaskStop.MOTION) }
    f.subtitles?.let { list += subtitlesTask(f, it) }
    f.speakers?.let { list += EditorTask("speakers", TaskKind.SPEAKERS, t("מזהה דוברים…"), it, f.speakersLeft, TaskStop.SPEAKERS) }
    if (f.sound) list += EditorTask("sound", TaskKind.SOUND, t("מעבד את הקול…"))
    f.download?.let { d ->
        val known = !d.checking && d.total > 0
        list += EditorTask(
            "download", TaskKind.DOWNLOAD,
            if (d.checking) t("בודק את המודל…") else t("מוריד את המודל…"),
            progress = if (known) (d.done.toFloat() / d.total).coerceIn(0f, 1f) else null,
            hint = if (known) "\u2066${size(d.done)} / ${size(d.total)}\u2069" else null,
            stop = TaskStop.DOWNLOAD,
        )
    }
    return sortedTasks(list)
}

/** The percent the strip shows: whole, and never 100 while the task still runs. */
fun taskPercent(progress: Float?): Int? = progress?.let { (it * 100).toInt().coerceIn(0, 99) }

/** What a screen reader hears of the front task: its progress in steps of 10 %, not every percent. */
fun taskSaid(task: EditorTask): String = taskPercent(task.progress)?.let { "${task.label} \u2066${it / 10 * 10}%\u2069" } ?: task.label
