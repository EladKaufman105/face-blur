package com.elad.faceblur.subs

import com.elad.faceblur.edit.Cue
import com.elad.faceblur.edit.SplitRule
import com.elad.faceblur.edit.Subtitles
import org.junit.Assert.assertNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubLanguagesTest {
    @Test
    fun speechCodeForcesAKnownLanguageAndOtherwiseDetects() {
        assertEquals("ar", SubLanguages.speechCode("ar"))
        assertEquals("ru", SubLanguages.speechCode("ru"))
        // Persian isn't offered any more: an old choice is automatic.
        assertEquals("auto", SubLanguages.speechCode("fa"))
        assertEquals("he", SubLanguages.speechCode("he"))
        assertEquals("en", SubLanguages.speechCode("en"))
        assertEquals("auto", SubLanguages.speechCode("auto"))
        assertEquals("auto", SubLanguages.speechCode(null))
        assertEquals("auto", SubLanguages.speechCode("xx"))
    }

    @Test
    fun speechChoicesAreInTheWebsOrder() {
        assertEquals(listOf("auto", "he", "ar", "en", "ru"), SubLanguages.SPEECH)
        assertEquals(setOf("he", "en", "ar", "ru"), SubLanguages.TRANSLATION.toSet())
    }

    @Test
    fun targetIsEnglishExceptForEnglishSpeechAndAPick() {
        assertEquals("en", SubLanguages.target("he", null))
        assertEquals("en", SubLanguages.target("ar", null))
        assertEquals("en", SubLanguages.target("fa", null))
        assertEquals("he", SubLanguages.target("en", null))
        assertEquals("ar", SubLanguages.target("he", "ar"))
        assertEquals("ru", SubLanguages.target("en", "ru"))
        assertEquals("en", SubLanguages.target("ru", null))
        assertEquals("he", SubLanguages.target("ru", "he"))
        assertEquals("he", SubLanguages.target("en", "fa"))
        assertEquals("he", SubLanguages.target("ar", "he"))
        // A pick equal to the source falls back to the automatic target; a bad pick is ignored.
        assertEquals("en", SubLanguages.target("ar", "ar"))
        assertEquals("he", SubLanguages.target("en", "en"))
        assertEquals("en", SubLanguages.target("fa", "xx"))
    }

    @Test
    fun scriptLangReadsTheLetters() {
        assertEquals("he", SubLanguages.scriptLang("שלום עולם"))
        assertEquals("ar", SubLanguages.scriptLang("مرحبا بالعالم"))
        // پ چ ژ گ ک ی only Persian has.
        assertEquals("fa", SubLanguages.scriptLang("سلام چطوری"))
        assertEquals("fa", SubLanguages.scriptLang("گربه"))
        assertEquals("en", SubLanguages.scriptLang("Hello"))
        assertEquals("", SubLanguages.scriptLang("123 ..."))
        assertEquals("ru", SubLanguages.scriptLang("Привет, мир"))
        assertEquals("ru", SubLanguages.scriptLang("Ёлка"))
        assertEquals("ru", SubLanguages.scriptLang("Это мой iPhone"))
        assertEquals("en", SubLanguages.scriptLang("Hello world Привет"))
        // The script with most of the letters wins.
        assertEquals("ar", SubLanguages.scriptLang("مرحبا بك iPhone"))
        assertEquals("en", SubLanguages.scriptLang("Hello world مرحبا"))
    }

    /** Persian is told by a clear share of evidence over the whole text, never by one letter (web/tests/russian.cjs has the same texts). */
    @Test
    fun arabicIsNotTakenForPersianByOneLetter() {
        for (ar in listOf("وصلت السيارة إلى الگراج", "هذا الگراج كبير جدا", "نحن نأكل پيتزا كل يوم", "أین السیارة الجدیدة یا صدیقی", "ذهبنا الی المدرسة فی الصباح", "مرحبا بکم")) {
            assertEquals(ar, "ar", SubLanguages.scriptLang(ar))
        }
        for (fa in listOf("ما پروژه را در سال 2027 افتتاح می‌کنیم", "سلام چطوری", "امروز خانه جدید را به شما نشان می‌دهیم", "این خیلی خوب است")) {
            assertEquals(fa, "fa", SubLanguages.scriptLang(fa))
        }
    }

    /** Persian written without half spaces, and the words of it that Arabic also has (the same texts as web/tests/russian.cjs). */
    @Test
    fun persianWithoutHalfSpacesIsStillPersian() {
        val noHalf = listOf("سلام امروز هوا در تهران سرد بود", "و مردم در خانه ماندند", "فردا هم باران می بارد")
        for (fa in listOf(noHalf.joinToString(" "), noHalf[0], noHalf[2])) assertEquals(fa, "fa", SubLanguages.scriptLang(fa))
        val arabic = listOf(
            "هم هنا", "اين رحت", "هاي شنو", "ها شلونك", "اما بعد", "به ناخذ", "تا", "هم ما يدرون", "ذهب الولد إلى البيت وأخذ به", "هم في المدرسة اما انا فلا",
        )
        for (ar in arabic) assertEquals(ar, "ar", SubLanguages.scriptLang(ar))
    }

    /** Known Arabic speech outweighs how a line of unknown language looks; a part of a document goes by the whole of it. */
    @Test
    fun theDocumentsDecision() {
        assertFalse(SubLanguages.persianDocument(listOf("ar", ""), listOf("مرحبا", "سلام چطوری")))
        val line = listOf("سلام چطوری" to "")
        assertEquals("ar", SubtitleEngine.items(line, listOf(""), null, persianDocument = false)[0]!!.from)
        assertNull(SubtitleEngine.items(listOf("پيتزا" to ""), listOf(""), null, persianDocument = true)[0])
    }

    @Test
    fun directionComesFromTheFirstLetter() {
        assertTrue(SubLanguages.isRtlText("  مرحبا"))
        assertTrue(SubLanguages.isRtlText("\"שלום\""))
        assertFalse(SubLanguages.isRtlText("Hello مرحبا"))
        assertFalse(SubLanguages.isRtlText("123"))
        assertFalse(SubLanguages.isRtlText("«Привет» שלום"))
        assertTrue(SubLanguages.isRtlText("שלום Привет"))
        assertFalse(SubLanguages.isRtl("ru"))
        assertTrue(SubLanguages.isRtl("ar") && SubLanguages.isRtl("fa") && SubLanguages.isRtl("he"))
        assertFalse(SubLanguages.isRtl("en"))
    }

    @Test
    fun onlyRealArabicLettersCount() {
        // The BOM, non-characters, and symbols or digits of the Arabic blocks are not letters.
        assertEquals("", SubLanguages.scriptLang("\uFEFF"))
        assertEquals("", SubLanguages.scriptLang("\uFDD0\uFDEF"))
        assertEquals("", SubLanguages.scriptLang("\u0660\u0661\u06DD"))
        assertEquals("ar", SubLanguages.scriptLang("\uFEFB\uFEFC"))
        assertEquals("ar", SubLanguages.scriptLang("\uFEFFمرحبا"))
    }

    @Test
    fun arabicQuestionMarkEndsASentence() {
        assertTrue(SubLanguages.endsSentence("كيف؟"))
        assertTrue(SubLanguages.endsSentence("چطوری؟ "))
        assertTrue(SubLanguages.endsSentence("end."))
        assertFalse(SubLanguages.endsSentence("مرحبا،"))
    }
}

