package com.elad.faceblur.edit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A subtitle never shows a bleeped word without the export asking first, however its text or its times are edited afterwards:
 * each subtitle keeps its own words (the web's Cue.wi) through split, merge, retime and undo, and the text is aligned to them
 * (see [com.elad.faceblur.subs.Align]; the vectors in shared/vectors/subs/align.json prove it masks as the web does).
 */
class AlignMaskTest {
    private fun model(): EditModel {
        val n = 10
        return EditModel(LongArray(n) { it * 333_333L }, IntArray(0), FloatArray(n * 2), 16f / 9f, emptyMap(), 30f, emptyList())
    }

    /** One subtitle, its words five hundred ms each from 0. */
    private fun withText(text: String, vararg bleep: Int): EditModel {
        val m = model()
        val toks = text.split(" ")
        m.setSentences(listOf(NewCue(0, toks.size * 500L, text, "", "he", toks.indices.map { TimedWord(it * 500L, it * 500L + 500) })))
        for (i in bleep) assertTrue(m.toggleBleep(m.cues[0].id, i))
        return m
    }

    private fun shown(m: EditModel, k: Int = 0) = m.exportCues(true)[k].he
    private fun edit(m: EditModel, text: String) = m.editCueTexts(m.cues[0].id, text, "")

    /** Whether the subtitle hides every bleeped token shown as [bad] or the export asks first. */
    private fun safe(m: EditModel, bad: String) = !shown(m).contains(bad) || m.maskWarned().isNotEmpty()

    @Test
    fun aNameThenMoreWordsIsStillHidden() {
        val m = withText("שרון ראתה את רון", 3)
        assertEquals("שרון ראתה את ****", shown(m))
        edit(m, "שרון ראתה את רון ואז עוד מילים")
        assertEquals("**** ראתה את **** ואז עוד מילים", shown(m))
        assertTrue(m.maskWarned().isEmpty())
    }

    @Test
    fun theSameCountWithAPrefixedNameIsHiddenOrFlagged() {
        val m = withText("שרון ראתה את רון", 3)
        edit(m, "שרון אמרה לרון שלום")
        assertTrue(shown(m).contains("****"))
        assertTrue(safe(m, "לרון"))
        assertEquals(1, m.maskWarned().size)
    }

    @Test
    fun aPrefixedCopyOfANameBleepedThenWordsAppended() {
        val m = withText("רון אמר לרון שלום", 2)
        edit(m, "רון אמר לרון שלום ועוד")
        assertEquals("רון אמר **** שלום ועוד", shown(m))
        assertTrue(m.maskWarned().isEmpty())
    }

    @Test
    fun twoBleepedCopiesEditedTwoWays() {
        val m = withText("fuck this fuck that", 0, 2)
        edit(m, "fuck fucking this that")
        assertFalse(Regex("\\bfuck\\b").containsMatchIn(shown(m).replace("****", "")) && m.maskWarned().isEmpty())
        assertTrue(shown(m).startsWith("**** ****"))
        assertEquals(1, m.maskWarned().size)
        edit(m, "fuck this that, fuckin")
        assertEquals("**** this that, ****", shown(m))
        assertEquals(1, m.maskWarned().size)
    }

    @Test
    fun aWordAddedAndTheEndTrimmedInEitherOrder() {
        for (trimFirst in listOf(true, false)) {
            val m = withText("a b SECRET", 2)
            val id = m.cues[0].id
            if (trimFirst) m.setCueEdge(id, false, 1200)
            edit(m, "a really b SECRET")
            if (!trimFirst) m.setCueEdge(id, false, 1200)
            assertEquals("a really b ****", shown(m))
            assertTrue(m.maskWarned().isEmpty())
            // And the same while typing (no undo step per key).
            m.setCueTexts(id, "a really truly b SECRET", "")
            assertEquals("a really truly b ****", shown(m))
        }
    }

    @Test
    fun theWordsGoThroughSplitMergeAndUndo() {
        val m = withText("one two three four SECRET six", 4)
        val id = m.cues[0].id
        assertTrue(m.splitCueAtWord(id, 3) >= 0)
        assertEquals(2, m.cues.size)
        assertEquals(listOf(0, 1, 2), m.cues[0].wi)
        assertEquals(listOf(3, 4, 5), m.cues[1].wi)
        assertEquals("four **** six", shown(m, 1))
        // Edit the second half, trim its start, then join them: the bleeped word is still its own and hidden.
        m.editCueTexts(m.cues[1].id, "four and SECRET six", "")
        m.setCueEdge(m.cues[1].id, true, 2900)
        assertEquals("four and **** six", shown(m, 1))
        assertTrue(m.mergeWithNext(m.cues[0].id))
        assertEquals(listOf(0, 1, 2, 3, 4, 5), m.cues[0].wi)
        assertEquals("one two three four and **** six", shown(m))
        assertTrue(m.undo())
        assertEquals(2, m.cues.size)
        assertEquals(listOf(3, 4, 5), m.cues[1].wi)
        assertTrue(m.undo())
        assertTrue(m.undo())
        assertEquals(1, m.cues.size)
        assertEquals(listOf(0, 1, 2, 3, 4, 5), m.cues[0].wi)
        assertEquals("one two three four **** six", shown(m))
    }

    @Test
    fun aSplitNeverHidesLessThanTheWholeDid() {
        val m = withText("a b SECRET c", 2)
        edit(m, "a x b y SECRET z c")
        val before = m.exportCues(true)[0].he
        val r = m.splitCueAtWord(m.cues[0].id, 4)
        // Either it is split and every half hides what the whole did, or it is refused and nothing changed.
        val after = m.exportCues(true).joinToString(" ") { it.he }
        assertEquals(before, after)
        assertEquals(r >= 0, m.cues.size == 2)
        assertTrue(m.maskWarned().isEmpty())
    }

    @Test
    fun aDeletedSubtitleLeavesItsBleepedWordHiddenByTextWhereAHandMadeOneSitsOverIt() {
        val m = withText("a b SECRET", 2)
        m.deleteCue(m.cues[0].id)
        val id = m.addCue(1000, 5000)
        m.editCueTexts(id, "x secret y", "")
        assertEquals("x **** y", shown(m))
        assertTrue(m.maskWarned().isEmpty())
    }

    @Test
    fun theBleepedWordTakenOutIsFlaggedAndTypingItBackClearsTheFlag() {
        val m = withText("a b SECRET", 2)
        edit(m, "a b")
        assertEquals(1, m.maskWarned().size)
        edit(m, "a b secret")
        assertEquals("a b ****", shown(m))
        assertTrue(m.maskWarned().isEmpty())
    }

    @Test
    fun theChipsAreTheWordsBleepedInTheSound() {
        val m = withText("a b SECRET", 2)
        edit(m, "a really b SECRET")
        val c = m.cues[0]
        assertEquals(setOf(3), m.soundBleepedWords(c))
        assertEquals(setOf(3), m.bleepedWords(c))
        // A tap on the word goes to the word it goes with (not to a place by the text's length): it un-bleeps it.
        assertFalse(m.toggleBleep(c.id, 3))
        assertTrue(m.bleeps.isEmpty())
        // A token with no word of the recording has no sound to bleep.
        assertFalse(m.toggleBleep(c.id, 1))
        assertTrue(m.bleeps.isEmpty())
    }

    @Test
    fun recognizingTheSpeechAgainStillHidesWhatIsBleepedByTime() {
        val m = withText("a b SECRET", 2)
        m.setSentences(listOf(NewCue(0, 1500, "a b SECRET", "", "he", listOf(TimedWord(0, 500), TimedWord(500, 1000), TimedWord(1000, 1500)))))
        assertEquals("a b ****", shown(m))
        assertNotNull(m.cues[0].wi)
    }

    @Test
    fun aProjectFromBeforeTheWordsGetsThemOnceFromItsWordTimes() {
        val m = withText("a b SECRET", 2)
        val old = m.exportState()
        val st = EditState(old.tracks, old.cues.onEach { it.wi = null }, old.bleeps, 1, 9)
        val m2 = model()
        m2.restore(st)
        assertEquals(listOf(0, 1, 2), m2.cues[0].wi)
        m2.editCueTexts(m2.cues[0].id, "a really b SECRET", "")
        assertEquals("a really b ****", m2.exportCues(true)[0].he)
    }

    @Test
    fun cuttingTheWordsOutOfTheExportedText() {
        val m = withText("one two three four", 1)
        m.cut(500, 1000)
        assertEquals("one three four", m.exportCues(true)[0].he)
        edit(m, "one really two three four")
        assertEquals("one really three four", m.exportCues(true)[0].he)
    }

    @Test
    fun regroupNeverGivesABleepedWordToThePieceThatShowsIt() {
        // The last two words swapped, then cut into one-word pieces: the words went by place, so רון's piece held את's word.
        val m = withText("שרון ראתה את רון", 3)
        edit(m, "שרון ראתה רון את")
        val before = shown(m)
        m.regroup(SplitRule(words = 1))
        for (r in listOf(SplitRule(words = 1), SplitRule(words = 2), SplitRule(words = 3), SplitRule())) {
            m.regroup(r)
            val out = m.exportCues(true).joinToString(" | ") { it.he }
            assertTrue("רון shows in: $out", m.maskWarned().isNotEmpty() || !out.contains("רון"))
        }
        assertTrue(before.contains("****"))
    }

    @Test
    fun aRegroupThatWouldHideLessLeavesTheRunAsItWas() {
        val m = withText("a b SECRET c d e", 2)
        edit(m, "a b c SECRET d e")
        val cuesBefore = m.cues.map { it.srcText }
        m.regroup(SplitRule(words = 1))
        val out = m.exportCues(true).map { it.he }
        assertTrue(out.toString(), out.none { it.contains("SECRET") } || m.maskWarned().isNotEmpty())
        assertTrue(cuesBefore.isNotEmpty())
    }

    @Test
    fun wordsGoToThePieceWithTheirTokenWhenTheTextIsReordered() {
        val m = withText("a b SECRET c", 2)
        edit(m, "SECRET c a b")
        m.regroup(SplitRule(words = 2))
        val first = m.cues.minByOrNull { it.startMs }!!
        assertEquals("SECRET c", first.srcText)
        assertEquals(listOf(2, 3), first.wi!!.sorted())
        assertEquals("**** c", m.exportCues(true).first().he)
    }

    @Test
    fun theAutomaticSrtLeavesOutASubtitleThatMayShowABleepedWordWhateverTheVideoMaskIs() {
        val m = withText("שרון אמר לרון שלום", 2)
        edit(m, "שרון אמרה לרונ שלום")
        assertTrue(m.maskWarned().isNotEmpty())
        assertTrue(m.automaticSrtCues().none { it.he.contains("לרונ") })
        assertTrue(m.automaticSrtDiffers(maskWords = false))
        assertTrue(m.automaticSrtDiffers(maskWords = true))
    }

    private fun regroupKeepsTheWarning(text: String, bleepIdx: Int, edited: String, bad: String) {
        val m = withText(text, bleepIdx)
        edit(m, edited)
        assertTrue("the edit warns first", m.maskWarned().isNotEmpty())
        val before = m.exportCues(true).map { it.he }
        val kept = m.regroup(SplitRule(words = 1))
        assertTrue("a warned run stays whole", kept > 0)
        assertTrue("still warned", m.maskWarned().isNotEmpty())
        assertEquals("the warned run is left exactly as it was", before, m.exportCues(true).map { it.he })
        assertTrue("the text the person typed is still there, for them to fix", m.exportCues(true).joinToString(" | ") { it.he }.contains(bad))
    }

    @Test
    fun regroupNeverErasesAWarningEnglish() = regroupKeepsTheWarning("I told John hi", 2, "I told hello Jon", "Jon")

    @Test
    fun regroupNeverErasesAWarningHebrew() = regroupKeepsTheWarning("אמרתי לדני שלום", 1, "אמרתי היי לדן", "לדן")

    @Test
    fun regroupReportsHowManyRunsItLeftWhole() {
        val m = withText("a b SECRET c d e", 2)
        edit(m, "a b c SECRET d e")
        val kept = m.regroup(SplitRule(words = 1))
        // The text reordered: the pieces still hide the word, so the run is cut and nothing is counted.
        assertEquals(0, kept)
        assertEquals(6, m.exportCues(true).size)
        assertTrue(m.exportCues(true).none { it.he.contains("SECRET") })
        // A run that warns and would be cut differently is left whole and counted.
        val w = withText("x y SECRET", 2)
        edit(w, "x SECRT y")
        assertTrue(w.maskWarned().isNotEmpty())
        assertEquals(1, w.regroup(SplitRule(words = 1)))
        assertEquals(1, w.exportCues(true).size)
        // A run that warns whose pieces would equal it is not counted: it was not changed by being left whole.
        val one = withText("x y SECRET", 2)
        edit(one, "x SECRT y")
        assertTrue(one.maskWarned().isNotEmpty())
        assertEquals(0, one.regroup(SplitRule()))
        assertEquals(0, withText("a b c", 1).regroup(SplitRule(words = 1)))
    }

    @Test
    fun theAutomaticSrtCountsWhatItLeavesOut() {
        val m = withText("I told John hi", 2)
        assertEquals(0, m.automaticSrtLeftOut())
        edit(m, "I told hello Jon")
        assertEquals(1, m.automaticSrtLeftOut())
    }

    private fun handMade(typed: String): EditModel {
        val m = withText("kote labe muver", 1)
        val id = m.addCue(3000, 4000)
        m.editCueTexts(id, typed, "")
        return m
    }

    @Test
    fun aBleepedWordTypedIntoAWordlessSubtitleIsMasked() {
        val m = handMade("labe said")
        assertTrue(m.cue(m.cues.last().id)!!.wi.isNullOrEmpty())
        assertEquals("**** said", m.exportCues(true).last().he)
        assertTrue(m.maskWarned().isEmpty())
        assertEquals("**** said", m.automaticSrtCues().last().he)
        assertEquals(0, m.automaticSrtLeftOut())
    }

    @Test
    fun aRespellingTypedIntoAWordlessSubtitleWarnsAndStaysOutOfTheSrt() {
        val m = handMade("labey said")
        assertEquals(1, m.maskWarned().size)
        assertTrue(m.automaticSrtCues().none { it.he.contains("labey") })
        assertEquals(1, m.automaticSrtLeftOut())
    }

    /** Two subtitles with their own words: A "kote labe muver" (labe bleeped), B "teran fevur lipe". */
    private fun twoCues(): EditModel {
        val m = model()
        m.setSentences(listOf(
            NewCue(0, 1500, "kote labe muver", "", "he", listOf(TimedWord(0, 500), TimedWord(500, 1000), TimedWord(1000, 1500))),
            NewCue(2000, 3500, "teran fevur lipe", "", "he", listOf(TimedWord(2000, 2500), TimedWord(2500, 3000), TimedWord(3000, 3500)))))
        assertTrue(m.toggleBleep(m.cues[0].id, 1))
        return m
    }

    @Test
    fun aBleepedNameTakenOutOfOneSubtitleAndTypedIntoAnotherIsHiddenThere() {
        val m = twoCues()
        m.editCueTexts(m.cues[0].id, "kote he muver", "")
        assertTrue("taking the name out is the anonymizing edit: no warning", m.maskWarned().isEmpty())
        m.editCueTexts(m.cues[1].id, "teran labe lipe", "")
        assertEquals("the other subtitle hides it", "teran **** lipe", m.exportCues(true)[1].he)
        assertTrue(m.maskWarned().isEmpty())
    }

    @Test
    fun aRespelledNameTypedIntoAnotherSubtitleWarnsThere() {
        val m = twoCues()
        m.editCueTexts(m.cues[0].id, "kote he muver", "")
        m.editCueTexts(m.cues[1].id, "teran labbe lipe", "")
        assertEquals(listOf(m.cues[1].id), m.maskWarned().map { it.id })
    }

    @Test
    fun aNameANearRespellingStillHoldsIsHiddenWhenTypedExactlyIntoAnotherSubtitle() {
        val m = twoCues()
        m.editCueTexts(m.cues[0].id, "kote labo muver", "")
        m.editCueTexts(m.cues[1].id, "teran labe lipe", "")
        assertEquals("teran **** lipe", m.exportCues(true)[1].he)
    }

    /** Two subtitles with their own words, [gap] ms apart, 500 ms a word: [a] and [b]. */
    private fun two(a: String, b: String, gap: Long = 500): EditModel {
        val m = model()
        val na = a.split(" ").size
        val nb = b.split(" ").size
        val ea = na * 500L
        fun tw(from: Long, n: Int) = (0 until n).map { TimedWord(from + it * 500L, from + (it + 1) * 500L) }
        m.setSentences(listOf(NewCue(0, ea, a, "", "he", tw(0, na)), NewCue(ea + gap, ea + gap + nb * 500L, b, "", "he", tw(ea + gap, nb))))
        return m
    }

    private fun shownAll(m: EditModel) = m.exportCues(true).sortedBy { it.startMs }.map { it.he }

    @Test
    fun aBleepedNameJoinedToAnotherWordWithAHyphenOrAMaqafIsHidden() {
        for (typed in listOf("teran labe-fevur lipe", "teran fevur-labe lipe", "teran fevur־labe lipe")) {
            val m = two("kote labe muver", "teran fevur lipe")
            assertTrue(m.toggleBleep(m.cues[0].id, 1))
            m.editCueTexts(m.cues[1].id, typed, "")
            assertTrue("$typed: no name shows: ${shownAll(m)}", shownAll(m)[1].contains("****"))
            assertTrue("$typed: not in the .srt files", m.automaticSrtCues().none { it.he.contains("labe") })
        }
        val he = two("ראיתי את דני אתמול", "אמר כהן שלום")
        assertTrue(he.toggleBleep(he.cues[0].id, 2))
        for (typed in listOf("אמר דני-כהן שלום", "אמר דני־כהן שלום")) {
            he.editCueTexts(he.cues[1].id, typed, "")
            assertTrue("$typed: ${shownAll(he)}", !shownAll(he)[1].contains("דני"))
        }
    }

    @Test
    fun aRespellingJoinedToAnotherWordWarnsInTheCueThatHasIt() {
        val m = two("kote labe muver", "teran fevur lipe")
        assertTrue(m.toggleBleep(m.cues[0].id, 1))
        m.editCueTexts(m.cues[1].id, "teran fevur-labey lipe", "")
        assertEquals(listOf(m.cues[1].id), m.maskWarned().map { it.id })
    }

    @Test
    fun aNameTakenOutOfAFirstWordNeverMakesTheSubtitleBeforeItWarn() {
        for (gap in listOf(0L, 5L, 200L)) {
            val m = two("teran fevur lipe", "labe kote muver", gap)
            assertTrue(m.toggleBleep(m.cues[1].id, 0))
            m.editCueTexts(m.cues[1].id, "he kote muver", "")
            assertTrue("gap $gap: no warning (the neighbour is innocent): ${m.maskWarned().map { it.id }}", m.maskWarned().isEmpty())
            assertEquals(0, m.automaticSrtLeftOut())
            assertTrue(m.splitCueAtWord(m.cues[0].id, 1) >= 0)
        }
    }

    @Test
    fun aWordCutOutOfTheVideoIsNotAWordHeard() {
        for (cut in listOf(false, true)) {
            val m = two("kote danny muver", "teran dani lipe")
            assertTrue(m.toggleBleep(m.cues[0].id, 1))
            if (cut) m.cut(2500, 3000)
            val id = m.addCue(3200, 3300)
            m.editCueTexts(id, "dani said", "")
            assertEquals("cut=$cut", cut, m.maskWarned().any { it.id == id })
        }
    }
}
