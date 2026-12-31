package com.elad.faceblur.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import com.elad.faceblur.i18n.Lang
import com.elad.faceblur.i18n.t
import com.elad.faceblur.i18n.tn
import com.elad.faceblur.edit.ExportFaces
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalDensity
import com.elad.faceblur.pipeline.ExportCodec
import com.elad.faceblur.pipeline.Watermark
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.elad.faceblur.pipeline.ExportOptions
import com.elad.faceblur.pipeline.ExportQuality
import com.elad.faceblur.pipeline.VideoInfo
import com.elad.faceblur.prefs.AppPrefs
import com.elad.faceblur.prefs.Palette
import com.elad.faceblur.prefs.ThemeMode
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.Spacer

@Composable
internal fun Caption(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall)
}

/** A file size as the export sheet says it: GB with one decimal from 1 GB, whole MB from 10, else one decimal. */
internal fun plainSize(bytes: Long): String = when {
    bytes >= 1_000_000_000L -> String.format(java.util.Locale.US, "%.1f GB", bytes / 1e9)
    bytes >= 9_950_000L -> "${(bytes / 1e6).roundToInt()} MB"
    else -> String.format(java.util.Locale.US, "%.1f MB", maxOf(0.1, bytes / 1e6))
}

internal fun qualityChoices() = listOf(
    ExportQuality.ORIGINAL to t("כמו המקור"),
    ExportQuality.HIGH to t("מאוזנת"),
    ExportQuality.SAVER to t("חיסכון"),
)

/** What a quality does, said in the template editor (it has no video, so no numbers). [scaled]: "as the original" with a smaller picture, fewer frames or another shape. */
internal fun qualityNoteText(quality: ExportQuality, scaled: Boolean = false): String {
    val what = when {
        quality == ExportQuality.ORIGINAL && scaled -> t("קצב המקור, מוקטן לפי הגודל ומספר הפריימים.")
        quality == ExportQuality.ORIGINAL -> t("דוחס בקצב של המקור, כך שהאיכות כמעט זהה.")
        quality == ExportQuality.HIGH -> t("אם הסרטון המקורי כבד, הוא נדחס יותר והקובץ קטן יותר.")
        else -> t("חצי מהקצב של \"מאוזנת\": פרטים קטנים ותנועה מהירה עלולים להיראות פחות חדים.")
    }
    return what + " " + t("הרזולוציה לא משתנה כאן, היא נבחרת למעלה.")
}

@Composable
internal fun QualityNote(quality: ExportQuality, scaled: Boolean = false) {
    Text(
        qualityNoteText(quality, scaled),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.testTag(Tags.EXPORT_QUALITY_NOTE),
    )
}

/** Said when a quality comes out as "as the original" does. */
internal fun sameText(info: VideoInfo, options: ExportOptions, durationMs: Long = info.durationMs): String =
    if (options.comparesWithSource(info, durationMs)) t("הסרטון כבר דחוס, אז אין הבדל מהמקור") else t("הסרטון כבר דחוס, אז אין הבדל מ\"כמו המקור\"")

