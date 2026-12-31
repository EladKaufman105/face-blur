package com.elad.faceblur

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.elad.faceblur.models.ModelSeed
import com.elad.faceblur.models.ModelStore
import com.elad.faceblur.models.PackId
import com.elad.faceblur.subs.SubtitleEngine
import com.elad.faceblur.subs.TranslateNative
import com.elad.faceblur.subs.Translator
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Real translation on the device: the app's engine (libonit_translate.so) and the registry's
 * models, installed from the test assets. No network. What is asked of the output is what must
 * hold whatever the wording: the numbers, the script, the shape.
 */
@RunWith(AndroidJUnit4::class)
class TranslationEngineTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val packs = listOf(PackId.TRANSLATE_HE, PackId.TRANSLATE_AR, PackId.TRANSLATE_RU)

    @Before
    fun seed() = ModelSeed.install(packs)

    private fun translate(from: String, to: String, vararg texts: String): List<String> {
        val start = System.currentTimeMillis()
        val out = runBlocking { Translator.translate(ctx, texts.map { SubtitleEngine.Item(it, from, to) }) }
        android.util.Log.i("FaceBlur", "translate $from>$to ${System.currentTimeMillis() - start}ms: ${texts.zip(out)}")
        return out
    }

    /** A number's thousands may be grouped with a comma or, in Russian, a space ("1 250"). */
    private fun numbers(s: String) = Regex("\\d+(?:[.,]\\d+)*")
        .findAll(s.replace(Regex("(?<=\\d)[ \u00A0\u202F](?=\\d{3}(?!\\d))"), "")).map { it.value.replace(",", "") }.toSet()

    private fun check(from: String, to: String, vararg texts: String) {
        val out = translate(from, to, *texts)
        assertEquals(texts.size, out.size)
        val script: (Char) -> Boolean = when (to) {
            "he" -> { c -> c in 'א'..'ת' }
            "ar" -> { c -> c in '\u0621'..'\u064A' }
            "ru" -> { c -> c in '\u0400'..'\u04FF' }
            else -> { c -> c in 'a'..'z' || c in 'A'..'Z' }
        }
        for ((source, result) in texts.zip(out)) {
            assertTrue("$source -> $result: not in $to", result.any(script))
            assertTrue("$source -> $result: numbers lost", numbers(result).containsAll(numbers(source)))
            if (!source.endsWith(".")) assertFalse("$source -> $result: a full stop was added", result.endsWith("."))
        }
    }

    @Test
    fun hebrewToEnglish() = check("he", "en", "בשנת 2027 נפתח את הפרויקט", "המחיר עלה ב-15% ועכשיו הוא 1,250 שקלים.", "שילמנו $3,400 על זה")

    @Test
    fun englishToHebrew() = check("en", "he", "We will open the project in 2027.", "The price rose 15% to $1,250.")

    @Test
    fun arabicToHebrewThroughEnglish() = check("ar", "he", "سنفتتح المشروع في عام 2027", "ارتفع السعر بنسبة 15% إلى 1250 دولاراً")

    @Test
    fun russianToEnglish() = check("ru", "en", "Мы откроем проект в 2027 году", "Цена выросла на 15% и теперь составляет 1250 долларов.", "Привет всем, добро пожаловать на наш канал")

    @Test
    fun englishToRussian() = check("en", "ru", "We will open the project in 2027.", "The price rose 15% to $1,250.", "Hello everyone, welcome to our channel")

    @Test
    fun russianToHebrewThroughEnglish() = check("ru", "he", "Мы откроем проект в 2027 году", "Цена выросла на 15% и достигла 1250 долларов", "Сегодня мы покажем вам наш новый дом")

    @Test
    fun hebrewToRussianThroughEnglish() = check("he", "ru", "בשנת 2027 נפתח את הפרויקט", "המחיר עלה ב-15% והגיע ל-1250 דולר", "שלום לכולם, ברוכים הבאים לערוץ שלנו")

    @Test
    fun arabicToRussianThroughEnglish() = check("ar", "ru", "سنفتتح المشروع في عام 2027", "ارتفع السعر بنسبة 15% إلى 1250 دولاراً", "مرحباً بكم جميعاً في قناتنا")

    @Test
    fun russianToArabicThroughEnglish() = check("ru", "ar", "Мы откроем проект в 2027 году", "Цена выросла на 15% и достигла 1250 долларов", "Привет всем, добро пожаловать на наш канал")

    /** The engine leaves the process's crash handling alone: a native crash anywhere stays Android's to report. */
    @Test
    fun translatingKeepsTheCrashHandlers() {
        val before = TranslateNative.crashHandlers()
        check("he", "en", "בשנת 2027 נפתח את הפרויקט")
        val after = TranslateNative.crashHandlers()
        assertArrayEquals(before, after)
        // Also when an earlier test of this process already translated: neither handler is the engine's own.
        assertEquals(0L, after[3])
    }

    /** Line breaks and empty lines stay, and the models are freed after each translation (the packs can be deleted). */
    @Test
    fun shapeStaysAndThePackIsReleased() {
        val out = translate("he", "en", "שלום לכולם\n\n2027").single().split("\n")
        assertEquals(3, out.size)
        assertEquals("", out[1])
        assertEquals("2027", out[2])
        for (id in packs) assertFalse(id.key, ModelStore.get(ctx).inUse(id))
    }
}
