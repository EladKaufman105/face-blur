package com.elad.faceblur.ui

import androidx.compose.foundation.background
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.elad.faceblur.i18n.Lang
import com.elad.faceblur.i18n.t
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
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.elad.faceblur.edit.ExportAspect
import com.elad.faceblur.pipeline.ExportOptions
import com.elad.faceblur.pipeline.ExportQuality
import com.elad.faceblur.pipeline.VideoInfo
import com.elad.faceblur.prefs.AppPrefs
import com.elad.faceblur.prefs.Palette
import com.elad.faceblur.prefs.ThemeMode
import kotlin.math.roundToInt
import androidx.compose.material3.Slider
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.TextButton

/**
 * Segmented choice: a track with a pill that slides to the selected option. (Material's
 * SegmentedButton mirrored its rounded ends in some layouts, and its check mark cut labels short.)
 */
@Composable
internal fun <T> Segments(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    val shape = RoundedCornerShape(50)
    val idx = options.indexOfFirst { it.first == selected }
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(shape)
            .background(colors.surfaceContainerHigh)
            .padding(Space.XS),
    ) {
        val w = maxWidth / options.size.coerceAtLeast(1)
        val x by animateDpAsState(w * idx.coerceAtLeast(0), spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow), label = "segment")
        if (idx >= 0) {
            // offset() follows the layout direction, like the row's order.
            Box(
                Modifier
                    .offset(x = x)
                    .width(w)
                    .fillMaxHeight()
                    .clip(shape)
                    .background(colors.surfaceContainer)
                    .border(1.dp, colors.outline, shape),
            )
        }
        Row(Modifier.fillMaxSize().selectableGroup()) {
            options.forEach { (v, label) ->
                val sel = v == selected
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(shape)
                        .selectable(selected = sel, role = Role.RadioButton, onClick = { onSelect(v) })
                        .padding(horizontal = 2.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp),
                        fontWeight = FontWeight.Bold,
                        color = if (sel) colors.onSurface else colors.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/** Choice chips that wrap to more lines instead of running off the screen. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun <T> Chips(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Space.S),
    ) {
        for ((v, label) in options) {
            FilterChip(selected = v == selected, onClick = { onSelect(v) }, label = { Text(label) })
        }
    }
}

@Composable
internal fun Caption(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall)
}

private fun sizeText(bytes: Long): String =
    ltr(if (bytes >= 1_000_000_000L) "%.1f GB".format(bytes / 1e9) else "%d MB".format((bytes / 1e6).roundToInt().coerceAtLeast(1)))

/** Resolution, frame rate, quality / compression and codec of the exported video. */
@Composable
fun ExportOptionsPanel(
    info: VideoInfo,
    options: ExportOptions,
    onChange: (ExportOptions) -> Unit,
    /** In the editor: the watermark is edited in its own panel, opened from here. */
    onEditWatermark: (() -> Unit)? = null,
) {
    val short = minOf(info.displayWidth, info.displayHeight)
    Column(verticalArrangement = Arrangement.spacedBy(Space.M)) {
        Column(verticalArrangement = Arrangement.spacedBy(Space.S)) {
            Caption(t("רזולוציה"))
            Chips(
                listOf(0 to t("מקור (%s)").format("${short}p")) + ExportOptions.resolutionChoices(info).map { it to "${it}p" },
                if (options.shortSide in ExportOptions.resolutionChoices(info)) options.shortSide else 0,
            ) { onChange(options.copy(shortSide = it)) }
        }
        Column(verticalArrangement = Arrangement.spacedBy(Space.S)) {
            Caption(t("פורמט"))
            Segments(
                listOf(
                    ExportAspect.ORIGINAL to t("מקור"),
                    ExportAspect.VERTICAL to "9:16",
                    ExportAspect.SQUARE to "1:1",
                    ExportAspect.PORTRAIT to "4:5",
                ),
                options.aspect,
            ) { onChange(options.copy(aspect = it)) }
            if (options.aspect != ExportAspect.ORIGINAL) {
                Text(
                    t("המסגרת עוקבת אחרי הפנים, כמו צלם. אפשר לראות אותה בעריכה."),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(Space.S)) {
            Caption(t("קצב פריימים"))
            Chips(
                listOf(0 to t("מקור (%s)").format(ltr("${info.fps.roundToInt()} fps"))) + ExportOptions.fpsChoices(info).map { it to ltr("$it fps") },
                if (options.fps in ExportOptions.fpsChoices(info)) options.fps else 0,
            ) { onChange(options.copy(fps = it)) }
        }
        Column(verticalArrangement = Arrangement.spacedBy(Space.S)) {
            Caption(t("איכות וגודל קובץ"))
            Segments(
                listOf(
                    ExportQuality.ORIGINAL to t("כמו המקור"),
                    ExportQuality.HIGH to t("גבוהה"),
                    ExportQuality.SAVER to t("חיסכון"),
                ),
                options.quality,
            ) { onChange(options.copy(quality = it)) }
            Text(
                when (options.quality) {
                    ExportQuality.ORIGINAL -> t("בלי כיווץ: אותה איכות כמו הסרטון המקורי.")
                    ExportQuality.HIGH -> t("איכות גבוהה בקובץ קטן יותר.")
                    ExportQuality.SAVER -> t("קובץ קטן לשליחה, באיכות טובה.")
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(Space.S)) {
            Caption(t("קידוד"))
            Segments(
                listOf(
                    ExportCodec.SAME to t("כמו המקור"),
                    ExportCodec.H264 to "H.264",
                    ExportCodec.HEVC to "HEVC",
                ),
                options.codec,
            ) { onChange(options.copy(codec = it)) }
            Text(
                when (options.codec) {
                    ExportCodec.SAME -> t("אותו פורמט כמו הסרטון המקורי (%s).").format(if (info.isHevc) "HEVC" else "H.264")
                    ExportCodec.H264 -> t("נפתח בכל מכשיר ואתר. סרטון HDR יומר לצבעים רגילים.")
                    ExportCodec.HEVC -> t("קובץ קטן יותר באותה איכות. נתמך ברוב המכשירים החדשים.")
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (onEditWatermark != null) {
            val wm = options.watermark
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Caption(t("סימן מים"))
                    Text(
                        when {
                            !wm.enabled(LocalContext.current) -> t("בלי")
                            wm.image -> t("לוגו")
                            else -> wm.text
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
                TextButton(onClick = onEditWatermark) { Text(t("ערוך")) }
            }
        } else Column(verticalArrangement = Arrangement.spacedBy(Space.S)) {
            Caption(t("סימן מים"))
            if (options.watermark.enabled(LocalContext.current)) {
                val aspect = if (options.aspect == ExportAspect.ORIGINAL) info.displayWidth.toFloat() / info.displayHeight.coerceAtLeast(1) else options.aspect.ratio
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    WatermarkPreview(options.watermark, info.thumbnail, aspect)
                }
            }
            WatermarkControls(options.watermark) { onChange(options.copy(watermark = it)) }
        }
        val (w, h) = options.outputSize(info)
        Text(
            t("יוצא: %s · %s · גודל משוער %s").format(
                ltr("${w}×$h"), ltr("${options.outputFps(info).roundToInt()} fps"), sizeText(options.estimatedBytes(info)),
            ),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
        )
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
    onEditWatermark: (() -> Unit)? = null,
    /** In the editor: save what's set here (and in the editor) as a template. */
    onSaveTemplate: (() -> Unit)? = null,
    /** In the editor: the sound alone as an MP3, with the same edits as the video. Null: no such choice. */
    audioOnly: Boolean = false,
    onAudioOnly: ((Boolean) -> Unit)? = null,
    /** In the editor: no blur is on, so the faces in the video stay as they are. */
    noBlur: Boolean = false,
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
) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        ExportSheetBody(
            info, options, onChange, onExport, hasSubs, hasTranslation, action, onEditWatermark, onSaveTemplate,
            audioOnly, onAudioOnly, noBlur, maskWarn = maskWarn, srtLeftOut = srtLeftOut, fast = fast, selfie = selfie,
            bleeped = bleeped, bleepShown = bleepShown, onOpenBleeps = onOpenBleeps,
        )
    }
}

/**
 * The export sheet's content: the options scroll; the privacy warnings and the button are pinned under them (as the web's export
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
    onEditWatermark: (() -> Unit)?,
    onSaveTemplate: (() -> Unit)?,
    audioOnly: Boolean,
    onAudioOnly: ((Boolean) -> Unit)?,
    noBlur: Boolean,
    modifier: Modifier = Modifier,
    /** Subtitles that may show a bleeped word: the video's export waits for the box below to be ticked (as the web's). */
    maskWarn: Int = 0,
    srtLeftOut: Int = 0,
    fast: Boolean = false,
    selfie: Boolean = false,
    bleeped: Int = 0,
    bleepShown: Boolean = false,
    onOpenBleeps: (() -> Unit)? = null,
) {
    var maskOk by remember { mutableStateOf(false) }
    val gated = maskWarn > 0 && !audioOnly
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val room = constraints.maxHeight
        // The footer's own height, measured where it is: it is the same pinned and in the scroll (the same width), so this does not flip back and forth.
        var footerPx by remember { mutableIntStateOf(0) }
        val scrollsAll = room != androidx.compose.ui.unit.Constraints.Infinity && footerPx > room * FOOTER_SHARE
        val optionsBody: @Composable ColumnScope.() -> Unit = {
            Text(t("הגדרות ייצוא"), style = AppType.Title)
            if (onAudioOnly != null) {
                Segments(
                    listOf(false to t("סרטון"), true to t("סאונד בלבד (MP3)")),
                    audioOnly,
                    onAudioOnly,
                )
            }
            if (audioOnly) {
                Text(
                    t("הסאונד נשמר כקובץ MP3, עם אותן עריכות כמו בסרטון: שינוי קול, חיתוכים, ביפים, אפקטים וניקוי."),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                ExportOptionsPanel(info, options, onChange, onEditWatermark)
                if (hasSubs) {
                    HorizontalDivider()
                    SubtitleExportOptions(options, onChange, hasTranslation)
                }
            }
        }
        val footer: @Composable () -> Unit = {
            Column(
                Modifier
                    .fillMaxWidth()
                    .onSizeChanged { footerPx = it.height }
                    .padding(horizontal = Space.XL)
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
                        TextButton(onClick = onOpenBleeps) { Text(t("הגדרות צפצוף")) }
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
                    if (selfie) ExportDetectionNote(t("מצב סלפי"), t("מצב סלפי מהיר מאוד, אבל מיועד לאדם אחד קרוב למצלמה. פנים קטנות או רחוקות ברקע עלולות לא להיטשטש. צפו בתוצאה לפני שמשתפים."), "export.selfieNote")
                }
                if (noBlur && !audioOnly) NoBlurWarning(t("אין טשטוש פעיל: הפנים בסרטון לא יטושטשו."), Modifier.testTag(Tags.NO_BLUR_WARNING))
                // The one place the video leaves the editor: the brand's main button.
                GradientButton(if (audioOnly) t("שמור MP3") else action, onExport, Modifier.fillMaxWidth().testTag(Tags.EXPORT_GO), icon = EditorIcons.ExportIcon, enabled = !gated || maskOk)
                if (onSaveTemplate != null) {
                    TextButton(onClick = onSaveTemplate, modifier = Modifier.fillMaxWidth()) { Text(t("שמור כתבנית")) }
                }
            }
        }
        if (scrollsAll) {
            // A footer too tall to pin: the sheet scrolls as a whole, so the options are never squeezed out of view.
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                Column(Modifier.fillMaxWidth().padding(horizontal = Space.XL).padding(bottom = Space.M), verticalArrangement = Arrangement.spacedBy(Space.L), content = optionsBody)
                HorizontalDivider()
                footer()
            }
        } else {
            Column(Modifier.fillMaxWidth()) {
                Column(
                    Modifier
                        .weight(1f, fill = false)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = Space.XL)
                        .padding(bottom = Space.M),
                    verticalArrangement = Arrangement.spacedBy(Space.L),
                    content = optionsBody,
                )
                HorizontalDivider()
                // The footer: never inside the scroll, so a warning can't be scrolled away.
                footer()
            }
        }
    }
}

/** The share of the export sheet's height the pinned footer may take; with more, the whole sheet scrolls. */
private const val FOOTER_SHARE = 0.6f

/** What a subtitle that may show a bleeped word says: in the editor's alert, and in the export sheet's footer (with what to do, as the web's). */
internal fun maskWarnText(n: Int, export: Boolean): String = when {
    export && n == 1 -> t("בכתובית אחת מופיעה מילה שאולי היא המילה המצופצפת, ולכן היא עלולה להיראות. בדוק אותה, וסמן כדי לייצא בכל זאת.")
    export -> t("ב-%d כתוביות מופיעה מילה שאולי היא המילה המצופצפת, ולכן היא עלולה להיראות. בדוק אותן, וסמן כדי לייצא בכל זאת.").format(n)
    n == 1 -> t("בכתובית אחת מופיעה מילה שאולי היא המילה המצופצפת, ולכן היא עלולה להיראות. בדוק אותה: תקן את הטקסט, או צפצף את המילה שוב.")
    else -> t("ב-%d כתוביות מופיעה מילה שאולי היא המילה המצופצפת, ולכן היא עלולה להיראות. בדוק אותן: תקן את הטקסט, או צפצף את המילה שוב.").format(n)
}

/** Language, light / dark mode and color palette. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppSettingsSheet(prefs: AppPrefs, onDismiss: () -> Unit, onTemplates: (() -> Unit)? = null, onModels: (() -> Unit)? = null, onRemembered: (() -> Unit)? = null) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Space.XL)
                .padding(bottom = Space.XL)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(Space.L),
        ) {
            Text(t("הגדרות"), style = AppType.Title)
            Column(verticalArrangement = Arrangement.spacedBy(Space.S)) {
                Caption(t("שפה"))
                Segments(listOf(Lang.HE to "עברית", Lang.EN to "English"), prefs.lang) { prefs.updateLang(it) }
            }
            Column(verticalArrangement = Arrangement.spacedBy(Space.S)) {
                Caption(t("מצב תצוגה"))
                Segments(
                    listOf(ThemeMode.DARK to t("כהה"), ThemeMode.LIGHT to t("בהיר"), ThemeMode.SYSTEM to t("לפי המכשיר")),
                    prefs.themeMode,
                ) { prefs.updateThemeMode(it) }
            }
            Column(verticalArrangement = Arrangement.spacedBy(Space.S)) {
                Caption(t("ערכת צבעים"))
                val palettes = listOf(
                    Palette.ONIT to "ONIT",
                    Palette.BLUE to t("כחול"),
                    Palette.PURPLE to t("סגול"),
                    Palette.GREEN to t("ירוק"),
                    Palette.ORANGE to t("כתום"),
                    Palette.ROSE to t("ורוד"),
                ) + if (dynamicColorAvailable) listOf(Palette.DYNAMIC to t("מהטפט")) else emptyList()
                Row(Modifier.fillMaxWidth()) {
                    for ((p, label) in palettes) {
                        val sel = prefs.palette == p
                        Column(
                            Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).clickable { prefs.updatePalette(p) }.padding(vertical = Space.XS),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(Space.XS),
                        ) {
                            val fill = if (p == Palette.ONIT) {
                                Modifier.background(Brush.sweepGradient(listOf(Brand.Coral, Brand.Amber, Brand.Cyan, Brand.Violet, Brand.Coral)), CircleShape)
                            } else if (p == Palette.DYNAMIC) {
                                Modifier.background(
                                    Brush.sweepGradient(listOf(Color(0xFF3355E0), Color(0xFF1F7A4D), Color(0xFFC2410C), Color(0xFFC2185B), Color(0xFF3355E0))),
                                    CircleShape,
                                )
                            } else {
                                Modifier.background(paletteSwatch(p), CircleShape)
                            }
                            Box(
                                Modifier
                                    .size(38.dp)
                                    .then(fill)
                                    .border(
                                        if (sel) 3.dp else 0.dp,
                                        if (sel) MaterialTheme.colorScheme.onSurface else Color.Transparent,
                                        CircleShape,
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (sel) Icon(Icons.Filled.Check, null, tint = Color.White, modifier = Modifier.size(20.dp))
                            }
                            Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            if (onRemembered != null) {
                HorizontalDivider()
                Box(Modifier.testTag(Tags.REMEMBERED_ROW)) {
                    ActionRow(AppIcons.ListLines, t("בחירות שנשמרו"), rememberedChoicesSummary(prefs), onClick = onRemembered)
                }
            }
            if (onTemplates != null) {
                HorizontalDivider()
                ActionRow(AppIcons.Tune, t("תבניות"), t("מראה, יעד ועיבוד לסרטונים: שינוי שם, שכפול, עריכה ומחיקה"), onClick = onTemplates)
            }
            if (onModels != null) {
                if (onTemplates == null && onRemembered == null) HorizontalDivider()
                Box(Modifier.testTag(Tags.MODELS_SETTINGS)) {
                    ActionRow(AppIcons.Download, t("מודלים"), t("מה במכשיר, הורדה ומחיקה, והורדות בסלולרי"), onClick = onModels)
                }
            }
            // The new phone editor (EditorSheet.kt): on by default in ONIT Beta; takes effect the next time an editor opens. A tablet has its
            // side panel and never the sheet: no switch there.
            if (!isWide()) {
                val sheetContext = androidx.compose.ui.platform.LocalContext.current
                var sheetOn by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(SheetFlag.enabled(sheetContext)) }
                HorizontalDivider()
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .toggleable(sheetOn, role = androidx.compose.ui.semantics.Role.Switch) { sheetOn = it; SheetFlag.set(sheetContext, it) }
                        .testTag(Tags.SHEET_SWITCH),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(t("עורך חדש לטלפון"), style = MaterialTheme.typography.titleSmall)
                        Text(t("לוח כלים שמשנה גודל: הסרטון והציר תמיד בתצוגה, בלי חפיפות"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    androidx.compose.material3.Switch(checked = sheetOn, onCheckedChange = null)
                }
            }
            // The models', libraries' and fonts' licences (LicencesUi.kt).
            var licences by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
            HorizontalDivider()
            Box(Modifier.testTag(Tags.LICENCES_SETTINGS)) {
                ActionRow(AppIcons.Info, t("רישיונות קוד פתוח"), t("המודלים, הספריות והגופנים ש-ONIT בנוי מהם"), onClick = { licences = true })
            }
            if (licences) OpenSourceLicencesSheet { licences = false }
            // The speed test (SpeedTestSheet.kt) is for developers: it opens when the version line is tapped seven times.
            val aboutCtx = androidx.compose.ui.platform.LocalContext.current
            var taps by androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(0) }
            var speedTest by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
            val versionName = androidx.compose.runtime.remember { runCatching { aboutCtx.packageManager.getPackageInfo(aboutCtx.packageName, 0).versionName }.getOrNull() ?: "" }
            Text(
                ltr("ONIT $versionName"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable { if (++taps >= 7) { taps = 0; speedTest = true } }
                    .padding(vertical = 14.dp),
            )
            if (speedTest) SpeedTestSheet { speedTest = false }
        }
    }
}

@Composable
private fun ExportDetectionNote(title: String, text: String, tag: String) {
    Text(
        "$title: $text",
        style = MaterialTheme.typography.bodySmall,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.error,
        modifier = Modifier.testTag(tag),
    )
}

/** A slider with what its two ends mean under it. */
@Composable
internal fun SliderRow(
    title: String,
    low: String,
    high: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onDone: (() -> Unit)? = null,
    /** The value in words, at the title's end. */
    valueText: String? = null,
    onChange: (Float) -> Unit,
) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            if (valueText != null) Text(valueText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Slider(value = value, onValueChange = onChange, valueRange = range, onValueChangeFinished = onDone)
        Row {
            Text(low, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.weight(1f))
            Text(high, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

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
            SliderRow(t("עוצמה"), t("עדין"), t("חזק"), strength, 0f..1f, onDone, onChange = onStrength)
        }
        SliderRow(t("גודל האזור סביב הפנים"), t("צמוד"), t("רחב"), padding, 1.2f..2.0f, onDone, onChange = onPadding)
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
            SliderRow(t("מידת זהירות"), t("רגילה"), t("הכי רגישה"), sensitivity, 0f..1f, valueText = if (pct > 0) ltr("$pct%") else t("רגילה")) {
                onSensitivity(kotlin.math.round(it * 20f) / 20f)
            }
            Text(
                t("זהירות גבוהה יותר מטשטשת גם פנים שהמערכת פחות בטוחה בהן, ולכן עלולה לטשטש גם דברים שאינם פנים. היא אף פעם לא מטשטשת פחות מהרגיל."),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** What fast detection may miss: shown where it is chosen, after the analysis and in the editor. */
@Composable
internal fun FastDetectionWarning(modifier: Modifier = Modifier) {
    Text(
        t("זיהוי מהיר מפספס פחות פנים מבעבר, אבל עלול לטשטש גם כמה דברים שאינם פנים. בקהל כדאי לבדוק את התוצאה בעורך לפני ששומרים או משתפים."),
        style = MaterialTheme.typography.bodySmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onTertiaryContainer,
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.tertiaryContainer)
            .padding(horizontal = Space.M, vertical = Space.S)
            .testTag(Tags.FAST_WARNING),
    )
}

/** What selfie detection may miss: shown where it is chosen, after the analysis and in the editor. */
@Composable
internal fun SelfieDetectionWarning(modifier: Modifier = Modifier) {
    Text(
        t("מצב סלפי מהיר מאוד, אבל מיועד לאדם אחד קרוב למצלמה. פנים קטנות או רחוקות ברקע עלולות לא להיטשטש. צפו בתוצאה לפני שמשתפים."),
        style = MaterialTheme.typography.bodySmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onTertiaryContainer,
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.tertiaryContainer)
            .padding(horizontal = Space.M, vertical = Space.S)
            .testTag(Tags.SELFIE_WARNING),
    )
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
