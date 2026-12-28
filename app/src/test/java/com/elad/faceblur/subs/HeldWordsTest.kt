package com.elad.faceblur.subs

import com.elad.faceblur.edit.EditModel
import com.elad.faceblur.edit.NewCue
import com.elad.faceblur.edit.TimedWord
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.max

/**
 * A subtitle retimed off a word it holds ("Start here", "End here", a dragged edge) no longer keeps it, unless it shows it: the web's
 * tests/heldwords.cjs, with its shared vectors (shared/vectors/subs/held.json) and the reported case in the editor's model.
 */
class HeldWordsTest {
    private fun vectors(): JSONObject {
        var d: File? = File("").absoluteFile
        while (d != null) {
            val f = File(d, "shared/vectors/subs/held.json")
            if (f.exists()) return JSONObject(f.readText())
            d = d.parentFile
        }
        error("shared/vectors/subs/held.json not found")
    }

    private fun ints(a: org.json.JSONArray) = (0 until a.length()).map { a.getInt(it) }

    @Test fun sharedVectors() {
        val cases = vectors().getJSONArray("cases")
        for (n in 0 until cases.length()) {
            val c = cases.getJSONObject(n)
            val ws = c.getJSONArray("words")
            val words = (0 until ws.length()).map {
                val w = ws.getJSONObject(it)
                SpokenWord(w.getString("text"), TimedWord(Math.round(w.getDouble("start") * 1000), Math.round(w.getDouble("end") * 1000)))
            }
            val ls = c.getJSONArray("lines")
            val lines = (0 until ls.length()).map {
                val l = ls.getJSONObject(it)
                Align.Part(l.getString("text"), ints(l.getJSONArray("wi")), Math.round(l.getDouble("start") * 1000), Math.round(l.getDouble("end") * 1000))
            }
            val bleeped = ints(c.getJSONArray("bleeped")).toSet()
            val orphans = Align.orphansOf(lines, bleeped, words)
            val want = c.getJSONArray("want")
            lines.forEachIndexed { i, l ->
                val w = want.getJSONArray(i)
                val name = c.getString("name") + ", line $i"
                assertEquals(name, w.getString(0), Align.maskCue(l.text, l.wi, l.startMs, l.endMs, words, bleeped, orphans))
                assertEquals(name, w.getBoolean(1), Align.maskWarning(l.text, l.wi, l.startMs, l.endMs, words, bleeped, orphans))
            }
        }
    }

    /** "שלום" (2.2-2.6 s) and "כהן" (4.5-4.9 s), in no subtitle. */
    private fun model(): EditModel {
        val m = EditModel(LongArray(300) { it * 33_333L }, IntArray(0), FloatArray(20), 16f / 9f, emptyMap(), 30f, emptyList())
        m.setSentences(listOf(NewCue(2200, 2700, "שלום", "", "he", listOf(TimedWord(2200, 2600))), NewCue(4500, 5000, "כהן", "", "he", listOf(TimedWord(4500, 4900)))))
        for (c in m.cues.toList()) m.deleteCue(c.id)
        return m
    }

    private fun EditModel.shows(id: Int) = cue(id)!!.let { c -> Align.maskText(c.srcText, analysis(c).masked) to analysis(c).warn }

    private fun reported(m: EditModel, bleepFirst: Boolean): Pair<Int, Int> {
        if (bleepFirst) m.toggleBleepWord(1)
        val a = m.addCue(3500, 10_000)
        m.editCueTexts(a, "שלום", "")
        m.setCueEdge(a, false, 4200)
        val b = m.addCue(4300, 10_000)
        m.editCueTexts(b, "קאן", "")
        if (!bleepFirst) m.toggleBleepWord(1)
        return a to b
    }

    @Test fun theReportedCase() {
        for (first in listOf(true, false)) {
            val m = model()
            val (a, b) = reported(m, first)
            assertEquals(listOf(1), m.cue(b)!!.wi)
            assertEquals("****" to false, m.shows(b))
            assertEquals("שלום" to false, m.shows(a))
            // The first line deleted, or joined to the second: still hidden or asked about.
            m.deleteCue(a)
            assertEquals("****" to false, m.shows(b))
            assertTrue(m.undo())
            assertTrue(m.mergeWithNext(a))
            assertTrue(m.shows(a).let { (text, warn) -> warn || !text.contains("קאן") })
            assertTrue(m.undo())
            assertEquals("****" to false, m.shows(b))
        }
    }

