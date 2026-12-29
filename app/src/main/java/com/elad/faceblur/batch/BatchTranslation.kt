package com.elad.faceblur.batch

import com.elad.faceblur.models.MeteredQuestion
import com.elad.faceblur.models.ModelDownloads
import com.elad.faceblur.models.PackId
import com.elad.faceblur.subs.SubLanguages
import com.elad.faceblur.subs.TranslationRoute
import com.elad.faceblur.template.TemplateSettings
import kotlinx.coroutines.delay

/** The translation pack of a batch or a template: asked about once, before it starts, never per video. */
object BatchTranslation {
    /** How [ask] ended. */
    enum class Answer {
        /** Nothing to ask, or "Download now". */
        GO_ON,

        /** "Continue without translation". */
        WITHOUT,

        /** The question closed without an answer: don't start. */
        CLOSED,
    }

    /**
     * The packs the template's translation is expected to need, from its spoken language ("auto": Hebrew's; a video
     * that turns out to need another one gets it if the mobile-data rule allows without asking).
     * @param target what the editor translates into (null: English, or Hebrew for English speech).
     */
    fun packs(s: TemplateSettings, target: String? = null): List<PackId> {
        if (!s.createSubs || !s.translate) return emptyList()
        val from = s.language.takeIf { SubLanguages.translatable(it) } ?: SubLanguages.HEBREW
        val to = target ?: if (from == SubLanguages.ENGLISH) SubLanguages.HEBREW else SubLanguages.ENGLISH
        return TranslationRoute.legs(from, to).map { it.pack }.distinct()
    }

    /** Asks for [packs] as a tap would (main thread), and returns once the question, if any, is answered or closed. */
    suspend fun ask(downloads: ModelDownloads, packs: List<PackId>, without: MeteredQuestion.Without): Answer {
        val missing = packs.filter { !downloads.store.isUsable(it) }
        if (missing.isEmpty()) return Answer.GO_ON
        downloads.request(missing, translation = true, without = without)
        val q = downloads.question?.takeIf { q -> q.packs.any { it in missing } } ?: return Answer.GO_ON
        while (downloads.question === q) delay(100)
        return when (q.downloadNow) {
            true -> Answer.GO_ON
            false -> Answer.WITHOUT
            null -> Answer.CLOSED
        }
    }
}