class ArabicSubtitlesTest {
    private fun w(start: Long, end: Long, text: String) = Triple(start, end, text)

    @Test
    fun lineLanguageKeepsArabicAndPersianApart() {
        assertEquals("ar", SubtitleEngine.lineLanguage("مرحبا بالعالم", "ar"))
        // The model's own language wins for a loan word with a Persian-only letter.
        assertEquals("ar", SubtitleEngine.lineLanguage("نحن نأكل پيتزا", "ar"))
        assertEquals("fa", SubtitleEngine.lineLanguage("سلام چطوری", "fa"))
        assertEquals("ar", SubtitleEngine.lineLanguage("مرحبا", "auto"))
        assertEquals("he", SubtitleEngine.lineLanguage("שלום world עולם", "he"))
        assertEquals("en", SubtitleEngine.lineLanguage("Hello עולם", "he"))
        // Latin letters in speech that is in another language are names, not English speech.
        // Arabic letters in a language that is neither Arabic nor Persian (Urdu, Pashto, Kurdish): not translated as one.
        assertEquals("", SubtitleEngine.lineLanguage("یہ اردو ہے", "ur"))
        assertEquals("", SubtitleEngine.lineLanguage("مرحبا", "ps"))
        assertEquals("ar", SubtitleEngine.lineLanguage("مرحبا", ""))
        assertEquals("", SubtitleEngine.lineLanguage("iPhone", "ar"))
        assertEquals("", SubtitleEngine.lineLanguage("...", "ar"))
    }

