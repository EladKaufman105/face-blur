package com.elad.faceblur.ui

import androidx.compose.foundation.BorderStroke
import android.os.StatFs
import androidx.compose.material.icons.filled.Check
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.layout.Layout
import androidx.compose.runtime.key
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Box
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.elad.faceblur.i18n.t
import com.elad.faceblur.models.FailReason
import com.elad.faceblur.models.Installed
import com.elad.faceblur.models.Job
import com.elad.faceblur.models.LicenceText
import com.elad.faceblur.models.MeteredQuestion
import com.elad.faceblur.models.ModelDownloads
import com.elad.faceblur.models.Net
import com.elad.faceblur.models.NetDecision
import com.elad.faceblur.models.NetworkRule
import com.elad.faceblur.models.PackId
import com.elad.faceblur.models.PackStatus
import java.util.Locale
import kotlin.math.roundToInt

// ---------------------------------------------------------------------- words

/** A pack's name (also in the download notification). */
fun packName(id: PackId): String = when (id) {
    PackId.FACES -> t("טשטוש פנים")
    PackId.SELFIE -> t("מצב סלפי")
    PackId.PEOPLE -> t("הסרת רקע")
    PackId.SPEAKERS -> t("זיהוי דוברים")
    PackId.IDENTITY -> t("מיזוג פנים של אותו אדם")
    PackId.SPEECH_HE -> t("כתוביות בעברית")
    PackId.SPEECH_ANY -> t("כתוביות בכל שפה")
    PackId.SPEECH_HE_Q8 -> t("כתוביות בעברית, מדויק יותר")
    PackId.SPEECH_ANY_Q8 -> t("כתוביות בכל שפה, מדויק יותר")
    PackId.SPEECH_ANY_SMALL -> t("כתוביות בכל שפה, מהיר יותר")
    PackId.TRANSLATE_HE -> t("תרגום עברית ↔ אנגלית")
    PackId.TRANSLATE_AR -> t("תרגום ערבית ↔ אנגלית")
    PackId.TRANSLATE_RU -> t("תרגום רוסית ↔ אנגלית")
    PackId.SPEECH_HE_FAST -> t("כתוביות בעברית, מהיר יותר")
    PackId.SPEECH_AR_FAST -> t("כתוביות בערבית, מהיר יותר")
}

/** What the pack is (the model in it). */
private fun packDesc(id: PackId): String = when (id) {
    PackId.FACES -> t("זיהוי פנים: RetinaFace ו-YuNet, גם על ה-GPU")
    PackId.SELFIE -> t("BlazeFace של MediaPipe, פנים קרובות למצלמה")
    PackId.PEOPLE -> t("מוצא את האנשים בכל פריים")
    PackId.SPEAKERS -> t("WeSpeaker, מזהה מי מדבר")
    PackId.IDENTITY -> t("SFace של OpenCV, משווה פנים על המכשיר")
    PackId.SPEECH_HE -> t("Whisper של ivrit.ai, כותב גם דיבור באנגלית")
    PackId.SPEECH_ANY -> t("Whisper רב-לשוני")
    PackId.SPEECH_HE_Q8 -> t("Whisper של ivrit.ai בדיוק גבוה יותר: קובץ גדול יותר, מהיר יותר ברוב הטלפונים החדשים")
    PackId.SPEECH_ANY_Q8 -> t("Whisper רב-לשוני בדיוק גבוה יותר: קובץ גדול יותר, קרוב יותר למודל המקורי")
    PackId.SPEECH_ANY_SMALL -> t("Whisper קטן רב-לשוני: מהיר וקטן, פחות מדויק")
    PackId.TRANSLATE_HE, PackId.TRANSLATE_AR, PackId.TRANSLATE_RU -> t("מודלי התרגום של Firefox (Mozilla), על המכשיר")
    PackId.SPEECH_HE_FAST -> t("Zipformer של ivrit.ai: מהיר וקטן, פחות מדויק")
    PackId.SPEECH_AR_FAST -> t("tinyasr: מהיר וקטן, פחות מדויק")
}

/** What the pack makes possible. */
private fun packEnables(id: PackId): String = when (id) {
    PackId.FACES -> t("טשטוש, עיבוד של כמה סרטונים ותבניות עם טשטוש")
    PackId.SELFIE -> t("מצב זיהוי סלפי (אדם אחד קרוב למצלמה)")
    PackId.PEOPLE -> t("להשאיר את האנשים ולהחליף את הרקע")
    PackId.SPEAKERS -> t("צבע לכל דובר")
    PackId.IDENTITY -> t("טשטוש אחד לכל אדם, גם כשהוא יוצא ונכנס לפריים")
    PackId.SPEECH_HE -> t("תמלול על המכשיר")
    PackId.SPEECH_ANY -> t("תמלול בשפות נוספות")
    PackId.SPEECH_HE_Q8, PackId.SPEECH_ANY_Q8 -> t("תמלול מדויק יותר")
    PackId.SPEECH_ANY_SMALL, PackId.SPEECH_HE_FAST, PackId.SPEECH_AR_FAST -> t("תמלול מהיר יותר")
    PackId.TRANSLATE_HE -> t("כתוביות בשתי השפות")
    PackId.TRANSLATE_AR -> t("תרגום מערבית ולערבית (עם עברית: גם החבילה שלה)")
    PackId.TRANSLATE_RU -> t("תרגום מרוסית ולרוסית (עם עברית: גם החבילה שלה)")
}

