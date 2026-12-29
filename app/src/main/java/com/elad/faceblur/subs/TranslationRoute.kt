package com.elad.faceblur.subs

import com.elad.faceblur.models.PackId

/**
 * Which models a translation goes through. There is one model for each direction between English
 * and Hebrew, Arabic or Persian; a pair without English goes through English. A pack holds both
 * directions of its language.
 */
object TranslationRoute {
    /** One model: from [from] into [to], one of which is English. */
    data class Leg(val from: String, val to: String) {
        private val code get() = from + to
        val pack: PackId
            get() = when (if (from == SubLanguages.ENGLISH) to else from) {
                SubLanguages.HEBREW -> PackId.TRANSLATE_HE
                SubLanguages.ARABIC -> PackId.TRANSLATE_AR
                else -> PackId.TRANSLATE_FA
            }
        val model get() = "model.$code.intgemm.alphas.bin"
        val vocab get() = "vocab.$code.spm"
        val shortlist get() = "lex.50.50.$code.s2t.bin"
    }

    /** The models from [from] into [to], in order; empty when there is nothing to translate (same or unknown language). */
    fun legs(from: String, to: String): List<Leg> = when {
        !SubLanguages.translatable(from) || !SubLanguages.translatable(to) || from == to -> emptyList()
        from == SubLanguages.ENGLISH || to == SubLanguages.ENGLISH -> listOf(Leg(from, to))
        else -> listOf(Leg(from, SubLanguages.ENGLISH), Leg(SubLanguages.ENGLISH, to))
    }

    /** The engine's settings for one leg: [template] (assets/translate-config.yml) with the paths of its files. */
    fun config(template: String, leg: Leg, path: (String) -> String): String =
        template.replace("{model}", path(leg.model)).replace("{vocab}", path(leg.vocab)).replace("{shortlist}", path(leg.shortlist))
}