    @Test
    fun lineLanguageKeepsRussianAndNotOtherCyrillicLanguages() {
        assertEquals("ru", SubtitleEngine.lineLanguage("Привет мир", "ru"))
        assertEquals("ru", SubtitleEngine.lineLanguage("Привет мир", "auto"))
        // Cyrillic letters in another language (Ukrainian, Bulgarian...): not translated as Russian.
        assertEquals("", SubtitleEngine.lineLanguage("Привіт світ", "uk"))
        assertEquals("", SubtitleEngine.lineLanguage("Здравей свят", "bg"))
        assertEquals("", SubtitleEngine.lineLanguage("iPhone", "ru"))
    }

    @Test
    fun russianSpeechIsTheHeSlotAndRunsLeftToRight() {
        val c = Cue(1, 0, 2000, "Привет мир", "Hello world", 1, "ru")
        assertEquals("Привет мир", c.srcText)
        assertEquals("Hello world", c.otherText)
        assertTrue(c.spokenLtr)
        assertFalse(Cue(2, 0, 2000, "سلام", "שלום", 2, "fa").spokenLtr)
        assertEquals("**** мир", Subtitles.mask("Алёна мир", setOf(0)))
    }

    @Test
    fun russianSrtIsSpokenInRussianAndNamedByIt() {
        val cues = Srt.toNewCues(Srt.parse("1\n00:00:01,000 --> 00:00:02,000\nПривет мир\n"))
        assertEquals("ru", cues[0].src)
        assertEquals("Привет мир", cues[0].he)
        assertEquals("", cues[0].en)
        val pair = listOf(Cue(1, 0, 1000, "Привет", "Hello", 1, "ru"))
        assertEquals(listOf("ru", "en"), Srt.files(pair).map { it.tag })
    }

    /** What an older version made in Persian is kept, but never translated, and "fa" as a pick is no pick. */
    @Test
    fun persianIsNeverTranslated() {
        val pairs = listOf("سلام چطوری" to "", "سلام" to "", "مرحبا" to "")
        val items = SubtitleEngine.items(pairs, listOf("", "fa", "ar"), "fa")
        assertNull(items[0])
        assertNull(items[1])
        assertEquals("en", items[2]!!.to)
    }

    @Test
    fun sentencesBreakAfterAnArabicQuestionMarkAndAPause() {
        val words = listOf(
            w(0, 400, "كيف"), w(400, 800, "حالك؟"), w(900, 1300, "أنا"), w(1300, 1700, "بخير"),
            w(3000, 3400, "شكرا"),
        )
        val s = SubtitleEngine.sentences(words)
        assertEquals(listOf("كيف حالك؟", "أنا بخير", "شكرا"), s.map { it.text })
        assertEquals(2, s[0].words.size)
        // The next appears 0.15 s before its word (no sound here), and the one before leaves then: none over the next one, else at least 0.8 s on screen.
        assertEquals(listOf(0L, 750L, 2850L), s.map { it.startMs })
        assertEquals(750L, s[0].endMs)
        assertTrue(s[1].endMs - s[1].startMs >= 800)
        assertTrue(s[1].endMs <= s[2].startMs)
    }

    @Test
    fun sentencesBreakBeforePassing64Characters() {
        val words = (0 until 20).map { w(it * 300L, it * 300L + 250, "كلمات") }
        val s = SubtitleEngine.sentences(words)
        assertTrue(s.size > 1)
        assertTrue(s.all { it.text.length <= 64 })
        assertEquals(20, s.sumOf { it.words.size })
    }

