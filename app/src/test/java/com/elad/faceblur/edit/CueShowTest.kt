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

    // ---- a line typed or retimed by hand, over a bleeped word as it is on screen (the web's subtiming.cjs)

    /** A 6 s video: "אחת" (1 s), [mid] in the middle, "שלוש" (5 s); [mid]'s word at [bleep] is bleeped and its subtitle deleted. */
    private fun deleted(mid: List<Pair<String, Long>>, bleep: Int = 0): EditModel {
        val m = EditModel(LongArray(180) { it * 33_333L }, IntArray(0), FloatArray(360), 16f / 9f, emptyMap(), 30f, emptyList())
        fun line(text: String, at: Long) = NewCue(at, at + 400, text, "", "he", listOf(TimedWord(at, at + 300)))
        m.setSentences(listOf(line("אחת", 500)) + mid.map { line(it.first, it.second) } + line("שלוש", 5500))
        val c = m.cues.sortedBy { it.startMs }[1 + bleep]
        assertTrue(m.toggleBleep(c.id, 0))
        m.deleteCue(c.id)
        return m
    }

    private val shifts = (-1000..1000 step 100).flatMap { s -> listOf(false, true).map { SubTiming(s, it) } }

    /** As the editor's "add a subtitle here", with the playhead at [atMs]. */
    private fun EditModel.addHere(atMs: Long, text: String): Int {
        val id = addCueInGap(storedMs(atMs), maxOf(6000L, storedMs(6000, end = true)))
        if (id >= 0) editCueTexts(id, text, "")
        return id
    }

    private fun EditModel.hidden(id: Int): Boolean = maskWarned().any { it.id == id } || bleepedWords(cues.first { it.id == id }).isNotEmpty()

    @Test
    fun aTypedLineOverABleepedWordIsHiddenOrWarnedAtAnyShift() {
        for (made in shifts) for ((word, text, mid) in listOf(
            Triple(2500L, "קאן", listOf("כהן" to 2500L)),
            Triple(3900L, "קאן", listOf("כהן" to 3900L)),
            Triple(2500L, "כהן", listOf("כהן" to 2500L, "כהן" to 4700L)),
        )) {
            val m = deleted(mid)
            m.timing = made
            val id = m.addHere(2500, text)
            val why = "word at $word, typed $text at $made"
            assertTrue("no line: $why", id >= 0)
            for (t in shifts + SubTiming()) {
                m.timing = t
                assertTrue("readable with no warning, $why, then $t", m.hidden(id))
            }
        }
    }

    @Test
    fun startHereBackOverABleepedWordIsWarnedAtAnyShift() {
        for (t in shifts) {
            val m = deleted(listOf("כהן" to 2500L))
            m.timing = t
            val id = m.addHere(4000, "קאן")
            m.setCueEdge(id, true, m.storedMs(2400))
            assertTrue("start here at $t", m.hidden(id))
        }
    }

    @Test
    fun theTimingDecidesNothingUntilItWasUsed() {
        val m = deleted(listOf("כהן" to 2500L))
        val id = m.addHere(3200, "קאן")
        assertTrue(!m.hidden(id))
        m.timing = SubTiming(-500)
        assertTrue(m.hidden(id))
        m.timing = SubTiming()
        assertTrue(m.hidden(id))
        // The recognized lines are not typed into: no new warning.
        assertEquals(listOf(id), m.maskWarned().map { it.id })
    }

    @Test
    fun aLineMadeOrRetimedByHandStaysInTheVideoAtAnyShift() {
        for (shift in listOf(-1000, -500, 0, 500, 1000)) for (at in listOf(0L, 200L, 5400L, 5500L)) {
            val m = model()
            for (c in m.cues.toList()) m.deleteCue(c.id)
            m.timing = SubTiming(shift)
            val id = m.addHere(at, "טקסט")
            assertTrue("no line at $at, shift $shift", id >= 0)
            fun check() {
                val c = m.cues.first { it.id == id }
                val stored = c.startMs to c.endMs
                for (other in listOf(-1000, 0, 1000)) {
                    m.timing = SubTiming(other)
                    val s = m.shown(c)
                    assertTrue("gone at $other (made at $at, shift $shift): $stored -> $s", s.endMs > s.startMs && s.startMs < 6000)
                }
                m.timing = SubTiming(shift)
            }
            check()
            for (start in listOf(true, false)) {
                m.setCueEdge(id, start, m.storedMs(5999, end = !start))
                check()
            }
            // The end can be dragged to the video's end (5999 ms here: the last frame and one more) as it is shown.
            if (shift <= 0) assertTrue(m.shown(m.cues.first { it.id == id }).endMs in 5999L..6000L)
            m.setCueEdge(id, false, m.storedMs(0, end = true))
            check()
        }
    }

    // ---- a respelling typed into a line added over the bleeped word is masked, at any shift it was added at (the web's subtiming.cjs)

    private fun addedOverIt(made: SubTiming, text: String): Pair<EditModel, Int> {
        val m = deleted(listOf("כהן" to 4000L))
        m.timing = made
        val id = m.addHere(4000, text)
        assertTrue("no line at $made", id >= 0)
        return m to id
    }

    /** The first token of [id] (the respelled word) is masked. */
    private fun EditModel.masked(id: Int) = 0 in bleepedWords(cues.first { it.id == id })

    @Test
    fun aRespellingTypedOverTheBleepedWordIsMaskedAtAnyShift() {
        for (text in listOf("קאן", "כהן", "כאהן")) for (shift in listOf(-1000, -500, -300, 0, 500, 700, 1000)) for (noGaps in listOf(false, true)) {
            val (m, id) = addedOverIt(SubTiming(shift, noGaps), text)
            val why = "$text added at $shift, no gaps $noGaps"
            assertTrue(why, m.masked(id))
            for (later in shifts + SubTiming()) {
                m.timing = later
                assertTrue("$why, then $later", m.masked(id))
            }
            // Saved and opened again (with the timing taken off).
            val f = File.createTempFile("edits", ".bin").also { it.deleteOnExit() }
            com.elad.faceblur.project.ProjectStore.writeEdits(f, m.exportState())
            val again = EditModel(LongArray(180) { it * 33_333L }, IntArray(0), FloatArray(360), 16f / 9f, emptyMap(), 30f, emptyList())
            again.restore(com.elad.faceblur.project.ProjectStore.readEdits(f))
            assertTrue("$why, reopened", again.masked(id))
            // Retimed, and joined with the next one.
            m.setCueEdge(id, true, m.storedMs(3000))
            assertTrue("$why, retimed", m.masked(id))
            assertTrue(m.mergeWithNext(id))
            assertTrue("$why, joined", m.masked(id))
            assertTrue(m.undo())
            assertTrue("$why, undone", m.masked(id))
        }
    }

    @Test
    fun aSplitOfATypedLineKeepsItsRespellingMasked() {
        for (shift in listOf(-500, 0, 700)) {
            val (m, id) = addedOverIt(SubTiming(shift), "קאן טוב")
            val before = m.masked(id)
            m.splitCueAtWord(id, 1)
            if (before) assertTrue("split at $shift", m.masked(id))
        }
    }

    @Test
    fun aLineAddedAwayFromAnyBleepKeepsItsWordTimesAndShows() {
        for (t in shifts + SubTiming()) {
            val m = model()
            m.timing = t
            val id = m.addHere(2500, "שלום לכולם")
            assertTrue("no line at $t", id >= 0)
            // The highlight is timed by the words the line holds: none here, as with no shift.
            assertTrue("words held at $t: ${m.cues.first { it.id == id }.wi}", m.cues.first { it.id == id }.wi.isNullOrEmpty())
            assertTrue("masked at $t", !m.hidden(id))
        }
    }
}