/** The export sheet's first card: the resolution, then the quality with its sizes, and under it only what changes the result. */
@Composable
private fun ExportVideoCard(
    info: VideoInfo,
    options: ExportOptions,
    onChange: (ExportOptions) -> Unit,
    /** How long the exported video is (the source less the cuts): the sizes' estimate. */
    durationMs: Long,
) {
    // What "as the source" gives in the frame's shape, and the smaller sizes on offer.
    val (fullW, fullH) = options.copy(shortSide = 0).outputSize(info)
    val short = minOf(fullW, fullH)
    val sizes = ExportOptions.resolutionChoices(info, options.aspect)
    PanelActions {
        CardBlock {
            Caption(t("רזולוציה"))
            ChoiceChips(
                listOf(0 to t("מקור (%s)").format(ltr("${short}p"))) + sizes.map { it to ltr("${it}p") },
                if (options.shortSide in sizes) options.shortSide else 0,
            ) { onChange(options.copy(shortSide = it)) }
        }
        CardBlock {
            Caption(t("איכות וגודל קובץ"))
            val estimates = options.qualityEstimates(info, durationMs)
            Segments(
                qualityChoices(),
                options.quality,
                { onChange(options.copy(quality = it)) },
                under = { q -> ltr("~" + plainSize(estimates.first { it.quality == q }.bytes)) },
            )
            if (estimates.first { it.quality == options.quality }.sameAsOriginal) {
                Text(
                    sameText(info, options, durationMs),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag(Tags.EXPORT_SAME).semantics { liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite },
                )
            }
            if (info.isHdr && !options.canKeepHdr(info)) {
                Text(
                    t("סרטון HDR יומר לצבעים רגילים."),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.testTag(Tags.EXPORT_HDR),
                )
            }
        }
    }
}

/**
 * The fold "advanced": the frame rate, the codec and "only the sound". With MP3 on it stays open with the switch alone (there is no
 * picture to set up, and the switch that says so is never folded away).
 */
@Composable
private fun ExportMoreFold(
    info: VideoInfo,
    options: ExportOptions,
    onChange: (ExportOptions) -> Unit,
    open: Boolean,
    onToggle: () -> Unit,
    audioOnly: Boolean,
    onAudioOnly: ((Boolean) -> Unit)?,
) {
    val rates = ExportOptions.fpsChoices(info)
    // What the export will have: the frame rate, and the codec when it isn't the source's.
    val value = listOfNotNull(
        ltr("${options.outputFps(info).roundToInt()} fps"),
        when (options.codec) {
            ExportCodec.SAME -> null
            ExportCodec.H264 -> "H.264"
            ExportCodec.HEVC -> "HEVC"
        },
    ).joinToString(" · ")
    Fold(
        t("מתקדם"), open || audioOnly, onToggle, Modifier.testTag(Tags.EXPORT_MORE), value = value.takeUnless { audioOnly },
        icon = AppIcons.Tune, tint = MaterialTheme.colorScheme.onSurfaceVariant, rows = true, locked = audioOnly,
    ) {
        if (!audioOnly) {
            CardBlock {
                Caption(t("קצב פריימים"))
                ChoiceChips(
                    listOf(0 to t("מקור (%s)").format(ltr("${info.fps.roundToInt()} fps"))) + rates.map { it to ltr("$it fps") },
                    if (options.fps in rates) options.fps else 0,
                ) { onChange(options.copy(fps = it)) }
            }
            OptionDivider()
            CardBlock {
                Caption(t("קידוד"))
                Segments(
                    listOf(ExportCodec.SAME to t("כמו המקור"), ExportCodec.H264 to "H.264", ExportCodec.HEVC to "HEVC"),
                    options.codec,
                ) { onChange(options.copy(codec = it)) }
            }
        }
        if (onAudioOnly != null) {
            if (!audioOnly) OptionDivider()
            SwitchRow(
                t("סאונד בלבד (MP3)"), audioOnly, if (audioOnly) t("הסרטון לא יישמר, רק הסאונד שלו.") else null,
                Modifier.testTag(Tags.EXPORT_MP3).padding(horizontal = Space.M, vertical = Space.XS), onChange = onAudioOnly,
            )
        }
    }
}

