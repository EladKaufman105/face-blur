package com.elad.faceblur.edit

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * A seeded fuzz of the model's operations (edit a subtitle's text, regroup, split, merge, move an edge, replace all, delete and add,
 * undo, redo) on subtitles with bleeped words: a token that is a bleeped word (or a respelling of one) never shows in what the export
 * writes while no subtitle warns (the export asks first when one does). Complements the pure fuzz (AlignFuzzTest, the web's
 * cutfuzz.cjs).
 */
class AlignModelFuzzTest {
    var seed = 99L
    fun rnd(): Double { seed = (seed * 1664525L + 1013904223L) and 0xFFFFFFFFL; return seed.toDouble() / 4294967296.0 }
    fun <T> pick(a: List<T>): T = a[(rnd() * a.size).toInt()]
    fun ri(n: Int) = (rnd() * n).toInt()
    fun model(): EditModel { val n = 10; return EditModel(LongArray(n) { it * 333_333L }, IntArray(0), FloatArray(n * 2), 16f / 9f, emptyMap(), 30f, emptyList()) }

    val cons = "bdfgklmnprstvz"; val vow = "aeiou"
    val pool: List<String> = run {
        val out = LinkedHashSet<String>(); val pre = HashSet<String>()
        var s = 1L
        while (out.size < 60) {
            s = (s * 1103515245 + 12345) and 0x7fffffff
            val len = 4 + (s % 3).toInt()
            val sb = StringBuilder(); var x = s
            for (i in 0 until len) { sb.append(if (i % 2 == 0) cons[(x % cons.length).toInt()] else vow[(x % vow.length).toInt()]); x /= 7 }
            val w = sb.toString()
            if (w.take(3) in pre) continue
            pre += w.take(3); out += w
        }
        out.toList()
    }
    fun origin(tok: String): String? {
        val n = tok.lowercase().filter { it.isLetter() }
        if (n in pool) return n
        if (n.endsWith("y") && n.dropLast(1) in pool) return n.dropLast(1)
        if (n.length > 2 && n[1] == 'h' && (n[0] + n.substring(2)) in pool) return n[0] + n.substring(2)
        return null
    }
    fun respell(t: String, kind: String) = when (kind) {
        "near" -> t + "y"; "far" -> t.substring(0, 1) + "h" + t.substring(1); "case" -> t.uppercase(); "quote" -> "\"$t\","; else -> "$t,"
    }