    /** A sentence cut for its length leaves no word alone (the same cases as the web's tests/cuehold.cjs). */
    @Test
    fun noWordIsLeftAloneAfterACutForLength() {
        fun texts(s: String) = SubtitleEngine.sentences(s.split(" ").mapIndexed { i, x -> w(i * 300L, i * 300L + 250, x) }).map { it.text }
        assertEquals(
            listOf("זה המפל הנסתר שחברים שלכם לא מספרים לכם עליו וואו,", "וואו איזה יופי"),
            texts("זה המפל הנסתר שחברים שלכם לא מספרים לכם עליו וואו, וואו איזה יופי"),
        )
        assertEquals(
            listOf("עונת השיטפונה וגם פה בבסיסי צה\"ל יש נופים מרהיבים,", "ריחות ניחוחיים,"),
            texts("עונת השיטפונה וגם פה בבסיסי צה\"ל יש נופים מרהיבים, ריחות ניחוחיים,"),
        )
        // A one-word sentence of its own stays one.
        assertEquals(listOf("שלום לכולם.", "וואו!", "יפה מאוד"), texts("שלום לכולם. וואו! יפה מאוד"))
        assertEquals(1, SubtitleEngine.takeAlong(listOf("אחת", "שתיים", "שלוש"), "ארבע"))
        assertEquals(0, SubtitleEngine.takeAlong(listOf("אחת", "שתיים"), "שלוש"))
    }

    @Test
    fun splitByCharactersWorksOnArabicWords() {
        val ws = Subtitles.words("مرحبا بكم في برنامجنا اليوم")
        val b = Subtitles.bounds(ws, SplitRule(0, 12))
        assertEquals(0, b.first())
        assertEquals(ws.size, b.last())
        for (i in 0 until b.size - 1) {
            val line = ws.subList(b[i], b[i + 1]).joinToString(" ")
            // A line is over the limit only if it is one word.
            assertTrue(line.length <= 12 || b[i + 1] - b[i] == 1)
        }
    }

    @Test
    fun maskHidesTheWholeWordWithItsDiacritics() {
        assertEquals("قال ****", Subtitles.mask("قال كَلْبَ", setOf(1)))
        assertEquals("«****»،", Subtitles.mask("«كَتَبَ»،", setOf(0)))
        assertEquals("**** שלום", Subtitles.mask("שָׁלוֹם שלום", setOf(0)))
        assertEquals("a **** c", Subtitles.mask("a b c", setOf(1)))
    }

    @Test
    fun arabicSpeechIsTheHeSlotWithItsTranslationInTheOtherOne() {
        val c = Cue(1, 0, 2000, "مرحبا بالعالم", "Hello world", 1, "ar")
        assertEquals("مرحبا بالعالم", c.srcText)
        assertEquals("Hello world", c.otherText)
        // The translation of a Persian line into Hebrew sits in the other slot too.
        val f = Cue(2, 0, 2000, "سلام", "שלום", 2, "fa")
        assertEquals("سلام", f.srcText)
        assertEquals("שלום", f.otherText)
        // Emptying the spoken text leaves it empty, not the translation.
        f.he = ""
        assertEquals("", f.srcText)
    }

    @Test
    fun translationItemsGetTheirLanguagesAndTargets() {
        val pairs = listOf(
            "مرحبا" to "",
            "" to "Hello",
            "Привет" to "",
            "שלום" to "",
            "done" to "גמור",
            "" to "",
        )
        val srcs = listOf("ar", "en", "ru", "", "he", "")
        val items = SubtitleEngine.items(pairs, srcs, null)
        assertEquals("ar", items[0]!!.from); assertEquals("en", items[0]!!.to); assertEquals("مرحبا", items[0]!!.text)
        assertEquals("en", items[1]!!.from); assertEquals("he", items[1]!!.to); assertEquals("Hello", items[1]!!.text)
        assertEquals("ru", items[2]!!.from); assertEquals("en", items[2]!!.to)
        // No language on the line: read from the letters.
        assertEquals("he", items[3]!!.from)
        assertNull(items[4])
        assertNull(items[5])
        // Every direction between the four languages.
        val pick = SubtitleEngine.items(pairs, srcs, "ru")
        assertEquals("ru", pick[0]!!.to)
        assertEquals("ru", pick[1]!!.to)
        // A pick equal to the source: the automatic target.
        assertEquals("en", pick[2]!!.to)
        assertEquals("ru", pick[3]!!.to)
    }

