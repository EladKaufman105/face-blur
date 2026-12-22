package com.elad.faceblur.edit

import com.elad.faceblur.analysis.Box
import com.elad.faceblur.analysis.SearchFeed
import com.elad.faceblur.track.FaceTimeline
import com.elad.faceblur.track.FrameClock
import com.elad.faceblur.track.SearchGuard
import com.elad.faceblur.ui.redrawSeeks
import com.elad.faceblur.ui.seekMs
import java.util.TreeMap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The finished preview's frames against the video's: whatever the player draws first (a new player after a search, a project
 * opened at its playhead, a re-run, a rotation, a resume, full screen or a retry may all be moved before they draw), every frame
 * has its own blur. Plain Kotlin.
 */
class PreviewTimeTest {
    private val frames = 90
    private val frameUs = 33_333L

    /** A face that crosses the picture, one place per frame: a frame off by a few is bare. */
    private fun track() = TreeMap<Int, Box>().apply { for (f in 0 until frames) put(f, Box(0.05f + 0.01f * f, 0.5f, 0.06f, 0.04f)) }

    private fun timeline(times: LongArray) = FaceTimeline.build(listOf(track()), times, LongArray(0), 720, 1280, 0, 1.6f)

    /**
     * The export looks a frame's blurs up by its time, so that is what the preview shows. The player decodes from [first] (list
     * index) on and its times are the list's plus [late] (a list counted from 0 for a picture that starts later). It draws its
     * first frame, then from [from] on (a seek waits for the first frame), backwards too.
     */
    private fun check(listStart: Long, late: Long, first: Int, from: Int) {
        val times = LongArray(frames) { listStart + it * frameUs }
        val tl = timeline(times)
        val source = PreviewSource().also { it.timeline = tl }
        val begin = times[first] + late
        val startedAt = if (from == first) 0L else times[from] + late
        for (k in listOf(first) + (from until frames) + (from downTo first)) {
            val media = times[k] + late
            val stamp = media - if (k == first) 0L else startedAt
            source.clock.handed(stamp, media)
            assertEquals(begin, source.clock.startUs)
            val got = source.guardedFacesAt(stamp)!!.map { it.cx to it.cy }
            // What the export draws on the frame of this time.
            val want = tl.facesAt(media).map { it.cx to it.cy }
            assertEquals("list $listStart late $late first $first from $from: frame $k", want, got)
            if (late == 0L) assertTrue("frame $k is bare", got.isNotEmpty())
        }
    }

    @Test
    fun `every frame is blurred as it is saved, whatever the player drew first`() {
        for (from in intArrayOf(5, 9, 45, 89)) {
            // Faces found by a search: the list starts at the first decoded frame. Also a delayed start.
            for (delay in longArrayOf(0, 100_000, 300_000, 500_000)) {
                check(delay, 0, 0, from)
                check(delay, 0, 0, 0)
            }
            // The container's list opens with frames that can't be decoded: the player starts 100 or 133 ms after the list does.
            for (first in intArrayOf(3, 4)) {
                check(0, 0, first, from)
                check(300_000, 0, first, from)
            }
            // A list counted from 0 for a video whose picture starts later, and one that starts after the player's first frame.
            for (late in longArrayOf(100_000, 133_332, 300_000)) check(0, late, 0, from)
            check(133_332, -133_332, 0, from)
        }
    }

    /**
     * A blur placed by hand before the first search stays on the time it was placed at: whether the search's frames start later
     * than the list's (the list has frames that can't be decoded) or with them.
     */
    @Test
    fun `a search keeps a hand blur on its time`() {
        val list = LongArray(frames) { it * frameUs }
        for (first in intArrayOf(0, 3, 4)) {
            val found = list.copyOfRange(first, frames)
            val old = EditTrack(1, true, TreeMap<Int, Box>().apply { put(30, Box(0.5f, 0.5f, 0.1f, 0.1f)) }, 30, 40)
            val moved = EditModel.remapTrack(old, list, found, 1)
            assertEquals("from $first", list[30], found[moved.start])
            assertEquals("from $first", list[40], found[moved.end])
        }
    }

