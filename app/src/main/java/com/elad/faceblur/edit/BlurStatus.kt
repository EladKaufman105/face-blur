package com.elad.faceblur.edit

import com.elad.faceblur.i18n.t
import kotlin.math.roundToInt

/*
 * What face blur is doing in an open video: the one line under the video, what the export warns about and what the done screen may say.
 * Pure, so every state is tested on its own. The rules are the web app's (web/src/ui/Editor.tsx, blurStatus): a video is never reported
 * as protected where faces were not searched, and face blur that was asked for never turns into "off" by itself.
 */

/** The faces in the exported video, as the export sheet says them (see [EditModel.exportFaces]); [holes]: places still to check. */
data class ExportFaces(val on: Int, val off: Int, val holes: Int = 0)

/**
 * [faces] where the export sheet says them, with the suspected holes the strip still says ([BlurFacts.holes]): not before a search
 * finished or while one runs, not where one of its two warnings about no blur says it ([BlurFacts.warnNoBlur],
 * [BlurFacts.warnUnsearched]), and not where nothing is counted.
 */
fun shownFaces(facts: BlurFacts, faces: () -> ExportFaces): ExportFaces? =
    if (!facts.searched || facts.detecting != null || facts.warnNoBlur || facts.warnUnsearched) null
    else faces().takeIf { it.on + it.off > 0 }?.copy(holes = facts.holes)

/**
 * @param searched faces were looked for in this state of the edits (undoing the first detection takes it back).
 * @param wanted face blur was turned on and not turned off on purpose (never in the undo history).
 * @param detecting a detection runs, at this part of the way (0..1); null: none.
 * @param failed the last detection ended in an error (not stopped by the person).
 * @param blurs the blurs there are, on or off; [blursOn] the ones turned on.
 * @param people the blurs grouped by person; [peopleBlurred] the people whose every stretch is on.
 * @param lowConfidence a lighter detection (fast, selfie) ran: the whole video is worth a look. A face that was found and is blurred is
 *   no reason, however weak its detections were.
 * @param holes the places where a face may have gone unblurred, not gone to or closed yet (see [com.elad.faceblur.analysis.suspectedHoles]).
 * @param places which suspected holes those are (their keys): a notice about other places is another notice.
 * @param checkDone the notice of a lighter detection was closed; a new detection takes it back.
 * @param okDone the "protected" line was thrown away; a new detection takes it back. It changes no state: only that one line is not shown.
 */
data class BlurFacts(
    val searched: Boolean,
    val wanted: Boolean,
    val detecting: Float? = null,
    val failed: Boolean = false,
    val blurs: Int = 0,
    val blursOn: Int = 0,
    val people: Int = 0,
    val peopleBlurred: Int = 0,
    val lowConfidence: Boolean = false,
    val holes: Int = 0,
    val places: List<Int> = emptyList(),
    val checkDone: Boolean = false,
    val okDone: Boolean = false,
) {
    /** Face blur is part of this video: searched, asked for, running, or a blur is there. */
    val blurOn get() = searched || blurs > 0 || detecting != null || wanted

    /** Face blur was asked for (or a detection failed) and no detection finished. */
    val unfinished get() = !searched && detecting == null && (failed || wanted)

    /** A detection runs on a video whose faces were never found: nothing on screen is protected yet, so it does not play. */
    val firstSearch get() = detecting != null && !searched

    /** The export warns that no blur is active. Never where face blur was never turned on. */
    val warnNoBlur get() = blurOn && blursOn == 0

    /** The export warns that the faces were not searched: only the blurs placed by hand are active. */
    val warnUnsearched get() = !warnNoBlur && !searched && detecting == null && (unfinished || blurs > 0)

    /** The done screen may count faces and speak of them. */
    val saysFaces get() = searched
}

/** What the strip's one button does. */
enum class StripFix { DETECT, STOP, ENABLE_ALL, ADD_BLUR, OPEN_FACES, NEXT_HOLE, CLOSE_CHECK, CLOSE_OK }

sealed interface BlurStatus {
    data object Off : BlurStatus

    /** [preparing]: the engine is loading (no progress yet). */
    data class Detecting(val progress: Float, val preparing: Boolean) : BlurStatus

    data class Ok(val blurred: Int, val total: Int) : BlurStatus