    @Test
    fun importedArabicSrtStaysArabicWithAPersianLookingLine() {
        val cues = Srt.toNewCues(Srt.parse("1\n00:00:01,000 --> 00:00:02,000\nمرحبا\n\n2\n00:00:03,000 --> 00:00:04,000\nسلام چطوری\n"))
        assertEquals("ar", cues[0].src)
        assertEquals("مرحبا", cues[0].he)
        assertEquals("", cues[0].en)
        assertEquals("ar", cues[1].src)
        assertEquals("سلام چطوری", cues[1].he)
    }

    /** One language for the whole file: a short line goes with the rest of it. */
    @Test
    fun anImportedSrtIsArabicOrPersianAsAWhole() {
        fun srcs(vararg lines: String) = Srt.toNewCues(lines.map { Srt.Item(0, 1000, it) }).map { it.src }
        assertEquals(listOf("ar", "ar"), srcs("وصلت السيارة إلى البيت", "پيتزا"))
        assertEquals(listOf("fa", "fa"), srcs("امروز خانه جدید را به شما نشان می‌دهیم", "سلام"))
    }

    /** Old cues that say Persian stay so; lines of unknown language go with their document. */
    @Test
    fun unknownLinesGoWithTheirDocument() {
        val persian = SubtitleEngine.items(listOf("امروز خانه را می‌بینیم" to "", "سلام" to ""), listOf("", ""), null)
        assertNull(persian[0])
        assertNull(persian[1])
        val arabic = SubtitleEngine.items(listOf("وصلت السيارة إلى البيت" to "", "پيتزا" to ""), listOf("", ""), null)
        assertEquals(listOf("ar", "ar"), arabic.map { it!!.from })
        val old = SubtitleEngine.items(listOf("سلام" to "", "مرحبا" to ""), listOf("fa", ""), null)
        assertNull(old[0])
        assertNull(old[1])
    }

    @Test
    fun srtFilesAreNamedByTheirLanguage() {
        val cues = listOf(Cue(1, 0, 1000, "مرحبا", "Hello", 1, "ar"))
        assertEquals("ar", Srt.tag(cues, english = false))
        assertEquals("en", Srt.tag(cues, english = true))
        assertEquals("he", Srt.tag(emptyList(), english = false))
        val fa = listOf(Cue(1, 0, 1000, "سلام چطوری", "שלום", 1, "fa"))
        assertEquals("fa", Srt.tag(fa, english = false))
        assertEquals("he", Srt.tag(fa, english = true))
    }

    @Test
    fun srtFilesAreNamedByTheMajorityScriptAndNeverRepeated() {
        // The first line is English, most are Arabic; a line with no letters is skipped.
        val mixed = listOf(
            Cue(1, 0, 1000, "Hello", "", 1, "he"), Cue(2, 1000, 2000, "مرحبا", "", 2, "ar"),
            Cue(3, 2000, 3000, "123", "", 3, "he"), Cue(4, 3000, 4000, "شكرا", "", 4, "ar"),
        )
        assertEquals("ar", Srt.tag(mixed, english = false))
        // Both slots the same text: one file.
        val same = listOf(Cue(1, 0, 1000, "Hello", "Hello", 1, ""))
        assertEquals(1, Srt.files(same).size)
        // Two files of the same language: distinct names.
        val twice = listOf(Cue(1, 0, 1000, "Hi", "Hello", 1, ""))
        assertEquals(listOf("en", "en2"), Srt.files(twice).map { it.tag })
        // An Arabic text and its English translation.
        val pair = listOf(Cue(1, 0, 1000, "مرحبا", "Hello", 1, "ar"))
        assertEquals(listOf("ar", "en"), Srt.files(pair).map { it.tag })
        assertTrue(Srt.files(emptyList()).isEmpty())
    }
}
