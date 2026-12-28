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
 * A bleeped word that no subtitle holding it is on screen for (retimed off it: "Start here", "End here", a dragged edge) is masked or asked
 * about by a subtitle that is on screen while it is said: the web's tests/heldwords.cjs, with its shared vectors
 * (shared/vectors/subs/held.json and held-develop.json) and the reported cases in the editor's model. Which words a new line takes is as
 * before: held-edits-app.json holds what the same edits gave with the rules as they were.
 */
class HeldWordsTest {
    private fun vectors(name: String): JSONObject {
        var d: File? = File("").absoluteFile
        while (d != null) {
            val f = File(d, "shared/vectors/subs/$name")
            if (f.exists()) return JSONObject(f.readText())
            d = d.parentFile
        }
        error("shared/vectors/subs/$name not found")
    }

    private fun ints(a: org.json.JSONArray) = (0 until a.length()).map { a.getInt(it) }
    private fun ms(sec: Double) = Math.round(sec * 1000)

    /** Per line of a vector's state: what it shows and whether it asks, as the editor's model works it out. */
    private fun judge(words: List<SpokenWord>, lines: List<Align.Part>, bleeped: Set<Int>, cuts: org.json.JSONArray?): List<Pair<String, Boolean>> {
        val spans = if (cuts == null) emptyList() else (0 until cuts.length()).map { cuts.getJSONArray(it).let { c -> ms(c.getDouble(0)) to ms(c.getDouble(1)) } }
        val said = Align.saidOf(words, bleeped) { k ->
            val a = words[k].t.rawStartMs
            val b = max(words[k].t.rawEndMs, a + 80)
            spans.sumOf { (x, y) -> max(0L, kotlin.math.min(y, b) - max(x, a)) } * 2 >= b - a
        }
        val orphans = Align.orphansOf(lines.flatMapTo(HashSet()) { it.wi }, bleeped)
        val off = Align.offScreen(lines, bleeped, words)
        val over = Align.overDrawn(lines, bleeped, words)
        return lines.map { l ->
            val r = Align.analyse(l.text, l.wi, l.startMs, l.endMs, words, bleeped, orphans, said, off, over)
            Align.maskText(l.text, r.masked) to (bleeped.isNotEmpty() && r.warn)
        }
    }

    @Test fun sharedVectors() {
        val cases = vectors("held.json").getJSONArray("cases")
        for (n in 0 until cases.length()) {
            val c = cases.getJSONObject(n)
            val ws = c.getJSONArray("words")
            val words = (0 until ws.length()).map {
                val w = ws.getJSONObject(it)
                SpokenWord(w.getString("text"), TimedWord(ms(w.getDouble("start")), ms(w.getDouble("end"))))
            }
            val ls = c.getJSONArray("lines")
            val lines = (0 until ls.length()).map {
                val l = ls.getJSONObject(it)
                Align.Part(l.getString("text"), ints(l.getJSONArray("wi")), ms(l.getDouble("start")), ms(l.getDouble("end")))
            }
            val got = judge(words, lines, ints(c.getJSONArray("bleeped")).toSet(), c.optJSONArray("cut"))
            val want = c.getJSONArray("want")
            got.forEachIndexed { i, g ->
                val w = want.getJSONArray(i)
                assertEquals(c.getString("name") + ", line $i", w.getString(0) to w.getBoolean(1), g)
            }
        }
    }

    /** On the same states, nothing the rules masked or asked about before this one (held-develop.json) shows now. */
    @Test fun nothingHiddenBeforeShows() {
        val cases = vectors("held-develop.json").getJSONArray("cases")
        var tokens = 0
        for (n in 0 until cases.length()) {
            val c = cases.getJSONObject(n)
            val ws = c.getJSONArray("words")
            val words = (0 until ws.length()).map { val w = ws.getJSONArray(it); SpokenWord(w.getString(0), TimedWord(ms(w.getDouble(1)), ms(w.getDouble(2)))) }
            val ls = c.getJSONArray("lines")
            val lines = (0 until ls.length()).map { val l = ls.getJSONArray(it); Align.Part(l.getString(2), ints(l.getJSONArray(3)), ms(l.getDouble(0)), ms(l.getDouble(1))) }
            val got = judge(words, lines, ints(c.getJSONArray("bleeped")).toSet(), c.optJSONArray("cut"))
            val before = c.getJSONArray("develop")
            got.forEachIndexed { i, (text, warn) ->
                val was = before.getJSONArray(i)
                val now = text.split(Regex("\\s+"))
                was.getString(0).split(Regex("\\s+")).forEachIndexed { p, t ->
                    if (was.getBoolean(1) || t.contains("****")) {
                        tokens++
                        assertTrue("case $n, line $i showed \"${was.getString(0)}\", now \"$text\" with no warning", warn || now.getOrNull(p)?.contains("****") == true)
                    }
                }
            }
        }
        assertTrue("$tokens tokens", tokens > 100)
    }