private fun packIcon(id: PackId): ImageVector = when (id) {
    PackId.FACES, PackId.SELFIE -> AppIcons.Face
    PackId.PEOPLE -> AppIcons.Person
    PackId.SPEAKERS -> AppIcons.Voice
    PackId.IDENTITY -> AppIcons.Person
    PackId.SPEECH_HE, PackId.SPEECH_ANY, PackId.SPEECH_HE_Q8, PackId.SPEECH_ANY_Q8, PackId.SPEECH_ANY_SMALL,
    PackId.SPEECH_HE_FAST, PackId.SPEECH_AR_FAST -> AppIcons.Subtitles
    PackId.TRANSLATE_HE, PackId.TRANSLATE_AR, PackId.TRANSLATE_RU -> AppIcons.Translate
}

private fun needTitle(id: PackId): String = when (id) {
    PackId.FACES -> t("כדי לטשטש פנים צריך את מודל זיהוי הפנים")
    PackId.SELFIE -> t("כדי להשתמש במצב סלפי צריך את מודל הסלפי")
    PackId.PEOPLE -> t("כדי להסיר רקע צריך את מודל האנשים")
    PackId.SPEAKERS -> t("כדי למצוא דוברים צריך את מודל הקולות")
    PackId.IDENTITY -> t("כדי למזג פנים של אותו אדם צריך את מודל ההשוואה")
    PackId.SPEECH_HE, PackId.SPEECH_ANY, PackId.SPEECH_HE_Q8, PackId.SPEECH_ANY_Q8, PackId.SPEECH_ANY_SMALL,
    PackId.SPEECH_HE_FAST, PackId.SPEECH_AR_FAST -> t("כדי ליצור כתוביות צריך את מודל הדיבור")
    PackId.TRANSLATE_HE, PackId.TRANSLATE_AR, PackId.TRANSLATE_RU -> t("כדי לתרגם צריך את חבילת התרגום")
}

private fun needBody(id: PackId): String = when (id) {
    PackId.FACES -> t("הורדה חד-פעמית. בלי המודל ONIT לא מטשטש פנים, ולא מנסה בשיטה חלשה יותר.")
    PackId.SELFIE -> t("הורדה חד-פעמית, קטנה. המודל מוצא פנים קרובות למצלמה בכל פריים.")
    PackId.PEOPLE -> t("הורדה חד-פעמית. המודל מוצא את האנשים בכל פריים.")
    PackId.SPEAKERS -> t("הורדה חד-פעמית. כל דובר יקבל צבע משלו.")
    PackId.IDENTITY -> t("הורדה חד-פעמית, 39 MB. ההשוואה נעשית על המכשיר, ושום תמונה לא יוצאת ממנו.")
    PackId.SPEECH_HE, PackId.SPEECH_ANY, PackId.SPEECH_HE_Q8, PackId.SPEECH_ANY_Q8, PackId.SPEECH_ANY_SMALL,
    PackId.SPEECH_HE_FAST, PackId.SPEECH_AR_FAST -> t("הורדה חד-פעמית, גדולה. מומלץ ב-Wi-Fi.")
    PackId.TRANSLATE_HE, PackId.TRANSLATE_AR, PackId.TRANSLATE_RU -> t("הורדה חד-פעמית. התרגום נעשה על המכשיר.")
}

private fun failText(r: FailReason): String = when (r) {
    FailReason.NO_SPACE -> t("אין מספיק מקום פנוי במכשיר.")
    FailReason.NETWORK -> t("החיבור נקטע. אפשר לנסות שוב, וההורדה תמשיך מאיפה שעצרה.")
    FailReason.CHECKSUM -> t("הקובץ שהורד לא עבר את הבדיקה, ולכן לא נשמר.")
    FailReason.SERVER -> t("השרת לא מסר את הקובץ. נסה שוב מאוחר יותר.")
}

/** A download size: "19.2 MB", "574 MB", "1.15 GB" (left to right in Hebrew too). */
internal fun modelSize(bytes: Long, approx: Boolean = false): String {
    val mb = bytes / 1e6
    val s = when {
        mb >= 1000 -> String.format(Locale.US, "%.2f GB", mb / 1000)
        mb >= 100 -> String.format(Locale.US, "%d MB", mb.roundToInt())
        else -> String.format(Locale.US, "%.1f MB", mb).replace(".0 MB", " MB")
    }
    return ltr((if (approx) "≈" else "") + s)
}

