package com.elad.faceblur.edit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A translation that arrives late never overwrites what the person typed or changed meanwhile. */
class TranslationArrivalTest {
    private val three = listOf(TimedWord(0, 1000), TimedWord(1000, 2000), TimedWord(2000, 3000))

    private fun model(en: String = ""): EditModel {
        val m = EditModel(LongArray(10) { it * 33_333L }, IntArray(0), FloatArray(20), 16f / 9f, emptyMap(), 30f, emptyList())
        m.setSentences(listOf(NewCue(0, 3000, "שלום עולם יפה", en, "he", three)))
        return m
    }

    private fun EditModel.job() = translationJobs(true).single()
    private fun EditModel.arrive(job: EditModel.TranslationJob) = fillIfUnchanged(job, "Hello beautiful world", true)

    @Test
    fun anUnchangedSentenceTakesIt() {
        val m = model()
        assertTrue(m.arrive(m.job()))
        assertEquals("Hello beautiful world", m.cues[0].en)
        assertTrue(m.translationShown(m.cues[0], true))
    }

    @Test
    fun aTranslationTypedMeanwhileStays() {
        val m = model()
        val job = m.job()
        m.typeCueTexts(m.cues[0].id, "שלום עולם יפה", "Mine", fresh = true)
        assertFalse(m.arrive(job))
        assertEquals("Mine", m.cues[0].en)
    }

    @Test
    fun anEditedSourceDoesNotTakeTheOldTextsTranslation() {
        val m = model()
        val job = m.job()
        m.typeCueTexts(m.cues[0].id, "להתראות", "", fresh = true)
        assertFalse(m.arrive(job))
        assertEquals("", m.cues[0].en)
    }

    /** Bleeped while it was away: the translation was made from the word in the clear. */
    @Test
    fun aWordBleepedMeanwhileKeepsItOut() {
        val m = model()
        val job = m.job()
        m.toggleBleep(m.cues[0].id, 1)
        assertFalse(m.arrive(job))
        assertEquals("", m.cues[0].en)
    }

    @Test
    fun aHiddenTranslationIsReplacedUnlessItWasRetyped() {
        val m = model(en = "Old translation")
        m.toggleBleep(m.cues[0].id, 1)
        val job = m.job()
        assertTrue(job.overwrites)
        m.typeCueTexts(m.cues[0].id, "שלום עולם יפה", "Retyped", fresh = true)
        assertFalse(m.arrive(job))
        assertEquals("Retyped", m.cues[0].en)
        val again = m.job()
        assertTrue(m.fillIfUnchanged(again, "Hello **** world", true))
        assertEquals("Hello **** world", m.cues[0].en)
    }
}
