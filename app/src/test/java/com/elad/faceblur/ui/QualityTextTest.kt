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
    private val plain = "דוחס בקצב של המקור, כך שהאיכות כמעט זהה."
    private val scaled = "קצב המקור, מוקטן לפי הגודל ומספר הפריימים."
    private val saver = "חצי מהקצב של \"גבוהה\": פרטים קטנים ותנועה מהירה עלולים להיראות פחות חדים."
    private val floor = "זה הקצב הנמוך ביותר שמקודדים בו."

    private class Video(val w: Int = 1920, val h: Int = 1080, val bitrate: Int = 8_000_000, val hevc: Boolean = false, val resultMs: Long = 60_000L)

    private class Case(val name: String, val video: Video, val options: ExportOptions, val line: String, val same: String?, val note: String?)

    private fun clean(s: String) = s.replace("\u2066", "").replace("\u2069", "").replace('\u00A0', ' ')

    @Test
    fun whatIsSaidIsTrueForTheVideo() {
        I18n.lang = Lang.HE
        val wide = Video()
        val cut = Video(resultMs = 30_000L)
        val original = ExportOptions()
        val high = ExportOptions(quality = ExportQuality.HIGH)
        val low = ExportOptions(quality = ExportQuality.SAVER)
        val unknown = Video(bitrate = 0)
        val tiny = Video(640, 360, 300_000)
        val cases = listOf(
            Case("unchanged, original", wide, original, "1080p כמו במקור · 8.0 Mbps · בערך 61 MB", null, plain),
            Case("unchanged, high", wide, high, "1080p כמו במקור · 8.0 Mbps · בערך 61 MB", sameSource, null),
            Case("unchanged, saver", wide, low, "1080p כמו במקור · 4.0 Mbps · בערך 31 MB (חצי מהמקור)", null, saver),
            Case("720p, original", wide, original.copy(shortSide = 720), "720p (במקור 1080p) · 3.6 Mbps · בערך 28 MB", null, scaled),
            Case("720p, high", wide, high.copy(shortSide = 720), "720p (במקור 1080p) · 3.6 Mbps · בערך 28 MB", sameOption, null),
            Case("720p, saver", wide, low.copy(shortSide = 720), "720p (במקור 1080p) · 1.8 Mbps · בערך 14 MB (חצי מ\"כמו המקור\")", null, saver),
            Case("9:16 crop, saver", wide, low.copy(aspect = ExportAspect.VERTICAL), "608p (במקור 1080p) · 1.3 Mbps · בערך 10 MB (חצי מ\"כמו המקור\")", null, saver),
            Case("1:1 crop keeps the short side, saver", wide, low.copy(aspect = ExportAspect.SQUARE), "1080p · 2.3 Mbps · בערך 18 MB (חצי מ\"כמו המקור\")", null, saver),
            Case("24 fps, saver", wide, low.copy(fps = 24), "1080p כמו במקור · 24 fps · 3.5 Mbps · בערך 27 MB (חצי מ\"כמו המקור\")", null, saver),
            Case("cuts, saver", cut, low, "1080p כמו במקור · 4.0 Mbps · בערך 15 MB (חצי מ\"כמו המקור\")", null, saver),
            Case("cuts, high", cut, high, "1080p כמו במקור · 8.0 Mbps · בערך 30 MB", sameOption, null),
            Case("HEVC, saver", wide, low.copy(codec = ExportCodec.HEVC), "1080p כמו במקור · 2.6 Mbps · בערך 21 MB (34% מ\"כמו המקור\")", null, saver),
            Case("HEVC source as H.264, original", Video(hevc = true), original.copy(codec = ExportCodec.H264), "1080p כמו במקור · 8.0 Mbps · בערך 61 MB", null, "דוחס בקצב של המקור."),
            Case("720p, 24 fps, cuts, HEVC, saver", cut, low.copy(shortSide = 720, fps = 24, codec = ExportCodec.HEVC), "720p (במקור 1080p) · 24 fps · 1.0 Mbps · בערך 4.3 MB (36% מ\"כמו המקור\")", null, saver),
            Case("9:16, 24 fps, high", wide, high.copy(aspect = ExportAspect.VERTICAL, fps = 24), "608p (במקור 1080p) · 24 fps · 2.2 Mbps · בערך 18 MB", sameOption, null),
            Case("unknown bitrate, original", unknown, original, "1080p כמו במקור · 11.3 Mbps · בערך 86 MB", null, "קצב המקור לא ידוע, אז נבחר קצב גבוה."),
            Case("unknown bitrate, high", unknown, high, "1080p כמו במקור · 8.1 Mbps · בערך 62 MB (72% מ\"כמו המקור\")", null, "קצב המקור לא ידוע, אז נבחר קצב מומלץ."),
            Case("at the floor, original", tiny, original, "360p כמו במקור · 0.5 Mbps · בערך 4.7 MB", null, floor),
            Case("at the floor, saver", tiny, low, "360p כמו במקור · 0.5 Mbps · בערך 4.7 MB", sameOption, null),
        )
        val wrong = cases.mapNotNull { c ->
            val v = c.video
            val info = VideoInfo(
                Uri.parse("file:///x.mp4"), "x", v.w, v.h, 0, 60_000L, if (v.bitrate > 0) v.bitrate + 128_000 else 0, false, 30f, null,
                if (v.hevc) "video/hevc" else "video/avc",
            )
            val chosen = c.options.qualityEstimates(info, v.resultMs).first { it.quality == c.options.quality }
            val got = listOf(
                clean(qualityLine(info, c.options, chosen, v.resultMs)),
                if (chosen.sameAsOriginal) sameText(info, c.options, v.resultMs) else null,
                qualityNoteText(c.options.quality, c.options.qualityCase(info), chosen.sameAsOriginal),
            )
            val want = listOf(c.line, c.same, if (c.note != null) "${c.note} $stays" else stays)
            if (got == want) null else "${c.name}\n  got  $got\n  want $want"
        }
        assertEquals("", wrong.joinToString("\n"))
    }
}
