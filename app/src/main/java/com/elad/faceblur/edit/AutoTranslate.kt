package com.elad.faceblur.edit

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.elad.faceblur.i18n.t
import com.elad.faceblur.models.ModelStore
import com.elad.faceblur.models.PackId
import com.elad.faceblur.subs.KnownWords
import com.elad.faceblur.subs.SubLanguages
import com.elad.faceblur.subs.SubtitleEngine
import com.elad.faceblur.subs.TranslationRoute
import com.elad.faceblur.subs.Translator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The translations after a change of the bleeps (see [EditModel.autoWork]): a short moment after the last tap the sentences that
 * changed are translated again from their masked text, and the others are checked, all in one run of the engine, in the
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

    /** Bleeped words translated on their own: (word, from, to) to what came back. */
    private val alone = HashMap<SubtitleEngine.Item, String>()

    private val model get() = ctrl.model

    private class Translate(val work: EditModel.AutoItem, val item: SubtitleEngine.Item)

    /** [same]: words that read the same in the translation's language; [ask]: those the engine is asked. */
    private class Check(val work: EditModel.AutoCheck, val same: List<String>, val ask: List<SubtitleEngine.Item>)

    private class Plan(val translate: List<Translate>, val check: List<Check>)

    private fun usable(items: List<SubtitleEngine.Item>): Boolean {
        val ctx = context ?: return false
        val store = ModelStore.get(ctx)
        val packs: List<PackId> = items.flatMap { TranslationRoute.legs(it.from, it.to) }.map { it.pack }.distinct()
        return packs.all { store.isUsable(it) }
    }

    private fun written(text: String) = SubLanguages.scriptLang(text).let { if (it == SubLanguages.OLD_PERSIAN) SubLanguages.ARABIC else it }

    /** What the engine can do now of what waits. */
    private fun plan(): Plan {
        val work = model.autoWork(ctrl.audio.maskWords)
        val persian = model.persianDocument()
        val translate = work.translate.mapNotNull { w ->
            val item = SubtitleEngine.items(listOf(w.job.pair), listOf(w.job.src), model.translationTarget(w.job, ctrl.translateTo), persian).single()
            item?.takeIf { usable(listOf(it)) }?.let { Translate(w, it) }
        }
        val check = work.check.mapNotNull { w ->
            val detected = model.cues.firstOrNull { it.group == w.group }?.src.orEmpty()
            val to = written(w.translation)
            val same = ArrayList<String>()
            val ask = ArrayList<SubtitleEngine.Item>()
            for (word in w.words) {
                val from = SubtitleEngine.lineLanguage(word.text, detected)
                when {
                    word.text.none { it.isLetter() } || from == to -> same += word.text
                    // A language the engine can't read: the check can't be done.
                    TranslationRoute.legs(from, to).isEmpty() -> return@mapNotNull null
                    else -> ask += SubtitleEngine.Item(word.text, from, to)
                }
            }
            if (usable(ask)) Check(w, same, ask) else null
        }
        return Plan(translate, check)
    }

    /** After every edit: what waits is scheduled, and what can't be done stops waiting. */
    fun review() {
        if (!ctrl.audio.maskWords || model.cues.none { it.pend != 0 }) {
            coming = emptySet()
            main.removeCallbacks(runner)
            scheduledFor = -1
            return
        }
        val plan = plan()
        val can = plan.translate.mapTo(HashSet()) { it.work.job.group }.apply { plan.check.forEach { add(it.work.group) } }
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
        if (plan.translate.isEmpty() && plan.check.isEmpty()) return
        val items = plan.translate.map { it.item } + plan.check.flatMap { it.ask }.distinct().filter { it !in alone }
        job = scope.launch {
            val out = arrayOfNulls<String>(items.size)
            try {
                if (items.isNotEmpty()) Translator.translate(ctx, items, askForPacks = false) { i, text -> out[i] = text }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("FaceBlur", "translation after a bleep failed", e)
            }
            var replaced = false
            plan.translate.forEachIndexed { i, t ->
                if (model.arrived(t.work, out[i].orEmpty()) && t.work.byHand) replaced = true
            }
            for (i in plan.translate.size until items.size) out[i]?.takeIf { it.isNotBlank() }?.let { alone[items[i]] = it }
            // After the new translations: what went from them is known of the words too.
            val lost = model.maskedPairs().flatMap { (before, after) -> KnownWords.lost(before, after) }
            for (c in plan.check) {
                val answers = c.ask.map { alone[it] }
                val passed = c.ask.indices.all { i -> answers[i]?.let { KnownWords.usableAnswer(it, c.ask[i].text, c.ask[i].to) } == true } &&
                    !KnownWords.mentions(c.work.translation, KnownWords.of(c.same + answers.filterNotNull()) + lost)
                model.checked(c.work, passed)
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
