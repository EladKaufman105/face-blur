package com.elad.faceblur.project

import com.elad.faceblur.analysis.Box
import com.elad.faceblur.edit.Cue
import com.elad.faceblur.edit.EditState
import com.elad.faceblur.edit.EditTrack
import com.elad.faceblur.edit.TimedWord
import com.elad.faceblur.subs.SpokenWord
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.TreeMap
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EditsRoundTripTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun track(id: Int, off: Boolean) =
        EditTrack(id, id == 2, TreeMap(mapOf(3 to Box(0.5f, 0.5f, 0.1f, 0.1f))), 3, 9, 1.5f, TreeMap(), off)

    private fun state(vararg off: Boolean) = EditState(
        off.mapIndexed { i, o -> track(i + 1, o) },
        listOf(Cue(1, 100, 900, "שלום", "")), listOf(longArrayOf(200, 300)), 10, 5, emptyList(), listOf(longArrayOf(500, 600)),
    )

    @Test
    fun offBlursAreSavedAndReadBack() {
        val f = File(tmp.root, "edits.bin")
        ProjectStore.writeEdits(f, state(true, false, true))
        val back = ProjectStore.readEdits(f)
        assertEquals(listOf(true, false, true), back.tracks.map { it.off })
        assertEquals(1.5f, back.tracks[0].scale)
        assertEquals("שלום", back.cues[0].he)
        assertEquals(200L, back.bleeps[0][0])
        assertEquals(600L, back.removed[0][1])
    }

    @Test
    fun editedBlursAreSavedAndReadBack() {
        val f = File(tmp.root, "edits.bin")
        val st = state(false, false, false)
        st.tracks[1].edited = true
        ProjectStore.writeEdits(f, st)
        assertEquals(listOf(false, true, false), ProjectStore.readEdits(f).tracks.map { it.edited })
    }

    @Test
    fun aFileWithoutTheEditedListReadsAsNoBlurEdited() {
        val f = File(tmp.root, "edits.bin")
        ProjectStore.writeEdits(f, state(false, false))
        // Made into what an app from before the list wrote: the same version 5, without the trailing list (its count, 4 bytes, as none were edited)
        // and without the mended-words trailer and the DTW section after it (each a marker and an empty count, 8 bytes).
        val raw = GZIPInputStream(f.inputStream()).use { it.readBytes() }
        assertEquals(5, raw[3].toInt())
        val old = raw.copyOf(raw.size - 4 - MENDED_TRAILER_EMPTY - DTW_TRAILER_EMPTY)
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(old) }
        f.writeBytes(out.toByteArray())
        val back = ProjectStore.readEdits(f)
        assertEquals(2, back.tracks.size)
        assertTrue(back.tracks.none { it.edited })
    }

    @Test
    fun theEditedListIsTrailingDataANewAppWritesAtTheEndOfVersion5() {
        val f = File(tmp.root, "edits.bin")
        val st = state(false, false)
        st.tracks[0].edited = true
        ProjectStore.writeEdits(f, st)
        val raw = GZIPInputStream(f.inputStream()).use { it.readBytes() }
        assertEquals(5, raw[3].toInt())
        // Its count (4 bytes) and one id (4 bytes), then only the mended-words trailer (marker and an empty count): the part an older reader never reaches.
        val tail = java.nio.ByteBuffer.wrap(raw, raw.size - 8 - MENDED_TRAILER_EMPTY - DTW_TRAILER_EMPTY, 8 + MENDED_TRAILER_EMPTY + DTW_TRAILER_EMPTY)
        assertEquals(1, tail.int)
        assertEquals(st.tracks[0].id, tail.int)
        tail.int // the mended-words marker
        assertEquals(0, tail.int)
        tail.int // the DTW section's marker
        assertEquals(0, tail.int)
        assertEquals(listOf(true, false), ProjectStore.readEdits(f).tracks.map { it.edited })
    }

    @Test
    fun aVersion3FileHasNoOffBlurs() {
        val f = File(tmp.root, "edits.bin")
        ProjectStore.writeEdits(f, state(false, false))
        // Made into what version 3 wrote: the version number 3, and no list of turned-off blurs at the end.
        val raw = GZIPInputStream(f.inputStream()).use { it.readBytes() }
        raw[3] = 3
        val v3 = raw.copyOf(raw.size - 4)
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(v3) }
        f.writeBytes(out.toByteArray())
        val back = ProjectStore.readEdits(f)
        assertEquals(2, back.tracks.size)
        assertTrue(back.tracks.none { it.off })
        assertFalse(back.tracks.any { it.off })
    }

    private fun dtwState(): EditState {
        val words = listOf(TimedWord(1000, 1300, 900, 1250, 950, 1300, 700, 1400, true), TimedWord(1400, 1700), TimedWord(1800, 2000, 1750, 2050, 1800, 2000, 1500, 2100))
        val c = Cue(1, 500, 3000, "a b c", "", 0, "a b c", words, 0)
        return EditState(listOf(track(1, false)), listOf(c, Cue(2, 3100, 3500, "d", "")), listOf(longArrayOf(700, 1400)), 10, 5, emptyList(), emptyList())
    }

    @Test
    fun theDtwStretchesOfWordsAreSavedAndReadBack() {
        val f = File(tmp.root, "edits.bin")
        ProjectStore.writeEdits(f, dtwState())
        val w = ProjectStore.readEdits(f).cues[0].words!!
        assertEquals(listOf(700L, -1L, 1500L), w.map { it.dtwStartMs })
        assertEquals(listOf(1400L, -1L, 2100L), w.map { it.dtwEndMs })
        assertEquals(listOf(true, false, false), w.map { it.dtwTrusted })
        // The mended times of the first section are kept beside them.
        assertEquals(listOf(900L, 1400L, 1750L), w.map { it.rawStartMs })
        assertEquals(1250L, w[0].rawEndMs)
        // A bleep over a word covers its DTW stretch, and a word without one its mended times as before.
        assertEquals(700L to 1400L, com.elad.faceblur.edit.Subtitles.bleepSpanMsOf(w[0]))
        assertEquals(1400L to 1700L, com.elad.faceblur.edit.Subtitles.bleepSpanMsOf(w[1]))
        assertEquals(null, ProjectStore.readEdits(f).cues[1].words)
    }

    @Test
    fun aFileFromBeforeTheDtwSectionLoadsWithoutDtwStretches() {
        val f = File(tmp.root, "edits.bin")
        ProjectStore.writeEdits(f, dtwState())
        // What the app wrote before the section: the file ends after the mended-words trailer. The section is marker, count 1, the cue id,
        // its word count, and 3 words of 2 longs and a flag.
        val raw = GZIPInputStream(f.inputStream()).use { it.readBytes() }
        val section = 4 + 4 + 4 + 4 + 3 * 17
        val old = raw.copyOf(raw.size - section)
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(old) }
        f.writeBytes(out.toByteArray())
        val w = ProjectStore.readEdits(f).cues[0].words!!
        assertTrue(w.all { it.dtwStartMs == -1L && it.dtwEndMs == -1L })
        assertEquals(listOf(900L, 1400L, 1750L), w.map { it.rawStartMs })
        assertEquals(1000L to 1300L, w[0].startMs to w[0].endMs)
    }

    @Test
    fun aDtwSectionThatEndsEarlyDoesNotStopTheProjectLoading() {
        val f = File(tmp.root, "edits.bin")
        ProjectStore.writeEdits(f, dtwState())
        val raw = GZIPInputStream(f.inputStream()).use { it.readBytes() }
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(raw.copyOf(raw.size - 20)) }
        f.writeBytes(out.toByteArray())
        val back = ProjectStore.readEdits(f)
        assertEquals(2, back.cues.size)
        assertEquals(1, back.bleeps.size)
        assertEquals(listOf(900L, 1400L, 1750L), back.cues[0].words!!.map { it.rawStartMs })
    }

    /** Two subtitles over three recognized words, the second one's own list left unset (an imported one). */
    private fun wordsState(): EditState {
        val ws = listOf(
            SpokenWord("a", TimedWord(0, 400)),
            SpokenWord("SECRET", TimedWord(1000, 1300, 900, 1250, 950, 1300, 700, 1400, true)),
            SpokenWord("c", TimedWord(2000, 2400)),
        )
        val c1 = Cue(1, 0, 2500, "a SECRET c", "", 1, "he").also { it.wi = listOf(0, 1, 2) }
        val c2 = Cue(2, 3000, 3500, "d", "")
        return EditState(listOf(track(1, false)), listOf(c1, c2), listOf(longArrayOf(700, 1400)), 10, 5, emptyList(), emptyList(), ws)
    }

    @Test
    fun theRecordingsWordsAndEachSubtitlesPlacesAreSavedAndReadBack() {
        val f = File(tmp.root, "edits.bin")
        ProjectStore.writeEdits(f, wordsState())
        val back = ProjectStore.readEdits(f)
        assertEquals(listOf("a", "SECRET", "c"), back.words!!.map { it.text })
        val t = back.words!![1].t
        assertEquals(listOf(1000L, 1300L, 900L, 1250L, 950L, 1300L, 700L, 1400L), listOf(t.startMs, t.endMs, t.rawStartMs, t.rawEndMs, t.fwdStartMs, t.fwdEndMs, t.dtwStartMs, t.dtwEndMs))
        assertTrue(t.dtwTrusted)
        assertEquals(listOf(0, 1, 2), back.cues[0].wi)
        assertEquals(null, back.cues[1].wi)
    }

    @Test
    fun aFileWithoutTheWordsSectionReadsWithNone() {
        val f = File(tmp.root, "edits.bin")
        ProjectStore.writeEdits(f, state(false))
        val back = ProjectStore.readEdits(f)
        assertEquals(null, back.words)
        assertEquals(null, back.cues[0].wi)
    }

    @Test
    fun aWordsSectionThatEndsEarlyReadsWithNoneAndTheProjectStillLoads() {
        val f = File(tmp.root, "edits.bin")
        ProjectStore.writeEdits(f, wordsState())
        val raw = GZIPInputStream(f.inputStream()).use { it.readBytes() }
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(raw.copyOf(raw.size - 20)) }
        f.writeBytes(out.toByteArray())
        val back = ProjectStore.readEdits(f)
        assertEquals(2, back.cues.size)
        assertEquals(null, back.words)
        assertEquals(null, back.cues[0].wi)
    }

    private companion object {
        /** The DTW section of a project with no DTW stretch: its marker (4 bytes) and a count of 0 (4 bytes). */
        const val DTW_TRAILER_EMPTY = 8

        /** The mended-words trailer of a project with no mended word: its marker (4 bytes) and a count of 0 (4 bytes). */
        const val MENDED_TRAILER_EMPTY = 8
        // (The people trailer and the separated pairs trailer, 8 bytes each when empty, come after it: the test cuts them and 4 bytes of this one.)
    }

    @Test
    fun peopleAreSavedAndReadBack() {
        val f = File(tmp.root, "edits.bin")
        val st = state(false, false, false)
        // (the words list, even an empty one, is what the section of people follows)
        val withPeople = EditState(st.tracks, st.cues, st.bleeps, st.nextId, st.nextCueId, emptyList(), st.removed, emptyList())
        withPeople.tracks[0].person = 1
        withPeople.tracks[2].person = 1
        ProjectStore.writeEdits(f, withPeople)
        val back = ProjectStore.readEdits(f)
        assertEquals(listOf(1, -1, 1), back.tracks.map { it.person })
        assertEquals(listOf(1, -3, 1), back.tracks.map { it.personKey })
        // A project saved without words has no section of people: every blur is its own.
        ProjectStore.writeEdits(f, EditState(st.tracks, st.cues, st.bleeps, st.nextId, st.nextCueId, emptyList(), st.removed, null))
        assertEquals(listOf(-1, -1, -1), ProjectStore.readEdits(f).tracks.map { it.person })
    }

    @Test
    fun pairsSeparatedByHandAreSavedAndReadBack() {
        val f = File(tmp.root, "edits.bin")
        val st = state(false, false, false)
        ProjectStore.writeEdits(f, EditState(st.tracks, st.cues, st.bleeps, st.nextId, st.nextCueId, emptyList(), st.removed, emptyList(), listOf(intArrayOf(1, 3), intArrayOf(2, 3))))
        val back = ProjectStore.readEdits(f)
        assertEquals(listOf(listOf(1, 3), listOf(2, 3)), back.apart.map { it.toList() })
        // A project without words has neither people nor pairs.
        ProjectStore.writeEdits(f, EditState(st.tracks, st.cues, st.bleeps, st.nextId, st.nextCueId, emptyList(), st.removed, null, listOf(intArrayOf(1, 3))))
        assertTrue(ProjectStore.readEdits(f).apart.isEmpty())
    }
}
