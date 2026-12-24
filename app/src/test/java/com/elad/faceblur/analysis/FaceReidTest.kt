package com.elad.faceblur.analysis

import com.elad.faceblur.gen.ReidConst
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Random

/**
 * Face re-identification's pure parts, with the web app's tests/reid.cjs reading the same vectors (shared/vectors/reid/): the same
 * groups from the same embeddings on both platforms; two tracks sharing a frame are never one person; the alignment onto SFace's
 * template; the choice of crops.
 */
class FaceReidTest {
    private fun vectors(name: String): JSONObject {
        var d: File? = File("").absoluteFile
        while (d != null) {
            val f = File(d, "shared/vectors/reid/$name.json")
            if (f.exists()) return JSONObject(f.readText())
            d = d.parentFile
        }
        error("shared/vectors/reid/$name.json not found")
    }

    private fun doubles(a: JSONArray) = DoubleArray(a.length()) { a.getDouble(it) }

    private fun items(a: JSONArray) = (0 until a.length()).map { k ->
        val o = a.getJSONObject(k)
        val s = o.getJSONArray("samples")
        FaceReid.Item(o.getInt("id"), o.getInt("first"), o.getInt("last"), (0 until s.length()).map { doubles(s.getJSONArray(it)) }, o.optBoolean("piece"))
    }

    private fun groups(a: JSONArray) = (0 until a.length()).map { g -> (0 until a.getJSONArray(g).length()).map { a.getJSONArray(g).getInt(it) } }

    @Test
    fun theSharedConstantsAreTheOnesTheVectorsWereMadeWith() {
        val c = vectors("cluster")
        assertEquals(c.getDouble("merge"), FaceReid.MERGE, 0.0)
        assertEquals(c.getDouble("link"), FaceReid.LINK, 0.0)
        assertEquals(c.getInt("minSamples"), FaceReid.MIN_SAMPLES)
        assertEquals(112, FaceReid.SIZE)
        assertEquals(128, FaceReid.DIM)
        assertEquals(38.2946, FaceReid.TEMPLATE[0], 0.0)
        assertEquals(92.2041, FaceReid.TEMPLATE[9], 0.0)
    }

    @Test
    fun everyVectorGroupsAsTheWebDoes() {
        val cases = vectors("cluster").getJSONArray("cases")
        assertTrue(cases.length() >= 16)
        val bad = ArrayList<String>()
        for (n in 0 until cases.length()) {
            val c = cases.getJSONObject(n)
            val got = FaceReid.groupTracks(items(c.getJSONArray("items")))
            val want = groups(c.getJSONArray("groups"))
            if (got != want) bad += "${c.getString("name")}: got $got, want $want"
        }
        assertEquals(bad.joinToString("\n"), 0, bad.size)
    }

    /** On random embeddings: nothing in a group shares a frame, every pair in it is alike, a track with too few crops is never in one. */
    @Test
    fun noTwoTracksOnScreenTogetherAreEverGrouped() {
        val rnd = Random(12345)
        var groupsSeen = 0
        repeat(300) { round ->
            val n = 2 + rnd.nextInt(14)
            val dirs = List(1 + rnd.nextInt(4)) { DoubleArray(6) { rnd.nextDouble() - 0.5 } }
            val items = (0 until n).map { i ->
                val first = rnd.nextInt(200)
                val len = 5 + rnd.nextInt(60)
                val d = dirs[rnd.nextInt(dirs.size)]
                val k = rnd.nextInt(4)
                FaceReid.Item(i * 3 + 1, first, first + len, List(k) { DoubleArray(6) { j -> d[j] + (rnd.nextDouble() - 0.5) * 0.4 } })
            }
            val by = items.associateBy { it.id }
            val seen = HashSet<Int>()
            for (g in FaceReid.groupTracks(items)) {
                groupsSeen++
                for (id in g) {
                    assertTrue("a track is in two groups", seen.add(id))
                    assertTrue("a track with too few crops was grouped", by.getValue(id).samples.size >= FaceReid.MIN_SAMPLES)
                }
                for (a in g.indices) for (b in a + 1 until g.size) {
                    val x = by.getValue(g[a]); val y = by.getValue(g[b])
                    assertTrue("round $round: two tracks that share a frame were grouped", !FaceReid.overlaps(x.first, x.last, y.first, y.last))
                    val s = FaceReid.cosine(FaceReid.trackEmbedding(x.samples)!!, FaceReid.trackEmbedding(y.samples)!!)
                    assertTrue("a pair in a group is under the link line: $s", s >= FaceReid.LINK - 1e-12)
                }
            }
        }
        assertTrue("the random test grouped almost nothing: $groupsSeen", groupsSeen >= 20)
    }

