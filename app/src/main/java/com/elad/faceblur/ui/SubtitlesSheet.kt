package com.elad.faceblur.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Icon
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.layout.Arrangement
import com.elad.faceblur.edit.Subtitles
import androidx.compose.material3.AssistChip
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.elad.faceblur.edit.EditorController
import com.elad.faceblur.edit.SubLang
import com.elad.faceblur.i18n.t
import com.elad.faceblur.pipeline.ExportOptions
import com.elad.faceblur.models.ModelDownloads
import com.elad.faceblur.subs.HebrewOffer
import com.elad.faceblur.subs.LongVideoPolicy
import com.elad.faceblur.subs.SpeechModel
import com.elad.faceblur.subs.SpeechTier
import com.elad.faceblur.subs.SpeechVariant
import com.elad.faceblur.subs.SubLanguages
import com.elad.faceblur.subs.SubtitleEngine
import com.elad.faceblur.subs.SubtitleStyle
import com.elad.faceblur.subs.TierDefault
import com.elad.faceblur.edit.Speakers
import androidx.compose.foundation.border
import androidx.compose.material3.FilterChip
import androidx.compose.ui.graphics.Color
import com.elad.faceblur.models.Job
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlin.math.roundToInt

/** [chunks]: the part of a long video being recognized and the number of parts (null: one pass). */
internal fun subsStageText(stage: SubtitleEngine.Stage, p: Float, chunks: Pair<Int, Int>? = null): String = when (stage) {
    SubtitleEngine.Stage.AUDIO -> t("מחלץ את הקול…")
    SubtitleEngine.Stage.SPEECH -> t("מזהה דיבור… %d%%").format((p * 100).roundToInt()) +
        (chunks?.takeIf { it.second > 1 }?.let { " · " + t("חלק %d מתוך %d").format((it.first + 1).coerceAtMost(it.second), it.second) } ?: "")
    SubtitleEngine.Stage.PACK -> t("מוריד חבילת תרגום (פעם אחת)…")
    SubtitleEngine.Stage.TRANSLATE -> t("מתרגם… %d%%").format((p * 100).roundToInt())
}

/** The spoken-language choices for the multilingual model, in the web's order (auto, Hebrew, Arabic, English, Persian). */
internal fun speechLanguageOptions(): List<Pair<String, String>> = SubLanguages.SPEECH.map { it to languageName(it) }

/** A language by its code, in the app's language ("auto": detect it). */
internal fun languageName(code: String): String = when (code) {
    SubLanguages.HEBREW -> t("עברית")
    SubLanguages.ENGLISH -> t("אנגלית")
    SubLanguages.ARABIC -> t("ערבית")
    SubLanguages.PERSIAN -> t("פרסית")
    else -> t("זיהוי אוטומטי")
}