    @Test fun aSecondLineMovedOntoTheWordAsks() {
        val m = model()
        m.toggleBleepWord(1)
        val a = m.addCue(3500, 10_000)
        m.editCueTexts(a, "שלום", "")
        val b = m.addCue(6000, 10_000)
        m.editCueTexts(b, "קאן", "")
        m.setCueEdge(a, false, 4200)
        m.setCueEdge(b, true, 4300)
        assertEquals("קאן" to true, m.shows(b))
        assertEquals("שלום" to false, m.shows(a))
        // The first line back over the word: it is that line's again.
        m.deleteCue(b)
        m.setCueEdge(a, false, 5200)
        assertEquals("****" to false, m.shows(a))
        assertTrue(m.orphanWords().isEmpty())
        m.setCueEdge(a, false, 4200)
        assertEquals(listOf(1), m.orphanWords())
        // A first line whose text may be the word keeps it hidden.
        m.editCueTexts(a, "קאן", "")
        assertEquals("****" to false, m.shows(a))
        assertFalse(m.shows(a).first.contains("קאן"))
    }

    /**
     * Seeded random edits of 2 to 4 hand-made lines among generated ones (the web's part 2): a typed bleeped word or respelling in a line on
     * screen while the word is said is hidden or asked about, except a respelling two letters off a short word, which the rule for respellings
     * has never seen; and where nothing bleeped is near, a typed line is hidden or asked about no more than before this rule.
     */
    @Test fun randomEditsOfHandMadeLines() {
        // (A word and its respellings; the last one is far: only the word's place gives it away.)
        val vocab = listOf(
            "כהן" to listOf("כהנ", "וכהן", "קאן"), "דני" to listOf("דאני", "דניי", "תאני"), "תפוז" to listOf("תפוס", "טפוז", "דבוס"),
            "שלום" to emptyList(), "מחר" to emptyList(), "בית" to emptyList(), "ענן" to emptyList(), "לא" to emptyList(), "כן" to emptyList(),
        )
        val other = listOf("חתול", "גזר", "מנורה", "אופק")
        val rounds = 800
        var judged = 0
        var far = 0
        var farHit = 0
        val nearLeaks = ArrayList<String>()
        var farLeaks = 0
        for (round in 0 until rounds) {
            val rnd = java.util.Random(20261228L + round)
            val n = 6 + rnd.nextInt(8)
            var t = 400L
            val said = (0 until n).map {
                t += 50 + if (rnd.nextDouble() < 0.3) 600 + rnd.nextInt(1500) else rnd.nextInt(300)
                val w = TimedWord(t, t + 200 + rnd.nextInt(300))
                t = w.endMs
                vocab[rnd.nextInt(vocab.size)].first to w
            }
            val dur = t + 3000
            val m = EditModel(LongArray((dur / 33).toInt() + 1) { it * 33_333L }, IntArray(0), FloatArray(20), 16f / 9f, emptyMap(), 30f, emptyList())
            var at = 0
            val sentences = ArrayList<NewCue>()
            while (at < n) {
                val part = said.subList(at, minOf(n, at + 1 + rnd.nextInt(3)))
                sentences += NewCue(part.first().second.startMs, part.last().second.endMs + 100, part.joinToString(" ") { it.first }, "", "he", part.map { it.second })
                at += part.size
            }
            m.setSentences(sentences)
            repeat(2 + rnd.nextInt(3)) { if (m.cues.isNotEmpty()) m.deleteCue(m.cues[rnd.nextInt(m.cues.size)].id) }
            for (k in 0 until n) if (rnd.nextDouble() < 0.15) m.toggleBleepWord(k)
            val hand = HashSet<Int>()
            val log = ArrayList<String>()
            fun check() {
                val b = m.bleepedSet()
                for (c in m.cues) {
                    val r = m.analysis(c)
                    val shown = Align.maskText(c.srcText, r.masked)
                    val near = b.any { m.words[it].t.startMs < c.endMs + 1000 && m.words[it].t.endMs > c.startMs - 1000 }
                    if (c.id in hand && c.srcText.isNotEmpty() && !near) {
                        far++
                        if (r.warn || shown != c.srcText) farHit++
                    }
                    if (r.warn) continue
                    val tokens = shown.split(" ")
                    for (k in b.filter { m.words[it].t.startMs < c.endMs && m.words[it].t.endMs > c.startMs }) {
                        judged++
                        val word = m.words[k].text
                        val forms = listOf(word) + vocab.first { it.first == word }.second
                        // (Unless it is, as typed, an unbleeped word that the line holds or that is said while it is on screen.)
                        val bad = forms.firstOrNull { f ->
                            f in tokens && m.words.indices.none { j -> j !in b && m.words[j].text == f && (j in c.wi.orEmpty() || (m.words[j].t.startMs < c.endMs && m.words[j].t.endMs > c.startMs)) }
                        } ?: continue
                        if (forms.size > 1 && bad == forms.last()) farLeaks++
                        else nearLeaks += "round $round: \"${c.srcText}\" ${c.startMs}-${c.endMs} wi ${c.wi} shows $bad for $word; $log"
                    }
                }
            }
            for (step in 0 until 16) {
                val r = rnd.nextDouble()
                val p1 = rnd.nextDouble()
                val p2 = rnd.nextDouble()
                val p3 = rnd.nextDouble()
                val p4 = rnd.nextDouble()
                val sorted = m.cues.sortedBy { it.startMs }
                val c = sorted.getOrNull((p1 * sorted.size).toInt())
                val mine = sorted.filter { it.id in hand }
                val h = mine.getOrNull((p1 * mine.size).toInt())
                if (r < 0.2) {
                    val b = m.bleepedSet().sorted()
                    val ms = max(0L, if (b.isNotEmpty() && p2 < 0.7) m.words[b[(p3 * b.size).toInt()]].t.startMs - 1200 + (p4 * 1500).toLong() else (p3 * (dur - 1000)).toLong())
                    if (mine.size >= 4 || sorted.any { ms >= it.startMs && ms < it.endMs }) continue
                    hand += m.addCue(ms, dur)
                    log += "add $ms"
                } else if (r < 0.45) {
                    if (h == null) continue
                    val nearby = m.words.filter { it.t.startMs < h.endMs + 800 && it.t.endMs > h.startMs - 800 }
                    val w = nearby.getOrNull((p2 * nearby.size).toInt())
                    var tk = other[(p4 * other.size).toInt()]
                    if (w != null && p3 < 0.4) tk = w.text
                    else if (w != null && p3 < 0.75) vocab.first { it.first == w.text }.second.let { if (it.isNotEmpty()) tk = it[(p4 * it.size).toInt()] }
                    val text = if (h.srcText.isNotEmpty() && p4 < 0.3) h.srcText + " " + tk else tk
                    m.editCueTexts(h.id, text, "")
                    log += "type ${h.id} $text"
                } else if (r < 0.65) {
                    val x = (if (p4 < 0.8) h else c) ?: continue
                    val start = p2 < 0.5
                    val to = (if (start) x.startMs else x.endMs) + ((p3 - 0.5) * 3000).toLong()
                    m.beginGesture()
                    m.setCueEdge(x.id, start, to)
                    log += "retime ${x.id} $start $to"
                } else if (r < 0.72) {
                    if (c == null) continue
                    val before = m.cues.map { it.id }.toSet()
                    if (m.splitCueAtTime(c.id, c.startMs + (p2 * (c.endMs - c.startMs)).toLong()) < 0) continue
                    if (c.id in hand) hand += m.cues.map { it.id }.filter { it !in before }
                    log += "split ${c.id}"
                } else if (r < 0.78) {
                    if (c == null) continue
                    val nx = sorted.getOrNull(sorted.indexOf(c) + 1) ?: continue
                    if (nx.id in hand) hand += c.id
                    m.mergeWithNext(c.id)
                    log += "join ${c.id} ${nx.id}"
                } else if (r < 0.85) {
                    if (c == null) continue
                    m.deleteCue(c.id)
                    log += "delete ${c.id}"
                } else if (r < 0.92) {
                    val k = (p2 * n).toInt()
                    m.toggleBleepWord(k)
                    log += "bleep $k"
                } else {
                    if (!m.undo()) continue
                    log += "undo"
                }
                check()
            }
        }
        println("held words random: judged $judged, far respellings readable $farLeaks, others ${nearLeaks.size}, hidden or asked far from any bleep $farHit of $far")
        assertTrue("judged $judged", judged > 1000)
        assertTrue(nearLeaks.take(3).joinToString("\n"), nearLeaks.isEmpty())
        assertTrue("$farLeaks far respellings readable", farLeaks <= rounds / 100)
        assertTrue("hidden or asked far from any bleep: $farHit of $far", farHit <= far * 0.08)
    }
}