    /** "שלום" (2.2-2.6 s) and "כהן" (4.5-4.9 s), in no subtitle. */
    private fun model(): EditModel {
        val m = EditModel(LongArray(300) { it * 33_333L }, IntArray(0), FloatArray(20), 16f / 9f, emptyMap(), 30f, emptyList())
        m.setSentences(listOf(NewCue(2200, 2700, "שלום", "", "he", listOf(TimedWord(2200, 2600))), NewCue(4500, 5000, "כהן", "", "he", listOf(TimedWord(4500, 4900)))))
        for (c in m.cues.toList()) m.deleteCue(c.id)
        return m
    }

    private fun EditModel.shows(id: Int) = cue(id)!!.let { c -> Align.maskText(c.srcText, analysis(c).masked) to analysis(c).warn }

    private fun reported(m: EditModel, bleepFirst: Boolean, first: String = "שלום"): Pair<Int, Int> {
        if (bleepFirst) m.toggleBleepWord(1)
        val a = m.addCue(3500, 10_000)
        m.editCueTexts(a, first, "")
        m.setCueEdge(a, false, 4200)
        val b = m.addCue(4300, 10_000)
        m.editCueTexts(b, "קאן", "")
        if (!bleepFirst) m.toggleBleepWord(1)
        return a to b
    }

    @Test fun theReportedCase() {
        for (text in listOf("שלום", "כהן", "שלום כהן", "גזר", "")) for (bleepFirst in listOf(true, false)) {
            val m = model()
            val (a, b) = reported(m, bleepFirst, text)
            // (Bleeped after the lines were made: the second one does not hold the word, and is masked or asks.)
            fun hidden() = m.shows(b).let { (shown, warn) -> warn || !shown.contains("קאן") }
            // (The second line does not hold the word, which is the first one's: it asks.)
            assertTrue("first line \"$text\"", m.cue(b)!!.wi.orEmpty().isEmpty())
            if (bleepFirst) assertEquals("first line \"$text\"", "קאן" to true, m.shows(b))
            assertTrue("first line \"$text\"", hidden())
            // The first line keeps the word and is judged as before.
            assertEquals(listOf(1), m.cue(a)!!.wi)
            // The first line deleted: still hidden.
            m.deleteCue(a)
            assertTrue("first line \"$text\"", hidden())
            assertTrue(m.undo())
            assertTrue("first line \"$text\"", hidden())
        }
        val m = model()
        val (a, _) = reported(m, true)
        assertTrue(m.mergeWithNext(a))
        assertTrue(m.shows(a).let { (text, warn) -> warn || !text.contains("קאן") })
    }

    /** A third line, after one that says the word and ends just inside it, takes the word and masks it, as before. */
    @Test fun aLineAfterOneThatEndsInsideTheWord() {
        for (end in listOf(4510L, 4520L, 4550L, 4600L)) {
            val m = model()
            m.toggleBleepWord(1)
            val a = m.addCue(3500, 10_000)
            m.editCueTexts(a, "שלום", "")
            m.setCueEdge(a, false, 4200)
            val b = m.addCue(4300, 10_000)
            m.editCueTexts(b, "כהן", "")
            m.setCueEdge(b, false, end)
            val c = m.addCue(4600, 10_000)
            m.editCueTexts(c, "קאן", "")
            assertEquals("ends $end", listOf(1), m.cue(c)!!.wi)
            assertEquals("ends $end", "****" to false, m.shows(c))
        }
    }

    /** The line that took the word from an off-screen holder deleted: the holder left asks, as before. */
    @Test fun theOriginalHolderDeleted() {
        val m = model()
        m.toggleBleepWord(1)
        val a = m.addCue(1000, 10_000)
        m.editCueTexts(a, "קאן", "")
        val b = m.addCue(3500, 10_000)
        m.editCueTexts(b, "כהן", "")
        m.setCueEdge(b, false, 4450)
        val c = m.addCue(4650, 10_000)
        m.editCueTexts(c, "גזר", "")
        m.deleteCue(b)
        assertTrue(m.shows(a).second)
    }