/** What the subtitles are translated into: automatic (English, or Hebrew for English speech) or one of the four languages. */
@Composable
internal fun TranslateToPicker(ctrl: EditorController, enabled: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Caption(t("תרגום ל…"))
        Chips(
            listOf<Pair<String?, String>>(null to t("אוטומטי")) + SubLanguages.TRANSLATION.map { it to languageName(it) },
            ctrl.translateTo,
        ) { if (enabled) ctrl.changeTranslateTo(it) }
        Text(
            t("אוטומטי: לאנגלית, ודיבור באנגלית לעברית."),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Said under a subtitle whose translation is hidden in the video because it may carry a bleeped word. */
@Composable
internal fun HiddenTranslationNote(ctrl: EditorController, c: com.elad.faceblur.edit.Cue) {
    @Suppress("UNUSED_VARIABLE") val v = ctrl.version
    if (ctrl.translationHidden(c)) {
        Text(
            t("התרגום מוסתר בסרטון כי יש בכתובית מילים מוסתרות והתרגום לא נוצר מהטקסט המוסתר. תרגם שוב כדי להציג אותו."),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
    }
}


/**
 * Subtitles: pick the speech model (downloaded once), make the subtitles on the device, add one
 * by hand, and choose what goes into the exported video.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SubtitlesPanel(ctrl: EditorController, export: ExportOptions, onExportChange: (ExportOptions) -> Unit) {
    val models = ctrl.models
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val downloads = remember { ModelDownloads.get(ctx) }
    val prefs = downloads.prefs
    // The model the panel starts on: the Hebrew one once it is on the device (unless the user switched to the multilingual one).
    var choice by remember {
        mutableStateOf(
            HebrewOffer.defaultModel(
                models?.isReady(SpeechModel.HEBREW) == true,
                models?.isReady(SpeechModel.MULTILINGUAL) == true,
                runCatching { prefs.speechChoice?.let { SpeechModel.valueOf(it) } }.getOrNull(),
                hebrewSpeech = HebrewOffer.resolvesToHebrew(SubLanguages.AUTO, com.elad.faceblur.i18n.I18n.lang == com.elad.faceblur.i18n.Lang.HE),
            ),
        )
    }
    // "Use the Hebrew model" was tapped: it is chosen as soon as it is installed (the current model runs till then).
    val hebrewNow = models?.isReady(SpeechModel.HEBREW) == true
    // The spoken language for the multilingual model: "auto" detects it, the others force it (as on the web).
    var speechPick by remember { mutableStateOf(SubLanguages.AUTO) }
    // In memory only: the remembered choice is never written by the wish. The switch counts only while the speech resolves to Hebrew.
    val hebrewSwitch = downloads.hebrewSwitch
    var seenSwitch by remember { mutableStateOf(hebrewSwitch) }
    LaunchedEffect(hebrewSwitch, hebrewNow) {
        if (hebrewSwitch != seenSwitch && hebrewNow) {
            seenSwitch = hebrewSwitch
            if (choice == SpeechModel.MULTILINGUAL && HebrewOffer.resolvesToHebrew(speechPick, com.elad.faceblur.i18n.I18n.lang == com.elad.faceblur.i18n.Lang.HE)) choice = SpeechModel.HEBREW
        }
    }
    // The pick is remembered for the next time; the multilingual one only while the speech is not Hebrew.
    fun pickModel(m: SpeechModel) {
        choice = m
        if (HebrewOffer.rememberable(m, HebrewOffer.resolvesToHebrew(speechPick, com.elad.faceblur.i18n.I18n.lang == com.elad.faceblur.i18n.Lang.HE))) prefs.chooseSpeech(m.name)
    }
    // How much speed against accuracy: the tiers that exist for the chosen model and that this phone can hold (section 8 of the spec).
    // The tier the user picked (remembered per model); with none, the default rule ([TierDefault]): Accurate for Hebrew on a phone with 5 GiB or more and the i8mm kernels.
    val tierPicks = remember { mutableStateMapOf<SpeechModel, SpeechTier>().also { m -> SpeechModel.entries.forEach { e -> prefs.speechTier(e)?.let { m[e] = it } } } }
    val ramBytes = remember(models) { models?.ramBytes ?: com.elad.faceblur.subs.ModelManager.totalRamBytes(ctx) }
    val i8mm = remember(models) { models?.i8mm == true }
    val freeBytes = remember(choice, tierPicks[choice]) { runCatching { android.os.StatFs(ctx.filesDir.path).availableBytes }.getOrDefault(0L) }
    val offered = models?.offered(choice, ramBytes, freeBytes).orEmpty()
    val pick = TierDefault.pick(choice, tierPicks[choice], ramBytes, i8mm, offered) { models?.isReady(it) == true }
    val variant = pick.variant
    // With subtitles already made, creating them again folds away.
    var createOpen by remember { mutableStateOf(ctrl.model.cues.isEmpty()) }
    val saveSrt = rememberSrtSave(ctrl)
    // In the timeline's place on a phone, beside the video on a tablet: like the other panels.
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
      Column(Modifier.fillMaxWidth()) {
        PanelHeader(t("כתוביות"), Feature.SUBTITLES.tint, { ctrl.subsSheet = false })
        Column(
            Modifier
                .fillMaxWidth()
                .then(panelBody(400.dp, upTo = true))
                .verticalScroll(rememberScrollState())
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            @Suppress("UNUSED_VARIABLE") val v = ctrl.version
            val count = ctrl.model.cues.size
            val busy = ctrl.subsBusy
            Column(Modifier.padding(horizontal = 20.dp)) {
                Text(
                    if (count == 0) t("עדיין אין כתוביות. המערכת תזהה את הדיבור, הכול במכשיר.") else t("יש %d כתוביות. הקש על כתובית בסרטון או בציר הזמן כדי לערוך.").format(count),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // Progress and messages stay in view whatever is folded.
            val prog = ctrl.subsProgress
            val spk = ctrl.speakersProgress
            if (spk != null) {
                Box(Modifier.padding(horizontal = 20.dp)) {
                    Progress(t("מזהה דוברים… %d%%").format((spk * 100).roundToInt()), "speakers", spk) { ctrl.cancelSpeakers() }
                }
            }
            if (models != null && prog != null) {
                Box(Modifier.padding(horizontal = 20.dp)) {
                    Progress(
                        subsStageText(prog.first, prog.second, ctrl.subsChunks),
                        prog.first,
                        if (prog.first == SubtitleEngine.Stage.PACK) null else prog.second,
                    ) { ctrl.cancelSubtitles() }
                }
            }
            ctrl.notice?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(horizontal = 20.dp))
            }
            // A run the phone stopped: go on from where it got to.
            if (models != null && prog == null) ctrl.resumeInfo?.let { Box(Modifier.padding(horizontal = 20.dp)) { ResumeCard(ctrl, it) } }
            // Or subtitles from a file.
            if (!busy) Box(Modifier.padding(horizontal = 20.dp)) { SrtImportButton(ctrl) }
            // Bleeped words with no lines left to show them: their settings stay reachable (they are still bleeped in the sound).
            if (count == 0 && ctrl.model.bleeps.isNotEmpty()) BleepSettings(ctrl, picking = null, modifier = Modifier.padding(horizontal = 20.dp))

            if (count > 0) {
                SubsectionTitle(t("עריכה"))
                Box(Modifier.padding(horizontal = 20.dp)) { SplitControls(ctrl) }
                ActionRow(AppIcons.ListLines, t("כל הכתוביות"), t("לתקן את הטקסט של כולן ברשימה אחת")) {
                    ctrl.subsSheet = false
                    ctrl.listEditor = true
                }
                ActionRow(AppIcons.TextFormat, t("עיצוב"), t("סגנון, גופן, צבע ואפקטים")) {
                    ctrl.subsSheet = false
                    ctrl.stylePanel = true
                }
                ActionRow(AppIcons.Download, t("שמור כתוביות (SRT)"), t("קובצי SRT ב-Download/ONIT, בלי לייצא את הסרטון"), enabled = !busy, onClick = saveSrt)
                val missing = ctrl.untranslatedCount
                val again = ctrl.staleCount
                if (missing + again > 0 && models != null) {
                    Box(Modifier.padding(horizontal = 20.dp)) { TranslateToPicker(ctrl, !busy) }
                    ActionRow(
                        AppIcons.Translate,
                        if (ctrl.hasTranslation) t("השלם תרגום") else t("הוסף תרגום"),
                        if (ctrl.hasTranslation) {
                            listOfNotNull(
                                t("%d כתוביות עוד בלי תרגום").format(missing).takeIf { missing > 0 },
                                t("%d לתרגום מחדש (מוסתרות בגלל מילים מוסתרות)").format(again).takeIf { again > 0 },
                            ).joinToString(" · ")
                        } else t("עברית, אנגלית, ערבית ופרסית, במכשיר"),
                        enabled = !busy,
                    ) { ctrl.translateSubtitles() }
                }
                ActionRow(Icons.Filled.Add, t("הוסף כתובית"), t("במיקום הנוכחי בסרטון"), enabled = !busy) {
                    ctrl.subsSheet = false
                    ctrl.addCueHere()
                }
                if (models != null) SpeakersRow(ctrl, busy)
            }

            if (models != null) {
                if (count > 0) {
                    SubsectionTitle(t("יצירה מחדש"))
                    if (!createOpen) {
                        ActionRow(AppIcons.Subtitles, t("צור כתוביות מחדש"), t("מזהה את הדיבור שוב ומחליף את הכתוביות"), enabled = !busy) { createOpen = true }
                    }
                }
                if (createOpen) {
                    Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Caption(t("מודל זיהוי דיבור"))
                            Segments(
                                listOf(SpeechModel.HEBREW to t("עברית (ivrit.ai)"), SpeechModel.MULTILINGUAL to t("רב-לשוני")),
                                choice,
                            ) { if (!busy) pickModel(it) }
                            Text(
                                when (choice) {
                                    SpeechModel.HEBREW -> t("מותאם לעברית ומבין גם אנגלית.")
                                    SpeechModel.MULTILINGUAL -> t("מזהה כל שפה לבד, או לפי הבחירה: עברית, ערבית, אנגלית ופרסית. פחות מדויק בעברית.")
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (choice == SpeechModel.MULTILINGUAL) {
                                Caption(t("שפת הדיבור"))
                                Chips(speechLanguageOptions(), speechPick) { if (!busy) speechPick = it }
                            }
                            if (offered.size > 1 || choice == SpeechModel.HEBREW) {
                                Caption(t("דיוק ומהירות"))
                                Chips(
                                    offered.map { it.tier to tierName(it.tier) },
                                    variant.tier,
                                ) {
                                    if (!busy) {
                                        tierPicks[choice] = it
                                        prefs.chooseTier(choice, it)
                                    }
                                }
                                val secs = ctrl.session.info.durationMs / 1000
                                val learned = models.learnedSpeed(variant)
                                val est = LongVideoPolicy.minutes(LongVideoPolicy.estimateSec(secs, models.expectedSpeed(variant)))
                                Text(
                                    t("%s · כ-%d דק׳ לסרטון הזה%s").format(modelSize(models.bytes(variant)), est, if (learned == null) t(" (הערכה)") else ""),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                if (choice == SpeechModel.HEBREW) {
                                    // No Hebrew model passed the test for a Fast tier (its WER must be within 2 points of Standard on every set).
                                    Text(
                                        t("מודל מהיר יותר לעברית עדיין לא זמין"),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            val ready = models.isReady(variant)
                            if (ready) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        t("המודל מוכן במכשיר"),
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (!busy) TextButton(onClick = { models.delete(variant) }) { Text(t("מחק מודל")) }
                                }
                            }
                            // Not on the phone: its "download to use" card (the download goes on by itself, by the network rule).
                            ModelCard(variant.pack)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(t("הוסף תרגום"), style = MaterialTheme.typography.titleSmall)
                                Text(
                                    t("עברית, אנגלית, ערבית ופרסית, במכשיר"),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(checked = ctrl.translateOnCreate, onCheckedChange = { ctrl.changeTranslateOnCreate(it) }, enabled = !busy)
                        }
                        if (ctrl.translateOnCreate) TranslateToPicker(ctrl, !busy)
                        if (prog == null) {
                            HebrewOfferCard(
                                visible = choice == SpeechModel.MULTILINGUAL &&
                                    HebrewOffer.resolvesToHebrew(speechPick, com.elad.faceblur.i18n.I18n.lang == com.elad.faceblur.i18n.Lang.HE),
                                models = models,
                                downloads = downloads,
                                hebrewTier = tierPicks[SpeechModel.HEBREW],
                                onUse = { downloads.startHebrewWish() },
                            )
                            // The default is the faster model but only the older one is on the phone: it runs now, the faster one is offered.
                            FasterModelOfferCard(pick.offerFaster, models, downloads)
                            ctrl.longWarn?.let { LongRunCard(ctrl, it) }
                            Button(
                                onClick = { ctrl.makeSubtitles(choice, speechPick, variant.tier) },
                                enabled = models.isReady(variant),
                                modifier = Modifier.fillMaxWidth().height(50.dp),
                            ) {
                                Text(
                                    if (count > 0) t("צור כתוביות מחדש") else t("צור כתוביות"),
                                    style = MaterialTheme.typography.titleSmall,
                                )
                            }
                        }
                    }
                }
            }
            if (count == 0) {
                ActionRow(Icons.Filled.Add, t("או כתוב כתוביות בעצמך"), t("כתובית ריקה במיקום הנוכחי"), enabled = !busy) {
                    ctrl.subsSheet = false
                    ctrl.addCueHere()
                }
            }

            SubsectionTitle(t("בייצוא"))
            Box(Modifier.padding(horizontal = 20.dp)) { SubtitleExportOptions(export, onExportChange, ctrl.hasTranslation) }
        }
      }
    }
}

/** Who speaks: found on the device, each speaker in a color; how many if the user knows. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SpeakersRow(ctrl: EditorController, busy: Boolean) {
    var open by remember { mutableStateOf(false) }
    val models = ctrl.models ?: return
    ActionRow(
        AppIcons.Person,
        t("זיהוי דוברים"),
        if (models.speakerReady) t("כל דובר בצבע משלו, גם ברשימת הכתוביות") else t("כל דובר בצבע משלו · הורדה חד-פעמית של 13MB"),
        enabled = !busy,
    ) { open = !open }
    if (open) {
        var count by remember { mutableStateOf<Int?>(null) }
        Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Caption(t("כמה מדברים בסרטון?"))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(selected = count == null, onClick = { count = null }, label = { Text(t("אוטומטי")) })
                for (n in 2..Speakers.MAX) {
                    FilterChip(selected = count == n, onClick = { count = n }, label = { Text(ltr("$n")) })
                }
            }
            // The voice model first, from its card (never downloaded on the way).
            ModelCard(com.elad.faceblur.models.PackId.SPEAKERS)
            Button(
                onClick = { open = false; ctrl.detectSpeakers(count) },
                enabled = !busy && models.speakerReady,
                modifier = Modifier.fillMaxWidth().height(48.dp),
            ) { Text(t("זהה דוברים")) }
        }
    }
}

/** A group inside a panel: a divider, then its name in the accent color. */
@Composable
private fun SubsectionTitle(text: String) {
    Column(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        HorizontalDivider()
        Text(
            text,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp),
        )
    }
}

/** A tappable row: icon, title and a line about it, and a chevron. */
@Composable
internal fun ActionRow(icon: ImageVector, title: String, subtitle: String?, enabled: Boolean = true, onClick: () -> Unit) {
    val alpha = if (enabled) 1f else 0.4f
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = alpha)),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, null, tint = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = alpha), modifier = Modifier.size(22.dp)) }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha))
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha))
            }
        }
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight, null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha),
        )
    }
}

