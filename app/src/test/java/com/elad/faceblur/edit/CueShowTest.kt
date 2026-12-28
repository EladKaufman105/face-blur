package com.elad.faceblur.edit

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * When subtitles show: the shift of all of them and "no gaps" (the vectors the web's subtiming.cjs reads too). Display only: the stored
 * times, the bleeps and what is masked are the same whatever the setting.
 */
class CueShowTest {
    private fun vectors(): JSONObject {
        var d: File? = File("").absoluteFile
        while (d != null) {
            val f = File(d, "shared/vectors/subs/timing.json")
            if (f.exists()) return JSONObject(f.readText())
            d = d.parentFile
        }
        error("timing.json not found")
    }

    private fun <T> JSONArray.map(f: (Int) -> T) = (0 until length()).map(f)
    private fun JSONArray.longs() = map { getLong(it) }
    private fun cutsOf(c: JSONObject) = c.getJSONArray("cuts").let { a -> a.map { a.getJSONArray(it).longs().toLongArray() } }

    @Test
    fun theSharedVectorsGiveTheSameTimesAsTheWeb() {
        val v = vectors()
        val cases = v.getJSONArray("cases")
        assertTrue(cases.length() >= 16)
        for (c in cases.map { cases.getJSONObject(it) }) {
            val show = CueShow(cutsOf(c), SubTiming(c.getInt("shift"), c.getBoolean("noGaps")), c.getLong("videoEnd"))
            val cues = c.getJSONArray("cues")
            val got = show.times(cues.map { cues.getJSONArray(it).let { x -> x.getLong(0) to x.getLong(1) } })
            val out = c.getJSONArray("out")
            assertEquals(c.getString("name"), out.map { out.getJSONArray(it).longs() }, got.map { listOf(it.startMs, it.endMs, it.sayEndMs) })
        }
        val points = v.getJSONArray("points")
        for (c in points.map { points.getJSONObject(it) }) {
            val show = CueShow(cutsOf(c), SubTiming(c.getInt("shift")), 10_000)
            val t = c.getLong("t")
            assertEquals(c.getString("name"), listOf(c.getLong("point"), c.getLong("stored")), listOf(show.point(t), show.stored(t)))
        }
        val words = v.getJSONArray("words")
        for (c in words.map { words.getJSONObject(it) }) {
            val s = c.getJSONArray("shown").longs()
            val times = c.getJSONArray("times").longs()
            val got = CueShow(emptyList(), SubTiming(c.getInt("shift")), 10_000).words(LongArray(times.size) { times[it] * 1000 }, ShownCue(s[0], s[1], s[2]))
            assertEquals(c.getString("name"), c.getJSONArray("out").longs(), got.map { it / 1000 })
        }
    }

    @Test
    fun aShiftStaysInRangeAndOnItsSteps() {
        assertEquals(listOf(50, -100, 1000, -1000, 0), listOf(74f, -76f, 3000f, -3000f, -10f).map { SubTiming.snapShift(it) })
    }

    /** A recognized line, a typed one (its words go by its time) and one after, with a bleeped word in each of the first two. */
    private fun model(): EditModel {
        val m = EditModel(LongArray(180) { it * 33_333L }, IntArray(0), FloatArray(360), 16f / 9f, emptyMap(), 30f, emptyList())
        m.setSentences(
            listOf(
                NewCue(900, 1900, "אחת סוד", "", "he", listOf(TimedWord(1000, 1400), TimedWord(1500, 1900))),
                NewCue(3900, 4900, "שלוש אבג", "", "he", listOf(TimedWord(4000, 4400), TimedWord(4500, 4900))),
                NewCue(5000, 5600, "סוף", "", "he", listOf(TimedWord(5100, 5500))),
            ),
        )
        assertTrue(m.toggleBleep(m.cues[0].id, 1))
        assertTrue(m.toggleBleep(m.cues[1].id, 1))
        // Its text typed again: the words are not the recognized ones any more.
        m.editCueTexts(m.cues[1].id, "משהו אחר אבג כאן", "")
        return m
    }

    private fun EditModel.stored() = cues.map { Triple(it.startMs, it.endMs, it.he) }
    private fun EditModel.beeps() = bleeps.toList()

    @Test
    fun theSettingsChangeOnlyWhenSubtitlesShow() {
        val m = model()
        val stored = m.stored()
        val beeps = m.beeps()
        val text = m.exportCues(true).map { it.he }
        val warned = m.maskWarned().map { it.id }
        assertTrue(text.any { "****" in it })
        for (shift in -1000..1000 step 50) for (noGaps in listOf(false, true)) {
            m.timing = SubTiming(shift, noGaps)
            val why = "shift $shift, no gaps $noGaps"
            assertEquals(why, text, m.exportCues(true).map { it.he })
            assertEquals(why, warned, m.maskWarned().map { it.id })
            assertEquals(why, stored, m.stored())
            assertEquals(why, beeps, m.beeps())
        }
    }

    @Test
    fun theExportAndTheSrtHaveTheShownTimes() {
        val m = model()
        m.timing = SubTiming(300)
        assertEquals(listOf(1200L to 2200L, 4200L to 5200L, 5300L to 5900L), m.srtCues(true).map { it.startMs to it.endMs })
        // The same through the lists' and the preview's way.
        assertEquals(m.srtCues(true).map { it.startMs to it.endMs }, m.cues.sortedBy { it.startMs }.map { m.shown(it).let { s -> s.startMs to s.endMs } })
        m.timing = SubTiming(noGaps = true)
        // 1900 -> 3900 is a silence; 4900 -> 5000 is not.
        assertEquals(listOf(900L to 1900L, 3900L to 5000L, 5000L to 5600L), m.srtCues(true).map { it.startMs to it.endMs })
        assertEquals(m.cues[1].id, m.shownCueAt(4950)?.id)
        m.timing = SubTiming()
        assertEquals(null, m.shownCueAt(4950))
    }

    @Test
    fun aSubtitlesWordsMoveWithItAndSpreadOnlyOverItsSpeech() {
        val m = model()
        val c = m.cues.first { it.he == "אחת סוד" }
        val before = m.shownWordStartsUs(c)!!.toList()
        m.timing = SubTiming(200)
        assertEquals(before.map { it + 200_000 }, m.shownWordStartsUs(c)!!.toList())
        m.timing = SubTiming(noGaps = true)
        val last = m.exportCues(true)[1]
        // Held until the next one; the effects still spread its words up to where it would have left.
        assertEquals(5000L, last.endMs)
        assertEquals(4900L, last.shownAs?.sayEndMs)
        // The block the preview and the export draw.
        assertTrue(m.shownBlockTimes(c, SubLang.ORIGINAL, false).isNotEmpty())
    }

    // ---- times are set by hand only with no shift (the web's handTimesAllowed)

    private fun EditModel.lines() = cues.map { listOf(it.id, it.startMs, it.endMs, it.he, it.wi) }

    @Test
    fun handTimesChangeNothingWhileShifted() {
        for (shift in listOf(-1000, -50, 50, 1000)) for (noGaps in listOf(false, true)) {
            val m = model()
            val id = m.cues.first().id
            val beforeTyping = m.lines()
            m.editCueTexts(id, "טקסט אחר", "")
            val before = m.lines()
            m.timing = SubTiming(shift, noGaps)
            val why = "shift $shift, no gaps $noGaps"
            assertTrue(why, m.handTimesLocked)
            assertEquals(why, -1, m.addCueInGap(2500, 6000))
            assertEquals(why, -1, m.addCue(2500, 6000))
            m.setCueEdge(id, true, 500)
            m.setCueEdge(id, false, 3000)
            assertEquals(why, before, m.lines())
            // No undo step either: the next undo is the typing's.
            assertTrue(why, m.undo())
            assertEquals(why, beforeTyping, m.lines())
            // With no shift they work, "no gaps" or not.
            m.timing = SubTiming(0, noGaps)
            assertTrue(why, m.addCueInGap(2500, 6000) >= 0)
            m.setCueEdge(id, false, 3000)
            // (The line added at 2500 is the neighbour: the end stops there.)
            assertEquals(why, 2500L, m.cues.first { it.id == id }.endMs)
        }
    }

    // ---- random editing: the same sequence with the settings changed anywhere in it and with none. Times are set by hand only with no
    // shift; typing, split (at a word or at the playhead), join, delete, bleep and the settings at any time. The stored lines, the bleeps,
    // the masked text and the warnings never differ, nor what is written at any value of the settings (the web's subtiming.cjs).

    @Test
    fun randomEditingIsTheSameWithAndWithoutTheSettings() {
        val names = listOf("כהן", "לוי", "דוד", "שרה", "מלך", "גדול", "בית", "ספר")
        var seed = 7L
        fun ri(n: Int): Int { seed = seed * 48271 % 2147483647; return (seed % n).toInt() }
        var hand = 0
        var refused = 0
        var playhead = 0
        var masked = 0
        for (run in 0 until 300) {
            var t = 300L + ri(1000)
            val said = List(3 + ri(5)) { val len = 150L + ri(500); Triple(names[ri(names.size)], t, t + len).also { t += len + 50 + ri(1500) } }
            fun sentences() = said.map { (text, a, b) -> NewCue(maxOf(0L, a - 100), b, text, "", "he", listOf(TimedWord(a, b))) }
            fun project() = EditModel(LongArray(600) { it * 33_333L }, IntArray(0), FloatArray(1200), 16f / 9f, emptyMap(), 30f, emptyList()).also { it.setSentences(sentences()) }
            // p: with the settings; r: the same edits with none.
            val p = project()
            val r = project()
            val bleeped = ri(said.size)
            p.toggleBleepWord(bleeped)
            r.toggleBleepWord(bleeped)
            val log = mutableListOf<String>()
            for (step in 0 until 5 + ri(12)) {
                val op = ri(16)
                val at = ri(t.toInt() + 2000).toLong()
                val i = if (p.cues.isEmpty()) -1 else ri(p.cues.size)
                val id = if (i < 0) -1 else p.cues[i].id
                log += "$op at $at on $id (shift ${p.timing.shiftMs})"
                when {
                    op == 0 || op >= 14 -> p.timing = p.timing.copy(shiftMs = if (ri(3) == 0) 0 else (ri(41) - 20) * 50)
                    op == 1 -> p.timing = p.timing.copy(noGaps = !p.timing.noGaps)
                    op == 2 -> { val k = ri(said.size); p.toggleBleepWord(k); r.toggleBleepWord(k) }
                    op == 3 || op == 4 -> {
                        val got = p.addCueInGap(at, 20_000)
                        if (p.handTimesLocked) { refused++; assertEquals(-1, got) } else { hand++; assertEquals(got, r.addCueInGap(at, 20_000)) }
                    }
                    i < 0 -> {}
                    op == 5 || op == 6 -> {
                        val start = ri(2) == 0
                        val to = maxOf(0L, (if (start) p.cues[i].startMs else p.cues[i].endMs) + ri(2000) - 1200)
                        if (p.handTimesLocked) {
                            refused++
                            p.setCueEdge(id, start, to)
                        } else {
                            hand++
                            for (m in listOf(p, r)) { m.beginGesture(); m.setCueEdge(id, start, to) }
                        }
                    }
                    op == 7 || op == 8 -> {
                        val text = List(1 + ri(2)) { if (ri(10) < 7) said[ri(said.size)].first else "קאן" }.joinToString(" ")
                        for (m in listOf(p, r)) m.editCueTexts(id, text, "")
                    }
                    op == 9 -> for (m in listOf(p, r)) m.deleteCue(id)
                    op == 10 -> assertEquals(p.splitCueAtWord(id, 1), r.splitCueAtWord(id, 1))
                    op == 11 || op == 12 -> {
                        // The playhead inside the line: the same place in it, on screen with the settings and as stored without.
                        val c = p.cues[i]
                        val place = c.startMs + ri(maxOf(1L, c.endMs - c.startMs).toInt())
                        if (place + p.timing.shiftMs >= 0) {
                            playhead++
                            val shown = CueShow(emptyList(), p.timing, 20_000).point(place)
                            assertEquals(p.splitCueAtTime(id, p.storedMs(shown)), r.splitCueAtTime(id, place))
                        }
                    }
                    else -> assertEquals(p.mergeWithNext(id), r.mergeWithNext(id))
                }
                val why = "run $run: $said $log"
                assertEquals(why, r.lines(), p.lines())
                assertEquals(why, r.bleeps.toMap(), p.bleeps.toMap())
                assertEquals(why, r.maskWarned().map { it.id }, p.maskWarned().map { it.id })
                assertEquals(why, r.exportCues(true).map { it.he }, p.exportCues(true).map { it.he })
            }
            // At every value of both settings, typed and hand-made lines included.
            val written = r.exportCues(true).map { it.he }
            if (written.any { "****" in it }) masked++
            val warned = r.maskWarned().map { it.id }
            for (shift in -1000..1000 step (if (run % 4 == 0) 50 else 250)) for (noGaps in listOf(false, true)) {
                p.timing = SubTiming(shift, noGaps)
                assertEquals("run $run at $shift, $noGaps: $log", written, p.exportCues(true).map { it.he })
                assertEquals("run $run at $shift, $noGaps: $log", warned, p.maskWarned().map { it.id })
            }
        }
        assertTrue("did not test much: $hand $refused $playhead $masked", hand > 200 && refused > 100 && playhead > 100 && masked > 50)
    }
}
