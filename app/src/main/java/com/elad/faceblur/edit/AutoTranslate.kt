package com.elad.faceblur.edit

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.elad.faceblur.i18n.t
import com.elad.faceblur.models.ModelStore
import com.elad.faceblur.subs.SubtitleEngine
import com.elad.faceblur.subs.TranslationRoute
import com.elad.faceblur.subs.Translator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The translations after a change of the bleeps (see [EditModel.autoWork]): a short moment after the last tap the sentences whose
 * masked text changed are translated again from it, in one run of the engine, in the
 * background. It never downloads anything: with no pack on the device the translations stay hidden, as before.
 */
class AutoTranslate(
    private val ctrl: EditorController,
    private val context: Context?,
    private val scope: CoroutineScope,
    /** The model changed here: redraw. */
    private val changed: () -> Unit,
) {
    /** The sentences (groups) whose translation is on its way. */
    var coming by mutableStateOf<Set<Int>>(emptySet())
        private set

    private val main = Handler(Looper.getMainLooper())
    private var job: Job? = null
    private var scheduledFor = -1
    private val runner = Runnable { start() }

    private val model get() = ctrl.model

    private class Translate(val work: EditModel.AutoItem, val item: SubtitleEngine.Item)

    private fun usable(item: SubtitleEngine.Item): Boolean {
        val ctx = context ?: return false
        val store = ModelStore.get(ctx)
        return TranslationRoute.legs(item.from, item.to).all { store.isUsable(it.pack) }
    }

    /** What the engine can do now of what waits. */
    private fun plan(): List<Translate> {
        val persian = model.persianDocument()
        return model.autoWork(ctrl.audio.maskWords).mapNotNull { w ->
            val to = model.translationTarget(w.job, ctrl.translateTo, ctrl.translateAuto) ?: return@mapNotNull null
            val item = SubtitleEngine.items(listOf(w.job.pair), listOf(w.job.src), to, persian).single()
            item?.takeIf(::usable)?.let { Translate(w, it) }
        }
    }

    /** After every edit: what waits is scheduled, and what can't be done stops waiting. */
    fun review() {
        if (!ctrl.audio.maskWords || model.cues.none { it.pend != 0 }) {
            coming = emptySet()
            main.removeCallbacks(runner)
            scheduledFor = -1
            return
        }
        val can = plan().mapTo(HashSet()) { it.work.job.group }
        val pending = model.cues.filter { it.pend != 0 }.mapTo(HashSet()) { it.group }
        model.stopWaiting(pending - can)
        coming = pending intersect can
        // Each further tap starts the short wait again.
        if (coming.isNotEmpty() && job?.isActive != true && model.version != scheduledFor) {
            scheduledFor = model.version
            main.removeCallbacks(runner)
            main.postDelayed(runner, DELAY_MS)
        }
    }

    private fun start() {
        val ctx = context ?: return
        if (job?.isActive == true) return
        // Behind a run the user is watching.
        if (ctrl.subsBusy) {
            main.postDelayed(runner, DELAY_MS)
            return
        }
        val plan = plan()
        if (plan.isEmpty()) return
        val items = plan.map { it.item }
        job = scope.launch {
            val out = arrayOfNulls<String>(items.size)
            try {
                Translator.translate(ctx, items, askForPacks = false) { i, text -> out[i] = text }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("FaceBlur", "translation after a bleep failed", e)
            }
            var replaced = false
            plan.forEachIndexed { i, t ->
                if (model.arrived(t.work, out[i].orEmpty()) && t.work.byHand) replaced = true
            }
            job = null
            scheduledFor = -1
            if (replaced) ctrl.notice = t("תרגום שתוקן ביד הוחלף בתרגום חדש, כי אי אפשר לדעת שהוא לא מציג את המילה המצופצפת.")
            changed()
        }
    }

    /**
     * For an export: runs what waits at once and gives it up to [timeoutMs].
     * @return how many sentences' translations are left out of it.
     */
    suspend fun settle(timeoutMs: Long = EXPORT_WAIT_MS): Int {
        val waited = coming
        if (waited.isEmpty()) return 0
        main.removeCallbacks(runner)
        start()
        withTimeoutOrNull(timeoutMs) { while (coming.isNotEmpty()) delay(50) }
        return model.cues.filter { it.group in waited && it.otherText.isNotBlank() && !model.translationShown(it, true) }.map { it.group }.distinct().size
    }

    companion object {
        /** How long after the last tap the engine starts. */
        const val DELAY_MS = 700L
        const val EXPORT_WAIT_MS = 15_000L
    }
}
