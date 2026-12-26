package com.elad.faceblur.edit

import com.elad.faceblur.subs.Align
import com.elad.faceblur.subs.SubtitleEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.min

/**
 * A seeded fuzz of the model's operations (edit a subtitle's text, copy a word of another subtitle in whole, respelled or joined to
 * another word with a hyphen or a maqaf, regroup, split, merge, move an edge, replace all, delete and add, hand-made subtitles, undo) on
 * subtitles with bleeped words, in a small pool of words (many equal ones) and a large one: a token that is a bleeped word (or a
 * respelling of one, or has one joined to it) never shows in what the export writes while no subtitle warns, and never in a subtitle that
 * does not warn while another one does (the export asks first, and its alert must point to the subtitle that shows it). A word said
 * unbleeped as well ("heard") is exempt. A third kind of run uses Hebrew names, with the prefix letters ו ה ב כ ל מ ש (chains of up to four) before a bleeped word, exact or respelled.
 * Complements the pure fuzz (AlignFuzzTest, the web's cutfuzz.cjs).
 */
class AlignModelFuzzTest {
    var seed = 99L
    fun rnd(): Double { seed = (seed * 1664525L + 1013904223L) and 0xFFFFFFFFL; return seed.toDouble() / 4294967296.0 }
    fun <T> pick(a: List<T>): T = a[(rnd() * a.size).toInt()]
    fun ri(n: Int) = (rnd() * n).toInt()
    fun model(): EditModel { val n = 10; return EditModel(LongArray(n) { it * 333_333L }, IntArray(0), FloatArray(n * 2), 16f / 9f, emptyMap(), 30f, emptyList()) }
    /** The first 14 words repeat a lot (many equal words, so some are said unbleeped as well as bleeped: "heard"); the whole 60 rarely do. */
    val pool: List<String> = run {
        val out = LinkedHashSet<String>(listOf("kotar", "labim", "muver", "teran", "fevus", "lipon", "gadek", "sorin", "binel", "ravut", "nomek", "dufir", "zakel", "pimor"))
        val pre = HashSet<String>(out.map { it.take(3) })
        val cons = "bdfgklmnprstvz"; val vow = "aeiou"
        var s = 1L
        while (out.size < 60) {
            s = (s * 1103515245 + 12345) and 0x7fffffff
            val sb = StringBuilder(); var x = s
            for (i in 0 until 5 + (s % 2).toInt()) { sb.append(if (i % 2 == 0) cons[(x % cons.length).toInt()] else vow[(x % vow.length).toInt()]); x /= 7 }
            val w = sb.toString()
            if (w.take(3) in pre) continue
            pre += w.take(3); out += w
        }
        out.toList()
    }
    /** Hebrew names, some one the other with a prefix letter ("שרון", "רון"): the Hebrew prefix generators (ו ה ב כ ל מ ש, one or two letters) work on these. */
    val hpool = listOf("שרון", "רון", "דני", "טלי", "טל", "מיכל", "בני", "לילך", "כרמל", "הדר", "ורד", "נועם", "גלעד", "הילה")
    val PFX = "ובכלמשה"
    /** Hebrew final letters and their regular forms: a suffix ("רוני" for "רון") needs the regular one. */
    val FINAL = "ךםןףץ"
    val FINAL_TO_REGULAR = "כמנפצ"
    private fun originsOf(n: String, all: List<String>): List<String> {
        val out = ArrayList<String>()
        if (n in all) out += n
        for (sf in listOf("y", "ie", "ish")) if (n.endsWith(sf) && n.dropLast(sf.length) in all) out += n.dropLast(sf.length)
        for (sf in listOf("י", "וש", "יאל")) if (n.length > sf.length + 1 && n.endsWith(sf)) {
            val base = n.dropLast(sf.length)
            if (base in all) out += base
            if (base.last() in FINAL_TO_REGULAR) { val fb = base.dropLast(1) + FINAL[FINAL_TO_REGULAR.indexOf(base.last())]; if (fb in all) out += fb }
        }
        if (n.length > 2 && n[1] == 'h' && (n[0] + n.substring(2)) in all) out += n[0] + n.substring(2)
        return out
    }
    /** The words of the pool a token may be made of; a part that is a word said unbleeped as it is ([said]) is that word, nothing else. */
    fun origins(tok: String, said: Set<String> = emptySet()): List<String> {
        val out = ArrayList<String>()
        val all = pool + hpool
        for (p0 in tok.lowercase().split('-', '־')) {
            val n = p0.filter { it.isLetter() }.let { l -> if (l in all) l else l.removeSuffix("s") }
            if (n in said) continue
            var o = originsOf(n, all)
            // A Hebrew word with one or two prefix letters before a word of the pool (when it is no word of the pool as it is): both readings.
            if (o.isEmpty() && n.length > 2 && n[0].code in 0x5D0..0x5EA && n[0] in PFX) {
                var k = 0
                while (k < 4 && k < n.length - 2 && n[k] in PFX) { k++; o = o + originsOf(n.substring(k), all) }
            }
            out += o
        }
        return out
    }
    /** A word with a chain of up to four Hebrew prefix letters (it can be empty) before it ("ו", "ש" or "כש" or "מש", then ב כ ל מ ה: "וכשלרוני"). */
    fun prefixed(w: String): String = (if (rnd() < 0.5) "ו" else "") + pick(listOf("", "ש", "כש", "מש")) + pick(listOf("", "ב", "כ", "ל", "מ", "ה")) + w
    fun respell(t: String, kind: String) = when (kind) {
        "near" -> t.trimEnd { !it.isLetter() }.let { b ->
            val heb = b.isNotEmpty() && b[0].code in 0x5D0..0x5EA
            val sfx = if (heb) pick(listOf("י", "י", "וש", "יאל")) else pick(listOf("y", "y", "ie", "ish"))
            if (heb && b.last() in FINAL) b.dropLast(1) + FINAL_TO_REGULAR[FINAL.indexOf(b.last())] + sfx else b + sfx }; "far" -> t.substring(0, 1) + "h" + t.substring(1); "case" -> t.uppercase(); "quote" -> "\"$t\","; "poss" -> "$t's"; else -> "$t,"
    }
    private fun run(runs: Int, seeds: List<Long>, poolSize: Int, source: List<String> = pool): Pair<Map<String, Int>, String> {
        val stats = HashMap<String, Int>(); var shown = 0; val report = ArrayList<String>()
        for (sd in seeds) { seed = sd
        for (it in 0 until runs) {
            val m = model(); val log = ArrayList<String>(); var t = 0L
            val P = source.take(poolSize); val heb = source === hpool
            val sentences = (0 until 1 + ri(4)).map {
                val n = 2 + ri(4); val ws = (0 until n).map { pick(P) }
                val gap = if (rnd() < 0.5) 0L else 300L
                t += gap
                val tws = ws.map { val a = t; t += 400; TimedWord(a, a + 400) }
                NewCue(tws.first().startMs, tws.last().endMs, ws.joinToString(" "), "", "he", tws)
            }
            m.setSentences(sentences)
            for (c in m.cues.toList()) for (i in Subtitles.words(c.srcText).indices) if (rnd() < 0.25) m.toggleBleep(c.id, i)
            if (m.bleepedSet().isEmpty()) continue
            log += "init ${m.cues.map { it.srcText }} bleeped=${m.bleepedSet().map { m.words[it].text }}"
            var zq = 0
            for (op in 0 until 1 + ri(6)) {
                if (m.cues.isEmpty()) break
                val c = pick(m.cues.toList())
                when (pick(listOf("edit", "edit", "edit", "edit", "regroup", "split", "merge", "edge", "replace", "undo", "delAdd", "hand"))) {
                    "edit" -> {
                        val tk = Subtitles.words(c.srcText).toMutableList()
                        val other = { Subtitles.words(pick(m.cues.toList()).srcText).let { if (it.isEmpty()) "zz" else pick(it) } }
                        val bl = m.bleepedSet().map { m.words[it].text }
                        when (pick(listOf("ins", "del", "resp", "swap", "move", "copy", "copyResp", "copyBleeped", "hyph", "displace") + (if (heb) listOf("prefix", "prefix", "prefixOver", "prefixOver") else emptyList()))) {
                            "ins" -> tk.add(ri(tk.size + 1), "zq${zq++}")
                            "del" -> if (tk.size > 1) tk.removeAt(ri(tk.size))
                            "resp" -> if (tk.isNotEmpty()) { val i = ri(tk.size); tk[i] = respell(tk[i], pick(listOf("near", "far", "case", "quote", "punct", "poss"))) }
                            "swap" -> if (tk.size > 1) { val i = ri(tk.size - 1); val x = tk[i]; tk[i] = tk[i + 1]; tk[i + 1] = x }
                            "move" -> if (tk.size > 1) { val x = tk.removeAt(ri(tk.size)); tk.add(ri(tk.size + 1), x) }
                            "copy" -> tk.add(ri(tk.size + 1), other())
                            "copyResp" -> tk.add(ri(tk.size + 1), respell(other(), pick(listOf("near", "far", "case", "quote", "poss"))))
                            "copyBleeped" -> if (bl.isNotEmpty()) { val w = pick(bl); tk.add(ri(tk.size + 1), if (rnd() < 0.5) w else respell(w, pick(listOf("near", "far", "case", "poss")))) }
                            "hyph" -> if (tk.isNotEmpty()) { val i = ri(tk.size); val w = if (bl.isNotEmpty() && rnd() < 0.6) pick(bl) else other(); tk[i] = if (rnd() < 0.5) tk[i] + "-" + w else w + "-" + tk[i] }
                            "displace" -> if (tk.isNotEmpty()) tk[ri(tk.size)] = "he"
                            // A bleeped (or any) Hebrew word with prefix letters, exact or respelled, added or typed over a word of the subtitle.
                            "prefix", "prefixOver" -> {
                                val w = if (bl.isNotEmpty() && rnd() < 0.7) pick(bl) else other()
                                val typed = if (rnd() < 0.25) run { val q = pick(listOf("\"\"", "''", "׳׳", "“”", "‘’", "״״", "„“", "«»", "()")); prefixed(q.substring(0, 1) + (if (rnd() < 0.3) w else respell(w, "near")) + q.substring(1)) }  // a prefix, then the name in quotes or brackets
                                    else prefixed(if (rnd() < 0.5) w else respell(w, pick(listOf("near", "far", "poss"))))
                                if (tk.isNotEmpty() && rnd() < 0.5) tk[ri(tk.size)] = typed else tk.add(ri(tk.size + 1), typed)
                            }
                        }
                        m.editCueTexts(c.id, tk.joinToString(" "), ""); log += "edit ${c.id} -> ${tk.joinToString(" ")}"
                    }
                    "regroup" -> { val r = pick(listOf(SplitRule(), SplitRule(words = 1), SplitRule(words = 2), SplitRule(words = 3))); m.regroup(r); log += "regroup $r" }
                    "split" -> { val n = Subtitles.words(c.srcText).size; if (n > 1) { val k = 1 + ri(n - 1); m.splitCueAtWord(c.id, k); log += "split ${c.id}@$k" } }
                    "merge" -> { m.mergeWithNext(c.id); log += "merge ${c.id}" }
                    "edge" -> { val s = rnd() < 0.5; val ms = if (s) c.startMs + (ri(1600) - 800) else c.endMs + (ri(1600) - 800); m.beginGesture(); m.setCueEdge(c.id, s, ms.coerceAtLeast(0)); log += "edge ${c.id} $s $ms" }
                    "replace" -> { val tk = Subtitles.words(c.srcText); if (tk.isNotEmpty()) { val f = pick(tk).lowercase().filter { it.isLetter() }; if (f.length > 1) { val r = respell(f, pick(listOf("near", "far"))); m.replaceAll(f, r); log += "replaceAll $f -> $r" } } }
                    "undo" -> { m.undo(); log += "undo" }
                    "delAdd" -> { val a = c.startMs; val b = c.endMs; m.deleteCue(c.id); val id = m.addCue(a, t); m.beginGesture(); m.setCueEdge(id, false, b); val typed = if (rnd() < 0.5) c.srcText else Subtitles.words(c.srcText).joinToString(" ") { if (rnd() < 0.3) respell(it, "near") else it }; m.editCueTexts(id, typed, ""); log += "delete ${c.id}, add $id text=$typed" }
                    "hand" -> { val bl = m.bleepedSet().map { m.words[it].text }; val a = t + 500 + ri(2000).toLong(); val id = m.addCue(a, a + 800); val w = if (bl.isNotEmpty() && rnd() < 0.5) pick(bl) else pick(source); val typed = listOf(pick(source), if (rnd() < 0.5) w else if (heb && rnd() < 0.6) prefixed(respell(w, pick(listOf("near", "far", "poss", "none")))) else respell(w, pick(listOf("near", "far", "case", "poss")))).joinToString(" "); m.editCueTexts(id, typed, ""); log += "hand $id '$typed'" }
                }
            }
            val bleeped = m.bleepedSet()
            val bTexts = bleeped.map { m.words[it].text.lowercase() }.toSet()
            val heard = m.words.indices.filter { it !in bleeped }.map { m.words[it].text.lowercase() }.toSet()
            val warned = m.maskWarned().map { it.id }.toSet()
            for (e in m.exportCues(true)) for (tok in Subtitles.words(e.he)) {
                if (tok.contains("****") && !tok.contains('-')) continue
                for (o in origins(tok, heard)) {
                    if (o !in bTexts) continue
                    // "בשרון" is ב and שרון, or ב, ש and רון: when the other reading is a word said unbleeped, the token is not told from it.
                    val letters = tok.lowercase().filter { it.isLetter() }.removeSuffix("s")
                    // The other reading is a word said unbleeped, exactly, after the prefix letters ("כששרון": כש and שרון, or כ, ש and רון), or the token has quotes inside.
                    val twoReadings = origins(tok).any { x -> x !in bTexts && x in heard && letters.endsWith(x) && letters.length > x.length && letters.dropLast(x.length).all { it in PFX } }
                    // A token with quotes inside, the one right after the prefix letters aside, ("ומשל"רון",'s") is junk the text cannot be told from.
                    val quotesInside = tok.trim { !it.isLetter() }.replace(Regex("^([$PFX]{1,4})[\"״“”'׳‘’„«»(](?=[א-ת])"), "$1").any { it in "\"״“”" }
                    val isHeard = o in heard || twoReadings || quotesInside
                    val form = if (tok.contains('-') || tok.contains('־')) "hyph" else { val n = tok.lowercase().filter { it.isLetter() }; if (n == o) "exact" else if (n.length > 2 && n[1] == 'h') "far" else if (n == o + "s") "poss" else "near" }
                    val kind = (if (e.id in warned) "own-warn" else if (warned.isNotEmpty()) "other-warn" else "NO-WARN") + (if (isHeard) "(heard)" else "") + "/" + form
                    stats[kind] = (stats[kind] ?: 0) + 1
                    if (!isHeard && !kind.startsWith("own") && shown < 4) { shown++; report.add("$kind tok=$tok cue=${e.id} '${e.he}'\n  " + log.joinToString("\n  ") + "\n  final=" + m.exportCues(true).map { "${it.id}:'${it.he}'" } + " warned=$warned") }
                }
            }
        } }
        return stats to report.joinToString("\n")
    }

