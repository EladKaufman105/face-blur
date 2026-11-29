package com.elad.faceblur.subs

import com.elad.faceblur.edit.TimedWord
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.roundToLong

/**
 * Masking an edited subtitle, as the web app does it: the shared vectors (shared/vectors/subs/align.json; the web's tests/alignvec.cjs
 * runs the same file), so both platforms are proven to mask the same text and to warn in the same cases.
 */
class AlignVectorsTest {
    private fun vectors(): JSONObject {
        var d: File? = File("").absoluteFile
        while (d != null) {
            val f = File(d, "shared/vectors/subs/align.json")
            if (f.exists()) return JSONObject(f.readText())
            d = d.parentFile
        }
        error("shared/vectors/subs/align.json not found")
    }

    private fun ints(a: JSONArray): List<Int> = (0 until a.length()).map { a.getInt(it) }

    private fun ms(x: Double) = (x * 1000).roundToLong()

    @Test
    fun everyVectorMasksAndWarnsAsTheWebDoes() {
        val cases = vectors().getJSONArray("cases")
        assertTrue(cases.length() >= 30)
        val bad = ArrayList<String>()
        for (n in 0 until cases.length()) {
            val c = cases.getJSONObject(n)
            val wa = c.getJSONArray("words")
            val words = (0 until wa.length()).map { k ->
                val w = wa.getJSONObject(k)
                SpokenWord(w.getString("text"), TimedWord(ms(w.getDouble("start")), ms(w.getDouble("end"))))
            }
            val cue = c.getJSONObject("cue")
            val wi = if (cue.isNull("wi")) emptyList() else ints(cue.getJSONArray("wi"))
            val bleeped = ints(c.getJSONArray("bleeped")).toSet()
            val owned = HashSet<Int>(wi)
            if (c.has("others")) owned += ints(c.getJSONArray("others"))
            val orphans = Align.orphansOf(owned, bleeped)
            val text = cue.getString("text")
            val s = ms(cue.getDouble("start"))
            val e = ms(cue.getDouble("end"))
            val masked = Align.maskCue(text, wi, s, e, words, bleeped, orphans)
            val warn = Align.maskWarning(text, wi, s, e, words, bleeped, orphans)
            if (masked != c.getString("masked") || warn != c.getBoolean("warn")) bad += "${c.getString("name")}: got \"$masked\" warn=$warn, want \"${c.getString("masked")}\" warn=${c.getBoolean("warn")}"
        }
        assertEquals(bad.joinToString("\n"), 0, bad.size)
    }
}
