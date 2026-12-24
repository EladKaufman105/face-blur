package com.elad.faceblur.analysis

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.TreeMap
import kotlin.math.roundToInt

/**
 * Holes in the blur, with the web app's tests/holes.cjs and the same vectors (shared/vectors/tracker/holes.json): the extra coverage
 * made after the detection (soft cuts, bridged holes), the suspected holes the notice tells, and how a soft cut is told.
 */
class HolesTest {
    private fun vectors(): JSONObject {
        var d: File? = File("").absoluteFile
        while (d != null) {
            val f = File(d, "shared/vectors/tracker/holes.json")
            if (f.exists()) return JSONObject(f.readText())
            d = d.parentFile
        }
        error("shared/vectors/tracker/holes.json not found")
    }

    private fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }
    private fun JSONArray.ints() = IntArray(length()) { getInt(it) }
    private fun JSONObject.f(name: String) = getDouble(name).toFloat()

    private fun dets(faces: JSONArray): Map<Int, List<Det>> {
        val out = HashMap<Int, ArrayList<Det>>()
        for (f in faces.objects()) {
            for (i in f.getInt("from")..f.getInt("to")) {
                val k = i - f.getInt("from")
                val box = Box((f.getDouble("cx") + f.getDouble("dx") * k).toFloat(), (f.getDouble("cy") + f.getDouble("dy") * k).toFloat(), f.f("w"), f.f("h"))
                out.getOrPut(i) { ArrayList() }.add(Det(box, f.f("score"), f.f("verify")))
            }
        }
        return out
    }

    private fun run(c: JSONObject, sensitivity: Float = 0f): HoleCover.Covered {
        val n = c.getInt("n")
        return FinalTracks.make(
            n, dets(c.getJSONArray("faces")), emptyMap(), FloatArray(2 * n), c.getJSONArray("cuts").ints().toList(), c.f("fps"), c.f("aspect"),
            sensitive = false, selfie = false, sensitivity = sensitivity, softCuts = c.getJSONArray("soft").ints().toList(),
        )
    }

    @Test
    fun extraCoverageAsOnTheWeb() {
        for (c in vectors().getJSONArray("bridge").objects()) {
            val name = c.getString("name")
            val got = run(c)
            val want = c.getJSONArray("expect").objects()
            assertEquals(name, want.size, got.tracks.size)
            want.forEachIndexed { k, e ->
                assertEquals(name, e.getInt("first"), got.tracks[k].firstKey())
                assertEquals(name, e.getInt("last"), got.tracks[k].lastKey())
                val guess = (0 until e.getJSONArray("guess").length()).map { e.getJSONArray("guess").getJSONArray(it).ints().toList() }
                assertEquals(name, guess, got.guesses[k].map { listOf(it.firstKey(), it.lastKey()) })
                assertEquals(name, e.optBoolean("piece"), k >= got.pieceFrom)
            }
        }
    }

    /** It only adds: every box the tracker alone makes is still there, on a track of its own as before. */
    @Test
    fun theTrackersBoxesAreUntouched() {
        for (c in vectors().getJSONArray("bridge").objects()) {
            val n = c.getInt("n")
            val plain: List<TreeMap<Int, Box>> = OfflineTracker(c.f("fps"), c.f("aspect"))
                .run(n, dets(c.getJSONArray("faces")), FloatArray(2 * n), c.getJSONArray("cuts").ints().toList())
            val got = run(c).tracks
            fun values(t: TreeMap<Int, Box>) = t.map { (i, b) -> listOf(i.toFloat(), b.cx, b.cy, b.w, b.h) }
            plain.forEachIndexed { k, t -> assertEquals(c.getString("name"), values(t), values(got[k])) }
        }
    }

    @Test
    fun theBlurInAHoleIsLargerThanTheFace() {
        val c = vectors().getJSONArray("bridge").getJSONObject(0)
        val w = c.getJSONArray("faces").getJSONObject(0).f("w")
        val got = run(c)
        val guess = got.guesses[0].single()
        assertTrue("the blur grows: ${guess[82]!!.w}", guess[82]!!.w > w * 1.3f && guess[82]!!.w <= w * 2.01f)
        assertTrue("both sides of the hole have it", got.guesses[1].single() == guess)
    }

    @Test
    fun suspectedHolesAsOnTheWeb() {
        fun track(t: JSONObject): HoleTrack {
            val count = t.getInt("count")
            val from = t.getJSONArray("from")
            val to = t.getJSONArray("to")
            val boxes = (0 until count).map { k ->
                fun at(j: Int) = (from.getDouble(j) + (to.getDouble(j) - from.getDouble(j)) * k / maxOf(1, count - 1)).toFloat()
                Box(at(0), at(1), at(2), at(3))
            }
            val guess = t.optJSONArray("guess")?.objects()?.map { track(it) }.orEmpty()
            return HoleTrack(t.getInt("first"), boxes, t.optBoolean("manual"), guess)
        }
        for (c in vectors().getJSONArray("holes").objects()) {
            val holes = suspectedHoles(c.getJSONArray("tracks").objects().map { track(it) }, c.getJSONArray("cuts").ints(), c.f("fps"), c.f("aspect"))
            val got = holePlaces(holes, c.f("fps")).map { it.frame }
            assertEquals(c.getString("name"), c.getJSONArray("expect").ints().toList(), got)
        }
    }

    @Test
    fun thePlacesGoneToAreKeptByPlaceNotByNumber() {
        fun hole(frame: Int, x: Float = 0.5f) = Hole(frame, x, 0.5f, 0.1f, frame * 4096 + (x * 63).toInt())
        var now = listOf(hole(60), hole(160), hole(260))
        var seen = emptyList<List<Int>>()
        var at = -1
        fun open() = unseenHoles(now, seen, 30f).map { it.frame }
        fun tap(): Int {
            val to = nextHolePlace(unseenHoles(now, seen, 30f), at)!!
            at = to.frame
            seen = seen + listOf(to.keys)
            return to.frame
        }
        assertEquals(60, tap())
        // The first place is fixed between the taps: the next one is still the second.
        now = listOf(hole(160), hole(260))
        seen = holesStillThere(seen, now)
        assertEquals(160, tap())
        now = listOf(hole(260))
        seen = holesStillThere(seen, now)
        assertEquals(260, tap())
        assertEquals(emptyList<Int>(), open())
        now = listOf(hole(60), hole(260))
        assertEquals("a place brought back is said again", listOf(60), open())
        // A hole beside one seen, within a second: its own, also once the seen one is fixed.
        now = listOf(hole(60, 0.2f), hole(84, 0.8f))
        seen = listOf(listOf(now[0].key))
        assertEquals("a neighbour of a seen place is hidden", listOf(84), open())
        now = listOf(now[1])
        seen = holesStillThere(seen, now)
        assertEquals("a fix of the seen place hides its neighbour", listOf(84), open())
    }

    /** Holes one after another never chain into one place, and Check reaches every one (a fix between the taps or not). */
    @Test
    fun aChainOfHolesStaysPlaceByPlace() {
        val c = vectors().getJSONObject("chain")
        val fps = c.f("fps")
        fun track(t: JSONObject): HoleTrack {
            val b = t.getJSONArray("box")
            val box = Box(b.getDouble(0).toFloat(), b.getDouble(1).toFloat(), b.getDouble(2).toFloat(), b.getDouble(3).toFloat())
            return HoleTrack(t.getInt("first"), List(t.getInt("count")) { box }, t.optBoolean("manual"))
        }
        var tracks = c.getJSONArray("tracks").objects().map { track(it) }
        fun all() = suspectedHoles(tracks, IntArray(0), fps, c.f("aspect"))
        val expect = c.getJSONArray("expect").ints().toList()
        assertEquals(expect, holePlaces(all(), fps).map { it.frame })
        var seen = emptyList<List<Int>>()
        var at = -1
        fun tap(): Int? {
            val to = nextHolePlace(unseenHoles(all(), seen, fps), at) ?: return null
            at = to.frame
            seen = seen + listOf(to.keys)
            return to.frame
        }
        val got = arrayListOf(tap()!!)
        tracks = tracks + track(c.getJSONObject("fix"))
        seen = holesStillThere(seen, all())
        assertEquals("after the fix", expect.drop(1), unseenHoles(all(), seen, fps).map { it.frame })
        while (true) got.add(tap() ?: break)
        assertEquals("every one gone to", expect, got)
    }

    /**
     * Several holes in one place: "check" marks only what it shows, a fix of that brings back what was marked with it, and nothing
     * that was never shown is taken as seen.
     */
    @Test
    fun checkMarksOnlyWhatItShows() {
        val v = vectors().getJSONObject("visit")
        val fps = v.f("fps")
        fun track(t: JSONObject): HoleTrack {
            val b = t.getJSONArray("box")
            val box = Box(b.getDouble(0).toFloat(), b.getDouble(1).toFloat(), b.getDouble(2).toFloat(), b.getDouble(3).toFloat())
            return HoleTrack(t.getInt("first"), List(t.getInt("count")) { box }, t.optBoolean("manual"))
        }
        for (c in v.getJSONArray("cases").objects()) {
            val name = c.getString("name")
            fun frames(key: String) = c.getJSONArray(key).ints().toList()
            val before = c.getJSONArray("tracks").objects().map { track(it) }
            val fixed = before + track(c.getJSONObject("fix"))
            var tracks = before
            var seen = emptyList<List<Int>>()
            var at = -1
            fun all() = suspectedHoles(tracks, IntArray(0), fps, v.f("aspect"))
            fun said() = unseenHoles(all(), seen, fps).map { it.frame }
            fun tap(): Int? {
                val to = nextHolePlace(unseenHoles(all(), seen, fps), at) ?: return null
                at = to.frame
                seen = seen + listOf(to.keys)
                return to.frame
            }
            assertEquals("$name: at first", frames("stops").take(1), said())
            val got = ArrayList<Int>()
            while (got.size < 10) got.add(tap() ?: break)
            assertEquals("$name: gone to", frames("stops"), got)
            assertEquals("$name: gone through", emptyList<Int>(), said())
            seen = emptyList()
            at = -1
            tap()
            tracks = fixed
            seen = holesStillThere(seen, all())
            assertEquals("$name: after the fix", frames("after"), said())
            assertEquals("$name: the other after the fix", frames("after").first(), tap())
            assertEquals(emptyList<Int>(), said())
            tracks = before
            seen = holesStillThere(seen, all())
            assertEquals("$name: the fix undone", frames("undone"), said())
            seen = all().map { listOf(it.key) }
            tracks = fixed
            seen = holesStillThere(seen, all())
            assertEquals("$name: closed, then a fix", emptyList<Int>(), said())
        }
    }

    /** A person beside the lost face never silences it: whole detection to notice, at 0.9 and 1.4 face heights. */
    @Test
    fun aPersonBesideTheLostFaceDoesNotSilenceIt() {
        val v = vectors().getJSONObject("beside")
        val fps = v.f("fps")
        val aspect = v.f("aspect")
        val w = v.f("w")
        val h = v.f("h")
        for (c in v.getJSONArray("cases").objects()) {
            val gap = (c.f("gap") * fps).roundToInt()
            val n = 200 + gap
            fun det(cx: Float) = Det(Box(cx, 0.4f, w, h), 0.9f, 0.9f)
            val dets = (0 until n).associateWith { f ->
                listOfNotNull(det(0.3f + c.f("beside") * h * aspect), det(0.3f).takeIf { f < 100 || f >= 100 + gap })
            }
            val got = FinalTracks.make(n, dets, emptyMap(), FloatArray(2 * n), emptyList(), fps, aspect, sensitive = false, selfie = false, sensitivity = 0f)
            fun blur(t: Map<Int, Box>, guess: List<HoleTrack> = emptyList()) = HoleTrack(t.keys.minOf { it }, t.entries.sortedBy { it.key }.map { it.value }, guess = guess)
            val tracks = got.tracks.mapIndexed { k, t -> blur(t, got.guesses.getOrNull(k).orEmpty().map { blur(it) }) }
            val frames = holePlaces(suspectedHoles(tracks, IntArray(0), fps, aspect), fps).map { it.frame }
            assertEquals("beside ${c.f("beside")}, ${c.f("gap")} s", c.getJSONArray("expect").ints().toList(), frames)
        }
    }

    /** The app's thumbnails are made by OpenCV, so the pictures are checked through [thumbStructure] and the thresholds. */
    @Test
    fun aStagesLightsAreNotAChangeOfShapes() {
        fun pic(f: (Int, Int) -> Float) = FloatArray(32 * 18) { f(it % 32, it / 32) }
        val stage = pic { x, y -> if (x in 11..19 && y > 4) 120f else 20f + (x * 7 + y * 3) % 9 }
        val lit = FloatArray(stage.size) { minOf(255f, stage[it] * 1.6f + 60f) }
        val other = pic { x, y -> if (y < 8) 220f - x * 3 else 30f + x * 2 }
        assertTrue(thumbStructure(stage, lit) > 0.9f)
        assertTrue(thumbStructure(stage, other) < 0.5f)
        assertEquals(0f, thumbStructure(pic { _, _ -> 0f }, pic { _, _ -> 200f }), 0f)
    }
}