    @Test
    fun noBleepedWordShowsWithNoWarningWhateverTheOperations() {
        // 11 seeds of 3000 runs take some ten seconds; the weekly and manual full builds set ALIGN_FUZZ_RUNS (see build.yml) for far more.
        val runs = System.getenv("ALIGN_FUZZ_RUNS")?.toIntOrNull() ?: 3000
        val seeds = listOf(99L, 7L, 1234L, 20261129L, 31L, 555L, 8080L, 424242L, 4242L, 90210L, 777L)
        val stats = HashMap<String, Int>()
        val report = StringBuilder()
        // Several seeds, in both pools: one lucky seed must not hide a leak.
        for (poolSize in listOf(14, 60)) {
            val (st, rep) = run(runs, seeds, poolSize)
            for ((k, v) in st) stats[k] = (stats[k] ?: 0) + v
            report.append(rep).append('\n')
        }
        // Hebrew names, with prefix letters (ו ה ב כ ל מ ש, one or two) before the bleeped word, exact or respelled.
        for (poolSize in listOf(6, hpool.size)) {
            val (st, rep) = run(runs, seeds, poolSize, hpool)
            for ((k, v) in st) stats[k] = (stats[k] ?: 0) + v
            report.append(rep).append('\n')
        }
        if (System.getenv("FUZZ_STATS") != null) println("STATS $stats\n$report")
        val bad = stats.filter { (k, _) -> !k.startsWith("own") && !k.contains("(heard)") }
        assertEquals("a bleeped word shows with no warning, or in a subtitle that does not warn while another does, ${seeds.size} seeds of $runs runs: $stats\n$report", emptyMap<String, Int>(), bad)
    }