/**
 * What subtitles go into the exported video. [showSrt]: also the switch for .srt files (only a template
 * has it: a batch saves them with each video; an export of one video has no switch, "Save subtitles (SRT)"
 * is an action of the subtitles panel and of the done screen).
 */
@Composable
fun SubtitleExportOptions(export: ExportOptions, onExportChange: (ExportOptions) -> Unit, translated: Boolean, showSrt: Boolean = false) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Caption(t("כתוביות בסרטון המיוצא"))
            if (translated) {
                Segments(
                    listOf(
                        SubLang.ORIGINAL to t("כמו שנאמר"),
                        SubLang.TRANSLATED to t("תרגום"),
                        SubLang.BOTH to t("שתיהן"),
                        SubLang.NONE to t("בלי"),
                    ),
                    export.subs,
                ) { onExportChange(export.copy(subs = it)) }
            } else {
                Segments(
                    listOf(SubLang.ORIGINAL to t("לצרוב בסרטון"), SubLang.NONE to t("לא לצרוב")),
                    if (export.subs == SubLang.NONE) SubLang.NONE else SubLang.ORIGINAL,
                ) { onExportChange(export.copy(subs = it)) }
            }
            Text(
                if (export.subs == SubLang.NONE) t("הכתוביות לא ייצרבו בסרטון.") else t("הכתוביות ייצרבו בתמונה ויופיעו בכל נגן."),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (showSrt) Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(t("שמור גם קובצי SRT"), style = MaterialTheme.typography.titleSmall)
                Text(
                    t("בתיקייה Download/ONIT"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = export.saveSrt, onCheckedChange = { onExportChange(export.copy(saveSrt = it)) })
        }
    }
}