/** The packs in the order the screens list them. */
private val ORDER = listOf(PackId.FACES, PackId.SELFIE, PackId.PEOPLE, PackId.SPEAKERS, PackId.IDENTITY, PackId.SPEECH_HE, PackId.SPEECH_HE_Q8, PackId.SPEECH_ANY, PackId.SPEECH_ANY_Q8, PackId.SPEECH_ANY_SMALL, PackId.SPEECH_HE_FAST, PackId.SPEECH_AR_FAST, PackId.TRANSLATE_HE, PackId.TRANSLATE_AR, PackId.TRANSLATE_RU)

@Composable
internal fun rememberDownloads(): ModelDownloads {
    val ctx = LocalContext.current
    return remember { ModelDownloads.get(ctx) }
}

/**
 * Asks for packs from a tap, by the user's network rule (it may ask first); tells the user when
 * it waits for a connection.
 */
internal fun requestPacks(ctx: android.content.Context, d: ModelDownloads, ids: List<PackId>) {
    if (d.request(ids) == NetDecision.WAIT_NETWORK) {
        Toast.makeText(ctx, t("אין חיבור. ההורדה תתחיל כשתהיה רשת."), Toast.LENGTH_LONG).show()
    }
}

// ---------------------------------------------------------------------- what a pack is doing

/** What the pack is doing, or is, in words and the color that says it; null where its button says it (not downloaded). */
@Composable
private fun packState(s: PackStatus): Pair<String, Color>? {
    val colors = MaterialTheme.colorScheme
    return when (val j = s.job) {
        is Job.Queued -> t("בתור") to colors.onSurfaceVariant
        is Job.Downloading -> t("מוריד %d%%").format((j.fraction * 100).toInt()) to colors.onSurfaceVariant
        is Job.Verifying -> t("בודק…") to colors.onSurfaceVariant
        is Job.Waiting -> (if (j.wifi) t("ממתין ל-Wi-Fi") else t("ממתין לרשת")) to colors.warn
        is Job.Failed -> t("ההורדה נכשלה") to colors.error
        null -> when (s.installed) {
            Installed.READY -> t("במכשיר") to colors.ok
            Installed.UPDATE_AVAILABLE -> t("עדכון זמין") to colors.warn
            Installed.NEEDS_UPDATE -> t("צריך עדכון") to colors.error
            Installed.PENDING -> t("עוד לא זמין") to colors.onSurfaceVariant
            Installed.MISSING -> null
        }
    }
}

@Composable
private fun StateWords(state: Pair<String, Color>, ready: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (ready) {
            Icon(Icons.Filled.Check, null, Modifier.size(14.dp), tint = state.second)
            Spacer(Modifier.width(Space.XS))
        }
        Text(state.first, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = state.second)
    }
}

/** A bar under a pack that downloads (determinate) or is checked (indeterminate). */
@Composable
private fun JobBar(s: PackStatus) {
    when (val j = s.job) {
        is Job.Downloading -> LinearProgressIndicator(progress = { j.fraction }, modifier = Modifier.fillMaxWidth())
        is Job.Verifying, is Job.Queued -> LinearProgressIndicator(Modifier.fillMaxWidth())
        else -> Unit
    }
}

// ---------------------------------------------------------------------- "download to use" card

/**
 * A feature's "download to use" card for model pack [id]: what is missing and one button to get
 * it, then the download's progress, waiting, failure or an update. Shows nothing when the pack is
 * installed and current (or, with [showReady], a short "ready" line).
 */
