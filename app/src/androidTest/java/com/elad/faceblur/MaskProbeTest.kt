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
        // The placeholder that survived, over every direction (the pivot ones too) and positions.
        fun x(l: List<String>) = l.map { it.replace("****", "XXXX") }
        run("he", "en", x(he.drop(8)))
        run("en", "he", x(en.drop(8)))
        run("ar", "en", x(ar.drop(5)))
        run("ru", "en", x(ru.drop(5)))
        run("ar", "he", x(ar))
        run("ru", "he", x(ru))
        run("he", "ar", x(he))
        run("he", "ru", x(he))
        run("en", "ar", x(en))
        run("en", "ru", x(en))
    }
}
