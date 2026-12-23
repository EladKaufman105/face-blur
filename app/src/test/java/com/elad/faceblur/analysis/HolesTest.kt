package com.elad.faceblur.analysis

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.TreeMap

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
            val got = suspectedHoles(c.getJSONArray("tracks").objects().map { track(it) }, c.getJSONArray("cuts").ints(), c.f("fps"), c.f("aspect"))
            assertEquals(c.getString("name"), c.getJSONArray("expect").ints().toList(), got)
        }
    }

    @Test
    fun thePlacesGoneToAreKeptByPlaceNotByNumber() {
        val places = listOf(60, 260, 460)
        var seen = listOf(60)
        assertEquals(listOf(260, 460), unseenHoles(places, seen, 30f))
        // The first place is fixed between the taps: the next one is still the second.
        assertEquals(260, nextHolePlace(unseenHoles(listOf(260, 460), seen, 30f), 60))
        seen = holesStillThere(seen, listOf(260, 460), 30f)
        assertEquals("a place brought back is said again", listOf(60), unseenHoles(listOf(60), seen, 30f))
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
