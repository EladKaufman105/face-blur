package com.elad.faceblur.subs

/**
 * The stars of a bleeped word don't come through the translation engine: it drops them, at times with the words around them, or
 * changes their number. It keeps "XXXX" as it is (tried in he, en, ar and ru), so the mask goes to it as that and comes back as
 * stars. The web app's lib/maskguard.ts, rule for rule.
 */
object MaskGuard {
    private const val MASK = "****"
    private const val STAND_IN = "XXXX"

    /** What the engine may make of it: in Latin or Cyrillic letters, or as stars or crosses again. */
    private val BACK = Regex("[Xx\u0425\u0445]{3,}|\\*{2,}|\u00D7{3,}")

    fun protect(text: String): String = text.replace(MASK, STAND_IN)

    /** [translated] of [source]: stars again where the source had them. */
    fun restore(source: String, translated: String): String = if (MASK in source) translated.replace(BACK, MASK) else translated
}
