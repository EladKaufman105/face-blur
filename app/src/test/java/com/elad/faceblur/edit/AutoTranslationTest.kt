package com.elad.faceblur.edit

import com.elad.faceblur.project.ProjectStore
import com.elad.faceblur.subs.KnownWords
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The translations when the bleeps change: a translation that showed is made again from the masked text, brought back, or checked,
 * and until then it is hidden. The model's side; the engine's answers are given here by hand.
 */
class AutoTranslationTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun empty() = EditModel(LongArray(10) { it * 33_333L }, IntArray(0), FloatArray(20), 16f / 9f, emptyMap(), 30f, emptyList())

    private fun at(from: Long, n: Int) = (0 until n).map { TimedWord(from + it * 1000, from + it * 1000 + 900) }

    /** "שלום דני היקר" translated by the engine, and "נתראה מחר בבוקר" whose translation was typed by hand. */
    private fun model(second: String = "See you tomorrow morning"): EditModel {
        val m = empty()
        m.setSentences(listOf(NewCue(0, 3000, "שלום דני היקר", "", "he", at(0, 3)), NewCue(4000, 7000, "נתראה מחר בבוקר", second, "he", at(4000, 3))))
        val job = m.sentenceJob(m.cues[0].id, true)!!
        assertTrue(m.fillIfUnchanged(job, "Hello dear Danny", true))
        return m
    }

    private fun EditModel.shows(i: Int): Boolean {
        val shown = translationShown(cues[i], true)
        assertEquals(shown, exportCues(true).first { it.id == cues[i].id }.en.isNotBlank())
        return shown
    }

    private fun EditModel.bleep(i: Int = 0, word: Int = 1) = toggleBleep(cues[i].id, word)

    @Test
    fun aBleepedSentenceWaitsAndIsTranslatedFromTheMaskedTextOnly() {
        val m = model()
        assertTrue(m.bleep())
        assertFalse(m.shows(0))
        val work = m.autoWork(true)
        val item = work.translate.single()
        assertEquals("שלום **** היקר", item.job.source)
        assertEquals("שלום **** היקר" to "", item.job.pair)
        assertFalse(item.byHand)
        assertTrue(m.arrived(item, "Hello dear ****"))
        assertTrue(m.shows(0))
        assertEquals("Hello dear ****", m.cues[0].en)
        // The arrival made no step: one undo takes the bleep back, with the translation as it was.
        assertTrue(m.undo())
        assertEquals("Hello dear Danny", m.cues[0].en)
        assertTrue(m.shows(0))
        assertTrue(m.shows(1))
        assertEquals("See you tomorrow morning", m.cues[1].en)
        // And the redo, not broken by the arrival, gives the arrived one.
        assertTrue(m.redo())
        assertEquals("Hello dear ****", m.cues[0].en)
        assertTrue(m.shows(0))
    }

    @Test
    fun anUnbleepBringsBackWhatThereWas() {
        val m = model()
        m.bleep()
        // Off again before anything came.
        m.bleep()
        assertEquals("Hello dear Danny", m.cues[0].en)
        assertTrue(m.shows(0))
        assertTrue(m.autoWork(true).translate.isEmpty())
        // Off after it came.
        m.bleep()
        m.arrived(m.autoWork(true).translate.single(), "Hello dear ****")
        m.bleep()
        assertEquals("Hello dear Danny", m.cues[0].en)
        assertTrue(m.shows(0))
        assertTrue(m.cues.all { it.pend == 0 })
    }

    @Test
    fun noStarsStayOnceTheWordIsNotBleeped() {
        val m = model()
        m.bleep()
        m.arrived(m.autoWork(true).translate.single(), "Hello dear ****")
        // The text changed since: there is nothing to bring back, so it is made again, and never shows with its stars.
        m.setCueTexts(m.cues[0].id, "שלום דני הטוב", m.cues[0].en)
        m.clearBleeps()
        assertFalse(m.shows(0))
        val item = m.autoWork(true).translate.single()
        assertEquals("שלום דני הטוב", item.job.source)
        m.arrived(item, "Hello good Danny")
        assertTrue(m.shows(0))
    }

    @Test
    fun anAnswerForAnOldStateIsDropped() {
        val m = model()
        m.bleep()
        val old = m.autoWork(true).translate.single()
        assertTrue(m.undo())
        assertFalse(m.arrived(old, "Hello dear ****"))
        assertEquals("Hello dear Danny", m.cues[0].en)
        assertTrue(m.redo())
        assertFalse(m.shows(0))
        // A second word before the first answer: the first answer is for a text that is gone.
        m.bleep(0, 2)
        assertFalse(m.arrived(old, "Hello dear ****"))
        assertFalse(m.shows(0))
        assertEquals("שלום **** ****", m.autoWork(true).translate.single().job.source)
    }

    @Test
    fun aHandCorrectedTranslationOfTheBleepedSentenceIsReplaced() {
        val m = model()
        m.setCueTexts(m.cues[0].id, m.cues[0].srcText, "Hi dearest Daniel")
        m.approveTranslation(m.cues[0].id, true)
        m.bleep()
        assertTrue(m.autoWork(true).translate.single().byHand)
    }

    @Test
    fun aTypedTranslationShowsOnlyAfterTheCheckPasses() {
        val m = model()
        m.bleep()
        assertFalse(m.shows(1))
        val check = m.autoWork(true).check.single()
        assertEquals("See you tomorrow morning", check.translation)
        assertEquals(listOf("דני"), check.words.map { it.text })
        m.checked(check, false)
        assertFalse(m.shows(1))
        // It stays hidden and approvable, as before this.
        assertTrue(m.approveTranslation(m.cues[1].id, true))

        val n = model()
        n.bleep()
        n.checked(n.autoWork(true).check.single(), true)
        assertTrue(n.shows(1))
        assertTrue(n.cues[1].ok!!.startsWith(EditModel.AUTO))
        // Any new bleep checks it again, hidden meanwhile.
        n.bleep(1, 2)
        assertFalse(n.shows(1))
        assertTrue(n.autoWork(true).translate.any { it.job.group == n.cues[1].group })
        n.undo()
        assertTrue(n.shows(1))
        n.bleep(0, 2)
        assertFalse(n.shows(1))
        assertEquals(n.cues[1].group, n.autoWork(true).check.single().group)
        // Undo of everything: as at the start, nothing waiting.
        n.undo()
        n.undo()
        assertTrue(n.cues.all { it.ok == null && it.pend == 0 })
        assertTrue(n.shows(0) && n.shows(1))
    }

    @Test
    fun twentySentencesAtOnceAreOneBatch() {
        val m = empty()
        m.setSentences((0 until 20).map { NewCue(it * 3000L, it * 3000L + 2900, "שלום דני", "", "he", at(it * 3000L, 2)) })
        for (c in m.cues.toList()) m.fillIfUnchanged(m.sentenceJob(c.id, true)!!, "Hello Danny", true)
        for (c in m.cues.toList()) m.toggleBleep(c.id, 1)
        val work = m.autoWork(true)
        assertEquals(20, work.translate.size)
        for (item in work.translate) assertTrue(m.arrived(item, "Hello ****"))
        assertTrue(m.cues.all { m.translationShown(it, true) && it.en == "Hello ****" })
        m.clearBleeps()
        assertTrue(m.cues.all { m.translationShown(it, true) && it.en == "Hello Danny" })
    }

    @Test
    fun aClosedProjectGoesOnWaiting() {
        val m = model()
        m.bleep()
        val f = File(tmp.root, "edits.bin")
        ProjectStore.writeEdits(f, m.exportState())
        val back = empty().also { it.restore(ProjectStore.readEdits(f)) }
        assertFalse(back.shows(0))
        assertFalse(back.shows(1))
        assertEquals(1, back.autoWork(true).translate.size)
        assertEquals(1, back.autoWork(true).check.size)
        // What the translation was before the bleep came along.
        back.bleep()
        assertEquals("Hello dear Danny", back.cues[0].en)
        assertTrue(back.shows(0))
    }

    @Test
    fun givingUpLeavesItHiddenAsBefore() {
        val m = model()
        m.bleep()
        m.stopWaiting(m.cues.map { it.group })
        assertTrue(m.cues.all { it.pend == 0 })
        assertFalse(m.shows(0))
        assertNull(m.cues[0].ok)
        assertTrue(m.needsTranslation(m.cues[0].id, true))
    }

    @Test
    fun theWordsThatWentAreKnownTranslations() {
        assertEquals(listOf("Danny"), KnownWords.lost("Hello dear Danny", "Hello dear ****"))
        for (t in listOf("Danny's here", "say hi to DANNY!", "Dani is late")) assertTrue(t, KnownWords.mentions(t, listOf("Danny")))
        assertTrue(KnownWords.mentions("The secrets are out", listOf("secret")))
        assertTrue(KnownWords.mentions("והסודות שלנו", listOf("סודות")))
        assertFalse(KnownWords.mentions("See you tomorrow", listOf("Danny", "secret")))
        // Short words only exactly.
        assertFalse(KnownWords.mentions("category", listOf("cat")))
    }

    @Test
    fun aCorrectionTypedWhileBleepedStaysWhenAnotherBleepRemains() {
        val m = model()
        m.bleep()
        m.arrived(m.autoWork(true).translate.single(), "Hello dear ****")
        m.bleep(1, 1)
        m.setCueTexts(m.cues[0].id, m.cues[0].srcText, "Hello my dear friend")
        assertTrue(m.approveTranslation(m.cues[0].id, true))
        m.bleep()
        assertEquals("Hello my dear friend", m.cues[0].en)
        assertEquals(EditModel.PEND_CHECK, m.cues[0].pend)
        assertFalse(m.shows(0))
        m.bleep(1, 1)
        assertEquals("Hello my dear friend", m.cues[0].en)
        assertTrue(m.shows(0))
    }

    /** Nothing is hidden with nothing queued, however the subtitles of a waiting sentence are cut or joined. */
    private fun EditModel.assertQueued(group: Int) {
        val cs = cues.filter { it.group == group }
        assertTrue(cs.any { it.otherText.isNotBlank() })
        for (c in cs) assertTrue("hidden and not queued: ${c.srcText}", c.pend != 0 || translationShown(c, true))
    }

    @Test
    fun regroupingAWaitingSentenceKeepsItWaiting() {
        val m = model()
        m.bleep()
        val group = m.cues[0].group
        m.regroup(SplitRule(words = 1))
        assertEquals(3, m.cues.count { it.group == group })
        m.assertQueued(group)
        val item = m.autoWork(true).translate.single { it.job.group == group }
        assertEquals("שלום **** היקר", item.job.source)
        // What showed before the bleep is still there for the un-bleep, shared over the new subtitles.
        val c = m.cues.first { it.group == group && it.srcText == "דני" }
        m.toggleBleep(c.id, 0)
        assertEquals("Hello dear Danny", m.cues.filter { it.group == group }.joinToString(" ") { it.en }.trim().replace(Regex(" +"), " "))
        assertTrue(m.cues.filter { it.group == group }.all { m.translationShown(it, true) })
    }

    @Test
    fun splittingAndJoiningByHandKeepItWaiting() {
        val m = model()
        m.bleep()
        val id = m.cues[0].id
        val second = m.splitCueAtWord(id, 2)
        assertTrue(second >= 0)
        m.assertQueued(m.cue(id)!!.group)
        m.assertQueued(m.cue(second)!!.group)
        assertTrue(m.mergeWithNext(id))
        m.assertQueued(m.cue(id)!!.group)
    }
}
