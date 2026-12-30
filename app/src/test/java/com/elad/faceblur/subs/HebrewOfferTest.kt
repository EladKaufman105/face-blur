package com.elad.faceblur.subs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Hebrew model's offer in Subtitles > Create: when the card shows, when "Not now" hides it, and the default once the model is downloaded. */
class HebrewOfferTest {
    private val now = 1_800_000_000_000L
    private val day = 86_400_000L

    private fun state(
        hebrewSpeech: Boolean = true,
        ready: Boolean = false,
        selected: Boolean = false,
        available: Boolean = true,
        inProgress: Boolean = false,
        snoozedUntil: Long = 0L,
    ) = HebrewOffer.State(hebrewSpeech, ready, selected, available, inProgress, snoozedUntil, now)

    @Test
    fun hebrewIsChosenOrAutomaticInTheHebrewApp() {
        assertTrue(HebrewOffer.resolvesToHebrew(SubLanguages.HEBREW, appIsHebrew = false))
        assertTrue(HebrewOffer.resolvesToHebrew(SubLanguages.HEBREW, appIsHebrew = true))
        assertTrue(HebrewOffer.resolvesToHebrew(SubLanguages.AUTO, appIsHebrew = true))
        assertFalse(HebrewOffer.resolvesToHebrew(SubLanguages.AUTO, appIsHebrew = false))
        for (l in listOf(SubLanguages.ARABIC, SubLanguages.ENGLISH, SubLanguages.RUSSIAN, SubLanguages.OLD_PERSIAN)) {
            assertFalse(HebrewOffer.resolvesToHebrew(l, appIsHebrew = true))
            assertFalse(HebrewOffer.resolvesToHebrew(l, appIsHebrew = false))
        }
    }

    @Test
    fun theCardShowsForHebrewSpeechWithoutTheHebrewModel() {
        assertTrue(HebrewOffer.shouldShow(state()))
    }

    @Test
    fun noCardForOtherLanguagesOrWhenTheHebrewModelIsThereOrChosenOrCannotBeDownloaded() {
        assertFalse(HebrewOffer.shouldShow(state(hebrewSpeech = false)))
        assertFalse(HebrewOffer.shouldShow(state(ready = true)))
        assertFalse(HebrewOffer.shouldShow(state(selected = true)))
        assertFalse(HebrewOffer.shouldShow(state(available = false)))
        // Even with a download going on.
        assertFalse(HebrewOffer.shouldShow(state(ready = true, inProgress = true)))
    }

    @Test
    fun notNowHidesTheCardForFourteenDays() {
        assertEquals(14, HebrewOffer.SNOOZE_DAYS)
        val until = HebrewOffer.snoozeEnd(now)
        assertEquals(now + 14 * day, until)
        assertFalse(HebrewOffer.shouldShow(state(snoozedUntil = until)))
        // The last moment of the snooze, and the first after it.
        assertFalse(HebrewOffer.shouldShow(HebrewOffer.State(true, false, false, true, false, until, until - 1)))
        assertTrue(HebrewOffer.shouldShow(HebrewOffer.State(true, false, false, true, false, until, until)))
        assertTrue(HebrewOffer.shouldShow(HebrewOffer.State(true, false, false, true, false, until, until + day)))
        // Opening Settings > Models ends it (0 = never said).
        assertTrue(HebrewOffer.shouldShow(state(snoozedUntil = 0L)))
    }

    @Test
    fun aDownloadInProgressOrFailedKeepsTheCardWhateverNotNowSaid() {
        assertTrue(HebrewOffer.shouldShow(state(inProgress = true, snoozedUntil = HebrewOffer.snoozeEnd(now))))
    }

    @Test
    fun theHebrewModelIsTheDefaultOnceDownloaded() {
        // Only the multilingual one: it runs (and the card offers the Hebrew one).
        assertEquals(SpeechModel.MULTILINGUAL, HebrewOffer.defaultModel(hebrewReady = false, multilingualReady = true, remembered = null))
        // The Hebrew one downloaded: the default, with or without the multilingual one, and after "Use the Hebrew model" (remembered).
        assertEquals(SpeechModel.HEBREW, HebrewOffer.defaultModel(true, false, null))
        assertEquals(SpeechModel.HEBREW, HebrewOffer.defaultModel(true, true, null))
        assertEquals(SpeechModel.HEBREW, HebrewOffer.defaultModel(true, true, SpeechModel.HEBREW))
        assertEquals(SpeechModel.HEBREW, HebrewOffer.defaultModel(true, false, SpeechModel.MULTILINGUAL))
    }