    /** [closable]: a notice the person can close. What says faces are not blurred never is. */
    data class Check(val text: String, val action: String, val fix: StripFix, val closable: Boolean = false, val places: List<Int> = emptyList()) : BlurStatus

    data class Blocked(val text: String, val action: String, val fix: StripFix) : BlurStatus
}

/** The state the strip says, one at a time. */
fun blurStatusOf(f: BlurFacts): BlurStatus {
    f.detecting?.let { return BlurStatus.Detecting(it.coerceIn(0f, 1f), preparing = it <= 0f) }
    if (f.unfinished) {
        val text = when {
            f.blurs > 0 -> t("הזיהוי לא הסתיים: רק הטשטושים שהוספת פעילים")
            f.failed -> t("הפנים לא מטושטשות: זיהוי הפנים נכשל")
            else -> t("הזיהוי לא הסתיים: הפנים לא מטושטשות")
        }
        return BlurStatus.Blocked(text, if (f.failed && f.blurs == 0) t("נסה שוב") else t("זהה פנים מחדש"), StripFix.DETECT)
    }
    if (!f.blurOn) return BlurStatus.Off
    if (f.blursOn == 0) {
        return if (f.blurs == 0) {
            BlurStatus.Blocked(t("לא נמצאו פנים. אם יש פנים בסרטון, הוסף טשטוש ידנית."), t("הוסף טשטוש"), StripFix.ADD_BLUR)
        } else {
            BlurStatus.Blocked(t("אין טשטוש פעיל: הפנים בסרטון לא יטושטשו."), t("הפעל הכל"), StripFix.ENABLE_ALL)
        }
    }
    // The holes first: blurs turned off are the person's own choice, a hole is not.
    if (f.holes > 0) {
        val text = if (f.holes == 1) t("לבדיקה: ייתכן שפנים לא טושטשו במקום אחד") else t("לבדיקה: ייתכן שפנים לא טושטשו ב-%d מקומות").format(f.holes)
        return BlurStatus.Check(text, t("בדוק"), StripFix.NEXT_HOLE, closable = true, places = f.places)
    }
    if (f.peopleBlurred < f.people) return BlurStatus.Check(t("לבדיקה: %d מתוך %d פנים מטושטשות").format(f.peopleBlurred, f.people), t("בדוק"), StripFix.OPEN_FACES)
    if (!f.searched) return BlurStatus.Check(t("הפנים לא נסרקו: רק הטשטושים שהוספת פעילים"), t("זהה פנים"), StripFix.DETECT)
    if (!f.checkDone && f.lowConfidence) return BlurStatus.Check(t("לבדיקה: הזיהוי חלקי, כדאי לעבור על הפנים"), t("בדוק"), StripFix.OPEN_FACES, closable = true)
    return BlurStatus.Ok(f.peopleBlurred, f.people)
}

/**
 * The line's "go over the faces" for a partial detection is left out where the alert strip already says it, with the fast or selfie
 * detection's own notice ([lighter]): no message twice, and a short screen keeps its timeline (as the web's `stripInAlerts`).
 * Only that one state, and no "protected" in its place once it was closed: everything that leaves a face showing, and suspected
 * holes, are always on the line.
 */
fun saidByTheNotices(f: BlurFacts, lighter: Boolean): Boolean =
    lighter && f.searched && f.lowConfidence && f.detecting == null && f.blursOn > 0 && f.peopleBlurred >= f.people && f.holes == 0

/** "Detecting faces… 40%": the strip's line while a detection runs. */
fun detectingText(s: BlurStatus.Detecting): String =
    if (s.preparing) t("טוען את מנוע הזיהוי…") else t("מזהה פנים… %d%%").format((s.progress * 100).roundToInt())

/** The done screen's last line for a video with no fast or selfie notice. */
fun doneNote(saysFaces: Boolean, hasWords: Boolean): String = when {
    saysFaces -> t("כדאי לעבור על הסרטון לפני פרסום: זיהוי אוטומטי עלול לפספס פנים מסובבות, מוסתרות או קטנות מאוד.")
    hasWords -> t("כדאי לעבור על הכתוביות לפני פרסום: זיהוי דיבור ותרגום אוטומטיים עלולים לטעות.")
    else -> t("כדאי לצפות בסרטון לפני שמפרסמים.")
}
