package com.elad.faceblur.subs

import com.elad.faceblur.edit.TimedWord
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * The check of a translation after a bleep, with the vectors the web's tests/retranslate.cjs reads too
 * (shared/vectors/knownwords/check.json): a false alarm only brings the approve button back, a miss shows a bleeped word.
 */
class KnownWordsTest {
    private fun vectors(): JSONObject {
        var d: File? = File("").absoluteFile
        while (d != null) {
            val f = File(d, "shared/vectors/knownwords/check.json")
            if (f.exists()) return JSONObject(f.readText())
            d = d.parentFile
        }
        error("shared/vectors/knownwords/check.json not found")
    }

    private fun rows(a: JSONArray) = (0 until a.length()).map { i -> a.getJSONArray(i).let { r -> (0 until r.length()).map { r.getString(it) } } }

    private fun caught(r: List<String>) = KnownWords.mentions(r[1], KnownWords.of(listOf(r[0])))

    private fun says(r: List<String>) = Align.says(r[1], listOf(SpokenWord(TimedWord(0, 900), r[0])), setOf(0))

    @Test
    fun everyVector() {
        val v = vectors()
        assertEquals(emptyList<Any>(), rows(v.getJSONArray("mentioned")).filterNot(::caught))
        assertEquals(emptyList<Any>(), rows(v.getJSONArray("clear")).filter(::caught))
        assertEquals(emptyList<Any>(), rows(v.getJSONArray("says")).filterNot(::says))
        assertEquals(emptyList<Any>(), rows(v.getJSONArray("saysNot")).filter(::says))
        val answers = v.getJSONObject("answers")
        assertEquals(emptyList<Any>(), rows(answers.getJSONArray("usable")).filterNot { KnownWords.usableAnswer(it[0], it[1], it[2]) })
        assertEquals(emptyList<Any>(), rows(answers.getJSONArray("unusable")).filter { KnownWords.usableAnswer(it[0], it[1], it[2]) })
    }
}
