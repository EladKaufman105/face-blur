package com.elad.faceblur.template

import com.elad.faceblur.edit.EditorController
import com.elad.faceblur.edit.SplitRule
import com.elad.faceblur.effects.Background
import com.elad.faceblur.effects.BgKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import com.elad.faceblur.i18n.t

/**
 * Applies a template's processing to an open [EditorController] with no screen: the same
 * controller steps the editor's panels run (subtitles, voice, loudness, cuts, background,
 * steadying), one after the other, each waited for. The face blur's look and the export
 * settings are not here: they go into the analysis and the render.
 */
object TemplateRunner {
    /**
     * Runs the steps of [s] on [ctrl] and waits for each.
     * @return what could not be done ([ProcessingNotes.failures]: the video is still processed) and
     * what is only worth knowing ([ProcessingNotes.warnings]).
     */
    suspend fun applyProcessing(ctrl: EditorController, s: TemplateSettings, onStep: (String?) -> Unit = {}): ProcessingNotes {
        val notes = ArrayList<String>()
        val warnings = ArrayList<String>()
        var translation: String? = null

        // Subtitles first: filler words and silences read their word times.
        if (s.createSubs) {
            onStep(t("יוצר כתוביות"))
            val models = ctrl.models
            if (models == null || !models.isReady(models.runVariant(s.speechModel))) {
                notes += t("מודל זיהוי הדיבור לא מוכן, אז לא נוצרו כתוביות")
            } else {
                ctrl.setTranslateTransient(s.translate, s.translateTo)
                try {
                    // A subtitle run going in the background (the user's, of another video) is not ours to stop, or to wait for for hours:
                    // the batch refuses to start with it (MainViewModel.startBatch); if one started since, this video says so.
                    val other = com.elad.faceblur.subs.SubtitleJobs.current?.takeIf { it.running && it.coroutine?.isCancelled != true }
                    if (other != null) {
                        notes += t("כתוביות של סרטון אחר עדיין נוצרות ברקע, ולכן לא נוצרו כתוביות לסרטון הזה.")
                    } else {
                        // Skipped or cancelled: the run is this video's own, it stops with it.
                        ctrl.showNewTranslations = false
                        try {
                            ctrl.templateStepRun(stop = ctrl::stopSubtitleRun) {
                                // The default tier, only if its file is installed (a template or a batch never downloads).
                                ctrl.generateSubtitles(models.file(models.runVariant(s.speechModel)).absolutePath, s.language, background = false)
                                ctrl.awaitIdle()
                            }
                        } finally {
                            ctrl.showNewTranslations = true
                        }
                        if (ctrl.model.cues.isEmpty()) {
                            notes += ctrl.notice ?: t("לא נמצא דיבור בסרטון")
                        } else {
                            // Said here: the notice the run left is overwritten by the template's own.
                            if (s.translate) translation = ctrl.translationNote
                            if (!s.split.isSentence) {
                                ctrl.templateStepRun(stop = ctrl::stopSplit) {
                                    ctrl.changeSplit(SplitRule(s.split.words, s.split.chars))
                                    // The regrouping waits for the sound's envelope off the main thread.
                                    ctrl.awaitIdle()
                                }
                            }
                            if (s.noGaps) ctrl.changeTiming(ctrl.subTiming.copy(noGaps = true))
                            // Not a failure: the template asked for it.
                            if (s.export.subs == com.elad.faceblur.edit.SubLang.NONE) warnings += t("הכתוביות נוצרו, אבל לא ייצרבו בסרטון (ההגדרה: בלי כתוביות בסרטון)")
                        }
                    }
                } finally {
                    ctrl.endTemplateTranslation()
                }
            }
        }

        onStep(null)

        // Voice: the settings first (instant), then the loudness (the video is measured once).
        val a = s.audio
        ctrl.changeAudio(ctrl.audio.copy(voice = a.voice, denoise = a.denoise, enhance = a.enhance))
        if (a.loud) {
            onStep(t("מעבד את הסאונד"))
            var measuring: Job? = null
            ctrl.templateStepRun(stop = { measuring?.cancel() }) {
                measuring = ctrl.startLoud(true)
                ctrl.awaitIdle()
            }
            if (!ctrl.audio.loud) notes += t("לא נמצא דיבור למדידת העוצמה")
        }

        onStep(if (s.cutSilences || s.cutFillers) t("חותך") else null)
        if (s.cutSilences) {
            var cutting: Job? = null
            ctrl.templateStepRun(stop = { cutting?.cancel() }) {
                cutting = ctrl.startCutSilences(s.minPauseMs)
                ctrl.awaitIdle()
            }
        }
        if (s.cutFillers) {
            if (ctrl.model.cues.isEmpty()) notes += t("אין כתוביות, אז לא נחתכו מילות מילוי") else ctrl.cutFillers()
        }

        onStep(null)

        if (s.background.active) {
            val needsPeople = s.background.key == BgKey.PERSON
            // The project gets its own copy of a picture: the template can be deleted or changed later.
            val ctx = ctrl.context
            val bg = if (ctx != null) withContext(Dispatchers.IO) { runCatching { Background.withOwnCopy(ctx, s.background) }.getOrDefault(s.background) } else s.background
            val before = ctrl.background
            ctrl.changeBackground(bg)
            if (needsPeople) {
                var finding: Job? = null
                // Cancelled: the pass this step started stops, and a background that needs people not found yet is not left half set.
                val stop: () -> Unit = {
                    finding?.cancel()
                    if (ctrl.background == bg && !ctrl.peopleMasksOk) ctrl.changeBackground(before)
                }
                ctrl.templateStepRun(stop) {
                    // The faces and the people are not looked for at once: a detection running in the background ends first.
                    ctrl.awaitDetection()
                    // People already found are not looked for again (and could not be lost by a cancel).
                    if (!ctrl.peopleMasksOk) finding = ctrl.startFindPeople()
                    ctrl.awaitIdle()
                }
                if (!ctrl.masksReady) notes += t("זיהוי האנשים נכשל, אז הרקע לא הוחלף")
            }
        }

        if (s.stabilize > 0) {
            val before = ctrl.stabilizeLevel
            var measuring: Job? = null
            // Its own pass stops and the level goes back; a pass the user started goes on, at the user's level.
            val stop: () -> Unit = {
                if (measuring != null) {
                    ctrl.chooseStabilize(0)
                    if (before > 0) ctrl.chooseStabilize(before)
                } else if (ctrl.stabilizeProgress != null && before > 0) {
                    ctrl.chooseStabilize(before)
                }
            }
            ctrl.templateStepRun(stop) {
                measuring = ctrl.startStabilize(s.stabilize)
                ctrl.awaitIdle()
            }
            if (ctrl.stabilizer == null) notes += t("הייצוב לא הופעל")
        }
        return ProcessingNotes(notes, warnings, translation)
    }