    @Test
    fun alignmentOntoTheTemplateMatchesTheVectors() {
        val cases = vectors("align").getJSONArray("cases")
        for (n in 0 until cases.length()) {
            val c = cases.getJSONObject(n)
            val kps = doubles(c.getJSONArray("kps"))
            // The vectors are the canvas order [a, b, c, d, e, f]; warpAffine's rows are [a, -b, tx, b, a, ty].
            val m = doubles(c.getJSONArray("m"))
            val got = FaceReid.alignTransform(kps)
            assertEquals(m[0], got[0], 1e-6)
            assertEquals(m[1], got[3], 1e-6)
            assertEquals(m[2], got[1], 1e-6)
            assertEquals(m[3], got[4], 1e-6)
            assertEquals(m[4], got[2], 1e-6)
            assertEquals(m[5], got[5], 1e-6)
            assertEquals(c.getDouble("yaw"), FaceReid.yawOf(kps), 1e-9)
        }
        val id = FaceReid.alignTransform(FaceReid.TEMPLATE)
        assertEquals(1.0, id[0], 1e-9); assertEquals(0.0, id[1], 1e-9); assertEquals(0.0, id[2], 1e-6)
        assertTrue(FaceReid.usable(0.9f, 100f, doubleArrayOf(0.0, 0.0, 10.0, 0.0, 5.0, 5.0, 0.0, 10.0, 10.0, 10.0)))
        assertTrue(!FaceReid.usable(0.9f, 100f, doubleArrayOf(0.0, 0.0, 10.0, 0.0, 10.5, 5.0, 0.0, 10.0, 10.0, 10.0)))
        assertTrue(!FaceReid.usable(0.5f, 100f, null))
        assertTrue(!FaceReid.usable(0.9f, 10f, null))
    }

    @Test
    fun cropsAreEvenlySpreadOverRealDetectionsOfTheTracksOwnFace() {
        val dets = HashMap<Int, List<Det>>()
        for (f in 10 until 110 step 2) dets[f] = listOf(Det(Box(0.5f + (f - 10) * 0.001f, 0.5f, 0.1f, 0.12f), 0.9f), Det(Box(0.1f, 0.1f, 0.1f, 0.1f), 0.95f))
        val boxAt = { f: Int -> if (f in 10..109) Box(0.5f + (f - 10) * 0.001f, 0.5f, 0.1f, 0.12f) else null }
        val s = FaceReid.pickSamples(10, 109, boxAt, dets, 1000)
        assertEquals(FaceReid.SAMPLES, s.size)
        assertTrue(s.all { it.frame % 2 == 0 && it.frame in 10..109 })
        assertTrue("a sample is another face", s.none { Math.abs(it.box.cx - 0.1f) < 0.01f })
        assertEquals(10, s.first().frame)
        assertEquals(108, s.last().frame)
        assertTrue("a 10 px face was sampled", FaceReid.pickSamples(10, 109, boxAt, dets, 100).isEmpty())
        val weak = mapOf(20 to listOf(Det(Box(0.51f, 0.5f, 0.1f, 0.12f), 0.5f)))
        assertTrue("a weak detection was sampled", FaceReid.pickSamples(10, 109, boxAt, weak, 1000).isEmpty())
        assertTrue("frames outside the track", FaceReid.pickSamples(200, 210, { null }, dets, 1000).isEmpty())
    }

    @Test
    fun aTrackEmbeddingIsTheNormalizedMeanOfItsNormalizedCrops() {
        assertNull(FaceReid.trackEmbedding(listOf(doubleArrayOf(1.0, 0.0))))
        val e = FaceReid.trackEmbedding(listOf(doubleArrayOf(5.0, 0.0), doubleArrayOf(0.0, 0.1)))
        assertNotNull(e)
        assertEquals(Math.sqrt(0.5), e!![0], 1e-12)
        assertEquals(Math.sqrt(0.5), e[1], 1e-12)
        assertEquals(ReidConst.REID_MIN_SAMPLES, 2)
    }
}
