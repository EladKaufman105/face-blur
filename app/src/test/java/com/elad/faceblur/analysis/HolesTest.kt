package com.elad.faceblur.analysis

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.TreeMap
import kotlin.math.abs

/**
 * Holes in the blur, with the web app's tests/holes.cjs and the same vectors (shared/vectors/tracker/holes.json): the tracker bridges
 * a face lost for a moment, never over a hard cut, out through the frame's edge or into another face; the suspected holes the notice
 * tells; and a stage's lights are not a cut.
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

    private fun run(c: JSONObject): List<TreeMap<Int, Box>> {
        val n = c.getInt("n")
        return OfflineTracker(c.f("fps"), c.f("aspect")).run(n, dets(c.getJSONArray("faces")), FloatArray(2 * n), c.getJSONArray("cuts").ints().toList())
    }

    @Test
    fun aFaceLostForAMomentIsBridged() {
        for (c in vectors().getJSONArray("bridge").objects()) {
            val name = c.getString("name")
            val tracks = run(c)
            assertEquals(name, c.getInt("tracks"), tracks.size)
            for ((i, l) in dets(c.getJSONArray("faces"))) {
                for (d in l) {
                    assertTrue("$name: a detected face is not blurred at frame $i", tracks.any { t -> t[i]?.let { abs(it.cx - d.box.cx) < it.w / 2 && abs(it.cy - d.box.cy) < it.h / 2 } == true })
                }
            }
            for (cut in c.getJSONArray("cuts").ints()) assertTrue("$name: a blur crosses a cut", tracks.none { it.firstKey() < cut && it.lastKey() >= cut })
        }
    }

    @Test
    fun theBlurInAHoleIsLargerThanTheFace() {
        val c = vectors().getJSONArray("bridge").getJSONObject(0)
        val w = c.getJSONArray("faces").getJSONObject(0).f("w")
        val t = run(c).single()
        assertTrue("the blur grows: ${t[82]!!.w}", t[82]!!.w > w * 1.3f && t[82]!!.w <= w * 2.01f)
        assertEquals(w, t[30]!!.w, 1e-4f)
        assertEquals(w, t[150]!!.w, 1e-4f)
    }

    @Test
    fun suspectedHolesAsOnTheWeb() {
        for (c in vectors().getJSONArray("holes").objects()) {
            val tracks = c.getJSONArray("tracks").objects().map { t ->
                val count = t.getInt("count")
                val from = t.getJSONArray("from")
                val to = t.getJSONArray("to")
                val boxes = (0 until count).map { k ->
                    fun at(j: Int) = (from.getDouble(j) + (to.getDouble(j) - from.getDouble(j)) * k / maxOf(1, count - 1)).toFloat()
                    Box(at(0), at(1), at(2), at(3))
                }
                HoleTrack(t.getInt("first"), boxes, t.optBoolean("manual"))
            }
            val got = suspectedHoles(tracks, c.getJSONArray("cuts").ints(), c.f("fps"), c.f("aspect"))
            assertEquals(c.getString("name"), c.getJSONArray("expect").ints().toList(), got)
        }
    }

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