/** Export options in a bottom sheet, with the export button (from the editor). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportSheet(
    info: VideoInfo,
    options: ExportOptions,
    onChange: (ExportOptions) -> Unit,
    onExport: () -> Unit,
    onDismiss: () -> Unit,
    /** The video has subtitles: also show what to do with them. */
    hasSubs: Boolean = false,
    /** ...and some have a translation. */
    hasTranslation: Boolean = false,
    /** What the button says. */
    action: String = t("ייצא"),
    /** In the editor: the sound alone as an MP3, with the same edits as the video. Null: no such choice. */
    audioOnly: Boolean = false,
    onAudioOnly: ((Boolean) -> Unit)? = null,
    /** In the editor: no blur is on, so the faces in the video stay as they are. */
    noBlur: Boolean = false,
    /** In the editor: the faces were never searched; only the blurs placed by hand hide anything. */
    unsearched: Boolean = false,
    /**
     * How many subtitles may show a bleeped word (the editor passes `ctrl.maskWarned.size`, see [com.elad.faceblur.edit.EditModel.maskWarned]):
     * with any, a box in the footer must be ticked before Export goes. The template, batch and save-straight sheets have no bleeps: 0.
     */
    maskWarn: Int = 0,
    /** How many subtitles the automatic .srt files will leave out (they may show a bleeped word); 0: none, or no .srt is saved. */
    srtLeftOut: Int = 0,
    /** The detection was fast or selfie: faces may be missed, so the footer says so once more before exporting. */
    fast: Boolean = false,
    selfie: Boolean = false,
    /** In the editor: how many words are bleeped, whether the subtitles show them all the same, and the way to the bleep settings. */
    bleeped: Int = 0,
    bleepShown: Boolean = false,
    onOpenBleeps: (() -> Unit)? = null,
    /** How long the exported video is (less the cuts). */
    durationMs: Long = info.durationMs,
    /** In the editor: the faces in the exported video, and the way to their list; null: no line about them. */
    faces: ExportFaces? = null,
    onOpenFaces: () -> Unit = {},
) {
    // The sheet always opens on the video: an MP3 chosen last time must not be saved by surprise.
    LaunchedEffect(Unit) { onAudioOnly?.invoke(false) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        ExportSheetBody(
            info, options, onChange, onExport, hasSubs, hasTranslation, action,
            audioOnly, onAudioOnly, noBlur, maskWarn = maskWarn, srtLeftOut = srtLeftOut, fast = fast, selfie = selfie, unsearched = unsearched,
            bleeped = bleeped, bleepShown = bleepShown, onOpenBleeps = onOpenBleeps, durationMs = durationMs, faces = faces, onOpenFaces = onOpenFaces,
        )
    }
}

/**
 * The export sheet's content: resolution and quality, the subtitles (where there are any) and a closed "advanced" fold (frame rate,
 * codec, only the sound). The frame's shape and the watermark are the Picture group's, "save as a template" the template sheet's.
 * The options scroll; the privacy warnings and the button are pinned under them (as the web's export
 * sheet), so they are in view on every phone, with subtitles and a watermark set. The footer holds the mask gate (the full text of what
 * may show, and the box that must be ticked before the video exports) and the no-blur warning. When the footer would take more than
 * [FOOTER_SHARE] of the sheet's height (a large font), nothing is pinned: the sheet scrolls as a whole, footer last.
 */
