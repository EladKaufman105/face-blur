package com.elad.faceblur.edit

import com.elad.faceblur.subs.Align
import com.elad.faceblur.subs.EditOps
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min

/**
 * A subtitle's edge stops at its neighbour (as the web's `cueRoom`), and where subtitles overlap anyway (a project saved before that, an
 * imported file) a bleeped word is judged by the line that is drawn: only the first one that has the time shows.
 */
class CueEdgeTest {
    private fun empty() = EditModel(LongArray(400) { it * 33_333L }, IntArray(0), FloatArray(20), 16f / 9f, emptyMap(), 30f, emptyList())

    /** Recognizer lines of one word each (text to start ms), shown from 150 ms before the word to 100 ms after its 400 ms. */
    private fun lines(vararg said: Pair<String, Long>): EditModel {
        val m = empty()
        m.setSentences(said.map { (w, at) -> NewCue(at - 150, at + 500, w, "", "he", listOf(TimedWord(at, at + 400))) })
        return m
    }

    private fun EditModel.times() = cues.map { it.startMs to it.endMs }
    private fun EditModel.drag(i: Int, start: Boolean, ms: Long) { beginGesture(); setCueEdge(cues[i].id, start, ms) }

    /** What the screen shows at [ms] and whether that line asks. */
    private fun EditModel.drawn(ms: Long) = shownCueAt(ms)!!.let { c -> analysis(c).let { Align.maskText(c.srcText, it.masked) to it.warn } }

    private fun assertHidden(why: String, m: EditModel, word: String, at: Long) {
        val (shown, warn) = m.drawn(at)
        assertTrue("$why: \"$shown\" is drawn at $at with no warning", warn || !shown.split(" ").contains(word))
    }

    @Test fun anEdgeStopsAtTheNeighbour() {
        val m = lines("אחת" to 1000, "שתיים" to 3000, "שלוש" to 5000)
        val was = m.times()
        assertEquals(listOf(850L to 1500L, 2850L to 3500L, 4850L to 5500L), was)
        // "End here" / a dragged end stops where the next one starts, "Start here" where the one before ends.
        m.drag(0, false, 4000)
        assertEquals(850L to 2850L, m.times()[0])
        assertEquals(2850L, m.cues[0].handEnd)
        m.drag(2, true, 100)
        assertEquals(3500L to 5500L, m.times()[2])
        // The first may start at the video's start and the last has no neighbour after it.
        m.drag(0, true, -500)
        assertEquals(0L, m.times()[0].first)
        m.drag(2, false, 9000)
        assertEquals(9000L, m.times()[2].second)
        // A line keeps at least 100 ms.
        m.drag(1, false, 0)
        assertEquals(2850L to 2950L, m.times()[1])
        m.drag(1, true, 9999)
        assertEquals(2850L to 2950L, m.times()[1])
        // Already at the neighbour: nothing moves.
        val now = m.times()
        m.drag(0, false, 6000)
        assertEquals(now, m.times())
        assertTrue(m.undo())
    }

    @Test fun aNeighbourThatAlreadyOverlapsIsNoLimit() {
        val m = lines("אחת" to 1000, "שתיים" to 3000, "שלוש" to 5000)
        EditOps.freeEdge(m, m.cues[0].id, false, 3200)
        // Its end is inside the next one already: it can still be moved, up to the one after.
        m.drag(0, false, 3400)
        assertEquals(3400L, m.cues[0].endMs)
        m.drag(0, false, 6000)
        assertEquals(4850L, m.cues[0].endMs)
        // And back before the overlap.
        m.drag(0, false, 2000)
        assertEquals(2000L, m.cues[0].endMs)
        m.drag(0, false, 6000)
        assertEquals(2850L, m.cues[0].endMs)
    }

    @Test fun noNewLineWhereLinesOverlap() {
        val m = lines("אחת" to 1000, "שתיים" to 3000)
        EditOps.freeEdge(m, m.cues[0].id, false, 1600)
        EditOps.freeEdge(m, m.cues[1].id, true, 1200)
        // After the first line under the playhead the second one is still there.
        assertEquals(-1, m.addCueInGap(1000, 9000))
        assertEquals(2, m.cues.size)
    }

