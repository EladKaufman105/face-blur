package com.elad.faceblur.subs

import org.junit.Assert.assertEquals
import org.junit.Test

/** Sentences are made from the joined words, so one can span a chunk's cut by itself. */
class ChunkSentencesTest {
    @Test
    fun aSentenceSpansACut() {
        val a = listOf(RawWord(298_000, 298_300, "hello"), RawWord(299_000, 299_300, "there"))
        val b = listOf(RawWord(300_000, 300_400, "my"), RawWord(300_500, 300_900, "friend."), RawWord(302_000, 302_300, "Next"))
        val merged = WordMerge.merge(listOf(WordMerge.Part(0, 300_000, a), WordMerge.Part(300_000, Long.MAX_VALUE, b)))
        val s = SubtitleEngine.sentences(merged.map { Triple(it.startMs, it.endMs, it.text) })
        assertEquals(listOf("hello there my friend.", "Next"), s.map { it.text })
        // A little before the first word (no sound here: CueHold's fixed offsets).
        assertEquals(297_850, s[0].startMs)
    }
}
