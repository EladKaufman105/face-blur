package com.elad.faceblur.subs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import kotlin.math.abs
import org.junit.Test

/** Joining the words of the chunks: nothing lost at a cut, doubles only where nothing aligns, times moved by the window's start. */
class WordMergeTest {
    private fun w(s: Long, e: Long, t: String, d: DtwSpan.Word? = null) = RawWord(s, e, t, d)
    private val CUT = 300_000L

    /** Two chunks with a cut at [CUT]: each gives what [WordMerge.owned] keeps of its window (absolute times, windowStart 0). */
    private fun two(a: List<RawWord>, b: List<RawWord>): List<RawWord> = WordMerge.merge(
        listOf(
            WordMerge.Part(0, CUT, WordMerge.owned(a, 0, 0, CUT)),
            WordMerge.Part(CUT, Long.MAX_VALUE, WordMerge.owned(b, 0, CUT, Long.MAX_VALUE)),
        ),
    )

    private fun texts(l: List<RawWord>) = l.map { it.text }

    @Test
    fun aWindowsWordsAreMovedByItsStart() {
        // Window read from 296 s; own 300..600 s. Words at window times 1 s (297 s), 5 s (301 s), 307 s (603 s).
        val win = listOf(w(1000, 1400, "a"), w(5000, 5400, "b"), w(307_000, 307_400, "c"))
        val got = WordMerge.owned(win, 296_000, 300_000, 600_000)
        assertEquals(listOf("a", "b", "c"), texts(got)) // the lead and the trail are kept
        assertEquals(301_000, got[1].startMs)
        assertEquals(301_400, got[1].endMs)
        // Far outside the lead and the trail: dropped.
        assertEquals(0, WordMerge.owned(listOf(w(100_000, 100_300, "far")), 0, 300_000, 600_000).size)
    }

    @Test
    fun theDtwTimesMoveToo_andTheAbsentCommaStaysAbsent() {
        val d = w(0, 100, "x", DtwSpan.Word(500, 900, -1)).shifted(10_000)
        assertEquals(10_500, d.dtw!!.first)
        assertEquals(10_900, d.dtw!!.last)
        assertEquals(-1, d.dtw!!.comma)
        val c = w(0, 100, "x", DtwSpan.Word(500, 900, 950)).shifted(10_000)
        assertEquals(10_950, c.dtw!!.comma)
        assertNull(w(0, 1, "y").shifted(5).dtw)
    }

    @Test
    fun theSameWordAtTheCutInBothChunksComesOutOnce() {
        assertEquals(1, two(listOf(w(300_000, 300_300, "cut")), listOf(w(300_000, 300_300, "cut"))).size)
        // A straddling word, each chunk with its own times.
        assertEquals(1, two(listOf(w(299_800, 300_400, "straddle")), listOf(w(299_850, 300_450, "straddle"))).size)
    }

    @Test
    fun scenario1_aWordAAndBDisagreeAboutIsNotLost() {
        // A has P 299.5-300.0 and W 300.0-300.3 (W is not A's: it starts at the cut); B has W 299.8-300.1 (before the cut, so not B's by start).
        val r = two(listOf(w(299_500, 300_000, "P"), w(300_000, 300_300, "W")), listOf(w(299_800, 300_100, "W")))
        assertEquals(listOf("P", "W"), texts(r))
    }

    @Test
    fun scenario2_aQuickRepeatAcrossTheCutKeepsBothWords() {
        val r = two(listOf(w(299_700, 300_050, "לא"), w(300_050, 300_300, "לא")), listOf(w(299_700, 300_050, "לא"), w(300_050, 300_300, "לא")))
        assertEquals(listOf("לא", "לא"), texts(r))
    }

    @Test
    fun scenario3_aLongEndOnAsLastWordDoesNotSwallowTheNextChunksWords() {
        // A's last owned word has an end stretched to the end of its window; B's words right after the cut must stay.
        val a = listOf(w(299_000, 299_400, "x"), w(299_600, 304_000, "stretched"))
        val b = listOf(w(299_600, 300_100, "stretched"), w(300_300, 300_600, "after1"), w(301_000, 301_300, "after2"))
        assertEquals(listOf("x", "stretched", "after1", "after2"), texts(two(a, b)))
    }

    @Test
    fun scenario4_aWordHeardWithAPrefixInOneChunkIsNotDoubled() {
        val r = two(listOf(w(299_600, 300_100, "שלום")), listOf(w(299_600, 300_100, "ושלום")))
        assertEquals(1, r.size)
    }

    @Test
    fun scenario4b_aGapOverHalfASecondBetweenTheTimesDoesNotDoubleIt() {
        val r = two(listOf(w(299_600, 300_100, "hello")), listOf(w(300_900, 301_300, "hello")))
        assertEquals(1, r.size)
    }