    /** Line 1 (its own word, maybe retyped) and line 2, the bleeped word, said later. */
    private fun pair(own: String, bleeped: String, typed: String?): EditModel {
        val m = lines(own to 2000, bleeped to 4500)
        m.toggleBleepWord(1)
        if (typed != null) m.editCueTexts(m.cues[0].id, typed, "")
        return m
    }

    private val reported = listOf(
        Triple("דני", "דני", null), Triple("לדני", "דני", null), Triple("דאני", "דני", null), Triple("גזר", "כהן", "קאן"),
        Triple("שלום", "דני", "דאני"), Triple("שלום", "דני", "דני"),
    )

    @Test fun endHereDoesNotCoverTheBleepedLine() {
        for ((own, bleeped, typed) in reported) {
            val m = pair(own, bleeped, typed)
            val second = m.cues[1].id
            m.drag(0, false, 5000)
            assertEquals("$own", 4350L, m.cues[0].endMs)
            assertEquals(second, m.shownCueAt(4700)?.id)
            assertEquals("$own", "****" to false, m.drawn(4700))
        }
    }

    /** The same lines as a project saved before can hold them: line 1 lies over line 2, so line 2 is never drawn. */
    @Test fun aHiddenHolderIsNotOnScreen() {
        for ((own, bleeped, typed) in reported) for (to in listOf(5000L, 4890L)) {
            val m = pair(own, bleeped, typed)
            EditOps.freeEdge(m, m.cues[0].id, false, to)
            assertHidden("$own/$typed to $to", m, typed ?: own, 4700)
            assertTrue("$own/$typed to $to", m.maskWarned().isNotEmpty() || "****" in m.drawn(4700).first)
        }
    }

    @Test fun startHereOverABleepedLine() {
        for (to in listOf(1800L, 1000L)) {
            val m = lines("כהן" to 2000, "גזר" to 4500)
            m.toggleBleepWord(0)
            m.editCueTexts(m.cues[1].id, "קאן", "")
            val typed = m.cues[1].id
            // Now the neighbour stops it.
            m.drag(1, true, to)
            assertEquals(2500L, m.cues.first { it.id == typed }.startMs)
            // As saved before: it starts first and covers the bleeped line.
            EditOps.freeEdge(m, typed, true, to)
            assertEquals(typed, m.shownCueAt(2200)?.id)
            assertHidden("Start here $to", m, "קאן", 2200)
        }
    }

    @Test fun threeLinesOverEachOther() {
        for (text in listOf("שלום", "דני", "דאני")) {
            val m = lines("שלום" to 1000, "מחר" to 2500, "דני" to 4000)
            m.toggleBleepWord(2)
            m.editCueTexts(m.cues[0].id, text, "")
            EditOps.freeEdge(m, m.cues[0].id, false, 4600)
            EditOps.freeEdge(m, m.cues[1].id, false, 5000)
            // The first is drawn to 4.6 s, the second after it: the bleeped word's own line never is while it is said (to 4.4 s), so the
            // one drawn then is judged for it.
            assertEquals(m.cues[0].id, m.shownCueAt(4200)?.id)
            if (text != "שלום") assertHidden(text, m, text, 4200)
        }
    }

