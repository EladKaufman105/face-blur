package com.elad.faceblur.edit

import com.elad.faceblur.analysis.Box
import com.elad.faceblur.analysis.SearchFeed
import com.elad.faceblur.track.FaceTimeline
import com.elad.faceblur.track.FrameClock
import com.elad.faceblur.track.SearchGuard
import com.elad.faceblur.ui.Nudge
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
     * The analysis's list starts at [list], the player's video at [video]; the player draws from frame [from] (its pipeline's
     * stamps count from the place it was started at) and then every frame, backwards too.
     */
    private fun check(list: Long, video: Long, from: Int, startedAt: Long) {
        val times = LongArray(frames) { list + it * frameUs }
        val tl = timeline(times)
        val source = PreviewSource(list, mediaStartUs = video).also { it.timeline = tl }
        val order = (from until frames) + (from downTo 0)
        for (k in order) {
            val media = video + k * frameUs
            val stamp = media - startedAt
            source.clock.handed(stamp, media)
            val shown = source.guardedFacesAt(stamp)
            assertNotNull(shown)
            val want = tl.facesAt(times[k])
            assertEquals("list $list video $video from $from: frame $k", want.map { it.cx to it.cy }, shown!!.map { it.cx to it.cy })
            assertTrue(shown.isNotEmpty())
        }
    }

    @Test
    fun `a player moved before its first frame blurs every frame where it is`() {
        for (delay in longArrayOf(0, 100_000, 300_000, 500_000)) {
            for (from in intArrayOf(0, 1, 9, 45, 89)) {
                val startedAt = if (from == 0) 0L else delay + from * frameUs
                // The list from a detection (the player's own clock), and from the container (0).
                check(delay, delay, from, startedAt)
                check(0, delay, from, startedAt)
            }
        }
    }

    @Test
    fun `a frame whose time is not known is covered, never guessed`() {
        val times = LongArray(frames) { it * frameUs }
        val unknown = PreviewSource(0, mediaStartUs = 0).also { it.timeline = timeline(times) }
        assertNull("never handed over", unknown.guardedFacesAt(5))
        val noStart = PreviewSource(0, mediaStartUs = null).also { it.timeline = timeline(times) }
        noStart.clock.handed(0, 0)
        assertNull("the video's start could not be read", noStart.guardedFacesAt(0))
        noStart.enabled = false
        assertEquals("the blur view off shows the original", 0, noStart.guardedFacesAt(0)!!.size)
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
    fun `a paused frame is asked for again by one millisecond, without drifting`() {
        val n = Nudge()
        var at = 1_000L
        repeat(20) {
            val next = n.next(at)
            assertNotEquals(at, next)
            assertTrue(next in 999L..1_000L)
            at = next
        }
        assertEquals(1L, Nudge().next(0))
    }

    @Test
    fun `a covered frame is asked for once when the search reaches it, and not in a loop`() {
        val feed = SearchFeed(30f, 0f)
        feed.size(720, 1280, 0)
        val source = PreviewSource(0, SearchGuard(feed, 0), 0)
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