    @Test
    fun noBleepedWordShowsWithNoWarningWhateverTheOperations() {
        // 11 seeds of 3000 runs take some ten seconds; the weekly and manual full builds set ALIGN_FUZZ_RUNS (see build.yml) for far more.
        val runs = System.getenv("ALIGN_FUZZ_RUNS")?.toIntOrNull() ?: 3000
        val stats = HashMap<String, Int>()
        var shown = 0
        val report = ArrayList<String>()
        // Several seeds: one lucky seed must not hide a leak.
        val seeds = listOf(99L, 7L, 1234L, 20261129L, 31L, 555L, 8080L, 424242L, 4242L, 90210L, 777L)
        for (sd in seeds) {
        seed = sd
        for (it in 0 until runs) {
            val m = model()
            val log = ArrayList<String>()
            var t = 0L
            var p = 0
            val sentences = (0 until 1 + ri(3)).map {
                val n = 3 + ri(4)
                val ws = (0 until n).map { pool[(p++) % pool.size] }
                val tws = ws.map { val a = t; t += 400; TimedWord(a, a + 400) }
                NewCue(tws.first().startMs, tws.last().endMs, ws.joinToString(" "), "", "he", tws)
            }
            m.setSentences(sentences)
            val wordIdx = m.words.withIndex().associate { (i, w) -> w.text to i }
            // bleep some
            for (c in m.cues.toList()) for (i in Subtitles.words(c.srcText).indices) if (rnd() < 0.3) m.toggleBleep(c.id, i)
            log += "init ${m.cues.map { it.srcText }} bleeped=${m.bleepedSet().map { m.words[it].text }}"
            var zq = 0
            for (op in 0 until 1 + ri(6)) {
                if (m.cues.isEmpty()) break
                val c = pick(m.cues.toList())
                when (pick(listOf("edit", "edit", "edit", "regroup", "split", "merge", "edge", "replace", "undo", "redo", "delAdd"))) {
                    "edit" -> {
                        val tk = Subtitles.words(c.srcText).toMutableList()
                        when (pick(listOf("ins", "del", "resp", "swap", "move", "insdel", "copy"))) {
                            "ins" -> tk.add(ri(tk.size + 1), "zq${zq++}")
                            "del" -> if (tk.size > 1) tk.removeAt(ri(tk.size))
                            "resp" -> if (tk.isNotEmpty()) { val i = ri(tk.size); tk[i] = respell(tk[i], pick(listOf("near", "far", "case", "quote", "punct"))) }
                            "swap" -> if (tk.size > 1) { val i = ri(tk.size - 1); val x = tk[i]; tk[i] = tk[i + 1]; tk[i + 1] = x }
                            "move" -> if (tk.size > 1) { val x = tk.removeAt(ri(tk.size)); tk.add(ri(tk.size + 1), x) }
                            // A word of another subtitle typed into this one (a bleeped name moved from the subtitle that had it).
                            "copy" -> { val from = Subtitles.words(pick(m.cues.toList()).srcText); if (from.isNotEmpty()) tk.add(ri(tk.size + 1), pick(from)) }
                            "insdel" -> if (tk.size > 1) { tk.removeAt(ri(tk.size)); tk.add(ri(tk.size + 1), "zq${zq++}") }
                        }
                        m.editCueTexts(c.id, tk.joinToString(" "), "")
                        log += "edit ${c.id} -> ${tk.joinToString(" ")}"
                    }
                    "regroup" -> { val r = pick(listOf(SplitRule(), SplitRule(words = 1), SplitRule(words = 2), SplitRule(words = 3), SplitRule(chars = 12))); m.regroup(r); log += "regroup $r" }
                    "split" -> { val n = Subtitles.words(c.srcText).size; if (n > 1) { val k = 1 + ri(n - 1); val r = m.splitCueAtWord(c.id, k); log += "split ${c.id}@$k -> $r" } }
                    "merge" -> { m.mergeWithNext(c.id); log += "merge ${c.id}" }
                    "edge" -> { val s = rnd() < 0.5; val ms = if (s) c.startMs + (ri(1600) - 800) else c.endMs + (ri(1600) - 800); m.beginGesture(); m.setCueEdge(c.id, s, ms.coerceAtLeast(0)); log += "edge ${c.id} start=$s $ms" }
                    "replace" -> { val tk = Subtitles.words(c.srcText); if (tk.isNotEmpty()) { val f = pick(tk).lowercase().filter { it.isLetter() }; if (f.length > 1) { val r = respell(f, pick(listOf("near", "far"))); m.replaceAll(f, r); log += "replaceAll $f -> $r" } } }
                    "undo" -> { m.undo(); log += "undo" }
                    "redo" -> { m.redo(); log += "redo" }
                    "delAdd" -> {
                        val a = c.startMs; val b = c.endMs; m.deleteCue(c.id)
                        // A subtitle made by hand where the old one was (its edge dragged over the stretch the words were said in), then typed.
                        val id = m.addCue(a, t)
                        m.beginGesture(); m.setCueEdge(id, false, b)
                        val nc = m.cue(id)!!
                        val typed = c.srcText
                        m.editCueTexts(id, typed, "")
                        log += "delete ${c.id}, add $id wi=${nc.wi} text=$typed"
                    }
                }
            }
            val bleeped = m.bleepedSet()
            val warned = m.maskWarned().map { it.id }.toSet()
            for (e in m.exportCues(true)) {
                for (tok in Subtitles.words(e.he)) {
                    if (tok.contains("****")) continue
                    val o = origin(tok) ?: continue
                    val k = wordIdx[o] ?: continue
                    if (k !in bleeped) continue
                    val kind = if (e.id in warned) "leak-own-warn" else if (warned.isNotEmpty()) "leak-other-warn" else "LEAK-NO-WARN"
                    stats[kind] = (stats[kind] ?: 0) + 1
                    if (kind != "leak-own-warn" && shown < 4) { shown++; report.add("$kind token=$tok cue=${e.id} '${e.he}' wi=${e.wi?.map { m.words[it].text }}\n  " + log.joinToString("\n  ") + "\n  final=" + m.exportCues(true).map { "${it.id}:'${it.he}'" } + " warned=$warned") }
                }
            }
        }
        }
        assertEquals("silent leaks, ${seeds.size} seeds of $runs runs: $stats\n" + report.joinToString("\n"), 0, stats["LEAK-NO-WARN"] ?: 0)
        // A bleeped word shown in a cue that does not warn while another cue does: the warning would point to the wrong subtitle.
        assertEquals("leaks in a subtitle that does not warn (another does), ${seeds.size} seeds of $runs runs: $stats\n" + report.joinToString("\n"), 0, stats["leak-other-warn"] ?: 0)
    }

}
