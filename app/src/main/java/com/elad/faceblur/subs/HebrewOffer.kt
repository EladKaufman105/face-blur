package com.elad.faceblur.subs

/**
 * The offer of the Hebrew model (ivrit.ai) in Subtitles > Create (pure, no Android): when the speech is
 * Hebrew and the multilingual model is the one that would run, a card says the Hebrew model is much more
 * accurate for Hebrew and offers its download. "Not now" hides the card for [SNOOZE_DAYS] days, or until
 * Settings > Models is opened. Once the Hebrew model is on the device it is the default for Hebrew, unless
 * the user switched back. The web app does the same (`web/src/lib/hebrewoffer.ts`).
 */
object HebrewOffer {
    const val SNOOZE_DAYS = 14
    private const val DAY_MS = 86_400_000L

    /**
     * Whether the speech resolves to Hebrew: Hebrew picked, or "automatic" in the Hebrew app (with the
     * multilingual model "automatic" detects the language; a Hebrew app's user is taken to speak Hebrew,
     * as on the web, where "Automatic" decodes the app's language).
     */
    fun resolvesToHebrew(pick: String, appIsHebrew: Boolean): Boolean =
        pick == SubLanguages.HEBREW || (pick == SubLanguages.AUTO && appIsHebrew)

    /** What the card needs to decide. */
    data class State(
        val hebrewSpeech: Boolean,
        /** The Hebrew model is installed and checked. */
        val hebrewReady: Boolean,
        /** The Hebrew model is the one this run would use. */
        val hebrewSelected: Boolean,
        /** The Hebrew model can be downloaded at all (its mirror is published). */
        val hebrewAvailable: Boolean,
        /** Its download is queued, running, waiting or has failed: the card then shows that, whatever "Not now" said. */
        val inProgress: Boolean,
        /** "Not now" hides the card until this time (ms since 1970; 0: never said). */
        val snoozedUntil: Long,
        val now: Long,
    )

    /** Whether the card shows. */
    fun shouldShow(s: State): Boolean {
        if (!s.hebrewSpeech || !s.hebrewAvailable || s.hebrewReady || s.hebrewSelected) return false
        return s.inProgress || s.snoozedUntil <= s.now
    }

    /**
     * The card's "Use the Hebrew model" wish and the remembered choice, as one state (pure; [ModelDownloads] applies it).
     * [wish]: "Use" was tapped and its download has not ended. [choice]: the remembered model ("HEBREW", "MULTILINGUAL", null).
     * The choice changes only when the model is installed: a cancel, a failure or a dismissed mobile-data question end the wish
     * and leave the choice as it was, so a later install (from Settings) never switches the model under the person.
     */
    data class Wish(val wish: Boolean, val choice: String?) {
        fun start() = copy(wish = true)
        fun ended() = copy(wish = false)
        fun installed() = if (wish) Wish(false, SpeechModel.HEBREW.name) else this
    }

    /** Whether a pick of [m] is remembered: the multilingual model only while the speech is not Hebrew (Hebrew always opens on the Hebrew model once it is there). */
    fun rememberable(m: SpeechModel, hebrewSpeech: Boolean): Boolean = m == SpeechModel.HEBREW || !hebrewSpeech

    /** When a "Not now" said at [now] ends. */
    fun snoozeEnd(now: Long): Long = now + SNOOZE_DAYS * DAY_MS

    /**
     * The model the panel starts on. [remembered] is the user's last choice (null: never chose); the
     * multilingual one is remembered for the other languages only ([rememberable]), so for Hebrew speech
     * ([hebrewSpeech]: Hebrew, or automatic in the Hebrew app) the Hebrew model is the default as soon as it
     * is on the device. A choice whose model is not on the device falls back to the other one that is, and
     * with neither the Hebrew one (its card downloads it).
     */
    fun defaultModel(hebrewReady: Boolean, multilingualReady: Boolean, remembered: SpeechModel?, hebrewSpeech: Boolean = false): SpeechModel = when {
        remembered == SpeechModel.MULTILINGUAL && multilingualReady && !hebrewSpeech -> SpeechModel.MULTILINGUAL
        hebrewReady -> SpeechModel.HEBREW
        multilingualReady -> SpeechModel.MULTILINGUAL
        else -> SpeechModel.HEBREW
    }
}