    /**
     * The same edits (add, type, retime, split, join, delete, undo, bleep, cut) give no less here than with the rules as they were: what
     * those hid or asked about is hidden or asked about ([EditOps]).
     */
    @Test fun theSameEditsHideNoLess() {
        val cases = vectors("held-edits-app.json").getJSONArray("cases")
        var states = 0
        var diverged = 0
        val lost = ArrayList<String>()
        for (n in 0 until cases.length()) {
            val o = cases.getJSONObject(n)
            val w = o.getJSONArray("words")
            val words = (0 until w.length()).map { val a = w.getJSONArray(it); Triple(a.getString(0), a.getInt(1).toLong(), a.getInt(2).toLong()) }
            val start = EditOps.Start(words, ints(o.getJSONArray("bleeped")), o.getInt("perLine"), ints(o.getJSONArray("gone")))
            val p = o.getJSONArray("ops")
            val ops = (0 until p.length()).map { val a = p.getJSONArray(it); EditOps.Op(a.getString(0), a.getInt(1).toLong(), a.getString(2), a.getInt(3).toLong()) }
            val g = o.getJSONArray("got")
            val got = (0 until g.length()).map {
                val s = g.getJSONArray(it)
                (0 until s.length()).map { i -> val l = s.getJSONArray(i); EditOps.Line(l.getString(0), l.getString(1), l.getInt(2) == 1) }
            }
            val r = EditOps.replay(start, ops, got)
            states += r.states
            if (r.diverged) diverged++
            lost += r.lost.map { "case $n, $it" }
        }
        println("held words, the same edits: ${cases.length()} sequences, $states line states, $diverged ended early")
        assertTrue(lost.take(3).joinToString("\n"), lost.isEmpty())
        assertTrue("$states line states", states > 3000)
        assertTrue("$diverged of ${cases.length()} ended early", diverged <= cases.length() / 20)
    }

    @Test fun aSecondLineMovedOntoTheWordAsks() {
        for (text in listOf("שלום", "כהן", "שלום כהן")) {
            val m = model()
            m.toggleBleepWord(1)
            val a = m.addCue(3500, 10_000)
            m.editCueTexts(a, text, "")
            val b = m.addCue(6000, 10_000)
            m.editCueTexts(b, "קאן", "")
            m.setCueEdge(a, false, 4200)
            m.setCueEdge(b, true, 4300)
            assertEquals("first line \"$text\"", "קאן" to true, m.shows(b))
            // The first line back over the word: it is that line's alone again.
            m.deleteCue(b)
            m.setCueEdge(a, false, 5200)
            assertTrue(m.shows(a).let { (shown, warn) -> warn || !shown.contains("כהן") })
            assertTrue(m.orphanWords().isEmpty())
        }
    }

    /** A recognizer's line shortened off a word, then a new line over it, typed. */
    @Test fun aRecognizedLineShortened() {
        val said = listOf("אני" to (3000L to 3300L), "מכיר" to (3400L to 3800L), "את" to (3900L to 4100L), "כהן" to (4500L to 4900L), "היטב" to (5000L to 5400L))
        val m = EditModel(LongArray(300) { it * 33_333L }, IntArray(0), FloatArray(20), 16f / 9f, emptyMap(), 30f, emptyList())
        m.setSentences(listOf(NewCue(2900, 5500, said.joinToString(" ") { it.first }, "", "he", said.map { TimedWord(it.second.first, it.second.second) })))
        m.toggleBleepWord(3)
        m.setCueEdge(m.cues[0].id, false, 4200)
        val c = m.addCue(4300, 10_000)
        m.editCueTexts(c, "קאן היטב", "")
        assertTrue(m.shows(c).let { (text, warn) -> warn || !text.contains("קאן") })
    }

    /**
     * Seeded random edits of 2 to 4 hand-made lines among generated ones (the web's part 2): a typed bleeped word or respelling in a line on
     * screen while the word is said is hidden or asked about, except a respelling two letters off a short word, which the rule for respellings
     * has never seen; and where nothing bleeped is near, a typed line is hidden or asked about no more than before this rule.
     */
    @Test fun randomEditsOfHandMadeLines() = randomEdits(false, 20261228L, 800)