    @Test
    fun whenNothingAlignsBothCopiesAreKeptAndNothingIsLost() {
        // The chunks heard different words at the cut: all of them stay.
        val r = two(listOf(w(100_000, 100_300, "early"), w(300_100, 300_400, "alpha")), listOf(w(299_900, 300_200, "beta"), w(305_000, 305_300, "late")))
        assertEquals(setOf("early", "alpha", "beta", "late"), texts(r).toSet())
        assertEquals(texts(r).sortedBy { 0 }.size, r.size)
        assertTrue(r.zipWithNext().all { (x, y) -> x.startMs <= y.startMs })
    }

    @Test
    fun aWordOnlyOneWindowHeardIsNotLost() {
        val a = listOf(w(100_000, 100_300, "x"))
        val b = listOf(w(299_900, 300_200, "y")) // before the cut, only B heard it
        assertEquals(listOf("x", "y"), texts(two(a, b)))
        // Heard only by A, after the cut.
        assertEquals(listOf("x", "z"), texts(two(listOf(w(100_000, 100_300, "x"), w(301_000, 301_300, "z")), emptyList())))
    }

    @Test
    fun aQuickRepeatInsideOneChunkOrASinglePassIsKept() {
        val one = listOf(w(1000, 1250, "לא"), w(1250, 1500, "לא"))
        assertEquals(2, WordMerge.merge(listOf(WordMerge.Part(0, Long.MAX_VALUE, WordMerge.owned(one, 0, 0, Long.MAX_VALUE)))).size)
        // Inside the second chunk, after the cut.
        val a = listOf(w(100, 400, "a"))
        val b = listOf(w(305_000, 305_250, "לא"), w(305_250, 305_500, "לא"))
        assertEquals(3, two(a, b).size)
    }

    @Test
    fun threeChunksJoinInOrderAndEveryWordIsThereOnce() {
        val words = (0 until 120).map { w(it * 15_000L, it * 15_000L + 300, "w$it") }
        fun win(from: Long, to: Long) = words.filter { it.startMs >= from - 4000 && it.startMs < to + 4000 }
        val parts = listOf(
            WordMerge.Part(0, 600_000, WordMerge.owned(win(0, 600_000), 0, 0, 600_000)),
            WordMerge.Part(600_000, 1_200_000, WordMerge.owned(win(600_000, 1_200_000), 0, 600_000, 1_200_000)),
            WordMerge.Part(1_200_000, Long.MAX_VALUE, WordMerge.owned(win(1_200_000, Long.MAX_VALUE - 5000), 0, 1_200_000, Long.MAX_VALUE)),
        )
        assertEquals(words.map { it.text }, texts(WordMerge.merge(parts)))
    }

    @Test
    fun sameWordKnowsHebrewPrefixes() {
        assertTrue(WordMerge.sameWord("ושלום", "שלום"))
        assertTrue(WordMerge.sameWord("Hello,", "hello"))
        assertTrue(!WordMerge.sameWord("a", "ba"))
        assertTrue(!WordMerge.sameWord("כלב", "חתול"))
    }

    // Round 3 review: a join pair whose earlier copy starts after the cut must not lose the pairs before it.
    @Test
    fun aMatchedPairBeforeTheJoinThatStartsAfterTheCutIsKept() {
        val r = two(
            listOf(w(299000, 299300, "a"), w(300100, 300400, "X"), w(300600, 300900, "Y")),
            listOf(w(299000, 299300, "a"), w(299700, 300000, "X"), w(300050, 300400, "Y")),
        )
        assertEquals(listOf("a", "X", "Y"), texts(r))
    }

    @Test
    fun aQuickRepeatAroundTheCutKeepsBoth() {
        val r = two(
            listOf(w(300100, 300300, "לא"), w(300400, 300600, "לא"), w(301000, 301200, "Y")),
            listOf(w(299500, 299700, "לא"), w(299950, 300150, "לא"), w(300500, 300700, "Y")),
        )
        assertEquals(listOf("לא", "לא", "Y"), texts(r))
    }

    @Test
    fun aWordOnlyTheLaterChunkHeardIsKeptWhenTheEarlierOnesEndIsStretched() {
        val r = two(
            listOf(w(297000, 300500, "שלום"), w(300600, 300900, "Z")),
            listOf(w(297100, 297400, "שלום"), w(299000, 299300, "מה"), w(300700, 301000, "Z")),
        )
        assertTrue(texts(r).contains("מה"))
        assertEquals(1, texts(r).count { it == "שלום" })
    }

    @Test
    fun aWordOnlyTheLaterChunkHeardIsKeptWhenTheTimesAreShifted() {
        val r = two(
            listOf(w(299000, 299800, "x"), w(300200, 300500, "Z")),
            listOf(w(298500, 298800, "x"), w(299400, 299700, "y"), w(299700, 300000, "Z")),
        )
        assertTrue(texts(r).contains("y"))
    }

    /**
     * No word either chunk heard is lost, over many seeds: times shifted up to 600 ms, jitter of 150 ms, stretched ends, misheard words,
     * deleted words. A word is lost when none of its copies (what the chunks heard of it) has a word of the same text within 300 ms in the result
     * (a double is fine). With a vocabulary of unique words and with a small repeated one.
     */
    @Test
    fun noWordEitherChunkHeardIsLost_overManyRandomCuts() = fuzz(listOf("a"), unique = true)

