package com.elad.faceblur

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.elad.faceblur.models.ModelSeed
import com.elad.faceblur.models.PackId
import com.elad.faceblur.subs.SubtitleEngine
import com.elad.faceblur.subs.Translator
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith

/** Temporary: prints what the real engine makes of a masked word. Not for merging. */
@RunWith(AndroidJUnit4::class)
class MaskProbeTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext

    private fun run(from: String, to: String, texts: List<String>) {
        val out = runBlocking { Translator.translate(ctx, texts.map { SubtitleEngine.Item(it, from, to) }) }
        texts.zip(out).forEachIndexed { i, (a, b) -> android.util.Log.i("MASKPROBE", "$from>$to|$i|$a|$b") }
    }

    @Test
    fun probe() {
        ModelSeed.install(listOf(PackId.TRANSLATE_HE, PackId.TRANSLATE_AR, PackId.TRANSLATE_RU))
        val he = listOf(
            "היום פגשתי את **** בבית הספר", "**** אמר שהוא יגיע מחר", "אני גר ליד ****", "הלכנו עם **** לסרט",
            "ה**** שלנו נמצא בתל אביב", "נתתי את זה ל**** אתמול", "ו**** גם בא איתנו", "זה הבית של ****.",
            "****, בוא הנה!", "מה **** אמרה לך?", "הוא עובד ב**** כבר שנה", "אני לא אוהב את **** הזה",
            "נסענו מ**** לחיפה", "**** ו-**** הם חברים טובים", "תתקשר ל-**** עכשיו", "****",
        )
        val en = listOf(
            "Today I met **** at school", "**** said he will come tomorrow", "I live near ****", "We went to the movies with ****",
            "The **** of our company is in London", "I gave it to **** yesterday", "And **** came with us too", "This is ****'s house.",
            "****, come here!", "What did **** tell you?", "He has worked at **** for a year", "I don't like that **** at all",
            "We drove from **** to Haifa", "**** and **** are good friends", "Call **** now",
        )
        val ar = listOf(
            "التقيت اليوم بـ **** في المدرسة", "قال **** إنه سيأتي غدا", "أنا أسكن قرب ****", "ذهبنا مع **** إلى السينما",
            "يقع **** التابع لنا في القاهرة", "أعطيته إلى **** أمس", "و**** جاء معنا أيضا", "هذا بيت ****.",
            "يا ****، تعال إلى هنا!", "ماذا قال لك ****؟", "يعمل في **** منذ سنة", "أنا لا أحب هذا **** أبدا",
            "سافرنا من **** إلى حيفا", "**** و **** صديقان", "اتصل بـ**** الآن",
        )
        val ru = listOf(
            "Сегодня я встретил **** в школе", "**** сказал, что придет завтра", "Я живу рядом с ****", "Мы пошли в кино с ****",
            "Наш **** находится в Москве", "Вчера я отдал это ****", "И **** тоже пошел с нами", "Это дом ****.",
            "****, иди сюда!", "Что тебе сказала ****?", "Он уже год работает в ****", "Мне совсем не нравится этот ****",
            "Мы ехали из **** в Хайфу", "**** и **** хорошие друзья", "Позвони **** сейчас",
        )
        run("he", "en", he)
        run("en", "he", en)
        run("ar", "en", ar)
        run("ru", "en", ru)
        run("ar", "he", ar.take(5))
        run("ru", "he", ru.take(5))
        run("he", "ar", he.take(6))
        run("he", "ru", he.take(6))
        run("en", "ar", en.take(8))
        run("en", "ru", en.take(8))
        // Other marks that could stand in for the stars, should they not come through.
        for (mark in listOf("XXXX", "[1]", "#1", "___", "Xq1", "⟦1⟧", "\"****\"")) {
            run("he", "en", he.take(8).map { it.replace("****", mark) })
            run("en", "he", en.take(8).map { it.replace("****", mark) })
            run("ru", "en", ru.take(5).map { it.replace("****", mark) })
            run("ar", "en", ar.take(5).map { it.replace("****", mark) })
        }
        // A bleeped word on its own, as the check for typed translations asks for it.
        run("he", "en", listOf("דני", "סוד", "משטרה", "תל אביב", "כלב", "לדני", "הסודות", "שלום", "יובל", "ארבעה", "כהן", "חרא"))
        run("en", "he", listOf("Danny", "secret", "police", "dog", "Cohen", "damn"))
        run("ru", "en", listOf("секрет", "полиция", "собака", "Даня", "черт"))
        run("ar", "en", listOf("سر", "الشرطة", "كلب", "محمد", "اللعنة"))
    }
}
