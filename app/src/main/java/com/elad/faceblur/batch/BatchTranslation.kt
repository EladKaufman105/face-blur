package com.elad.faceblur.batch

import com.elad.faceblur.models.ModelDownloads
import com.elad.faceblur.models.PackId
import com.elad.faceblur.template.TemplateSettings
import kotlinx.coroutines.delay

/** The translation pack of a batch: asked about once, before it starts, never per video. */
object BatchTranslation {
    /**
     * The pack the template's translation is expected to need, from its spoken language (a video
     * that turns out to need another one gets it if the mobile-data rule allows without asking).
     */
    fun packs(s: TemplateSettings): List<PackId> = if (!s.createSubs || !s.translate) emptyList() else listOf(
        when (s.language) {
            "ar" -> PackId.TRANSLATE_AR
            "ru" -> PackId.TRANSLATE_RU
            else -> PackId.TRANSLATE_HE
        },
    )

    /** Asks for [packs] as a tap would (main thread), and returns once the question, if any, is answered or closed. */
    suspend fun ask(downloads: ModelDownloads, packs: List<PackId>) {
        val missing = packs.filter { !downloads.store.isUsable(it) }
        if (missing.isEmpty()) return
        downloads.request(missing)
        while (downloads.question?.packs?.any { it in missing } == true) delay(100)
    }
}