@Composable
fun ExportSheetBody(
    info: VideoInfo,
    options: ExportOptions,
    onChange: (ExportOptions) -> Unit,
    onExport: () -> Unit,
    hasSubs: Boolean,
    hasTranslation: Boolean,
    action: String,
    audioOnly: Boolean,
    onAudioOnly: ((Boolean) -> Unit)?,
    noBlur: Boolean,
    modifier: Modifier = Modifier,
    unsearched: Boolean = false,
    /** Subtitles that may show a bleeped word: the video's export waits for the box below to be ticked (as the web's). */
    maskWarn: Int = 0,
    srtLeftOut: Int = 0,
    fast: Boolean = false,
    selfie: Boolean = false,
    bleeped: Int = 0,
    bleepShown: Boolean = false,
    onOpenBleeps: (() -> Unit)? = null,
    durationMs: Long = info.durationMs,
    /** The faces in the exported video, for the line above the button; null: no line. */
    faces: ExportFaces? = null,
    onOpenFaces: () -> Unit = {},
) {
    var maskOk by remember { mutableStateOf(false) }
    // Closed when the sheet opens. Kept here: the content is composed anew when the footer moves into or out of the scroll.
    var more by remember { mutableStateOf(false) }
    val gated = maskWarn > 0 && !audioOnly
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val room = constraints.maxHeight
        // The footer's own height, measured where it is: it is the same pinned and in the scroll (the same width), so this does not flip back and forth.
        var footerPx by remember { mutableIntStateOf(0) }
        // The faces line is left out of that measure: it is no warning, and must not unpin the ones that are.
        var facesPx by remember { mutableIntStateOf(0) }
        val shownFaces = faces?.takeIf { !noBlur && !unsearched && !audioOnly }
        val extraPx = if (shownFaces != null) facesPx + with(LocalDensity.current) { Space.S.roundToPx() } else 0
        // With the line the footer still has to fit: the button is its last thing, and would be the one squeezed out.
        val scrollsAll = room != androidx.compose.ui.unit.Constraints.Infinity && (footerPx - extraPx > room * FOOTER_SHARE || footerPx > room * FOOTER_SHARE_WHOLE)
        val optionsBody: @Composable ColumnScope.() -> Unit = {
            Text(t("הגדרות ייצוא"), style = AppType.Title)
            if (!audioOnly) {
                ExportVideoCard(info, options, onChange, durationMs)
                if (hasSubs) MenuCard { SubtitleExportOptions(options, onChange, hasTranslation, caption = t("כתוביות בסרטון"), note = false) }
            }
            ExportMoreFold(info, options, onChange, more, { more = !more }, audioOnly, onAudioOnly)
        }
        val footer: @Composable () -> Unit = {
            Column(
                Modifier
                    .fillMaxWidth()
                    .onSizeChanged { footerPx = it.height }
                    .padding(horizontal = Space.L)
                    .padding(top = Space.M, bottom = Space.S)
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(Space.S),
            ) {
                if (bleeped > 0 && onOpenBleeps != null) {
                    Row(Modifier.fillMaxWidth().testTag(Tags.EXPORT_BLEEPS), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            (if (bleeped == 1) t("מילה אחת מצופצפת") else t("%d מילים מצופצפות").format(bleeped)) +
                                (if (bleepShown) " · " + t("מוצגות בכתוביות") else ""),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = if (bleepShown) FontWeight.Bold else null,
                            modifier = Modifier.weight(1f),
                        )
                        SmallButton(t("הגדרות צפצוף"), onOpenBleeps)
                    }
                }
                if (gated) {
                    Row(
                        Modifier.fillMaxWidth().testTag(Tags.MASK_WARN_NOTE)
                            .toggleable(maskOk, role = androidx.compose.ui.semantics.Role.Checkbox) { maskOk = it }
                            .semantics { liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(maskOk, onCheckedChange = null, modifier = Modifier.testTag(Tags.MASK_WARN_OK))
                        Spacer(Modifier.width(Space.S))
                        Text(maskWarnText(maskWarn, export = true), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    }
                }
                if (srtLeftOut > 0 && !audioOnly && options.saveSrt) {
                    Text(
                        if (srtLeftOut == 1) t("כתובית אחת תושאר מחוץ לקובץ ה-SRT, כי היא עלולה להראות מילה מצופצפת.") else t("%d כתוביות יושארו מחוץ לקובצי ה-SRT, כי הן עלולות להראות מילה מצופצפת.").format(srtLeftOut),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag(Tags.SRT_LEFT_OUT_NOTE),
                    )
                }
                // What a lighter detection may have missed, once more before the video leaves (the web's footer).
                if (!noBlur && !audioOnly) {
                    if (fast) ExportDetectionNote(t("זיהוי מהיר"), t("זיהוי מהיר מפספס פחות פנים מבעבר, אבל עלול לטשטש גם כמה דברים שאינם פנים. בקהל כדאי לבדוק את התוצאה בעורך לפני ששומרים או משתפים."), "export.fastNote")
                    if (selfie) ExportDetectionNote(t("מצב סלפי"), t("מצב סלפי מהיר מאוד, אבל מיועד לאדם אחד קרוב למצלמה. פנים קטנות או רחוקות ברקע עלולות לא להיטשטש. צפה בתוצאה לפני שמשתפים."), "export.selfieNote")
                }
                if (unsearched && !noBlur && !audioOnly) NoBlurWarning(t("הפנים בסרטון לא נסרקו: רק הטשטושים שהוספת יטושטשו."), Modifier.testTag(Tags.NO_BLUR_WARNING))
                if (noBlur && !audioOnly) NoBlurWarning(t("אין טשטוש פעיל: הפנים בסרטון לא יטושטשו."), Modifier.testTag(Tags.NO_BLUR_WARNING))
                // Neutral, under the warnings: it says what was found, and replaces none of them.
                if (shownFaces != null) ExportFacesRow(shownFaces, onOpenFaces, Modifier.onSizeChanged { facesPx = it.height })
                // The one place the video leaves the editor: the brand's main button.
                PanelPrimary(if (audioOnly) t("שמור MP3") else action, onExport, Modifier.testTag(Tags.EXPORT_GO), icon = EditorIcons.ExportIcon, enabled = !gated || maskOk)
            }
        }
        if (scrollsAll) {
            // A footer too tall to pin: the sheet scrolls as a whole, so the options are never squeezed out of view.
            Column(Modifier.fillMaxWidth().testTag(Tags.EXPORT_SCROLL).verticalScroll(rememberScrollState())) {
                Column(Modifier.fillMaxWidth().padding(horizontal = Space.L).padding(bottom = Space.M), verticalArrangement = Arrangement.spacedBy(Space.S), content = optionsBody)
                HorizontalDivider()
                footer()
            }
        } else {
            Column(Modifier.fillMaxWidth()) {
                Column(
                    Modifier
                        .weight(1f, fill = false)
                        .fillMaxWidth()
                        .testTag(Tags.EXPORT_SCROLL)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = Space.L)
                        .padding(bottom = Space.M),
                    verticalArrangement = Arrangement.spacedBy(Space.S),
                    content = optionsBody,
                )
                HorizontalDivider()
                // The footer: never inside the scroll, so a warning can't be scrolled away.
                footer()
            }
        }
    }
}