    @Test
    fun theUserCanSwitchBackToTheMultilingualModelForOtherLanguages() {
        assertEquals(SpeechModel.MULTILINGUAL, HebrewOffer.defaultModel(true, true, SpeechModel.MULTILINGUAL, hebrewSpeech = false))
    }

    @Test
    fun hebrewSpeechOpensOnTheHebrewModelAgainWhateverWasRemembered() {
        assertEquals(SpeechModel.HEBREW, HebrewOffer.defaultModel(true, true, SpeechModel.MULTILINGUAL, hebrewSpeech = true))
        // Not downloaded yet: the multilingual one still runs.
        assertEquals(SpeechModel.MULTILINGUAL, HebrewOffer.defaultModel(false, true, SpeechModel.MULTILINGUAL, hebrewSpeech = true))
    }

    @Test
    fun theMultilingualPickIsRememberedForOtherLanguagesOnly() {
        assertTrue(HebrewOffer.rememberable(SpeechModel.HEBREW, hebrewSpeech = true))
        assertTrue(HebrewOffer.rememberable(SpeechModel.HEBREW, hebrewSpeech = false))
        assertTrue(HebrewOffer.rememberable(SpeechModel.MULTILINGUAL, hebrewSpeech = false))
        assertFalse(HebrewOffer.rememberable(SpeechModel.MULTILINGUAL, hebrewSpeech = true))
    }

    @Test
    fun aChoiceWhoseModelIsNotThereFallsBackToTheOneThatIs() {
        // "Use the Hebrew model" was tapped and its download is not done: the multilingual model runs meanwhile.
        assertEquals(SpeechModel.MULTILINGUAL, HebrewOffer.defaultModel(false, true, SpeechModel.HEBREW))
        // Neither is there: the Hebrew one (its card downloads it).
        assertEquals(SpeechModel.HEBREW, HebrewOffer.defaultModel(false, false, null))
        assertEquals(SpeechModel.HEBREW, HebrewOffer.defaultModel(false, false, SpeechModel.MULTILINGUAL))
    }

    @Test
    fun theCardShowsAfterTheSnoozeOnlyWhileTheMultilingualModelRuns() {
        // The panel shows the card when the multilingual model is the choice: once the default is the Hebrew one, no card.
        val choice = HebrewOffer.defaultModel(hebrewReady = true, multilingualReady = true, remembered = null)
        assertFalse(HebrewOffer.shouldShow(state(ready = true, selected = choice == SpeechModel.HEBREW)))
    }

    @Test
    fun theWishNeverWritesTheRememberedChoice() {
        val w = HebrewOffer.Wish(false, "MULTILINGUAL").start()
        assertEquals(HebrewOffer.Wish(true, "MULTILINGUAL"), w)
        // Installed: the wish ends and a remembered Multilingual stays remembered.
        assertEquals(HebrewOffer.Wish(false, "MULTILINGUAL"), w.installed())
        // Remembered Multilingual still opens Multilingual for other languages, and Hebrew for Hebrew speech.
        assertEquals(SpeechModel.MULTILINGUAL, HebrewOffer.defaultModel(true, true, SpeechModel.MULTILINGUAL, hebrewSpeech = false))
        assertEquals(SpeechModel.HEBREW, HebrewOffer.defaultModel(true, true, SpeechModel.MULTILINGUAL, hebrewSpeech = true))
    }

    @Test
    fun aCancelAFailureOrADismissedQuestionEndsTheWishAndKeepsTheChoice() {
        val ended = HebrewOffer.Wish(false, "MULTILINGUAL").start().ended()
        assertEquals(HebrewOffer.Wish(false, "MULTILINGUAL"), ended)
        // A later install (from Settings) does not switch the model.
        assertEquals(ended, ended.installed())
        // Never chose before: still nothing chosen.
        assertEquals(HebrewOffer.Wish(false, null), HebrewOffer.Wish(false, null).start().ended().installed())
    }

    @Test
    fun tryAgainAfterAFailureIsTheSameWish() {
        val w = HebrewOffer.Wish(false, "MULTILINGUAL").start().ended().start()
        assertEquals(HebrewOffer.Wish(true, "MULTILINGUAL"), w)
        assertEquals(HebrewOffer.Wish(false, "MULTILINGUAL"), w.installed())
    }
}