    /**
     * Random edits with edges set as before (so lines overlap) and prefixed forms and respellings said and typed: at every moment a bleeped
     * word is said while no subtitle holding it is drawn and one holding it lies under the drawn one (or none is drawn for the whole word),
     * the drawn line hides the word and its forms or asks.
     */
    @Test fun randomEditsWithOverlaps() {
        val vocab = listOf(listOf("כהן", "כהנ", "וכהן"), listOf("דני", "דאני", "לדני"), listOf("תפוז", "תפוס", "טפוז"), listOf("שלום"), listOf("מחר"), listOf("גזר"))
        var judged = 0
        val leaks = ArrayList<String>()
        for (round in 0 until 1500) {
            val rnd = java.util.Random(911L + round)
            fun word() = vocab[rnd.nextInt(vocab.size)].let { it[rnd.nextInt(it.size)] }
            val n = 4 + rnd.nextInt(6)
            var t = 400L
            val said = (0 until n).map {
                t += 50 + if (rnd.nextDouble() < 0.3) 500 + rnd.nextInt(900) else rnd.nextInt(300)
                val w = TimedWord(t, t + 150 + rnd.nextInt(350))
                t = w.endMs
                word() to w
            }
            val m = empty()
            val per = 1 + rnd.nextInt(3)
            m.setSentences(said.chunked(per).map { p -> NewCue(max(0L, p.first().second.startMs - 150), p.last().second.endMs + 100, p.joinToString(" ") { it.first }, "", "he", p.map { it.second }) })
            for (k in 0 until n) if (rnd.nextDouble() < 0.25) m.toggleBleepWord(k)
            val log = ArrayList<String>()
            for (step in 0 until 10) {
                val c = m.cues.getOrNull(rnd.nextInt(max(1, m.cues.size))) ?: break
                val r = rnd.nextDouble()
                if (r < 0.45) {
                    val start = rnd.nextBoolean()
                    val to = (if (start) c.startMs else c.endMs) + rnd.nextInt(3000) - 1500
                    m.beginGesture()
                    EditOps.freeEdge(m, c.id, start, to); log += "edge ${c.id} $start $to"
                } else if (r < 0.7) {
                    val text = if (rnd.nextBoolean() && m.words.isNotEmpty()) m.words[rnd.nextInt(m.words.size)].text else word()
                    m.editCueTexts(c.id, text, ""); log += "type ${c.id} $text"
                } else if (r < 0.77) {
                    m.mergeWithNext(c.id); log += "join ${c.id}"
                } else if (r < 0.84) {
                    m.splitCueAtTime(c.id, (c.startMs + c.endMs) / 2); log += "split ${c.id}"
                } else if (r < 0.9) {
                    m.deleteCue(c.id); log += "delete ${c.id}"
                } else if (r < 0.95) {
                    val k = rnd.nextInt(n)
                    m.toggleBleepWord(k); log += "bleep $k"
                } else if (m.undo()) log += "undo"
                for (k in m.bleepedSet()) {
                    val w = m.words[k].t
                    val at = (w.startMs until max(w.endMs, w.startMs + 80) step 10).toList()
                    val holders = m.cues.filter { k in it.wi.orEmpty() }
                    val never = holders.any { Align.saidDuring(m.words[k], it.startMs, it.endMs) } && at.none { m.shownCueAt(it)?.let { d -> d in holders } == true }
                    for (ms in at) {
                        val d = m.shownCueAt(ms) ?: continue
                        // (A moment at the very end of the word or the line is under the 10 ms the rules go by.)
                        if (d in holders || min(max(w.endMs, w.startMs + 80), d.endMs) - ms < 10) continue
                        if (!never && holders.none { ms >= it.startMs && ms + 10 <= it.endMs }) continue
                        judged++
                        val (shown, warn) = m.drawn(ms)
                        // (The word itself, and the word it is a form of or its forms: two forms of one word can be further apart than the rules go.)
                        val said = m.words[k].text
                        val forms = vocab.first { said in it }.let { if (said == it[0]) it else listOf(said, it[0]) }
                        if (!warn && shown.split(" ").any { it in forms }) leaks += "round $round: \"$shown\" drawn at $ms over ${m.words[k].text} ${w.startMs}-${w.endMs}; ${m.times()}; $log"
                    }
                }
            }
        }
        println("overlapping lines, random edits: judged $judged, readable ${leaks.size}")
        assertTrue("$judged moments", judged > 3000)
        assertTrue("${leaks.size} readable\n" + leaks.take(5).joinToString("\n"), leaks.isEmpty())
    }
}
