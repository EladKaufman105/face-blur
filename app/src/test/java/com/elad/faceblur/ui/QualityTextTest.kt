package com.elad.faceblur.ui

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elad.faceblur.edit.ExportAspect
import com.elad.faceblur.i18n.I18n
import com.elad.faceblur.i18n.Lang
import com.elad.faceblur.pipeline.ExportCodec
import com.elad.faceblur.pipeline.ExportOptions
import com.elad.faceblur.pipeline.ExportQuality
import com.elad.faceblur.pipeline.VideoInfo
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** What the export sheet says about the chosen quality (the web app's tests/quality.cjs has the same table). */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class QualityTextTest {
    @After fun reset() { I18n.lang = Lang.HE }

    private val stays = "הרזולוציה לא משתנה כאן, היא נבחרת למעלה."
    private val sameSource = "הסרטון כבר דחוס, אז אין הבדל מהמקור"
    private val sameOption = "הסרטון כבר דחוס, אז אין הבדל מ\"כמו המקור\""

    private class Video(val w: Int = 1920, val h: Int = 1080, val bitrate: Int = 8_000_000, val hevc: Boolean = false, val resultMs: Long = 60_000L)

    private class Case(val name: String, val video: Video, val options: ExportOptions, val same: String?)

    /** What the export sheet says under the quality: that it makes no difference (the web's tests/quality.cjs has the same table). */
    @Test
    fun noDifferenceIsSaidWhereItIsTrue() {
        I18n.lang = Lang.HE
        val wide = Video()
        val cut = Video(resultMs = 30_000L)
        val original = ExportOptions()
        val high = ExportOptions(quality = ExportQuality.HIGH)
        val low = ExportOptions(quality = ExportQuality.SAVER)
        val unknown = Video(bitrate = 0)
        val tiny = Video(640, 360, 300_000)
        val cases = listOf(
            Case("unchanged, original", wide, original, null),
            Case("unchanged, high", wide, high, sameSource),
            Case("unchanged, saver", wide, low, null),
            Case("720p, original", wide, original.copy(shortSide = 720), null),
            Case("720p, high", wide, high.copy(shortSide = 720), sameOption),
            Case("720p, saver", wide, low.copy(shortSide = 720), null),
            Case("9:16 crop, saver", wide, low.copy(aspect = ExportAspect.VERTICAL), null),
            Case("1:1 crop keeps the short side, saver", wide, low.copy(aspect = ExportAspect.SQUARE), null),
            Case("24 fps, saver", wide, low.copy(fps = 24), null),
            Case("cuts, saver", cut, low, null),
            Case("cuts, high", cut, high, sameOption),
            Case("HEVC, saver", wide, low.copy(codec = ExportCodec.HEVC), null),
            Case("HEVC source as H.264, original", Video(hevc = true), original.copy(codec = ExportCodec.H264), null),
            Case("720p, 24 fps, cuts, HEVC, saver", cut, low.copy(shortSide = 720, fps = 24, codec = ExportCodec.HEVC), null),
            Case("9:16, 24 fps, high", wide, high.copy(aspect = ExportAspect.VERTICAL, fps = 24), sameOption),
            Case("unknown bitrate, original", unknown, original, null),
            Case("unknown bitrate, high", unknown, high, null),
            Case("at the floor, original", tiny, original, null),
            Case("at the floor, saver", tiny, low, sameOption),
        )
        val wrong = cases.mapNotNull { c ->
            val v = c.video
            val info = VideoInfo(
                Uri.parse("file:///x.mp4"), "x", v.w, v.h, 0, 60_000L, if (v.bitrate > 0) v.bitrate + 128_000 else 0, false, 30f, null,
                if (v.hevc) "video/hevc" else "video/avc",
            )
            val chosen = c.options.qualityEstimates(info, v.resultMs).first { it.quality == c.options.quality }
            val got = if (chosen.sameAsOriginal) sameText(info, c.options, v.resultMs) else null
            if (got == c.same) null else "${c.name}: got $got, want ${c.same}"
        }
        assertEquals("", wrong.joinToString("\n"))
    }

    /** What a quality does, as the template editor says it (no video). */
    @Test
    fun whatAQualityDoes() {
        I18n.lang = Lang.HE
        val high = "אם הסרטון המקורי כבד, הוא נדחס יותר והקובץ קטן יותר."
        for ((quality, scaled, note) in listOf(
            Triple(ExportQuality.ORIGINAL, false, "דוחס בקצב של המקור, כך שהאיכות כמעט זהה."),
            Triple(ExportQuality.ORIGINAL, true, "קצב המקור, מוקטן לפי הגודל ומספר הפריימים."),
            Triple(ExportQuality.HIGH, false, high),
            Triple(ExportQuality.HIGH, true, high),
            Triple(ExportQuality.SAVER, false, "חצי מהקצב של \"מאוזנת\": פרטים קטנים ותנועה מהירה עלולים להיראות פחות חדים."),
        )) assertEquals("$note $stays", qualityNoteText(quality, scaled))
    }
}
