package com.elad.faceblur.edit

import com.elad.faceblur.subs.SubLang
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
            assertEquals(c.getString("name"), listOf(c.getLong("point"), c.getLong("stored"), c.getLong("storedEnd")), listOf(show.point(t), show.stored(t), show.stored(t, end = true)))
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
    private fun EditModel.beeps() = bleeps.map { it.toList() }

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
}