    /**
     * The same with hand-made lines also brought onto a bleeped word after the word began, or to end inside it, once its holder was taken off
     * it (the web's "moved onto a word"). Such a run makes far more respellings that the rules have never seen (in a line that holds the word,
     * or beside one that is on screen for it), so only the run above bounds those and what is hidden far from any bleep.
     */
    @Test fun randomLinesMovedOntoAWord() = randomEdits(true, 29L, 800)

    /** Whether a line still sits around its own words: it starts before its first word ends and reaches at most 1 s (CUE_TAIL_MAX_MS) past them. */
    private fun around(wi: List<Int>, startMs: Long, endMs: Long, words: List<SpokenWord>): Boolean {
        val own = wi.map { words[it].t }
        val ends = own.map { max(it.endMs, it.startMs + 80) }
        return startMs >= own.minOf { it.startMs } - 1000 && startMs <= ends.min() && endMs <= ends.max() + 1000
    }

    /**
     * The same two runs with prefixed forms and respellings among the spoken words too (the web's), so a line's own word can be a form of a
     * bleeped one. Such a run also shows the limits in docs/followups.md that only typed text reaches otherwise, so it bounds only this: a
     * line typed, or retimed off its own words, over a bleeped word that no line on screen holds, is masked or asks.
     */
    @Test fun randomEditsWithFormsSpoken() {
        randomEdits(false, 7L, 800, true)
        randomEdits(true, 11L, 800, true)
    }

