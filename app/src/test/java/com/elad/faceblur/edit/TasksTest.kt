package com.elad.faceblur.edit

import com.elad.faceblur.i18n.t
import com.elad.faceblur.subs.SubtitleEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The strip's tasks: their order (as the web's `sortedTasks`), what each says, and when there is no percent or Cancel. */
class TasksTest {
    private val all = TaskFacts(
        detecting = 0.4f, comparing = 0.1f, tracking = 0.2f, template = true, people = 0.3f, motion = 0.5f,
        subtitles = SubtitleEngine.Stage.SPEECH, subtitlesProgress = 0.6f, speakers = 0.7f, sound = true,
        download = DownloadFact(5, 10),
    )

    @Test fun nothingRuns() = assertTrue(tasksOf(TaskFacts()).isEmpty())

    @Test fun theOrderIsTheWebs() {
        assertEquals(
            listOf("detect", "compare", "follow", "template", "people", "motion", "subtitles", "speakers", "sound", "download"),
            tasksOf(all).map { it.id },
        )
        assertEquals(
            listOf(TaskKind.ENGINE, TaskKind.FACES, TaskKind.FOLLOW, TaskKind.TEMPLATE, TaskKind.BACKGROUND, TaskKind.MOTION, TaskKind.SPEECH, TaskKind.TRANSLATE, TaskKind.SPEAKERS, TaskKind.SOUND, TaskKind.DOWNLOAD),
            TaskKind.entries.toList(),
        )
    }

    @Test fun aWaitingTaskNeverLeadsOverAnother() {
        val list = tasksOf(TaskFacts(subtitles = SubtitleEngine.Stage.AUDIO, subtitlesWaitForFaces = true, download = DownloadFact(1, 2)))
        assertEquals(listOf("download", "subtitles"), list.map { it.id })
        assertEquals(t("מחכה לסיום זיהוי הפנים…"), list.last().label)
        assertNull(list.last().progress)
        assertEquals(TaskStop.SUBTITLES, list.last().stop)
    }

    @Test fun theDetectionLoadsItsEngineFirst() {
        val loading = detectionTask(0f)
        assertEquals(TaskKind.ENGINE, loading.kind)
        assertNull(loading.progress)
        assertEquals(t("טוען את מנוע הזיהוי…"), loading.label)
        assertEquals(t("מחכה לסיום זיהוי הדיבור…"), detectionTask(0f, waitsForSpeech = true).label)
        val running = detectionTask(0.42f, waitsForSpeech = true)
        assertEquals(TaskKind.FACES, running.kind)
        assertEquals(t("מזהה פנים…"), running.label)
    }

    @Test fun theSubtitlesStages() {
        fun of(stage: SubtitleEngine.Stage, p: Float, chunks: Pair<Int, Int>? = null) =
            tasksOf(TaskFacts(subtitles = stage, subtitlesProgress = p, chunks = chunks)).single()
        assertNull(of(SubtitleEngine.Stage.AUDIO, 0f).progress)
        assertEquals(t("מכין את הקול…"), of(SubtitleEngine.Stage.AUDIO, 0.2f).label)
        val speech = of(SubtitleEngine.Stage.SPEECH, 0.5f, 1 to 5)
        assertEquals(TaskKind.SPEECH, speech.kind)
        assertEquals(t("קטע %d/%d").format(2, 5), speech.hint)
        assertNull(of(SubtitleEngine.Stage.SPEECH, 0.5f, 0 to 1).hint)
        assertEquals(TaskKind.TRANSLATE, of(SubtitleEngine.Stage.PACK, 0.5f).kind)
        assertNull(of(SubtitleEngine.Stage.PACK, 0.5f).progress)
        assertEquals(0.5f, of(SubtitleEngine.Stage.TRANSLATE, 0.5f).progress)
    }

    @Test fun theSoundHasNoPercentAndNoCancel() {
        val sound = tasksOf(TaskFacts(sound = true)).single()
        assertNull(sound.progress)
        assertNull(sound.stop)
    }

    @Test fun theDownloadSaysHowMuch() {
        val d = tasksOf(TaskFacts(download = DownloadFact(3, 12)), size = { "$it MB" }).single()
        assertEquals(0.25f, d.progress)
        assertEquals("\u20663 MB / 12 MB\u2069", d.hint)
        val checking = tasksOf(TaskFacts(download = DownloadFact(checking = true))).single()
        assertEquals(t("בודק את המודל…"), checking.label)
        assertNull(checking.progress)
    }

    @Test fun everyTaskButTheSoundCanBeStopped() = assertEquals(listOf("sound"), tasksOf(all).filter { it.stop == null }.map { it.id })

    @Test fun thePercentNeverSays100AndIsReadInTens() {
        assertEquals(99, taskPercent(1f))
        assertNull(taskPercent(null))
        assertEquals("x \u206640%\u2069", taskSaid(EditorTask("a", TaskKind.SPEECH, "x", 0.47f)))
        assertEquals("x", taskSaid(EditorTask("a", TaskKind.SOUND, "x")))
    }

    @Test fun aDetectionThatWaitsForAFollowingStandsBehindIt() {
        val tasks = tasksOf(TaskFacts(detecting = 0f, detectWaitsForFollow = true, tracking = 0.3f))
        assertEquals(listOf("follow", "detect"), tasks.map { it.id })
        assertEquals(t("מחכה לסיום המעקב אחרי הפנים…"), tasks[1].label)
        // Once it runs it leads again.
        assertEquals("detect", tasksOf(TaskFacts(detecting = 0.2f, detectWaitsForFollow = true, tracking = 0.3f)).first().id)
    }
}