@Composable
internal fun ModelCard(id: PackId, modifier: Modifier = Modifier, showReady: Boolean = false, onRetry: (() -> Unit)? = null, primary: Boolean = true) {
    val ctx = LocalContext.current
    val d = rememberDownloads()
    val s = d.store.statuses[id] ?: return
    val p = s.pack
    val j = s.job
    if (j == null && s.installed == Installed.READY) {
        if (showReady) {
            Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.CheckCircle, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(Space.S))
                Text(t("המודל מוכן: נבדק ונשמר במכשיר."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        return
    }
    // An installed older version still works: a small offer, not a block.
    if (j == null && s.installed == Installed.UPDATE_AVAILABLE) {
        Row(modifier.fillMaxWidth().testTag(Tags.modelCard(id)), verticalAlignment = Alignment.CenterVertically) {
            Text(t("עדכון זמין למודל"), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            TextButton(onClick = { requestPacks(ctx, d, listOf(id)) }) { Text(t("עדכן") + " · " + modelSize(p.bytes)) }
        }
        return
    }
    // Under the editor's video the strip has the progress and its Cancel: here one line points to it, no card.
    val inStrip = LocalTaskStrip.current && (j is Job.Downloading || j is Job.Verifying)
    if (inStrip) {
        TaskPointer(modifier)
        return
    }
    val offline = d.net == Net.NONE
    val colors = MaterialTheme.colorScheme
    // An offer is a neutral card; only a download that failed is in the error colors.
    val failed = j is Job.Failed
    Card(
        modifier = modifier.fillMaxWidth().testTag(Tags.modelCard(id)).semantics { liveRegion = LiveRegionMode.Polite },
        colors = CardDefaults.cardColors(
            containerColor = if (failed) colors.errorContainer else colors.surfaceContainerHigh,
            contentColor = if (failed) colors.onErrorContainer else colors.onSurface,
        ),
        border = BorderStroke(1.dp, if (failed) colors.error else colors.outlineVariant),
        shape = MaterialTheme.shapes.large,
    ) {
        Column(Modifier.padding(Space.L), verticalArrangement = Arrangement.spacedBy(Space.S)) {
            val (icon, title) = when {
                j is Job.Waiting -> AppIcons.Wifi to (if (j.wifi) t("ממתין ל-Wi-Fi") else t("ממתין לחיבור"))
                s.installed == Installed.NEEDS_UPDATE && j == null -> Icons.Filled.Refresh to t("המודל במכשיר ישן מדי לגרסה הזו של ONIT")
                else -> (if (j == null) packIcon(id) else AppIcons.Download) to needTitle(id)
            }
            Row(verticalAlignment = Alignment.Top) {
                Icon(icon, null, Modifier.size(22.dp), tint = if (failed) colors.onErrorContainer else colors.onSurfaceVariant)
                Spacer(Modifier.width(Space.M))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.XS)) {
                    Text(title, style = MaterialTheme.typography.titleSmall)
                    val body = when {
                        j is Job.Waiting -> if (j.wifi) t("ההורדה תתחיל כשתתחבר ל-Wi-Fi.") else t("אין חיבור לאינטרנט. ההורדה תתחיל כשתהיה רשת.")
                        j is Job.Failed -> failText(j.reason)
                        j != null -> null
                        s.installed == Installed.PENDING -> t("המודל הזה עוד לא זמין להורדה.")
                        else -> needBody(id)
                    }
                    if (body != null) Text(body, style = MaterialTheme.typography.bodySmall)
                }
            }
            when (j) {
                is Job.Queued, is Job.Downloading, is Job.Verifying -> {
                    JobBar(s)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            when (j) {
                                is Job.Downloading -> t("%s מתוך %s").format(modelSize(j.done), modelSize(j.total))
                                is Job.Verifying -> t("בודק את הקובץ (SHA-256)…")
                                else -> t("בתור")
                            },
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                        if (j is Job.Downloading) Text(ltr("${(j.fraction * 100).toInt()}%"), style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = { d.cancel(id) }) { Text(t("ביטול")) }
                }
                is Job.Waiting -> PanelPair {
                    if (j.wifi) PanelButton(t("הורד עכשיו"), { d.downloadNow(id) }, onCard = true)
                    PanelButton(t("ביטול"), { d.cancel(id) }, onCard = true)
                }
                else -> if (s.installed != Installed.PENDING) {
                    val label = when {
                        j is Job.Failed -> t("נסה שוב")
                        s.installed == Installed.NEEDS_UPDATE -> t("עדכן") + " · " + modelSize(p.bytes)
                        // The number and its unit stay on one line (large text).
                        else -> t("הורד את המודל · %s").format(modelSize(p.bytes).replace(' ', '\u00A0'))
                    }
                    val get = { if (j is Job.Failed) onRetry?.invoke(); requestPacks(ctx, d, listOf(id)) }
                    val tagged = Modifier.fillMaxWidth().testTag(Tags.modelDownload(id))
                    if (primary) PanelPrimary(label, get, tagged, enabled = !offline, icon = AppIcons.Download)
                    else PanelButton(label, get, tagged, enabled = !offline, onCard = true)
                    if (offline) Text(t("אין חיבור לאינטרנט"), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

// ---------------------------------------------------------------------- dialogs

/**
 * What every screen shares: "Download on mobile data?" when a tap asks for more than the user's
 * limit, and a short note when a model is ready. Put once at the top of the app's screens.
 */
@Composable
internal fun ModelQuestionHost() {
    val ctx = LocalContext.current
    val d = rememberDownloads()
    // Licence terms to accept before a download (LicencesUi.kt); nothing is queued before that.
    LicenceConsentHost()
    d.question?.let { q ->
        key(q) {
            val without = when (q.without) {
                MeteredQuestion.Without.VIDEOS -> t("בלי חבילת התרגום, הסרטונים יישמרו בלי תרגום.")
                MeteredQuestion.Without.VIDEO -> t("בלי חבילת התרגום, לסרטון לא יתווסף תרגום.")
                null -> null
            }
            AskSheet(
                t("להוריד בחבילת הגלישה?"),
                // Back or a tap outside queues nothing, as before.
                onDismiss = d::dismissQuestion,
                leave = Answer(if (q.without == null) t("חכה ל-Wi-Fi") else t("להמשיך בלי תרגום")) { d.answer(false) },
                go = Answer(t("הורד עכשיו")) { d.answer(true) },
                text = listOfNotNull(t("ההורדה היא %s. ברשת סלולרית זה עלול לעלות כסף.").format(modelSize(q.bytes)), without).joinToString("\n\n"),
            )
        }
    }
    // The first download on Android 13+: ask once to show its progress (the download goes on either way).
    val notify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val ask = d.askNotifications
    LaunchedEffect(ask) {
        if (ask && android.os.Build.VERSION.SDK_INT >= 33) {
            d.askNotifications = false
            d.prefs.markNotificationsAsked()
            runCatching { notify.launch(android.Manifest.permission.POST_NOTIFICATIONS) }
        }
    }
    val ready = d.justReady
    LaunchedEffect(ready) {
        if (ready != null) {
            Toast.makeText(ctx, t("המודל מוכן: %s").format(packName(ready)), Toast.LENGTH_SHORT).show()
            d.justReady = null
        }
    }
}

/** The user's rule for mobile data: Wi-Fi only, or ask above a size they pick. */
@Composable
internal fun NetworkRuleControl(rule: NetworkRule, onChange: (NetworkRule) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = Space.M, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(Space.S)) {
        Text(t("הורדות ברשת סלולרית"), style = MaterialTheme.typography.titleSmall)
        Segments(listOf(true to t("רק Wi-Fi"), false to t("גם בסלולרי")), rule.wifiOnly) { onChange(rule.copy(wifiOnly = it)) }
        if (!rule.wifiOnly) {
            Text(t("להוריד בלי לשאול, עד"), style = MaterialTheme.typography.titleSmall)
            Segments(NetworkRule.CHOICES_MB.map { it to ltr("$it MB") }, rule.askOverMb) { onChange(rule.copy(askOverMb = it)) }
        }
        Text(
            when {
                rule.wifiOnly -> t("כל הורדה מחכה ל-Wi-Fi.")
                rule.askOverMb == 0 -> t("בסלולרי: שואל לפני כל הורדה.")
                else -> t("בסלולרי: שואל לפני קובץ גדול יותר.")
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

// ---------------------------------------------------------------------- first launch

private enum class SheetView { INTRO, CHOOSE, PROGRESS }

/**
 * The first-launch sheet ("ONIT's models"): download all, or choose packs from a checklist, with
 * the mobile-data rule; then their progress. Closing it in any way marks it seen.
 */
@Composable
internal fun ModelsIntroSheet(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val d = rememberDownloads()
    var view by rememberSaveable { mutableStateOf(SheetView.INTRO) }
    val statuses = d.store.statuses
    val available = ORDER.filter { statuses[it]?.installed != Installed.PENDING }
    fun ready(id: PackId) = statuses[id]?.installed == Installed.READY
    var chosen by remember {
        mutableStateOf(available.filter { d.store.registry[it].recommended && !ready(it) }.map { it.key }.toSet())
    }
    val close = {
        d.prefs.markIntroSeen()
        onDismiss()
    }
    fun start(keys: Set<String>) {
        val ids = available.filter { it.key in keys && !ready(it) }
        requestPacks(ctx, d, ids)
        d.prefs.markIntroSeen()
        view = SheetView.PROGRESS
    }
    val missingAll = available.filter { !ready(it) }
    val missingBytes = missingAll.sumOf { statuses[it]?.pack?.bytes ?: 0L }
    val title = when (view) {
        SheetView.INTRO -> t("המודלים של ONIT")
        SheetView.CHOOSE -> t("בחר מה להוריד")
        SheetView.PROGRESS -> t("מוריד מודלים")
    }
    MenuSheet(title, close, Modifier.testTag(Tags.MODELS_SHEET), onBack = if (view == SheetView.CHOOSE) ({ view = SheetView.INTRO }) else null) {
        val note = @Composable { text: String ->
            Text(text, style = AppType.Body, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        when (view) {
            SheetView.INTRO -> {
                note(t("הכל רץ על הטלפון שלך. כדי שהאפליקציה תישאר קטנה, המודלים יורדים בנפרד, פעם אחת, מ-GitHub, מ-Hugging Face, מ-Mozilla ומ-Google."))
                OptionCard {
                    available.forEachIndexed { i, id ->
                        if (i > 0) OptionDivider()
                        MiniRow(id, ready(id), modelSize(statuses[id]?.pack?.bytes ?: 0L))
                    }
                }
                OptionCard { NetworkRuleControl(d.prefs.rule, d::updateRule) }
                PanelPrimary(
                    t("הורד הכל · %s").format(modelSize(missingBytes)),
                    { start(available.map { it.key }.toSet()) },
                    Modifier.testTag(Tags.MODELS_DOWNLOAD_ALL),
                    enabled = missingBytes > 0,
                    icon = AppIcons.Download,
                )
                PanelButton(t("בחר מודלים"), { view = SheetView.CHOOSE }, Modifier.fillMaxWidth().testTag(Tags.MODELS_CHOOSE), onCard = true)
                PanelQuiet(t("אחר כך"), close, Modifier.testTag(Tags.MODELS_LATER))
                Row(verticalAlignment = Alignment.Top) {
                    Icon(AppIcons.Info, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(Space.S))
                    Text(
                        t("אפשר להוריד כל מודל גם מתוך הכלי שלו, או בהגדרות › מודלים."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            SheetView.CHOOSE -> {
                note(t("מומלצים מסומנים. את המודלים הגדולים כדאי להוריד ב-Wi-Fi."))
                OptionCard {
                    available.forEachIndexed { i, id ->
                        val st = statuses[id] ?: return@forEachIndexed
                        if (i > 0) OptionDivider()
                        CheckRow(
                            id, packDesc(id),
                            (if (ready(id)) t("כבר במכשיר") else modelSize(st.pack.bytes)) + " · " + packEnables(id),
                            recommended = st.pack.recommended && !ready(id),
                            checked = ready(id) || id.key in chosen, enabled = !ready(id),
                        ) { chosen = if (id.key in chosen) chosen - id.key else chosen + id.key }
                    }
                }
                val selIds = available.filter { it.key in chosen && !ready(it) }
                val selBytes = selIds.sumOf { statuses[it]?.pack?.bytes ?: 0L }
                OptionCard { NetworkRuleControl(d.prefs.rule, d::updateRule) }
                PanelPrimary(t("הורד %d · %s").format(selIds.size, modelSize(selBytes)), { start(chosen) }, enabled = selIds.isNotEmpty(), icon = AppIcons.Download)
                PanelQuiet(t("אחר כך"), close)
            }
            SheetView.PROGRESS -> {
                note(t("אפשר לסגור. ההורדה ממשיכה ברקע, עם התקדמות בהתראה."))
                val shown = available.filter { statuses[it]?.job != null || it.key in chosen }
                OptionCard {
                    shown.forEachIndexed { i, id ->
                        val st = statuses[id] ?: return@forEachIndexed
                        if (i > 0) OptionDivider()
                        ProgressRow(st) { d.cancel(id) }
                    }
                }
                val anyBusy = shown.any { statuses[it]?.let { s -> s.busy || s.waiting } == true }
                if (anyBusy) PanelButton(t("סיום"), close, Modifier.fillMaxWidth(), onCard = true)
                else PanelPrimary(t("סיום"), close)
            }
        }
    }
}

/** A pack in the first sheet: what it is, and its size or that it's here already. */
@Composable
private fun MiniRow(id: PackId, ready: Boolean, size: String) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = Space.M, vertical = Space.S), verticalAlignment = Alignment.CenterVertically) {
        Icon(packIcon(id), null, Modifier.size(22.dp), tint = groupOf(id).feature.tint)
        Spacer(Modifier.width(Space.M))
        Text(packName(id), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(Space.S))
        if (ready) StateWords(t("כבר במכשיר") to MaterialTheme.colorScheme.ok, ready = true)
        else Text(size, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** A pack to tick in the checklist; the whole row is its box. */
@Composable
private fun CheckRow(id: PackId, desc: String, meta: String, recommended: Boolean, checked: Boolean, enabled: Boolean, onToggle: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(checked, enabled = enabled, role = Role.Checkbox) { onToggle() }
            .heightIn(min = 52.dp)
            .padding(horizontal = Space.M, vertical = Space.S),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(packIcon(id), null, Modifier.size(22.dp), tint = groupOf(id).feature.tint)
        Spacer(Modifier.width(Space.M))
        Column(Modifier.weight(1f)) {
            Text(packName(id), style = MaterialTheme.typography.titleSmall)
            if (recommended) Text(t("מומלץ"), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = colors.ok)
            Text(desc, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            Text(meta, style = AppType.Caption, color = colors.onSurfaceVariant)
        }
        Spacer(Modifier.width(Space.S))
        Checkbox(checked = checked, onCheckedChange = null, enabled = enabled, colors = CheckboxDefaults.colors(checkedColor = colors.onSurface, checkmarkColor = colors.surface))
    }
}

/** A pack on its way, in the first sheet: its state, its bar and Cancel. */
@Composable
private fun ProgressRow(s: PackStatus, onCancel: () -> Unit) {
    val id = s.pack.id
    Row(Modifier.fillMaxWidth().padding(horizontal = Space.M, vertical = Space.S), verticalAlignment = Alignment.CenterVertically) {
        Icon(packIcon(id), null, Modifier.size(22.dp), tint = groupOf(id).feature.tint)
        Spacer(Modifier.width(Space.M))
        BesideOrUnder(Modifier.weight(1f), {
            Column(verticalArrangement = Arrangement.spacedBy(Space.XS)) {
                Text(packName(id), style = MaterialTheme.typography.titleSmall)
                Text(modelSize(s.pack.bytes), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                packState(s)?.let { StateWords(it, ready = s.job == null && s.installed == Installed.READY) }
                    ?: StateWords(t("לא הורד") to MaterialTheme.colorScheme.onSurfaceVariant, ready = false)
                JobBar(s)
            }
        }) {
            if (s.busy || s.waiting) SmallButton(t("ביטול"), onCancel)
        }
    }
}

/** [end] beside [main] where the name's words still have room there, else under it, at the end: large text never breaks a word. */
@Composable
private fun BesideOrUnder(modifier: Modifier, main: @Composable () -> Unit, end: @Composable () -> Unit) {
    Layout({ Box { main() }; Box { end() } }, modifier.fillMaxWidth()) { (text, buttons), constraints ->
        val width = constraints.maxWidth
        val gap = Space.M.roundToPx()
        val side = buttons.measure(Constraints(maxWidth = width))
        val beside = width - side.width - if (side.width > 0) gap else 0
        val oneRow = beside >= maxOf(text.minIntrinsicWidth(Constraints.Infinity), 150.dp.roundToPx())
        val body = text.measure(Constraints(minWidth = if (oneRow) beside else width, maxWidth = if (oneRow) beside else width))
        val height = if (oneRow) maxOf(body.height, side.height) else body.height + side.height
        layout(width, height) {
            body.placeRelative(0, if (oneRow) (height - body.height) / 2 else 0)
            side.placeRelative(width - side.width, if (oneRow) (height - side.height) / 2 else body.height)
        }
    }
}

// ---------------------------------------------------------------------- Settings › Models

/** The packs by the tool they serve, in its color. */
internal enum class PackGroup(val feature: Feature) {
    FACES(Feature.FACES), PICTURE(Feature.BACKGROUND), SUBTITLES(Feature.SUBTITLES), TRANSLATE(Feature.SUBTITLES);

    val title get() = when (this) {
        FACES -> t("פנים")
        PICTURE -> t("תמונה")
        SUBTITLES -> t("כתוביות")
        TRANSLATE -> t("תרגום")
    }
}

internal fun groupOf(id: PackId): PackGroup = when (id) {
    PackId.FACES, PackId.SELFIE, PackId.IDENTITY -> PackGroup.FACES
    PackId.PEOPLE -> PackGroup.PICTURE
    PackId.TRANSLATE_HE, PackId.TRANSLATE_AR, PackId.TRANSLATE_RU -> PackGroup.TRANSLATE
    else -> PackGroup.SUBTITLES
}

/** The models on the device: how much they take, the download rule, and each one's download or removal (the Settings sub-page). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ModelsSettingsContent() {
    val ctx = LocalContext.current
    val d = rememberDownloads()
    // Looking at the models here shows the Hebrew model's offer again ("Not now" ended).
    LaunchedEffect(Unit) { d.prefs.snoozeHebrewOfferUntil(0L) }
    val statuses = d.store.statuses
    var deleting by remember { mutableStateOf<PackId?>(null) }
    var licenceOf by remember { mutableStateOf<PackId?>(null) }
    val available = ORDER.filter { statuses[it] != null }
    val used = available.filter { statuses[it]?.usable == true }.sumOf { statuses[it]?.pack?.diskBytes ?: 0L }
    val all = available.filter { statuses[it]?.installed != Installed.PENDING }.sumOf { statuses[it]?.pack?.diskBytes ?: 0L }
    val missing = available.filter { statuses[it]?.downloadable == true }
    val free = remember(statuses) { runCatching { StatFs(ctx.filesDir.path).availableBytes }.getOrDefault(0L) }
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().testTag(Tags.MODELS_SCREEN), verticalArrangement = Arrangement.spacedBy(Space.S)) {
        OptionCard {
            Column(Modifier.fillMaxWidth().padding(horizontal = Space.M, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(Space.S)) {
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(t("בשימוש: %s").format(modelSize(used)), style = MaterialTheme.typography.titleSmall)
                    Text(t("פנוי במכשיר: %s").format(modelSize(free)), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
                LinearProgressIndicator(progress = { if (all > 0) (used.toFloat() / all).coerceIn(0f, 1f) else 0f }, modifier = Modifier.fillMaxWidth())
                PanelButton(
                    t("הורד את החסרים · %s").format(modelSize(missing.sumOf { statuses[it]?.pack?.bytes ?: 0L })),
                    { requestPacks(ctx, d, missing) },
                    Modifier.fillMaxWidth(),
                    enabled = missing.isNotEmpty() && d.net != Net.NONE,
                    onCard = true,
                )
                if (d.net == Net.NONE) Text(t("אין חיבור לאינטרנט"), style = MaterialTheme.typography.bodySmall, color = colors.error)
            }
            OptionDivider()
            NetworkRuleControl(d.prefs.rule, d::updateRule)
        }
        for (group in PackGroup.entries) {
            val packs = available.filter { groupOf(it) == group }
            if (packs.isEmpty()) continue
            CardSection(group.title) {
                packs.forEachIndexed { i, id ->
                    val s = statuses[id] ?: return@forEachIndexed
                    if (i > 0) OptionDivider()
                    PackRow(
                        s, offline = d.net == Net.NONE,
                        onDownload = { requestPacks(ctx, d, listOf(id)) },
                        onCancel = { d.cancel(id) },
                        onNow = { d.downloadNow(id) },
                        onDelete = { deleting = id },
                        onLicence = { licenceOf = id },
                    )
                }
                if (group == PackGroup.FACES && statuses[PackId.IDENTITY] != null) {
                    OptionDivider()
                    IdentitySwitch(d.prefs.identityWanted, { on ->
                        d.prefs.chooseIdentity(on)
                        // Off: never fetched. On, beside the face models: the tap fetches it, under the network rule.
                        if (!on) d.cancel(PackId.IDENTITY)
                        else if (statuses[PackId.FACES]?.usable == true) requestPacks(ctx, d, listOf(PackId.IDENTITY))
                    }, Modifier.padding(horizontal = Space.M))
                }
            }
        }
        Text(
            t("כל מודל נבדק (גודל ו-SHA-256) לפני שהוא נשמר, ומודל זיהוי הפנים גם לפני כל שימוש. מודל שנמחק יבקש הורדה מחדש בכלי שלו."),
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = Space.XS),
        )
    }
    licenceOf?.let { id ->
        val s = statuses[id]
        LicenceViewerSheet(
            packName(id), LicenceText.group(d.store.registry[id].files),
            version = s?.takeIf { it.usable }?.let { t("גרסה %d").format(it.pack.version) },
        ) { licenceOf = null }
    }
    deleting?.let { id ->
        val s = statuses[id]
        AskSheet(
            t("למחוק את \"%s\"?").format(packName(id)),
            onDismiss = { deleting = null },
            leave = Answer(t("ביטול")) { deleting = null },
            go = Answer(t("מחק")) {
                deleting = null
                if (d.store.delete(id)) {
                    Toast.makeText(ctx, t("נמחק: %s").format(packName(id)), Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(ctx, t("המודל בשימוש עכשיו. אפשר למחוק אותו כשהעבודה תסתיים."), Toast.LENGTH_LONG).show()
                }
            },
            danger = true,
            text = t("יתפנו %s. כדי להשתמש בכלי שוב צריך להוריד את המודל מחדש.").format(modelSize(s?.pack?.diskBytes ?: 0L)),
        )
    }
}

/**
 * One pack: what it gives, its state, size and licence, and the one button that says what can be done. A tap on the row opens
 * the licence (and the installed version).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PackRow(s: PackStatus, offline: Boolean, onDownload: () -> Unit, onCancel: () -> Unit, onNow: () -> Unit, onDelete: () -> Unit, onLicence: () -> Unit) {
    val id = s.pack.id
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = t("רישיון"), role = Role.Button, onClick = onLicence)
            .testTag(Tags.modelLicence(id))
            .heightIn(min = 52.dp)
            .padding(horizontal = Space.M, vertical = Space.S),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(packIcon(id), null, Modifier.size(22.dp), tint = groupOf(id).feature.tint)
        Spacer(Modifier.width(Space.M))
        BesideOrUnder(Modifier.weight(1f), {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(packName(id), style = MaterialTheme.typography.titleSmall)
                Text(packEnables(id), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.S), verticalArrangement = Arrangement.Center) {
                    packState(s)?.let { StateWords(it, ready = s.job == null && s.installed == Installed.READY) }
                    Text(modelSize(s.pack.bytes), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(t("רישיון"), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                        Spacer(Modifier.width(Space.XS))
                        Icon(AppIcons.Info, null, Modifier.size(14.dp), tint = colors.onSurfaceVariant)
                    }
                }
                JobBar(s)
                (s.job as? Job.Failed)?.let { Text(failText(it.reason), style = MaterialTheme.typography.bodySmall, color = colors.error) }
                if (s.job == null && s.installed == Installed.PENDING) {
                    Text(t("המודל הזה עוד לא זמין להורדה."), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
            }
        }) {
            Row(horizontalArrangement = Arrangement.spacedBy(Space.S)) {
                when {
                    s.busy || s.waiting -> {
                        if ((s.job as? Job.Waiting)?.wifi == true) SmallButton(t("הורד עכשיו"), onNow)
                        SmallButton(t("ביטול"), onCancel)
                    }
                    s.installed == Installed.READY -> SmallButton(t("מחק"), onDelete, icon = Icons.Filled.Delete, danger = true)
                    s.installed == Installed.UPDATE_AVAILABLE || s.installed == Installed.NEEDS_UPDATE -> {
                        SmallButton(t("עדכן") + " · " + modelSize(s.pack.bytes), onDownload, enabled = !offline, icon = Icons.Filled.Refresh)
                        SmallButton(t("מחק"), onDelete, danger = true)
                    }
                    s.installed == Installed.PENDING -> Unit
                    else -> SmallButton(
                        if (s.job is Job.Failed) t("נסה שוב") else t("הורד"),
                        onDownload, Modifier.testTag(Tags.modelDownload(id)), enabled = !offline, icon = AppIcons.Download,
                    )
                }
            }
        }
    }
}
