package com.elad.faceblur.i18n

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The plural categories a language can tell apart (CLDR's names). */
enum class Plural { ZERO, ONE, TWO, FEW, MANY, OTHER }

/**
 * A UI language and everything that differs between languages. The app is written in Hebrew, so Hebrew has no table; every other
 * language is a table keyed by the Hebrew text (English.kt, Arabic.kt, Russian.kt) and an entry here. Nothing else should ask which language
 * it is, unless the question is really about that language (e.g. the Hebrew speech model).
 */
enum class Lang(
    /** The language code in the phone's language list. */
    val code: String,
    /** The language's name in itself, for the picker. */
    val ownName: String,
    /** The UI is laid out right to left. */
    val rtl: Boolean,
    /** The part of the privacy page's address for this language. */
    val privacyAnchor: String,
    /** The UI strings by their Hebrew text; null for Hebrew itself. */
    private val strings: (() -> Map<String, String>)? = null,
    /** Which form a count takes ([plurals] holds the forms). */
    val plural: (Int) -> Plural = { if (it == 1) Plural.ONE else Plural.OTHER },
    private val forms: () -> Map<String, Map<Plural, String>> = { emptyMap() },
    /** A font (in the assets) for letters the app's own font (Allo) doesn't have. */
    val uiFont: String? = null,
    /** Set where the phone's locale could print other digits than 0-9: numbers in the UI are formatted with this locale. */
    val formatLocale: Locale? = null,
    /** Cursive script: letter spacing would break the letters apart. */
    val joinedLetters: Boolean = false,
    /** Dates in the lists: their locale and patterns. */
    private val dateLocale: Locale,
    private val dayPattern: String,
    private val dayYearPattern: String,
    /** A batch's day in its folder's name; null: day.month in numbers. */
    val batchDayPattern: Pair<String, String>? = null,
) {
    HE("he", "עברית", true, "", dateLocale = Locale("he", "IL"), dayPattern = "d 'ב'MMM", dayYearPattern = "d 'ב'MMM yyyy"),
    EN(
        "en", "English", false, "#en", { English },
        dateLocale = Locale.US, dayPattern = "MMM d", dayYearPattern = "MMM d, yyyy", batchDayPattern = "MMM d" to "MMM d, yyyy",
    ),
    AR(
        "ar", "العربية", true, "#ar", { Arabic },
        plural = ::arabicPlural, forms = { ArabicPlurals }, uiFont = "fonts/rubik_arabic.ttf", formatLocale = Locale.US, joinedLetters = true,
        dateLocale = Locale("ar"), dayPattern = "d MMM", dayYearPattern = "d MMM yyyy",
    ),
    RU(
        "ru", "Русский", false, "#ru", { Russian },
        plural = ::russianPlural, forms = { RussianPlurals },
        dateLocale = Locale("ru"), dayPattern = "d MMM", dayYearPattern = "d MMM yyyy", batchDayPattern = "d MMM" to "d MMM yyyy",
    ),
    ;

    /** The UI string for Hebrew text [he]: this language's, else the English, else the Hebrew. */
    fun text(he: String): String {
        val table = strings?.invoke() ?: return he
        return table[he] ?: English[he] ?: he
    }

    /** The form of the count string [many] for [n], if this language has forms for it. */
    fun countForm(many: String, n: Int): String? = forms()[many]?.get(plural(n))

    /** "17 Dec" in this language, with the year on request. Digits are always 0-9. */
    fun day(date: Date, year: Boolean): String = format(if (year) dayYearPattern else dayPattern, date)

    /** [date] by [pattern], in this language's month names and with the digits 0-9. */
    fun format(pattern: String, date: Date): String = SimpleDateFormat(pattern, dateLocale).apply {
        numberFormat = java.text.NumberFormat.getIntegerInstance(Locale.US).apply { isGroupingUsed = false }
    }.format(date)

    companion object {
        /** The language of a tag of the phone's list ("he-IL", "iw", "ar-EG"), or null when the app doesn't have it. */
        fun ofTag(tag: String): Lang? {
            val primary = tag.substringBefore('-').substringBefore('_').lowercase(Locale.ROOT)
            val code = if (primary == "iw") "he" else primary
            return entries.firstOrNull { it.code == code }
        }
    }
}

/** Arabic's rule (CLDR): 0, 1, 2, then by the last two digits 3-10 and 11-99. */
private fun arabicPlural(n: Int): Plural = when {
    n == 0 -> Plural.ZERO
    n == 1 -> Plural.ONE
    n == 2 -> Plural.TWO
    n % 100 in 3..10 -> Plural.FEW
    n % 100 in 11..99 -> Plural.MANY
    else -> Plural.OTHER
}

/** Russian's rule (CLDR, whole numbers): 1, 21, 31…; 2-4, 22-24…; all the rest. 11-14 count with the rest. */
private fun russianPlural(n: Int): Plural = when {
    n % 10 == 1 && n % 100 != 11 -> Plural.ONE
    n % 10 in 2..4 && n % 100 !in 12..14 -> Plural.FEW
    else -> Plural.MANY
}

/**
 * UI language. The app is written in Hebrew: every user-facing string is its own Hebrew text,
 * passed through [t], which looks up the selected language's version. Reading
 * [lang] from composition makes the UI switch immediately.
 */
object I18n {
    var lang by mutableStateOf(Lang.HE)

    val rtl get() = lang.rtl

    /** The language of a first launch: the first of the phone's languages that the app has, else English. */
    fun forDevice(tags: List<String>): Lang = tags.firstNotNullOfOrNull(Lang::ofTag) ?: Lang.EN

    /**
     * Keeps numbers in 0-9 where the language asks for it: `"%d".format` follows the phone's locale, and an Arabic phone could
     * print Arabic-Indic digits. Called by [t], so before every string is formatted (the system resets the default on a settings change).
     */
    internal fun keepDigits() {
        val locale = lang.formatLocale ?: return
        if (Locale.getDefault(Locale.Category.FORMAT) != locale) Locale.setDefault(Locale.Category.FORMAT, locale)
    }
}

/** The UI string for Hebrew text [he] in the current language. */
fun t(he: String): String {
    I18n.keepDigits()
    return I18n.lang.text(he)
}

/**
 * A count in words, singular or plural: [one] when [n] is 1, else [many] (which has `%d` for the
 * count), in the form the language has for [n]. Both are Hebrew texts with their entries in the tables; [args] fill any other `%s`.
 */
fun tn(n: Int, one: String, many: String, vararg args: Any): String =
    if (n == 1) t(one).format(*args) else tc(n, many, *args)

/** A count that has no text of its own for 1: [many] (which has `%d` for [n]), in the form the language has for [n]. */
fun tc(n: Int, many: String, vararg args: Any): String =
    (I18n.lang.countForm(many, n) ?: t(many)).also { I18n.keepDigits() }.format(n, *args)