    private fun randomEdits(onto: Boolean, seed: Long, rounds: Int, spokenForms: Boolean = false) {
        // (A word and its respellings; the last one is far: only the word's place gives it away.)
        val vocab = listOf(
            "כהן" to listOf("כהנ", "וכהן", "קאן"), "דני" to listOf("דאני", "דניי", "תאני"), "תפוז" to listOf("תפוס", "טפוז", "דבוס"),
            "שלום" to emptyList(), "מחר" to emptyList(), "בית" to emptyList(), "ענן" to emptyList(), "לא" to emptyList(), "כן" to emptyList(),
        )
        val other = listOf("חתול", "גזר", "מנורה", "אופק")
        var judged = 0
        var far = 0
        var farHit = 0
        val nearLeaks = ArrayList<String>()
        var farLeaks = 0
        var offLeaks = 0
        fun group(w: String) = vocab.first { it.first == w || w in it.second }.let { listOf(it.first) + it.second }
        var nobodys = 0
        val offForm = ArrayList<String>()
        for (round in 0 until rounds) {
            val rnd = java.util.Random(seed + round)
            val n = 6 + rnd.nextInt(8)
            var t = 400L
            val said = (0 until n).map {
                t += 50 + if (rnd.nextDouble() < 0.3) 600 + rnd.nextInt(1500) else rnd.nextInt(300)
                val w = TimedWord(t, t + 200 + rnd.nextInt(300))
                t = w.endMs
                // (With forms: mostly the words that have them.)
                var word = vocab[rnd.nextInt(if (spokenForms) 4 else vocab.size)].first
                if (spokenForms && group(word).size > 1 && rnd.nextDouble() < 0.5) word = group(word).let { it[rnd.nextInt(it.size)] }
                word to w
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
            for (k in 0 until n) if (rnd.nextDouble() < (if (spokenForms) 0.25 else 0.15)) m.toggleBleepWord(k)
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
                    // Every line on screen during any real part of the word: CUE_SAID_MIN_MS of it or more, from its start to its end.
                    for (k in b.filter { Align.saidDuring(m.words[it], c.startMs, c.endMs) }) {
                        judged++
                        val holding = m.cues.filter { k in it.wi.orEmpty() }
                        val nobody = k !in c.wi.orEmpty() &&
                            if (holding.isEmpty()) m.words[k].t.startMs < c.startMs - 10 else holding.none { Align.saidDuring(m.words[k], it.startMs, it.endMs) }
                        val kept = !nobody || (!c.wi.isNullOrEmpty() && around(c.wi.orEmpty(), c.startMs, c.endMs, m.words))
                        val word = m.words[k].text
                        val forms = listOf(word) + group(word).filter { it != word }
                        if (nobody) nobodys++
                        // (Unless it is, as typed, an unbleeped word said while the line is on screen, or one that the line holds. A line retimed
                        // off the words it holds does not get away with showing one of them over a bleeped word that no line on screen holds.)
                        val bad = forms.firstOrNull { f ->
                            f in tokens && m.words.indices.none { j -> j !in b && m.words[j].text == f && if (j in c.wi.orEmpty()) kept else m.words[j].t.startMs < c.endMs && m.words[j].t.endMs > c.startMs }
                        } ?: continue
                        val typed = c.srcText.split(" ")
                        val asSaid = !c.wi.isNullOrEmpty() && typed.size == c.wi!!.size && c.wi!!.indices.all { m.words[c.wi!![it]].text == typed[it] }
                        if (nobody && "****" !in shown && !(asSaid && around(c.wi.orEmpty(), c.startMs, c.endMs, m.words))) offForm += "round $round: \"${c.srcText}\" ${c.startMs}-${c.endMs} wi ${c.wi} shows $bad for $word; $log"
                        if (forms.size > 1 && bad == forms.last()) {
                            farLeaks++
                            val holders = m.cues.filter { k in it.wi.orEmpty() }
                            val offScreen = holders.isNotEmpty() && holders.none { Align.saidDuring(m.words[k], it.startMs, it.endMs) }
                            // (Also a word no line holds, in a line that appeared after it began.)
                            if (k !in c.wi.orEmpty() && (offScreen || (holders.isEmpty() && c.startMs > m.words[k].t.startMs))) offLeaks++
                        }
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
                    else if (w != null && p3 < 0.75) group(w.text).filter { it != w.text }.let { if (it.isNotEmpty()) tk = it[(p4 * it.size).toInt()] }
                    // (With forms, often the line's own words as said.)
                    val own = h.wi.orEmpty()
                    val text = if (spokenForms && own.isNotEmpty() && p2 < 0.6) own.joinToString(" ") { m.words[it].text }
                        else if (h.srcText.isNotEmpty() && p4 < 0.3) h.srcText + " " + tk else tk
                    m.editCueTexts(h.id, text, "")
                    log += "type ${h.id} $text"
                } else if (r < 0.65) {
                    // (With forms, often a generated line: it shows its own words as said.)
                    val x = (if (p4 < (if (spokenForms) 0.4 else 0.8)) h else c) ?: continue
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
                } else if (onto && r < 0.97) {
                    val b = m.bleepedSet().sorted()
                    if (b.isEmpty() || h == null) continue
                    val k = b[(p3 * b.size).toInt()]
                    val w = m.words[k].t
                    val start = p2 < 0.7
                    val inside = w.startMs + 12 + (p4 * max(0L, w.endMs - w.startMs - 24)).toLong()
                    m.beginGesture()
                    for (x in m.cues.filter { it.id != h.id && k in it.wi.orEmpty() }) {
                        if (start) m.setCueEdge(x.id, false, w.startMs - 50 - (p1 * 300).toLong()) else m.setCueEdge(x.id, true, w.endMs + 50 + (p1 * 300).toLong())
                    }
                    m.setCueEdge(h.id, start, inside)
                    log += "move onto ${h.id} $k $start $inside"
                } else {
                    if (!m.undo()) continue
                    log += "undo"
                }
                check()
            }
        }
        if (spokenForms) {
            println("held words random, forms among the spoken words${if (onto) ", moved onto a word" else ""}: judged $judged, over a word held off screen $nobodys, readable ${offForm.size}")
            assertTrue("$nobodys", nobodys >= rounds / 20)
            assertTrue(offForm.take(3).joinToString("\n"), offForm.isEmpty())
            return
        }
        println("held words random${if (onto) ", moved onto a word" else ""}: judged $judged, far respellings readable $farLeaks (held off screen or by none and late $offLeaks), others ${nearLeaks.size}, hidden or asked far from any bleep $farHit of $far")
        assertTrue("judged $judged", judged > 1000)
        assertTrue(nearLeaks.take(3).joinToString("\n"), nearLeaks.isEmpty())
        assertEquals("far respellings readable, the word held only off screen or by no line and begun before the line", 0, offLeaks)
        if (onto) return
        assertTrue("$farLeaks far respellings readable", farLeaks <= rounds / 100)
        assertTrue("hidden or asked far from any bleep: $farHit of $far", farHit <= far * 0.08)
    }
}