@Composable
private fun Progress(text: String, step: Any, progress: Float?, onCancel: () -> Unit) {
    val eta = rememberEta()
    val left = progress?.let { etaText(eta.remainingMs(step, it)) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(text, style = MaterialTheme.typography.bodyMedium)
                if (left != null) {
                    Text(left, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.width(8.dp))
            TextButton(onClick = onCancel) { Text(t("עצור")) }
        }
        if (progress != null) {
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
        } else {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
    }
}

/**
 * Edit the selected subtitle's text (and its translation, if there are translations), split it
 * at a word or join it with a neighbor.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CueEditorDialog(ctrl: EditorController, style: SubtitleStyle = SubtitleStyle()) {
    val c = ctrl.selectedCue
    if (c == null) {
        LaunchedEffect(Unit) { ctrl.cueEditor = false }
        return
    }
    var spoken by remember(c.id) { mutableStateOf(c.srcText) }
    var translation by remember(c.id) { mutableStateOf(c.otherText) }
    val showTranslation = ctrl.hasTranslation
    val dismiss = {
        ctrl.cueEditor = false
        // A new subtitle left empty isn't kept.
        if (c.he.isBlank() && c.en.isBlank()) ctrl.deleteSelectedCue()
    }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(t("עריכת כתובית")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(spoken, { spoken = it }, label = { Text(t("טקסט")) }, modifier = Modifier.fillMaxWidth())
                if (showTranslation) {
                    OutlinedTextField(translation, { translation = it }, label = { Text(t("תרגום")) }, modifier = Modifier.fillMaxWidth())
                    HiddenTranslationNote(ctrl, c)
                }
                // Who says it.
                @Suppress("UNUSED_VARIABLE") val v = ctrl.version
                Text(t("דובר"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row {
                    for (n in 1..Speakers.MAX) {
                        val on = c.speaker.coerceAtLeast(1) == n
                        Box(
                            Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .border(if (on) 2.dp else 0.dp, if (on) MaterialTheme.colorScheme.primary else Color.Transparent, CircleShape)
                                .clickable { ctrl.setSpeaker(c.id, n) }
                                .semantics { contentDescription = t("דובר %d").format(n) },
                            contentAlignment = Alignment.Center,
                        ) { SpeakerDot(n, style, 26.dp) }
                    }
                }
                // The words: tap one to start a new subtitle there (at its own time), or to bleep it.
                val words = Subtitles.words(c.srcText)
                if (words.isNotEmpty() && spoken.trim() == c.srcText.trim()) {
                    var bleep by remember { mutableStateOf(false) }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = !bleep, onClick = { bleep = false }, label = { Text(t("פיצול")) }, enabled = words.size >= 2)
                        FilterChip(
                            selected = bleep, onClick = { bleep = true }, label = { Text(t("צפצוף")) },
                            leadingIcon = { Icon(AppIcons.Mute, null, Modifier.size(16.dp)) },
                        )
                    }
                    Text(
                        if (bleep) t("הקש על מילה כדי לצפצף אותה בסאונד") else t("הקש על המילה שתתחיל כתובית חדשה"),
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (bleep || words.size < 2) {
                        BleepWords(ctrl, c, rtl = c.src != "en" && !(c.src == "" && c.he.isBlank()))
                    } else {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            words.forEachIndexed { i, w ->
                                AssistChip(
                                    onClick = {
                                        ctrl.cueEditor = false
                                        ctrl.splitCueAtWord(c.id, i)
                                    },
                                    enabled = i > 0,
                                    label = { Text(w) },
                                )
                            }
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { ctrl.cueEditor = false; ctrl.mergeCueWithPrevious(c.id) }) { Text(t("מזג עם הקודמת")) }
                    TextButton(onClick = { ctrl.cueEditor = false; ctrl.mergeCueWithNext(c.id) }) { Text(t("מזג עם הבאה")) }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                ctrl.editSelectedCueTexts(spoken.trim(), translation.trim())
                ctrl.cueEditor = false
                if (spoken.isBlank() && translation.isBlank()) ctrl.deleteSelectedCue()
            }) { Text(t("שמור")) }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text(t("ביטול")) } },
    )
}

/**
 * The offer of the Hebrew model above "Create subtitles" (see [HebrewOffer]): why, the size from the model registry, Wi-Fi,
 * on the device and offline; "Use the Hebrew model" downloads the pack of the tier the phone would run ([ModelManager.downloadVariant]:
 * the tier the user picked, else the default; a download that is live, of either tier, is followed instead; a failed one of the other tier is not)
 * through the model downloads (the network rule, progress, Cancel, the failure texts of [ModelCard]) and [onUse] makes it the choice once it is
 * installed. A failed download says why; the multilingual model stays and "Create subtitles" is never blocked.
 */
@Composable
internal fun HebrewOfferCard(visible: Boolean, models: com.elad.faceblur.subs.ModelManager?, downloads: ModelDownloads, hebrewTier: SpeechTier?, onUse: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    // What "use the Hebrew model" downloads: the pack that already has a download (either tier), else the default tier of this phone, decided once
    // per showing off the main thread (the free space shrinks as the .part file grows, so it must not be asked again: the id would flip).
    val hebrewPacks = listOf(com.elad.faceblur.models.PackId.SPEECH_HE, com.elad.faceblur.models.PackId.SPEECH_HE_Q8)
    val running = hebrewPacks.firstOrNull { downloads.store.statuses[it]?.live == true }
    var decided by remember { mutableStateOf<com.elad.faceblur.models.PackId?>(null) }
    // Again when the user's Hebrew tier pick changes (the card stays composed while the chips are used): a Standard pick must not download Accurate.
    LaunchedEffect(models, hebrewTier, running != null) {
        decided = null
        if (models != null) decided = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { models.downloadVariant(SpeechModel.HEBREW, hebrewTier).pack }
    }
    val id = running ?: decided ?: return
    val st = downloads.store.statuses[id] ?: return
    val job = st.job
    // Progress shows only for this card's own wish (a download started from Settings is shown there); a failure always shows.
    val mine = job != null && (downloads.hebrewWishOn || job is Job.Failed)
    val show = visible && HebrewOffer.shouldShow(
        HebrewOffer.State(
            hebrewSpeech = true,
            hebrewReady = models?.isReady(SpeechModel.HEBREW) == true,
            hebrewSelected = false,
            hebrewAvailable = models?.isAvailable(SpeechModel.HEBREW) == true,
            inProgress = job != null,
            snoozedUntil = downloads.prefs.hebrewOfferUntil,
            now = System.currentTimeMillis(),
        ),
    )
    if (!show) return
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        modifier = Modifier.fillMaxWidth().testTag(Tags.HEBREW_OFFER),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(t("מודל העברית מדויק הרבה יותר בעברית"), style = MaterialTheme.typography.titleSmall)
            if (!mine) {
                Text(
                    t("לכתוביות בעברית מומלץ מודל העברית של ivrit.ai. הוא מדויק הרבה יותר מהמודל הרב-לשוני."),
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    t("הורדה חד-פעמית של %s. מומלץ להוריד ב-Wi-Fi. המודל נשמר במכשיר ורץ בלי חיבור לאינטרנט.").format(modelSize(st.pack.bytes)),
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(
                        onClick = { onUse(); requestPacks(ctx, downloads, listOf(id)) },
                        modifier = Modifier.testTag(Tags.HEBREW_OFFER_USE),
                    ) { Text(t("השתמש במודל העברית")) }
                    TextButton(
                        onClick = { downloads.prefs.snoozeHebrewOfferUntil(HebrewOffer.snoozeEnd(System.currentTimeMillis())) },
                        modifier = Modifier.testTag(Tags.HEBREW_OFFER_LATER),
                    ) { Text(t("לא עכשיו")) }
                }
            } else {
                // Progress, Cancel, waiting for Wi-Fi and the failure with its reason and retry: the model card's own.
                // Try again after a failure is the same wish as "Use".
                ModelCard(id, onRetry = onUse)
                Text(
                    if (job is Job.Failed) t("ממשיכים עם המודל הרב-לשוני.") else t("אפשר ליצור כתוביות כבר עכשיו עם המודל הרב-לשוני. כשההורדה תסתיים, מודל העברית ישמש בעברית."),
                    style = MaterialTheme.typography.bodySmall,
                )
                if (job is Job.Failed) {
                    TextButton(onClick = {
                        downloads.cancel(id)
                        downloads.prefs.snoozeHebrewOfferUntil(HebrewOffer.snoozeEnd(System.currentTimeMillis()))
                    }) { Text(t("לא עכשיו")) }
                }
            }
        }
    }
}