/**
 * On how many faces the blur is on, on how many off (bold), and how many places are still to check (bold): one row that opens the
 * faces list. It says whether the blur is on, never that a face is covered.
 */
@Composable
private fun ExportFacesRow(faces: ExportFaces, onClick: () -> Unit, modifier: Modifier = Modifier) {
    // With every face partly off there is no "on" to say: what is off comes first.
    val on = if (faces.on > 0) tn(faces.on, "טשטוש פעיל על פנים אחת", "טשטוש פעיל על %d פנים") else null
    val off = when {
        faces.off == 0 -> null
        on != null -> t("כבוי על %d").format(faces.off)
        else -> tn(faces.off, "טשטוש כבוי על פנים אחת", "טשטוש כבוי על %d פנים")
    }
    val holes = if (faces.holes > 0) tn(faces.holes, "מקום אחד לבדיקה", "%d מקומות לבדיקה") else null
    Row(
        modifier.fillMaxWidth().heightIn(min = MinTouch).clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick).testTag(Tags.EXPORT_FACES),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(AppIcons.Face, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(Space.S))
        Text(
            buildAnnotatedString {
                on?.let { append(it) }
                for (part in listOfNotNull(off, holes)) {
                    if (length > 0) append(" · ")
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(part) }
                }
            },
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** The share of the export sheet's height the pinned footer may take; with more, the whole sheet scrolls. */
internal const val FOOTER_SHARE = 0.6f

/** The same for the footer with the faces line in it. */
private const val FOOTER_SHARE_WHOLE = 0.8f

/** What a subtitle that may show a bleeped word says: in the editor's alert, and in the export sheet's footer (with what to do, as the web's). */
internal fun maskWarnText(n: Int, export: Boolean): String = when {
    export && n == 1 -> t("בכתובית אחת מופיעה מילה שאולי היא המילה המצופצפת, ולכן היא עלולה להיראות. בדוק אותה, וסמן כדי לייצא בכל זאת.")
    export -> t("ב-%d כתוביות מופיעה מילה שאולי היא המילה המצופצפת, ולכן היא עלולה להיראות. בדוק אותן, וסמן כדי לייצא בכל זאת.").format(n)
    n == 1 -> t("בכתובית אחת מופיעה מילה שאולי היא המילה המצופצפת, ולכן היא עלולה להיראות. בדוק אותה: תקן את הטקסט, או צפצף את המילה שוב.")
    else -> t("ב-%d כתוביות מופיעה מילה שאולי היא המילה המצופצפת, ולכן היא עלולה להיראות. בדוק אותן: תקן את הטקסט, או צפצף את המילה שוב.").format(n)
}

@Composable
private fun ExportDetectionNote(title: String, text: String, tag: String) {
    WarnBox("$title: $text", textModifier = Modifier.testTag(tag))
}

/** The blur area's size as shown: a stored value from outside this slider's range reads as its end (and is not changed). */
internal fun areaPercent(padding: Float): Int = ((padding - 1.2f) / 0.8f * 100).roundToInt().coerceIn(0, 100)

/** The look of every blur: style, strength and the area around the face. */
@Composable
internal fun BlurLookControls(
    mode: com.elad.faceblur.effects.BlurMode,
    strength: Float,
    padding: Float,
    onMode: (com.elad.faceblur.effects.BlurMode) -> Unit,
    onStrength: (Float) -> Unit,
    onPadding: (Float) -> Unit,
    onDone: (() -> Unit)? = null,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.L)) {
        Column(verticalArrangement = Arrangement.spacedBy(Space.S)) {
            Text(t("סגנון"), style = MaterialTheme.typography.titleSmall)
            Segments(
                listOf(
                    com.elad.faceblur.effects.BlurMode.BLUR to t("טשטוש"),
                    com.elad.faceblur.effects.BlurMode.PIXELATE to t("פיקסלים"),
                    com.elad.faceblur.effects.BlurMode.SOLID to t("כיסוי"),
                ),
                mode,
                onMode,
            )
        }
        if (mode != com.elad.faceblur.effects.BlurMode.SOLID) {
            AmountRow(t("עוצמה"), ltr("${(strength * 100).roundToInt()}%"), strength, 0f..1f, onStrength, onDone = onDone)
        }
        // Where the area stands between the tightest and the widest.
        AmountRow(t("גודל האזור סביב הפנים"), ltr("${areaPercent(padding)}%"), padding, 1.2f..2.0f, onPadding, onDone = onDone)
    }
}

