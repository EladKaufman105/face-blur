package com.elad.faceblur.ui

import com.elad.faceblur.i18n.I18n
import com.elad.faceblur.i18n.Lang
import com.elad.faceblur.i18n.t
import com.elad.faceblur.project.ProjectMeta
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** What one label on a project's card is about (its icon and color). */
internal enum class PillKind { UNFINISHED, BLURS, SUBS, BLEEPED, VOICE, SOUNDS, BACKGROUND, CUTS, NONE }

internal data class PillSpec(val kind: PillKind, val text: String)

/**
 * What a project has, as the web's list: an unfinished face detection first (never an ordinary
 * edit), then blurs, subtitles (or "subtitles only"), bleeped words, a changed voice, sound
 * effects, a background, cuts; "no edits yet" if none. The first is the card's main status.
 */
internal fun projectPills(p: ProjectMeta): List<PillSpec> {
    val out = ArrayList<PillSpec>()
    fun count(n: Int, one: String, many: String) = if (n == 1) one else many.format(n)
    if (p.unfinished) out += PillSpec(PillKind.UNFINISHED, t("זיהוי הפנים לא הסתיים"))
    // Without face detection and no blur added by hand: "subtitles only" when it has subtitles.
    if (p.subtitlesOnly && p.blurs == 0) {
        if (p.cues > 0) out += PillSpec(PillKind.SUBS, t("כתוביות בלבד"))
    } else {
        if (p.blurs > 0) out += PillSpec(PillKind.BLURS, count(p.blurs, t("טשטוש אחד"), t("%d טשטושים")))
        if (p.cues > 0) out += PillSpec(PillKind.SUBS, count(p.cues, t("כתובית אחת"), t("%d כתוביות")))
    }
    if (p.bleeped > 0) out += PillSpec(PillKind.BLEEPED, count(p.bleeped, t("מילה מצופצפת"), t("%d מצופצפות")))
    // "\u200F" (invisible) keeps these apart from "רקע" and "שינוי קול" elsewhere, which read differently in English.
    if (p.voice) out += PillSpec(PillKind.VOICE, t("שינוי קול\u200F"))
    if (p.sounds > 0) out += PillSpec(PillKind.SOUNDS, count(p.sounds, t("צליל אחד"), t("%d צלילים")))
    if (p.background) out += PillSpec(PillKind.BACKGROUND, t("רקע\u200F"))
    if (p.removed > 0) out += PillSpec(PillKind.CUTS, count(p.removed, t("חיתוך אחד"), t("%d חיתוכים")))
    if (out.isEmpty()) out += PillSpec(PillKind.NONE, t("עדיין בלי עריכות"))
    return out
}

/**
 * "Today 18:29", "Yesterday 18:29", else the day ("12 בדצמ׳", "Dec 12"; with the year when it isn't
 * this year). Without [time] (a small card, where the line has to fit): "Today", "Yesterday".
 */
internal fun whenText(ms: Long, now: Long = System.currentTimeMillis(), time: Boolean = true): String {
    val today = Calendar.getInstance().apply { timeInMillis = now }
    val c = Calendar.getInstance().apply { timeInMillis = ms }
    val clock = if (time) " " + ltr(String.format(Locale.US, "%02d:%02d", c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE))) else ""
    fun sameDay(a: Calendar, b: Calendar) = a.get(Calendar.YEAR) == b.get(Calendar.YEAR) && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)
    if (sameDay(today, c)) return t("היום") + clock
    val yesterday = (today.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -1) }
    if (sameDay(yesterday, c)) return t("אתמול") + clock
    val thisYear = today.get(Calendar.YEAR) == c.get(Calendar.YEAR)
    val format = if (I18n.lang == Lang.EN) {
        SimpleDateFormat(if (thisYear) "MMM d" else "MMM d, yyyy", Locale.US)
    } else {
        SimpleDateFormat(if (thisYear) "d 'ב'MMM" else "d 'ב'MMM yyyy", Locale("he", "IL"))
    }
    return format.format(Date(ms))
}

/** A day as numbers ("17.11.25"): where its words don't fit. */
internal fun numericDay(ms: Long): String {
    val c = Calendar.getInstance().apply { timeInMillis = ms }
    return ltr(String.format(Locale.US, "%d.%d.%02d", c.get(Calendar.DAY_OF_MONTH), c.get(Calendar.MONTH) + 1, c.get(Calendar.YEAR) % 100))
}

internal fun thisYear(ms: Long, now: Long = System.currentTimeMillis()): Boolean =
    Calendar.getInstance().apply { timeInMillis = ms }.get(Calendar.YEAR) == Calendar.getInstance().apply { timeInMillis = now }.get(Calendar.YEAR)

internal fun durationText(ms: Long): String {
    val s = (ms + 500) / 1000
    return if (s >= 3600) String.format(Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
    else String.format(Locale.US, "%d:%02d", s / 60, s % 60)
}

internal fun projectSize(bytes: Long): String {
    val mb = bytes / (1024.0 * 1024.0)
    return ltr(if (mb >= 10) String.format(Locale.US, "%.0f MB", mb) else String.format(Locale.US, "%.1f MB", mb))
}