/**
 * The offer of the faster Hebrew model (Accurate, q8_0) above "Create subtitles", for a phone that has only the Standard one: "faster and
 * more accurate", its size from the model registry, one-time download. Nothing is downloaded by itself and "Create subtitles" is never
 * blocked: the installed model runs until the new one is there, and then it is the default. "Not now" hides the card for
 * [HebrewOffer.SNOOZE_DAYS] days (a download in progress or a failure always shows). The look of [HebrewOfferCard].
 */
@Composable
internal fun FasterModelOfferCard(offer: SpeechVariant?, models: com.elad.faceblur.subs.ModelManager?, downloads: ModelDownloads) {
    if (offer == null) return
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val id = offer.pack
    val st = downloads.store.statuses[id] ?: return
    val job = st.job
    val show = job != null || downloads.prefs.fasterOfferUntil <= System.currentTimeMillis()
    if (!show) return
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        modifier = Modifier.fillMaxWidth().testTag(Tags.FASTER_OFFER),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(t("יש מודל עברית מהיר ומדויק יותר"), style = MaterialTheme.typography.titleSmall)
            if (job == null) {
                Text(
                    t("מהיר ומדויק יותר, %s. הורדה חד-פעמית, מומלץ ב-Wi-Fi. אפשר גם להמשיך עכשיו עם המודל שכבר במכשיר.").format(modelSize(models?.bytes(offer) ?: st.pack.bytes)),
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(
                        onClick = { requestPacks(ctx, downloads, listOf(id)) },
                        modifier = Modifier.testTag(Tags.FASTER_OFFER_USE),
                    ) { Text(t("הורד את המודל המהיר")) }
                    TextButton(
                        onClick = { downloads.prefs.snoozeFasterOfferUntil(HebrewOffer.snoozeEnd(System.currentTimeMillis())) },
                        modifier = Modifier.testTag(Tags.FASTER_OFFER_LATER),
                    ) { Text(t("לא עכשיו")) }
                }
            } else {
                // Progress, Cancel, waiting for Wi-Fi and the failure with its reason and retry: the model card's own.
                ModelCard(id)
                Text(
                    if (job is Job.Failed) t("ממשיכים עם המודל שכבר במכשיר.") else t("אפשר ליצור כתוביות כבר עכשיו עם המודל שכבר במכשיר. כשההורדה תסתיים, המודל המהיר ישמש."),
                    style = MaterialTheme.typography.bodySmall,
                )
                if (job is Job.Failed) {
                    TextButton(onClick = {
                        downloads.cancel(id)
                        downloads.prefs.snoozeFasterOfferUntil(HebrewOffer.snoozeEnd(System.currentTimeMillis()))
                    }) { Text(t("לא עכשיו")) }
                }
            }
        }
    }
}