/**
 * How faces are looked for: fast, normal (the default), extended or selfie, with what the choice means
 * (fast's and selfie's warnings stand out), and the sensitivity, which only ever blurs more than the default.
 */
@Composable
internal fun DetectionControls(
    detect: com.elad.faceblur.analysis.DetectMode,
    sensitivity: Float,
    onDetect: (com.elad.faceblur.analysis.DetectMode) -> Unit,
    onSensitivity: (Float) -> Unit,
    /** Right under the types: what the chosen one still needs, where the caller has it here. */
    underTypes: @Composable () -> Unit = {},
) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.L)) {
        Column(verticalArrangement = Arrangement.spacedBy(Space.S)) {
            Text(t("סוג הזיהוי"), style = MaterialTheme.typography.titleSmall)
            Box(Modifier.testTag(Tags.DETECT_MODE)) {
                Segments(
                    listOf(
                        com.elad.faceblur.analysis.DetectMode.FAST to t("מהיר"),
                        com.elad.faceblur.analysis.DetectMode.NORMAL to t("רגיל"),
                        com.elad.faceblur.analysis.DetectMode.EXTENDED to t("מעמיק"),
                        com.elad.faceblur.analysis.DetectMode.SELFIE to t("סלפי"),
                    ),
                    detect,
                    onDetect,
                )
            }
            underTypes()
            when (detect) {
                com.elad.faceblur.analysis.DetectMode.FAST -> FastDetectionWarning()
                com.elad.faceblur.analysis.DetectMode.SELFIE -> SelfieDetectionWarning()
                com.elad.faceblur.analysis.DetectMode.NORMAL -> Text(
                    t("בודק כ-15 פריימים בכל שנייה של וידאו. מתאים לרוב הסרטונים."),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                com.elad.faceblur.analysis.DetectMode.EXTENDED -> Text(
                    t("בודק כל פריים ומטשטש גם פנים שהמערכת פחות בטוחה בהן. מפספס פחות, אבל עלול לטשטש גם דברים מיותרים, ואיטי יותר: בסרטון גדול הוא בודק כל פריים גם בחלקים כדי למצוא פנים קטנות ורחוקות, וזה לוקח כמה פעמים יותר זמן."),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Column(Modifier.testTag(Tags.SENSITIVITY), verticalArrangement = Arrangement.spacedBy(Space.XS)) {
            // Steps of 5%: the same values come back from a template.
            val pct = kotlin.math.round(sensitivity * 100f).toInt()
            AmountRow(t("מידת זהירות"), if (pct > 0) ltr("$pct%") else t("רגילה"), sensitivity, 0f..1f, { onSensitivity(kotlin.math.round(it * 20f) / 20f) })
            Text(
                t("זהירות גבוהה יותר מטשטשת גם פנים שהמערכת פחות בטוחה בהן, ולכן עלולה לטשטש גם דברים שאינם פנים. היא אף פעם לא מטשטשת פחות מהרגיל."),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

internal fun fastDetectionText(): String = t("זיהוי מהיר מפספס פחות פנים מבעבר, אבל עלול לטשטש גם כמה דברים שאינם פנים. בקהל כדאי לבדוק את התוצאה בעורך לפני ששומרים או משתפים.")

internal fun selfieDetectionText(): String = t("מצב סלפי מהיר מאוד, אבל מיועד לאדם אחד קרוב למצלמה. פנים קטנות או רחוקות ברקע עלולות לא להיטשטש. צפה בתוצאה לפני שמשתפים.")

/** What fast detection may miss: shown where it is chosen, after the analysis and in the editor. */
@Composable
internal fun FastDetectionWarning(modifier: Modifier = Modifier) {
    WarnBox(fastDetectionText(), modifier, textModifier = Modifier.testTag(Tags.FAST_WARNING))
}

/** What selfie detection may miss: shown where it is chosen, after the analysis and in the editor. */
@Composable
internal fun SelfieDetectionWarning(modifier: Modifier = Modifier) {
    WarnBox(selfieDetectionText(), modifier, textModifier = Modifier.testTag(Tags.SELFIE_WARNING))
}

/** The detection's name for a summary line: "Normal detection", "Fast detection · Sensitivity 40%"... */
internal fun detectionSummary(detect: com.elad.faceblur.analysis.DetectMode, sensitivity: Float): String {
    val name = when (detect) {
        com.elad.faceblur.analysis.DetectMode.FAST -> t("זיהוי מהיר")
        com.elad.faceblur.analysis.DetectMode.SELFIE -> t("זיהוי סלפי")
        com.elad.faceblur.analysis.DetectMode.NORMAL -> t("זיהוי רגיל")
        com.elad.faceblur.analysis.DetectMode.EXTENDED -> t("זיהוי מעמיק")
    }
    val pct = kotlin.math.round(sensitivity * 100f).toInt()
    return if (pct > 0) name + " · " + t("מידת זהירות %d%%").format(pct) else name
}