    @Test
    fun noWordIsLostWithRepeatedVocabulary() = fuzz(listOf("לא", "דני", "אמרתי", "כן"), unique = false)

    private fun fuzz(vocab: List<String>, unique: Boolean) {
        var lost = 0; var checked = 0
        class T(val s: Long, val e: Long, val text: String)
        for ((pdel, pvar) in listOf(0.0 to 0.0, 0.0 to 0.2, 0.05 to 0.0, 0.1 to 0.3)) {
            for (seed in 0 until 3000) {
                val r = java.util.Random(seed.toLong() * 31 + (pdel * 100).toLong())
                val truth = ArrayList<T>()
                var t = CUT - 9000
                while (t < CUT + 9000) {
                    val d = longArrayOf(150, 250, 300, 400, 600)[r.nextInt(5)]
                    truth += T(t, t + d, if (unique) "w${truth.size}x" else vocab[r.nextInt(vocab.size)])
                    t += d + longArrayOf(0, 0, 50, 100, 300, 800, 1500)[r.nextInt(7)]
                }
                val copies = HashMap<Int, MutableList<RawWord>>()
                fun view(lo: Long, hi: Long, shift: Long): List<RawWord> {
                    // Whisper's words come in the order they were said: the times are made monotone in the true order.
                    val heard = ArrayList<Pair<Int, Array<Long>>>()
                    for ((idx, x) in truth.withIndex()) {
                        if (r.nextDouble() < pdel) continue
                        val s2 = x.s + shift + r.nextInt(301) - 150
                        var e2 = x.e + shift + r.nextInt(301) - 150
                        if (r.nextDouble() < 0.2) e2 += 500 + r.nextInt(2501)
                        heard += idx to arrayOf(s2, maxOf(e2, s2))
                    }
                    val starts = heard.map { it.second[0] }.sorted()
                    val out = ArrayList<RawWord>()
                    for ((k, h) in heard.withIndex()) {
                        val (idx, se) = h
                        val s2 = starts[k]
                        if (s2 < lo || s2 >= hi) continue
                        // A misheard word has another text: it can't be told from a new word.
                        val word = w(s2, maxOf(se[1], s2), if (r.nextDouble() < pvar) "q${truth[idx].text}" else truth[idx].text)
                        out += word
                        copies.getOrPut(idx) { ArrayList() } += word
                    }
                    return out
                }
                val a = view(CUT - 20000, CUT + 4000, (r.nextInt(1201) - 600).toLong())
                val b = view(CUT - 4000, CUT + 20000, (r.nextInt(1201) - 600).toLong())
                val res = two(a, b)
                for ((idx, cs) in copies) {
                    checked++
                    val kept = cs.any { c -> res.any { o -> WordMerge.sameWord(o.text.removePrefix("q"), c.text.removePrefix("q")) && abs(o.startMs - c.startMs) <= 300 } }
                    if (!kept) {
                        lost++
                        // Without noise (no word missing in one chunk, none misheard) nothing may be lost, repeated words or not.
                        if (unique || (pdel == 0.0 && pvar == 0.0)) fail("seed $seed pdel $pdel pvar $pvar vocab ${vocab.size}: lost word $idx ${truth[idx].text}@${truth[idx].s}")
                    }
                }
            }
            // With words missing in one chunk or misheard, a repeated word can be paired with a different spoken copy of itself at the very
            // edge of a window: rare (about 1 word in 1000 with 10% of the words missing and 30% misheard, see docs/followups.md), bounded here.
            assertTrue("pdel $pdel pvar $pvar: $lost of $checked words lost", lost <= checked / 500)
            lost = 0; checked = 0
        }
    }

    // Round 4 review: repeated words must not pair two different spoken words (one copy would be lost).
    @Test
    fun aRepeatedNameIsPairedWithItsNearestCopy() {
        val r = two(
            listOf(w(CUT - 3900, CUT - 3700, "דני"), w(CUT - 2300, CUT - 2100, "דני")),
            listOf(w(CUT - 2500, CUT - 2300, "דני")),
        )
        assertEquals(listOf(CUT - 3900, CUT - 2500), r.filter { it.startMs < CUT - 2400 }.map { it.startMs })
    }

    @Test
    fun theMiddleOfThreeRepeatsIsNotLostWhenTheChunksDisagreeAroundIt() {
        val r = two(
            listOf(w(CUT - 1200, CUT - 1000, "אמרתי"), w(CUT - 200, CUT, "אמרתי"), w(CUT + 300, CUT + 500, "זה"), w(CUT + 700, CUT + 900, "שלום"), w(CUT + 1300, CUT + 1500, "כן")),
            listOf(w(CUT - 1150, CUT - 950, "גם"), w(CUT - 250, CUT - 50, "אמרתי"), w(CUT + 200, CUT + 400, "אמרתי"), w(CUT + 500, CUT + 700, "השלום"), w(CUT + 1300, CUT + 1500, "כן")),
        )
        // Three spoken "אמרתי" are heard between the two chunks (two by each, one of them in common): at least three stay.
        assertTrue(texts(r).count { it == "אמרתי" } >= 3)
    }
}