/**
 * An interrupted subtitle run of this video (its journal is good): how far it got, "Continue" (the words already found are not
 * found again) and "Start over". The card of [HebrewOfferCard]'s own look.
 */
@Composable
internal fun ResumeCard(ctrl: EditorController, info: EditorController.ResumeInfo) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        modifier = Modifier.fillMaxWidth().testTag(Tags.SUBS_RESUME),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(t("יצירת הכתוביות הופסקה ב-%d%%").format(info.percent), style = MaterialTheme.typography.titleSmall)
            Text(
                t("אפשר להמשיך מאיפה שעצרנו. מה שכבר זוהה נשמר ולא יזוהה שוב."),
                style = MaterialTheme.typography.bodySmall,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = { ctrl.continueSubtitles() }, modifier = Modifier.testTag(Tags.SUBS_RESUME_CONTINUE)) { Text(t("המשך")) }
                TextButton(onClick = { ctrl.discardResume() }, modifier = Modifier.testTag(Tags.SUBS_RESUME_RESTART)) { Text(t("התחל מחדש")) }
            }
        }
    }
}

/**
 * Before a long subtitle run: the video's length, the estimate, and what to expect (it goes on in the background, with a
 * notification). "Continue" starts it; "Not now" does not. The card of [HebrewOfferCard]'s own look.
 */