    /**
     * A short bleeped last word in continuous speech, with the sound: a subtitle appears before the word before it is over. Nothing the old
     * cue times (from the first word to the last, held to the next) masked in a line made by hand or edited over it may be readable.
     */
    @Test
    fun aShortLastWordTheOldTimesMaskedIsStillMasked() {
        val vocab = listOf("Dan", "Daniel", "friend", "met", "our", "Then", "we", "left", "I", "secret", "דני", "לדני", "שרון", "כן", "Ron")
        var checked = 0
        val shows = ArrayList<String>()
        seed = 11
        repeat(6000) {
            var t = 300L + ri(1000)
            val ws = ArrayList<Triple<Long, Long, String>>()
            repeat(2 + ri(3)) {
                val n = 1 + ri(5)
                for (i in 0 until n) {
                    val last = i == n - 1
                    val len = if (last || rnd() < 0.3) 60L + ri(140) else 200L + ri(400)
                    ws += Triple(t, t + len, pick(vocab) + if (last) "." else "")
                    t += len + if (rnd() < 0.7) 0 else ri(300)
                }
            }
            val db = FloatArray(((t + 2000) / 20).toInt()) { i -> if (ws.any { i * 20L >= it.first && i * 20L < it.second }) -20f else -60f }
            val sentences = SubtitleEngine.sentences(ws, if (rnd() < 0.8) db else null, t + 2000)
            fun cues() = sentences.map { NewCue(it.startMs, it.endMs, "", it.text, "en", it.words) }
            val d = ri(sentences.size)
            fun model() = this.model().also { it.setSentences(cues()) }
            val m = model()
            val wis = m.cues.map { it.wi!! }
            val dw = wis[d].last()
            val bleeped = { x: EditModel -> x.toggleBleep(x.cues[d].id, wis[d].size - 1) }
            bleeped(m)
            val b = m.bleepedSet()
            // The same subtitles with the old times.
            val first = wis.map { m.words[it.first()].t.startMs }
            val last = wis.map { m.words[it.last()].t.endMs }
            val old = wis.indices.map { i -> first[i] to if (i + 1 < wis.size && first[i + 1] - last[i] < 1000) first[i + 1] else last[i] + 500 }
            fun respelled(w: String) = w.trimEnd('.').let { x -> pick(listOf(w, w, x, x + "iel", x.take(3) + "x", "D-man", "דניאל", "Bob")) }
            val typed = Subtitles.words(m.cues[d].srcText).mapIndexed { p, x -> if (wis[d][p] == dw) respelled(x) else x }.joinToString(" ")
            val extra = respelled(m.words[dw].text)
            val orphans = { owned: Set<Int> -> b.filter { it !in owned }.sorted() }
            fun masked(text: String, wi: List<Int>, a: Long, z: Long, owned: Set<Int>) = Subtitles.words(Align.maskCue(text, wi, a, z, m.words, b, orphans(owned)))
            fun compare(what: String, was: List<String>, now: List<String>, ofTheWord: (Int) -> Boolean) = was.forEachIndexed { p, x ->
                if ("****" !in x || !ofTheWord(p)) return@forEachIndexed
                checked++
                if (now.getOrNull(p)?.contains("****") != true) shows += "$what deleted $d, words $ws: was $was now $now"
            }
            // A line made by hand where the deleted one was.
            run {
                val at = old[d].first
                val next = old.indices.filter { it != d && old[it].first > at }.minOfOrNull { old[it].first }
                val end = min(next ?: Long.MAX_VALUE, at + 2000)
                val rest = wis.indices.filter { it != d }.flatMapTo(HashSet()) { wis[it] }
                val n = model().also { bleeped(it) }
                val start = n.cues[d].startMs
                n.deleteCue(n.cues[d].id)
                if (old.indices.any { it != d && at >= old[it].first && at < old[it].second } || end - at < 300) return@run
                val id = n.addCueInGap(start, t + 2000)
                if (id < 0) return@run
                val c = n.cue(id)!!
                val wi = Align.unownedIn(rest, m.words, at, end)
                val mine = c.wi!!
                compare("hand", masked(typed, wi, at, end, rest + wi), masked(typed, mine, c.startMs, c.endMs, rest + mine)) { p -> wis[d].getOrNull(p) in b }
            }
            // A neighbour's text edited to hold it.
            for (k in listOf(d - 1, d + 1)) {
                if (k !in wis.indices) continue
                val rest = wis.indices.filter { it != d }.flatMapTo(HashSet()) { wis[it] }
                val text = m.cues[k].srcText + " " + extra
                compare("edit", masked(text, wis[k], old[k].first, old[k].second, rest), masked(text, wis[k], m.cues[k].startMs, m.cues[k].endMs, rest)) { p -> p >= wis[k].size }
            }
        }
        assertTrue("the random test did too little: $checked", checked > 1000)
        assertEquals(shows.take(3).joinToString("\n"), 0, shows.size)
    }
}
