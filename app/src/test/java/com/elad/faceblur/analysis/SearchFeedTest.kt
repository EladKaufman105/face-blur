package com.elad.faceblur.analysis

import com.elad.faceblur.track.FaceShape
import com.elad.faceblur.track.FaceTimeline
import com.elad.faceblur.track.FrameClock
import com.elad.faceblur.track.SearchGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The preview that plays while faces are first searched for ([SearchFeed]; the web's tests/partialtracks.cjs): at any point of a
 * run, every frame the preview may show has at least the blur of the finished detection - every point the finished blur touches
 * is blurred at least as strongly (the shader's own soft mask) - whatever the mode, the frame rate (constant or variable), the
 * dropouts, strays, weak extras, cuts, camera shake and pans, fast or shrinking faces and the order the workers answer in. The
 * finished tracks come from the analyzer's own function ([FinalTracks]).
 */
class SearchFeedTest {

    private class Scene(
        val times: LongArray,
        val dets: Map<Int, List<Det>>,
        val extras: Map<Int, List<Det>>,
        val motion: FloatArray,
        val cuts: List<Int>,
        val w: Int,
        val h: Int,
        val sensitive: Boolean,
        val selfie: Boolean,
        val sensitivity: Float,
    )

    private fun fps(times: LongArray): Float {
        val d = (1 until times.size).map { times[it] - times[it - 1] }.filter { it > 0 }.sorted()
        return (if (d.isEmpty()) 30f else 1_000_000f / d[d.size / 2]).coerceIn(5f, 240f)
    }

    private fun scene(seed: Long): Scene {
        val r = Random(seed)
        fun rnd(a: Float, b: Float) = a + r.nextFloat() * (b - a)
        val rate = floatArrayOf(24f, 30f, 60f, 15f)[r.nextInt(4)]
        val n = (rate * rnd(5f, 11f)).toInt()
        val vfr = r.nextInt(4) == 0
        val times = LongArray(n)
        for (i in 1 until n) times[i] = times[i - 1] + (1_000_000f / rate * (if (vfr && r.nextInt(5) == 0) rnd(1.5f, 2.5f) else 1f)).toLong()
        val portrait = r.nextBoolean()
        val w = if (portrait) 720 else 1280
        val h = if (portrait) 1280 else 720
        val aspect = h.toFloat() / w
        val cuts = if (r.nextBoolean()) listOf(1 + r.nextInt(n - 1)).distinct() else emptyList()
        val motion = FloatArray(2 * n)
        val panX = rnd(-0.01f, 0.01f)
        val shaky = r.nextInt(3) == 0
        for (i in 1 until n) {
            var mx = if (r.nextInt(3) == 0) panX else 0f
            var my = 0f
            if (shaky) { mx += rnd(-0.015f, 0.015f); my += rnd(-0.01f, 0.01f) }
            if (r.nextInt(80) == 0) mx += rnd(-0.08f, 0.08f)
            motion[2 * i] = mx
            motion[2 * i + 1] = my
        }
        val camX = FloatArray(n)
        val camY = FloatArray(n)
        for (i in 1 until n) { camX[i] = camX[i - 1] + motion[2 * i]; camY[i] = camY[i - 1] + motion[2 * i + 1] }
        val every = max(1, (rate / 15f).roundToInt()) * (1 + r.nextInt(2))
        val dets = HashMap<Int, MutableList<Det>>()
        val extras = HashMap<Int, MutableList<Det>>()
        val sensitivity = if (r.nextInt(3) == 0) (1 + r.nextInt(20)) / 20f else 0f
        val sensitive = r.nextInt(4) == 0
        val selfie = !sensitive && r.nextInt(8) == 0
        val faces = 1 + r.nextInt(5)
        repeat(faces) {
            var x = rnd(0.1f, 0.9f)
            var y = rnd(0.1f, 0.9f)
            var size = rnd(0.03f, 0.3f)
            var vx = rnd(-0.01f, 0.01f) * 30 / rate
            var vy = rnd(-0.01f, 0.01f) * 30 / rate
            val grow = if (r.nextInt(3) == 0) rnd(-0.5f, 0.5f) / rate else 0f
            val from = r.nextInt(n / 2)
            val to = from + r.nextInt(n - from)
            var drop = 0
            for (i in from..to) {
                x += vx
                y += vy
                if (r.nextInt(40) == 0) { vx = rnd(-0.02f, 0.02f) * 30 / rate; vy = rnd(-0.02f, 0.02f) * 30 / rate }
                size = (size * (1 + grow)).coerceIn(0.02f, 0.45f)
                if (drop > 0) { drop--; continue }
                if (i % every != 0) continue
                if (r.nextInt(12) == 0) { drop = r.nextInt((1.5f * rate).toInt()); continue }
                val bw = size * rnd(0.85f, 1.15f)
                val bh = bw * rnd(1.1f, 1.45f) / aspect
                val box = Box(x + camX[i] + rnd(-0.08f, 0.08f) * size, y + camY[i] + rnd(-0.05f, 0.05f) * size, bw, bh)
                val score = rnd(0.3f, 1f)
                val det = Det(box, score, if (r.nextBoolean()) rnd(0.3f, 1f) else 0f)
                if (score < 0.45f && r.nextBoolean()) extras.getOrPut(i) { ArrayList() }.add(det) else dets.getOrPut(i) { ArrayList() }.add(det)
                // A weak double, or a stray beside it.
                if (r.nextInt(15) == 0) {
                    val off = if (r.nextBoolean()) 0.15f else 2f
                    val stray = Det(Box(box.cx + rnd(-off, off) * size, box.cy + rnd(-off, off) * size, bw * rnd(0.8f, 1.2f), bh), rnd(0.25f, 0.9f))
                    if (r.nextBoolean()) extras.getOrPut(i) { ArrayList() }.add(stray) else dets.getOrPut(i) { ArrayList() }.add(stray)
                }
            }
        }
        return Scene(times, dets, extras, motion, cuts, w, h, sensitive, selfie, sensitivity)
    }

    private fun floorOf(s: Scene): Float {
        val cut = DetectTuning.thresholds(s.sensitivity).cut
        return if (s.selfie) min(cut, DetectTuning.selfieThreshold(s.sensitivity)) else cut
    }

    private fun feedOf(s: Scene) = SearchFeed(fps(s.times), floorOf(s))

    /** The analyzer's order of calls, one frame: its motion, then its detection sent off (answered later). */
    private fun feedFrame(f: SearchFeed, s: Scene, i: Int, turn: Int = 0, shift: Long = 0) {
        f.size(s.w, s.h, turn)
        f.frame(s.times[i] + shift, s.motion[2 * i], s.motion[2 * i + 1], i in s.cuts)
        if (s.dets[i] != null || s.extras[i] != null) f.expect(i)
    }

    private fun answer(f: SearchFeed, s: Scene, i: Int) = f.found(i, s.dets[i] ?: emptyList(), s.extras[i] ?: emptyList())

    private fun finished(s: Scene, padding: Float, turn: Int = 0): FaceTimeline {
        val tracks = FinalTracks.make(
            s.times.size, s.dets, s.extras, s.motion, s.cuts, fps(s.times), s.h.toFloat() / s.w, s.sensitive, s.selfie, s.sensitivity,
        )
        return FaceTimeline.build(tracks, s.times, s.cuts.map { s.times[it] }.toLongArray(), s.w, s.h, turn, padding)
    }

    private fun smooth(a: Float, b: Float, x: Float): Float {
        val t = ((x - a) / (b - a)).coerceIn(0f, 1f)
        return t * t * (3 - 2 * t)
    }

    /** BlurEffect's soft mask of the blur and mosaic styles at a point (px). */
    private fun alpha(f: FaceShape, px: Float, py: Float, w: Int, h: Int): Float {
        val dx = px - f.cx * w
        val dy = py - f.cy * h
        val c = cos(f.angle)
        val s = sin(f.angle)
        val d = hypot((dx * c + dy * s) / (f.rx * w), (-dx * s + dy * c) / (f.ry * w))
        return (1 - (if (f.hard) smooth(1f, 1.08f, d) else smooth(0.7f, 1.15f, d))) * f.alpha
    }

    /** Fails on a point the finished blur of the frame covers more than the preview's does, and on a preview shape weaker (smaller) than the face it stands for. */
    private fun assertCovers(name: String, final: List<FaceShape>, shown: List<FaceShape>, w: Int, h: Int) {
        for (face in final) {
            for (k in 0 until 16) for (d in floatArrayOf(0f, 0.5f, 0.75f, 0.95f, 1.1f)) {
                val a = k * Math.PI.toFloat() / 8
                val c = cos(face.angle)
                val s = sin(face.angle)
                val ex = d * face.rx * w * cos(a)
                val ey = d * face.ry * w * sin(a)
                val px = face.cx * w + ex * c - ey * s
                val py = face.cy * h + ex * s + ey * c
                if (px < 0 || py < 0 || px > w || py > h) continue
                val need = alpha(face, px, py, w, h)
                val have = shown.maxOfOrNull { alpha(it, px, py, w, h) } ?: 0f
                assertTrue("$name: at (${px.toInt()},${py.toInt()}) the finished blur is $need, the preview's $have; face ${face.cx},${face.cy} r ${face.rx},${face.ry}", have >= need - 0.01f)
            }
            // The blur's strength follows a face's size: a preview shape on the face is at least as big.
            val on = shown.filter { alpha(it, face.cx * w, face.cy * h, w, h) > 0.99f }
            assertTrue("$name: no preview shape as big as the face", on.isEmpty() || on.maxOf { max(it.rx, it.ry) } >= max(face.rx, face.ry) - 1e-4f)
        }
    }

    private var checked = 0

    private fun run(name: String, s: Scene, seed: Long) {
        val r = Random(seed * 31 + 7)
        val padding = 1.2f + 0.8f * r.nextFloat()
        val feed = feedOf(s)
        val final = finished(s, padding)
        val waiting = ArrayList<Int>()
        val seen = HashSet<Int>()
        for (i in s.times.indices) {
            feedFrame(feed, s, i)
            if (s.dets[i] != null || s.extras[i] != null) waiting.add(i)
            // The workers answer in any order, a few at a time.
            while (waiting.size > r.nextInt(4)) answer(feed, s, waiting.removeAt(r.nextInt(waiting.size)))
            if (r.nextInt(12) == 0 || i == s.times.size - 1) {
                feed.advance()
                val until = feed.untilUs
                if (until == Long.MIN_VALUE) continue
                for (k in 0..i) {
                    val rel = s.times[k] - s.times[0]
                    val shown = feed.shapes(rel, padding)
                    if (rel > until + 2_000) {
                        assertNull("$name: frame $k is past what is final", shown)
                    } else if (seen.add(k) || r.nextInt(20) == 0) {
                        assertNotNull("$name: frame $k is final", shown)
                        assertCovers("$name frame $k of ${s.times.size}", final.facesAt(s.times[k]), shown!!, s.w, s.h)
                        checked++
                    }
                }
                // A frame the run has not reached is never given.
                if (i + 1 < s.times.size) assertNull(feed.shapes(s.times[i + 1] - s.times[0], padding))
            }
        }
    }

    @Test
    fun `no frame shown has less blur than the finished detection`() {
        for (seed in 1L..300L) run("scene $seed", scene(seed), seed)
        assertTrue("too few frames checked: $checked", checked > 20_000)
    }

    @Test
    fun `a stray detection in a dropout and a weak extra of a higher sensitivity are covered`() {
        val n = 240
        val times = LongArray(n) { it * 33_333L }
        fun at(cx: Float, score: Float = 0.9f) = Det(Box(cx, 0.5f, 0.1f, 0.13f * 16 / 9f), score, 0.8f)
        val dets = HashMap<Int, List<Det>>()
        for (i in 30..60 step 2) dets[i] = listOf(at(0.2f + (i - 30) * 0.004f))
        // The face is lost, and comes back far along; a stray in between stands at its old place.
        dets[70] = listOf(at(0.33f, 0.5f))
        for (i in 92..150 step 2) dets[i] = listOf(at(0.42f + (i - 92) * 0.004f))
        val extras = mapOf(160 to listOf(at(0.66f, 0.3f)), 162 to listOf(at(0.67f, 0.3f)), 164 to listOf(at(0.68f, 0.3f)), 166 to listOf(at(0.69f, 0.3f)))
        val motion = FloatArray(2 * n)
        for (sensitivity in floatArrayOf(0f, 1f)) for (sensitive in listOf(false, true)) {
            run("fixed $sensitivity $sensitive", Scene(times, dets, extras, motion, emptyList(), 720, 1280, sensitive, false, sensitivity), 5)
        }
    }

    @Test
    fun `turned videos are covered in the pipeline's own orientation`() {
        for (turn in intArrayOf(90, 180, 270)) for (seed in 1L..40L) {
            val s = scene(seed)
            val feed = feedOf(s)
            val final = finished(s, 1.6f, turn)
            for (i in s.times.indices) {
                feedFrame(feed, s, i, turn)
                if (s.dets[i] != null || s.extras[i] != null) answer(feed, s, i)
            }
            feed.advance()
            val w = if (turn == 180) s.w else s.h
            val h = if (turn == 180) s.h else s.w
            var seen = 0
            for (k in s.times.indices) {
                val shown = feed.shapes(s.times[k] - s.times[0], 1.6f) ?: continue
                assertCovers("turn $turn scene $seed frame $k", final.facesAt(s.times[k]), shown, w, h)
                seen++
            }
            assertTrue("turn $turn scene $seed: nothing was final", seen > 0 || s.times.size <= feed.tailFrames + 3)
        }
    }

    /**
     * Each clock starts where it may: the search's first frame at [search], the player's at [player], the editor's list at
     * [editor] (all µs). Every frame the guard gives, at whatever point of the run, has at least its finished blur.
     */
    private fun clocks(search: Long, player: Long, editor: Long) {
        var checkedHere = 0
        for (seed in 1L..30L) {
            val s = scene(seed)
            val feed = feedOf(s)
            val final = finished(s, 1.6f)
            val guard = SearchGuard(feed, editor)
            assertNull("no time known yet", guard.shapes(player, player, 1.6f))
            for (i in s.times.indices) {
                feedFrame(feed, s, i, shift = search)
                if (s.dets[i] != null || s.extras[i] != null) answer(feed, s, i)
                if (i % 37 != 0 && i != s.times.size - 1) continue
                feed.advance()
                for (k in 0..i step 3) {
                    val at = player + s.times[k]
                    // (The player's first frame is at [player].)
                    val shown = guard.shapes(at, at, 1.6f, player) ?: continue
                    assertCovers("clocks $search/$player/$editor scene $seed frame $k", final.facesAt(s.times[k]), shown, s.w, s.h)
                    assertTrue(shown.size <= SearchFeed.MAX_SHAPES)
                    assertEquals("the biggest is drawn last", shown.map { it.rx }.sorted(), shown.map { it.rx })
                    checkedHere++
                }
            }
        }
        assertTrue("clocks $search/$player/$editor: too few frames checked: $checkedHere", checkedHere > 500)
    }

    @Test
    fun `clocks that all start at zero, or all late`() {
        clocks(0, 0, 0)
        clocks(300_000, 300_000, 300_000)
    }

    @Test
    fun `a video that starts after its sound is covered, whichever clock says so`() {
        for (d in longArrayOf(100_000, 300_000, 500_000)) {
            // The container's list says 0; Media3 (the player and the search) says d.
            clocks(d, d, 0)
            // The other way round: the container says d, the player and the search 0.
            clocks(0, 0, d)
            // The search counts from 0 and the player does not, and the reverse.
            clocks(0, d, d)
            clocks(d, 0, 0)
        }
    }

    @Test
    fun `a trimmed start is covered`() {
        clocks(0, 0, 1_000_000)
    }

    @Test
    fun `hand blurs are looked up by how far into the video the frame is`() {
        val feed = SearchFeed(30f, 0f)
        feed.size(720, 1280, 0)
        feed.frame(300_000, 0f, 0f, false)
        // The editor's list starts at 0, the player and the search at 0.3 s.
        assertTrue(333_333L in SearchGuard(feed, 0).editorTimes(633_333, playerStartUs = 300_000))
        assertEquals(listOf(633_333L), SearchGuard(feed, 300_000).editorTimes(633_333, playerStartUs = 300_000).toList())
    }

    @Test
    fun `an unanswered detection holds everything after it back, and a restart forgets everything`() {
        val s = scene(3)
        val feed = feedOf(s)
        var first = -1
        for (i in s.times.indices) {
            feedFrame(feed, s, i)
            if (s.dets[i] != null || s.extras[i] != null) {
                if (first < 0 && i > s.times.size / 3) first = i else answer(feed, s, i)
            }
        }
        feed.advance()
        assertTrue(first > 0)
        assertNull(feed.shapes(s.times[first] - s.times[0], 1.6f))
        assertTrue(feed.untilUs <= s.times[first - 1 - feed.tailFrames] - s.times[0])
        feed.reset()
        assertEquals(Long.MIN_VALUE, feed.untilUs)
        assertNull(feed.shapes(0, 1.6f))
    }

    @Test
    fun `the guard covers a time past what is final, and a player further along than the frame`() {
        val s = scene(11)
        val feed = feedOf(s)
        for (i in s.times.indices) {
            feedFrame(feed, s, i)
            if (s.dets[i] != null || s.extras[i] != null) answer(feed, s, i)
        }
        val guard = SearchGuard(feed, 0)
        assertNull("nothing made yet", guard.shapes(0, 0, 1.6f))
        feed.advance()
        val until = feed.untilUs
        assertNotNull(guard.shapes(0, 0, 1.6f))
        assertNotNull(guard.shapes(until, until, 1.6f))
        assertNull(guard.shapes(until + 100_000, 0, 1.6f))
        assertNull("the player is ahead: the frame's time is not trusted", guard.shapes(0, until + 100_000, 1.6f))
        // A container that starts later: both readings must be final.
        val late = SearchGuard(feed, 1_000_000)
        assertNotNull(late.shapes(until, 0, 1.6f))
        assertNull(late.shapes(until + 100_000, 0, 1.6f))
    }

    @Test
    fun `a timestamp the renderer never handed over is unknown`() {
        val c = FrameClock()
        assertNull(c.mediaOf(0))
        c.handed(0, 5_000)
        c.handed(33_000, 38_000)
        assertEquals(5_000L, c.mediaOf(0))
        assertNull(c.mediaOf(33_001))
        for (i in 1..400) c.handed(1_000_000L + i, i.toLong())
        assertNull("old ones are forgotten", c.mediaOf(33_000))
        assertEquals(400L, c.mediaOf(1_000_400))
    }

    @Test
    fun `merged circles blur all that the circles did`() {
        val r = Random(4)
        repeat(200) {
            val list = List(2 + r.nextInt(90)) { CoverCircle(r.nextFloat(), r.nextFloat(), 0.02f + 0.15f * r.nextFloat()) }
            val merged = SearchFeed.merge(list, SearchFeed.MAX_SHAPES)
            assertTrue(merged.size <= SearchFeed.MAX_SHAPES)
            for (c in list) assertTrue(merged.any { hypot(c.x - it.x, c.y - it.y) + c.r <= it.r + 1e-5f })
            assertEquals(merged.map { it.r }.sorted(), merged.map { it.r })
        }
    }
}