    @Test
    fun `while the search runs a frame has the search's blur, wherever the editor's list starts`() {
        // The search's frames start where the decoder's do; the list may start 100 or 133 ms earlier, later, or with them.
        val start = 400_000L
        for (list in longArrayOf(400_000, 300_000, 266_667, 533_332, 0)) {
            val feed = SearchFeed(30f, 0f)
            feed.size(720, 1280, 0)
            for (i in 0 until 120) feed.frame(start + i * frameUs, 0f, 0f, false)
            feed.advance()
            val source = PreviewSource(SearchGuard(feed, list))
            source.clock.handed(0, start)
            var drawn = 0
            for (k in 0 until 120) {
                val media = start + k * frameUs
                source.positionUs = media
                source.clock.handed(media, media)
                val got = source.guardedFacesAt(media) ?: continue
                drawn++
                val want = feed.shapesAt(longArrayOf(media), source.padding)!!
                assertTrue("list $list frame $k", got.map { it.cx to it.cy }.containsAll(want.map { it.cx to it.cy }))
            }
            assertTrue("list $list: something is shown", drawn > 0)
        }
    }

    @Test
    fun `a frame whose time is not known is covered, unless there is no blur at all`() {
        val times = LongArray(frames) { it * frameUs }
        val unknown = PreviewSource().also { it.timeline = timeline(times) }
        assertNull("never handed over", unknown.guardedFacesAt(5))
        unknown.enabled = false
        assertEquals("the blur view off shows the original", 0, unknown.guardedFacesAt(5)!!.size)
        val none = PreviewSource().also { it.timeline = FaceTimeline.build(emptyList(), times, LongArray(0), 720, 1280, 0, 1.6f) }
        assertEquals("nothing to miss: the plain picture", 0, none.guardedFacesAt(5)!!.size)
    }

    /** A player shows the first frame at or after the millisecond it is asked for. */
    private fun shownAt(times: LongArray, ms: Long) = times.indexOfFirst { it >= ms * 1000 }

    @Test
    fun `a seek and every redraw of it show the same frame, at any frame rate`() {
        for (fps in doubleArrayOf(10.0, 24.0, 30000.0 / 1001, 30.0, 60.0, 120.0)) {
            for (start in longArrayOf(0, 100_000, 300_000)) {
                val times = LongArray(600) { start + Math.round(it * 1_000_000 / fps) }
                for (f in times.indices) {
                    val aim = seekMs(times, f)
                    assertEquals("seek $fps $start $f", f, shownAt(times, aim))
                    // Asked from where it already is (every redraw of a paused frame), and from elsewhere.
                    for (at in longArrayOf(aim, aim - 1, aim + 1, 0, times[f] / 1000)) {
                        val seeks = redrawSeeks(at, aim)
                        var pos = at
                        for (to in seeks) {
                            assertNotEquals("a seek to where it is does nothing", pos, to)
                            pos = to
                            // (At 0 there is no millisecond before to go by.)
                            if (aim > 0) assertEquals("redraw $fps $start $f from $at", f, shownAt(times, to))
                        }
                        assertEquals(aim, pos)
                    }
                }
            }
        }
    }

    @Test
    fun `a report of a frame is read back as its video time`() {
        val c = FrameClock()
        val renderer = 1_000_000_000_000L
        c.handed(33_000, 333_000, bufferUs = renderer + 333_000)
        c.handed(33_000, 333_000, bufferUs = renderer + 333_000)
        assertEquals("with effects", 333_000L, c.mediaOfReport(renderer + 333_000))
        assertEquals("without", 333_000L, c.mediaOfReport(333_000))
        assertNull(c.mediaOfReport(renderer))
        for (i in 0 until 1_000) c.handed(1, 2, bufferUs = 3)
        assertEquals("offering one frame again and again forgets no other", 333_000L, c.mediaOfReport(333_000))
    }

    @Test
    fun `a covered frame is asked for once when the search reaches it, and not in a loop`() {
        val feed = SearchFeed(30f, 0f)
        feed.size(720, 1280, 0)
        val source = PreviewSource(SearchGuard(feed, 0))
        source.positionUs = 2_000_000
        source.clock.handed(2_000_000, 2_000_000)
        var n = 0
        fun more(until: Int) {
            while (n < until) feed.frame(n++ * frameUs, 0f, 0f, false)
            feed.advance()
        }
        assertNull(source.guardedFacesAt(2_000_000))
        more(30)
        assertFalse("not there yet", source.redrawWanted())
        more(150)
        assertTrue(source.redrawWanted())
        assertFalse("asked already", source.redrawWanted())
        more(200)
        assertTrue("still covered and more is final: once more", source.redrawWanted())
        assertNotNull(source.guardedFacesAt(2_000_000))
        more(250)
        assertFalse("shown: nothing to ask for", source.redrawWanted())
    }
}