@Composable
internal fun LongRunCard(ctrl: EditorController, w: com.elad.faceblur.subs.LongVideoPolicy.Verdict.Warn) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        modifier = Modifier.fillMaxWidth().testTag(Tags.SUBS_LONG_WARN),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                t("הסרטון באורך %s. היצירה תיקח כ-%s.").format(ctrl.durText(w.audioSec), ctrl.durText(w.estimateMin * 60L)),
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                t("היא ממשיכה ברקע, עם התראה. כדאי להשאיר את הטלפון בטעינה. אפשר לסגור את האפליקציה: היא ממשיכה, וחוזרת מאיפה שעצרה אם הטלפון עוצר אותה."),
                style = MaterialTheme.typography.bodySmall,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = { ctrl.confirmLongRun() }, modifier = Modifier.testTag(Tags.SUBS_LONG_WARN_CONTINUE)) { Text(t("המשך")) }
                TextButton(onClick = { ctrl.dismissLongRun() }, modifier = Modifier.testTag(Tags.SUBS_LONG_WARN_CANCEL)) { Text(t("לא עכשיו")) }
            }
        }
    }
}

/** The tier's name in the picker. */
private fun tierName(tier: SpeechTier): String = when (tier) {
    SpeechTier.STANDARD -> t("רגיל")
    SpeechTier.ACCURATE -> t("מדויק")
    SpeechTier.FAST -> t("מהיר")
}
