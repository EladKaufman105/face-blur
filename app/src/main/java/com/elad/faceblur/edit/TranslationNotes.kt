package com.elad.faceblur.edit

import com.elad.faceblur.i18n.t
import com.elad.faceblur.subs.Translator

/**
 * Why subtitles were left untranslated, as a note on a video a template processed (a batch's item,
 * or the editor's "template applied"). The web's is translateNote (web/src/lib/translate.ts).
 */
object TranslationNotes {
    /** Instead of translating: the speech is Persian from an older version (the web says the same). */
    fun persian(): String = t("אין תרגום מפרסית. אפשר לכתוב את התרגום כאן ביד.")

    /** A Persian translation that is hidden: it can't be made again. */
    fun persianHidden(): String = t("התרגום לא מוצג בסרטון: הוא עלול להציג מילה מצופצפת. אין תרגום מפרסית.")

    /** [partly]: some subtitles did get a translation before it failed. */
    fun failed(reason: Translator.Reason?, partly: Boolean = false): String {
        val why = when (reason) {
            Translator.Reason.OFFLINE -> t("התרגום לא נוצר: אין חיבור לאינטרנט להורדת חבילת התרגום.")
            Translator.Reason.WIFI -> t("התרגום לא נוצר: חבילת התרגום ממתינה ל-Wi-Fi.")
            Translator.Reason.NOT_DOWNLOADED -> t("התרגום לא נוצר: חבילת התרגום לא הורדה. אפשר להוריד אותה בהגדרות, תחת \"מודלים\".")
            Translator.Reason.DOWNLOAD -> t("התרגום לא נוצר: הורדת חבילת התרגום לא הצליחה.")
            else -> t("התרגום לא הצליח.")
        }
        return why + " " + left(partly)
    }

    /** [partly]: as in [failed]. */
    fun stopped(partly: Boolean): String = t("התרגום נעצר.") + " " + left(partly)

    private fun left(partly: Boolean) = if (partly) t("חלק מהכתוביות נשארו בשפת הדיבור.") else t("הכתוביות נשארו בשפת הדיבור.")

    fun skipped(n: Int): String =
        if (n == 1) t("משפט אחד לא תורגם, והוא נשאר בשפת הדיבור.") else t("%d משפטים לא תורגמו, והם נשארו בשפת הדיבור.").format(n)
}