    /**
     * Whether the video, after the processing, is any different from the original: subtitles to
     * burn (or an .srt to save), a changed voice, cuts, a new background or steadying. A video
     * with no faces and no change isn't worth saving a copy of.
     */
    fun changesVideo(ctrl: EditorController, s: TemplateSettings): Boolean {
        val subs = ctrl.model.cues.isNotEmpty() && (s.export.subs != com.elad.faceblur.edit.SubLang.NONE || s.export.saveSrt)
        val a = ctrl.audio
        val voice = a.voice != com.elad.faceblur.audio.VoiceFx.NONE || a.denoise > 0 || a.enhance || a.loud
        val bg = ctrl.background.active && (ctrl.background.key != BgKey.PERSON || ctrl.masksReady)
        return subs || voice || ctrl.cutCount > 0 || bg || ctrl.stabilizer != null
    }

    /** The export asks for a different video than the source (shape, size, rate, quality, codec or a watermark). */
    fun exportChangesVideo(ctx: android.content.Context, e: com.elad.faceblur.pipeline.ExportOptions): Boolean =
        e.aspect != com.elad.faceblur.edit.ExportAspect.ORIGINAL || e.shortSide > 0 || e.fps > 0 ||
            e.quality != com.elad.faceblur.pipeline.ExportQuality.ORIGINAL || e.codec != com.elad.faceblur.pipeline.ExportCodec.SAME ||
            e.watermark.enabled(ctx)
}

/**
 * What the template's processing reported. A [failures] entry is a step that didn't work out (the
 * video needs a look); a [warnings] entry is only worth knowing (nothing went wrong).
 */
data class ProcessingNotes(
    val failures: List<String> = emptyList(),
    val warnings: List<String> = emptyList(),
    /** Why the template's translation left subtitles untranslated: a failure too, and always said. */
    val translation: String? = null,
) {
    val hasFailures: Boolean get() = allFailures.isNotEmpty()

    /** The failures a batch item lists. */
    val allFailures: List<String> get() = failures + listOfNotNull(translation)

    /** One line for a notice: a failure first, else a warning. */
    fun first(): String? = failures.firstOrNull() ?: warnings.firstOrNull()

    /** The editor's notice after "apply": [before] or the first note, else [done], and the translation's reason. */
    fun message(before: String?, done: String): String {
        val head = before ?: first()
        if (translation == null) return head ?: done
        val start = head ?: done
        return (if (start.endsWith(".")) start else "$start.") + " " + translation
    }
}
