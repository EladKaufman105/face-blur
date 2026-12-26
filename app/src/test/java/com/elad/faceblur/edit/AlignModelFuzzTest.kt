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

    /**
     * Cue times apart from the words: nothing the old rule hid may show after lines are deleted, typed again by hand or edited. The old
     * rule, frozen here: a line is shown from its first word to its last (held to the next line when close, else half a second on), a
     * line made by hand holds the unowned words that start in its own time, and a line is judged over its own time only. The same user
     * actions with the same typed text are done on both and compared case by case. The sound is not the word times: the recognizer's
     * times are off by up to 0.2 s either way, a word can start in silence and speech can run on for up to a second.
     */
    @Test
    fun nothingTheOldRuleHidShowsAfterRetypingAndEditing() {
        class Line(val text: String, val wi: List<Int>, val start: Long, val end: Long)
        class Seen(val said: String, val mask: Boolean, val warn: Boolean, val any: Boolean)
        val vocab = ("Dan Daniel friend met our Then we left secret house river table window seven yellow דני לדני שרון בית שולחן כן " +
            "חלון ירוק Ron office yesterday").split(' ')
        var judged = 0
        var warnsNew = 0
        var warnsOld = 0
        val lost = ArrayList<String>()
        val ownLine = ArrayList<String>()
        val untouchedLost = ArrayList<String>()
        lateinit var playScene: (Boolean) -> Scene
        seed = 1
        for (no in 0 until 2500) {
            var t = if (rnd() < 0.15) 0L else 300L + ri(1000)
            val ws = ArrayList<Triple<Long, Long, String>>()
            repeat(2 + ri(3)) {
                val n = 1 + ri(9)
                for (i in 0 until n) {
                    val len = if (rnd() < 0.25) 60L + ri(140) else 200L + ri(400)
                    ws += Triple(t, t + len, pick(vocab) + if (i == n - 1) "." else "")
                    t += len + if (rnd() < 0.8) 0 else ri(300)
                }
                if (rnd() < 0.6) t += ri(1800)
            }
            val tot = t + 2000
            val speech = ArrayList<LongArray>()
            for (w in ws) { val p = speech.lastOrNull(); if (p != null && w.first - p[1] < 50) p[1] = w.second else speech += longArrayOf(w.first, w.second) }
            for (s in speech) {
                s[0] += if (rnd() < 0.15) 200L + ri(250) else ri(400) - 200L
                s[1] += ri(400) - 200L + if (rnd() < 0.25) ri(1000) else 0
            }
            val db = FloatArray((tot / 20).toInt() + 1) { i -> if (speech.any { i * 20L >= it[0] && i * 20L < it[1] }) -20f else -60f }
            val sentences = SubtitleEngine.sentences(ws, if (rnd() < 0.85) db else null, tot)
            val perLine = pick(listOf(0, 0, 0, 1, 3, 5))
            // (A video long enough for every line: what is past its end is not exported.)
            fun model() = EditModel(LongArray(300) { it * 333_333L }, IntArray(0), FloatArray(600), 16f / 9f, emptyMap(), 30f, emptyList()).also { m ->
                m.setSentences(sentences.map { NewCue(it.startMs, it.endMs, it.text, "", "he", it.words) })
                if (perLine > 0) m.regroup(SplitRule(words = perLine))
            }
            val base = model()
            val words = base.words
            val made = base.cues.map { Line(it.srcText, it.wi!!.toList(), it.startMs, it.endMs) }
            fun first(c: Line) = words[c.wi.first()].t.startMs
            fun last(c: Line) = c.wi.maxOf { words[it].t.endMs }
            val old = made.mapIndexed { i, c ->
                val next = made.getOrNull(i + 1)?.let { first(it) }
                val e = maxOf(if (next != null && next - last(c) < 1000) next else last(c) + 500, first(c) + if (next == null) 200 else 800)
                Line(c.text, c.wi, first(c), if (next == null) e else maxOf(min(e, next), first(c)))
            }
            // What the user does, the same on both.
            val d = ri(made.size)
            val gone = sortedSetOf(d)
            if (rnd() < 0.2 && d > 0) gone += d - 1
            if (rnd() < 0.2 && d + 1 < made.size) gone += d + 1
            val wiD = made[d].wi
            val at0 = if (rnd() < 0.6) (if (rnd() < 0.5) 0 else wiD.size - 1) else ri(wiD.size)
            val bw = wiD[at0]
            val b = setOf(bw)
            val plain = words[bw].text.trimEnd('.')
            val typed = pick(listOf(plain, plain + "iel", plain.take(3) + "x", "D-man", "דניאל", "Bob", "the-boss"))
            val spoken = gone.flatMap { made[it].wi }
            fun mid(k: Int) = (words[k].t.startMs + words[k].t.endMs) / 2
            fun text(list: List<Int>) = list.joinToString(" ") { if (it == bw) typed else words[it].text }
            val where = ri(3)
            val off = ri(1100) - 600L
            val frac = rnd()
            val lines = 1 + ri(4)
            val gap = ri(1600).toLong()
            val atEnd = rnd() < 0.8
            val wordStart = words[wiD.first()].t.startMs
            val span = words[wiD.last()].t.endMs - wordStart
            val at = when (where) { 0 -> -1L; 1 -> maxOf(0, wordStart + off); else -> wordStart + (frac * span).toLong() }

            fun play(useOld: Boolean): Pair<Map<String, Seen>, List<Pair<List<String>, Boolean>>> {
                val from = if (useOld) old else made
                val out = LinkedHashMap<String, Seen>()
                // One scene: the kept lines, with lines made or edited by [act]; the lines it returns are judged.
                fun scene(act: (Scene) -> List<Pair<String, Pair<Int, Int>>>) {
                    val s = playScene(useOld)
                    for ((kind, ref) in act(s)) {
                        val (id, pos) = ref
                        val j = s.judge()
                        val line = j.getValue(id)
                        out[kind] = Seen(line.third, line.first.getOrNull(pos)?.contains("****") == true, line.second, j.values.any { it.second })
                    }
                }
                val untouched = playScene(useOld).judge().values.map { it.first to it.second }
                val kept = from.indices.filter { it !in gone }
                for ((kind, k) in listOf("editPrev" to kept.lastOrNull { it < d }, "editNext" to kept.firstOrNull { it > d })) {
                    if (k == null) continue
                    scene { s ->
                        val id = s.idOf(k)
                        val tk = Subtitles.words(from[k].text).toMutableList()
                        val pos = if ((kind == "editPrev") == atEnd) tk.size else 0
                        tk.add(pos, typed)
                        s.type(id, tk.joinToString(" "))
                        listOf(kind to (id to pos))
                    }
                }
                val start = if (at < 0) from[d].start else at
                // The deleted lines typed again: as one line, as several, as several short ones (an edge dragged in).
                for ((kind, n, len) in listOf(Triple("one", 1, 2500L), Triple("many", lines + 1, 2500L), Triple("short", 8, 600L + (frac * 1000).toLong()))) {
                    scene { s ->
                        var time = start
                        val saidSoFar = HashSet<Int>()
                        val found = ArrayList<Pair<String, Pair<Int, Int>>>()
                        for (i in 0 until n) {
                            val id = s.add(time, len, tot)
                            if (id < 0) break
                            val list = spoken.filter { it !in saidSoFar && mid(it) >= time && mid(it) < time + len }
                            saidSoFar += list
                            time = s.endOf(id)
                            if (list.isEmpty()) continue
                            s.type(id, text(list))
                            if (bw in list) found += kind to (id to list.indexOf(bw))
                        }
                        found
                    }
                }
                // The word typed into a new line before the deleted words, inside them, or after them.
                for ((kind, time) in listOf("before" to wordStart - 1200 - gap, "inside" to wordStart + (frac * span).toLong(), "after" to words[wiD.last()].t.endMs + gap)) {
                    scene { s ->
                        val from0 = maxOf(0, time)
                        val id = s.add(from0, 2500, tot)
                        if (id < 0) return@scene emptyList()
                        val list = spoken.filter { mid(it) >= from0 && mid(it) < from0 + 2000 }.toMutableList()
                        if (bw !in list) list += bw
                        s.type(id, text(list))
                        listOf(kind to (id to list.indexOf(bw)))
                    }
                }
                return out to untouched
            }
            // The two sides: the model as it is, or the old rule played by hand on the same words.
            playScene = { useOld ->
                if (!useOld) {
                    val m = model()
                    val ids = m.cues.map { it.id }
                    m.toggleBleep(ids[d], at0)
                    for (i in gone) m.deleteCue(ids[i])
                    object : Scene {
                        override fun idOf(k: Int) = ids[k]
                        override fun type(id: Int, text: String) { m.editCueTexts(id, text, "") }
                        override fun add(at: Long, len: Long, tot: Long): Int {
                            if (m.cues.any { at >= it.startMs && at < it.endMs }) return -1
                            val id = m.addCueInGap(at, tot)
                            if (id >= 0 && m.cue(id)!!.endMs > at + len) { m.beginGesture(); m.setCueEdge(id, false, at + len) }
                            return id
                        }
                        override fun endOf(id: Int) = m.cue(id)!!.endMs
                        override fun judge(): Map<Int, Triple<List<String>, Boolean, String>> {
                            val warned = m.maskWarned().map { it.id }.toSet()
                            val written = m.exportCues(true).associate { it.id to it.he }
                            return m.cues.sortedBy { it.startMs }.associate { c -> c.id to Triple(Subtitles.words(written.getValue(c.id)), c.id in warned, c.srcText) }
                        }
                    }
                } else {
                    val cs = LinkedHashMap<Int, Line>()
                    old.forEachIndexed { i, c -> if (i !in gone) cs[i] = c }
                    var next = 100000
                    object : Scene {
                        override fun idOf(k: Int) = k
                        override fun type(id: Int, text: String) { val c = cs.getValue(id); cs[id] = Line(text, c.wi, c.start, c.end) }
                        override fun add(at: Long, len: Long, tot: Long): Int {
                            if (cs.values.any { at >= it.start && at < it.end }) return -1
                            val after = cs.values.filter { it.start >= at }.minOfOrNull { it.start } ?: tot
                            val whole = min(after, at + 2500)
                            if (whole - at < 400) return -1
                            val wi = Align.unownedIn(cs.values.flatMapTo(HashSet()) { it.wi }, words, at, whole)
                            // (As an edge dragged in: the words stay.)
                            cs[next] = Line("", wi, at, min(whole, at + len))
                            return next++
                        }
                        override fun endOf(id: Int) = cs.getValue(id).end
                        override fun judge(): Map<Int, Triple<List<String>, Boolean, String>> {
                            val owned = cs.values.flatMapTo(HashSet()) { it.wi }
                            val orphans = b.filter { it !in owned }
                            val said = Align.saidOf(words, b)
                            return cs.entries.sortedBy { it.value.start }.associate { (id, c) ->
                                val r = Align.analyseBoth(c.text, c.wi, c.start, c.end, words, b, orphans, said)
                                id to Triple(Subtitles.words(Align.maskText(c.text, r.masked)), r.warn, c.text)
                            }
                        }
                    }
                }
            }
            val now = play(false)
            val was = play(true)
            for ((kind, z) in was.first) {
                val a = now.first[kind] ?: continue
                // A line's words depend on its time: only the same typed text is the same action.
                if (a.said != z.said) continue
                judged++
                if ((z.mask || z.warn) && !a.mask && !a.any) lost += "$no:$kind '${a.said}'"
                if ((z.mask || z.warn) && !a.mask && !a.warn) ownLine += "$no:$kind '${a.said}'"
            }
            now.second.forEachIndexed { i, (toks, warn) ->
                val (wasToks, wasWarn) = was.second[i]
                if (warn) warnsNew++
                if (wasWarn) warnsOld++
                wasToks.forEachIndexed { p, x -> if ("****" in x && toks.getOrNull(p)?.contains("****") != true) untouchedLost += "$no:$i.$p" }
            }
        }
        val seen = "judged $judged, lost ${lost.size} ${lost.take(8)}, own line ${ownLine.size} ${ownLine.take(8)}, untouched lost ${untouchedLost.size}, warnings $warnsNew / $warnsOld"
        println("against the old rule: $seen")
        assertTrue(seen, judged > 8000)
        assertEquals(seen, 0, lost.size)
        assertEquals(seen, 0, ownLine.size)
        assertEquals(seen, 0, untouchedLost.size)
        assertTrue(seen, warnsNew <= warnsOld)
    }

    /** One side of the comparison above: the lines left after the deletion, and what the user can do to them. */
    private interface Scene {
        fun idOf(k: Int): Int
        fun type(id: Int, text: String)
        /** A new line at [at], at most [len] long; -1 when there is no room. */
        fun add(at: Long, len: Long, tot: Long): Int
        fun endOf(id: Int): Long
        /** Each line's shown words, whether it warns, and its text. */
        fun judge(): Map<Int, Triple<List<String>, Boolean, String>>
    }
}
