package com.elad.faceblur.i18n

import java.util.Date
import java.util.GregorianCalendar
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Lookup, fallback, direction and plurals of the UI languages. */
class I18nTest {
    private lateinit var format: Locale

    @Before fun keep() { format = Locale.getDefault(Locale.Category.FORMAT) }

    @After fun reset() {
        I18n.lang = Lang.HE
        Locale.setDefault(Locale.Category.FORMAT, format)
    }

    @Test
    fun eachLanguageHasItsDirection() {
        assertEquals(listOf(Lang.HE to true, Lang.EN to false, Lang.AR to true, Lang.RU to false), Lang.entries.map { it to it.rtl })
        I18n.lang = Lang.AR
        assertTrue(I18n.rtl)
    }

    @Test
    fun lookupAndFallback() {
        I18n.lang = Lang.HE
        assertEquals("ביטול", t("ביטול"))
        I18n.lang = Lang.EN
        assertEquals("Cancel", t("ביטול"))
        I18n.lang = Lang.AR
        assertEquals(Arabic["ביטול"], t("ביטול"))
        // A string no table has stays as written.
        assertEquals("אין כזה", t("אין כזה"))
    }

    @Test
    fun everyLanguageHasEveryString() {
        assertEquals(emptySet<String>(), English.keys - Arabic.keys)
        assertEquals(emptySet<String>(), English.keys - Russian.keys)
    }

    @Test
    fun theDevicesFirstSupportedLanguage() {
        assertEquals(Lang.HE, I18n.forDevice(listOf("he-IL", "en-US")))
        assertEquals(Lang.HE, I18n.forDevice(listOf("iw-IL")))
        assertEquals(Lang.AR, I18n.forDevice(listOf("ar-EG")))
        assertEquals(Lang.EN, I18n.forDevice(listOf("en-GB", "he-IL")))
        assertEquals(Lang.RU, I18n.forDevice(listOf("ru-RU", "he-IL")))
        assertEquals(Lang.RU, I18n.forDevice(listOf("fr-FR", "ru")))
        assertEquals(Lang.HE, I18n.forDevice(listOf("de-DE", "he-IL")))
        assertEquals(Lang.EN, I18n.forDevice(listOf("fr-FR", "de-DE")))
        assertEquals(Lang.EN, I18n.forDevice(emptyList()))
        assertNull(Lang.ofTag("fa-IR"))
    }

    @Test
    fun arabicPluralForms() {
        val expected = mapOf(
            0 to Plural.ZERO, 1 to Plural.ONE, 2 to Plural.TWO, 3 to Plural.FEW, 10 to Plural.FEW, 11 to Plural.MANY, 99 to Plural.MANY,
            100 to Plural.OTHER, 102 to Plural.OTHER, 103 to Plural.FEW, 111 to Plural.MANY,
        )
        for ((n, form) in expected) assertEquals("$n", form, Lang.AR.plural(n))
        I18n.lang = Lang.AR
        fun minutes(n: Int) = tn(n, "כדקה", "כ-%d דקות")
        assertEquals("نحو دقيقتين", minutes(2))
        assertEquals("نحو 5 دقائق", minutes(5))
        assertEquals("نحو 25 دقيقة", minutes(25))
    }

    @Test
    fun russianPluralForms() {
        val expected = mapOf(
            0 to Plural.MANY, 1 to Plural.ONE, 2 to Plural.FEW, 4 to Plural.FEW, 5 to Plural.MANY, 11 to Plural.MANY, 12 to Plural.MANY,
            14 to Plural.MANY, 21 to Plural.ONE, 22 to Plural.FEW, 25 to Plural.MANY, 101 to Plural.ONE, 111 to Plural.MANY, 112 to Plural.MANY,
        )
        for ((n, form) in expected) assertEquals("$n", form, Lang.RU.plural(n))
        I18n.lang = Lang.RU
        fun blurs(n: Int) = tn(n, "טשטוש אחד", "%d טשטושים")
        assertEquals("1 размытие", blurs(1))
        assertEquals("2 размытия", blurs(2))
        assertEquals("5 размытий", blurs(5))
        assertEquals("11 размытий", blurs(11))
        assertEquals("21 размытие", blurs(21))
        assertEquals("До 3 слов", tc(3, "עד %d מילים"))
        // A count whose wording fits every number has no forms.
        assertEquals("Лиц: 5", t("%d פנים").format(5))
    }

    @Test
    fun englishAndHebrewCountsAreAsBefore() {
        I18n.lang = Lang.EN
        assertEquals(English["כ-%d דקות"]!!.format(2), tn(2, "כדקה", "כ-%d דקות"))
        I18n.lang = Lang.HE
        assertEquals("כ-2 דקות", tn(2, "כדקה", "כ-%d דקות"))
    }

    @Test
    fun arabicNumbersAreWesternOnAnArabicPhone() {
        Locale.setDefault(Locale.Category.FORMAT, Locale.forLanguageTag("ar-EG"))
        I18n.lang = Lang.AR
        t("ביטול")
        assertEquals("12", "%d".format(12))
        val date = Date(GregorianCalendar(2026, 11, 17).timeInMillis)
        val day = Lang.AR.day(date, year = true)
        assertTrue(day, "17" in day && "2026" in day)
    }
}
