package com.elad.faceblur.ui

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.elad.faceblur.UiState
import com.elad.faceblur.edit.doneNote
import com.elad.faceblur.i18n.t
import java.util.Locale
import kotlin.math.roundToInt

/** What the result screen shows, as plain data. */
internal sealed interface ResultView {
    /** A saved video. [faces]: null when blur was never on (nothing is said about faces). */
    data class Video(
        val name: String,
        val bytes: Long,
        val faces: Int?,
        val keptHdr: Boolean,
        /** What happened to the subtitle files, a line each. */
        val subtitles: List<SubtitleFact>,
        val note: ResultNote,
    ) : ResultView

    /** The sound saved as an MP3. */
    data class Audio(val name: String, val bytes: Long) : ResultView

    /** An export that failed, with the editor still there to go back to. */
    data class Failed(val message: String, val details: String?, val retry: Boolean) : ResultView
}

/** One line about the .srt files; [warn]: a failure, or something left out. */
internal data class SubtitleFact(val text: String, val warn: Boolean = false)

/** The privacy reminder: its words, and which detection notice it is (bolder, and found by its tag). */
internal data class ResultNote(val text: String, val tag: String? = null)

internal fun videoResult(s: UiState.Done, hasWords: Boolean): ResultView.Video {
    val r = s.result
    return ResultView.Video(
        name = r.name,
        bytes = r.bytes,
        faces = if (s.subsOnly) null else r.faces,
        keptHdr = r.keptHdr,
        subtitles = subtitleFacts(r.srtFiles, r.srtMasked, r.srtLeftOut, r.srtFailed) + listOfNotNull(resizedFact(r.resizedTo), s.translationsLeft.takeIf { it > 0 }?.let { SubtitleFact(translationsLeftText(it), warn = true) }),
        note = when {
            s.fast -> ResultNote(fastDetectionText(), Tags.FAST_WARNING)
            s.selfie -> ResultNote(selfieDetectionText(), Tags.SELFIE_WARNING)
            else -> ResultNote(doneNote(saysFaces = !s.subsOnly, hasWords = hasWords))
        },
    )
}

/** Said when an export left out translations that were not ready. */
internal fun translationsLeftText(n: Int): String =
    if (n == 1) t("התרגום של משפט אחד לא היה מוכן, ולכן הוא לא נכלל.") else t("התרגום של %d משפטים לא היה מוכן, ולכן הוא לא נכלל.").format(n)

/** The device's encoder gave another size than the one asked for: said under the video's facts. */
internal fun resizedFact(shortSide: Int): SubtitleFact? =
    if (shortSide <= 0) null else SubtitleFact(t("המקודד של המכשיר לא תומך בגודל שנבחר, ולכן הסרטון נשמר ב-%s").format(ltr("${shortSide}p")), warn = true)

/** The saved files, then why there is no file or fewer subtitles in it (cut ones are not counted). */
internal fun subtitleFacts(files: Int, masked: Boolean, leftOut: Int, failed: Boolean): List<SubtitleFact> = buildList {
    val hidden = if (masked) t(" (המילים המצופצפות מוסתרות)") else ""
    if (files > 0) add(SubtitleFact(t("כתוביות SRT ב-Download/ONIT") + hidden))
    if (failed) add(SubtitleFact(t("לא נשמר SRT: השמירה נכשלה"), warn = true))
    else if (leftOut > 0 && files == 0) add(SubtitleFact(t("לא נשמר SRT: כל הכתוביות עלולות להראות מילה מצופצפת"), warn = true))
    else if (leftOut > 0) add(SubtitleFact(t("%d כתוביות לא נכנסו ל-SRT כי הן עלולות להראות מילה מצופצפת").format(leftOut), warn = true))
}

/** The file's size; null when it isn't known (never "0.0 MB"). */
internal fun resultSizeText(bytes: Long): String? = when {
    bytes <= 0 -> null
    bytes < 50_000 -> ltr("${(bytes / 1000).coerceAtLeast(1)} KB")
    else -> ltr(String.format(Locale.US, "%.1f MB", bytes / 1e6))
}

/** The facts under a saved video's name: where it went, its size, the faces (only with blur) and HDR. */
internal fun videoFacts(bytes: Long, faces: Int?, keptHdr: Boolean): List<String> = listOfNotNull(
    t("נשמר בגלריה"),
    resultSizeText(bytes),
    faces?.let { if (it == 1) t("פנים אחת") else t("%d פנים").format(it) },
    if (keptHdr) t("HDR נשמר") else null,
)

internal fun audioFacts(bytes: Long): List<String> = listOfNotNull(resultSizeText(bytes), ltr("Download/ONIT"))

/** Which facts go on which line, by their widths: a separator only ever stands between two facts of one line. */
internal fun factRows(widths: List<Int>, separator: Int, max: Int): List<List<Int>> {
    val rows = mutableListOf<MutableList<Int>>()
    var used = 0
    widths.forEachIndexed { i, w ->
        if (rows.isNotEmpty() && used + separator + w <= max) {
            rows.last().add(i)
            used += separator + w
        } else {
            rows.add(mutableListOf(i))
            used = w
        }
    }
    return rows
}

/** Lets one action through, then nothing for [windowMs]: a double tap starts nothing twice. */
internal class OnceGate(private val windowMs: Long = 1000, private val now: () -> Long = { SystemClock.elapsedRealtime() }) {
    private var last: Long? = null
    fun run(action: () -> Unit) {
        val t = now()
        last?.let { if (t - it < windowMs) return }
        last = t
        action()
    }
}

internal class ResultActions(
    /** The arrow and the system's Back: to the editor, or home when there is none. */
    val onBack: () -> Unit,
    val onShare: () -> Unit = {},
    /** False: no app on the device opens the file. */
    val onOpen: () -> Boolean = { true },
    /** "Save subtitles (SRT)"; null when there are none. */
    val onSaveSrt: (() -> Unit)? = null,
    val onNew: () -> Unit = {},
    val onHome: () -> Unit = {},
    val onRetry: () -> Unit = {},
)

/** The shortest the picture gets to make room for the share button, and for the privacy note. */
private val VideoForShare: Dp = 180.dp
private val VideoForNote: Dp = 120.dp
private const val ICON = "icon"
private val SideWidth: Dp = 340.dp
private val TabletColumn: Dp = 760.dp
private val PrimaryHeight: Dp = 56.dp

/**
 * The screen after an export, as the web's: a slim way back, the result, its title and facts, the
 * privacy note, Share as the one big action, quiet ones under it. [media] draws the video (or the
 * sound's player) into the box it is given; [aspect] is the video's shape. [wide]: a tablet on its
 * side, the video beside a column. [backEnabled]: false while something drawn over the screen (the
 * settings) has the system's Back.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ResultScreen(
    view: ResultView,
    canEdit: Boolean,
    actions: ResultActions,
    modifier: Modifier = Modifier,
    wide: Boolean = false,
    aspect: Float = 16f / 9f,
    backEnabled: Boolean = true,
    media: @Composable (Modifier) -> Unit = {},
) {
    // This screen can appear under an open settings page (the export ends while it is up): it was
    // there first, but the handler registered last wins, so this one steps aside.
    BackHandler(enabled = backEnabled, onBack = actions.onBack)
    val still = reducedMotion()
    val fade = remember { Animatable(if (still) 1f else 0f) }
    LaunchedEffect(Unit) { fade.animateTo(1f, tween(Motion.STATE)) }
    val title = when (view) {
        is ResultView.Video -> t("הסרטון מוכן")
        is ResultView.Audio -> t("קובץ ה-MP3 מוכן")
        is ResultView.Failed -> t("משהו השתבש")
    }
    val gate = remember { OnceGate() }
    var openFailed by remember { mutableStateOf(false) }
    val screenHeight = LocalConfiguration.current.screenHeightDp.dp
    BoxWithConstraints(
        modifier
            .fillMaxSize()
            // TalkBack reads the title once, when the screen appears.
            .semantics { paneTitle = title }
            .graphicsLayer { alpha = fade.value },
    ) {
        val viewport = maxHeight
        val side = wide && view is ResultView.Video
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).testTag(Tags.RESULT_SCROLL),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                Modifier
                    .then(if (side) Modifier else Modifier.widthIn(max = TabletColumn))
                    .fillMaxWidth()
                    .padding(horizontal = if (wide) Space.XL else Space.L)
                    .padding(top = Space.XS, bottom = Space.L),
                verticalArrangement = Arrangement.spacedBy(Space.M),
            ) {
                BackRow(if (canEdit) t("חזרה לעריכה") else t("למסך הבית"), actions.onBack)
                // What the way back and the padding leave of the screen.
                val room = viewport - MinTouch - Space.XS - Space.M
                val head: @Composable () -> Unit = {
                    ResultHead(view, title)
                    SubtitleLines(view)
                }
                val buttons: @Composable () -> Unit = {
                    if (view is ResultView.Failed) {
                        FailedActions(view, canEdit, actions, gate)
                    } else {
                        GradientButton(t("שתף"), { gate.run { openFailed = false; actions.onShare() } }, Modifier.fillMaxWidth().testTag(Tags.RESULT_SHARE), icon = Icons.Filled.Share, height = PrimaryHeight)
                        if (view is ResultView.Video) {
                            QuietPair(
                                open = { gate.run { openFailed = !actions.onOpen() } },
                                saveSrt = actions.onSaveSrt,
                            )
                            if (openFailed) {
                                Text(
                                    t("אין במכשיר אפליקציה שפותחת את הקובץ."),
                                    style = dirStyle(MaterialTheme.typography.bodyMedium),
                                    color = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.fillMaxWidth().testTag(Tags.RESULT_OPEN_FAILED).semantics { liveRegion = LiveRegionMode.Polite },
                                )
                            }
                        }
                        // Side by side, as the web's; one under the other when a large font needs it.
                        // Its words sit inside a 48 dp target: pulled up so they are as far from the button above as the rest.
                        FlowRow(Modifier.fillMaxWidth().pullUp(Space.M), horizontalArrangement = Arrangement.spacedBy(Space.M, Alignment.CenterHorizontally)) {
                            QuietText(t("סרטון חדש"), Tags.RESULT_NEW) { gate.run(actions.onNew) }
                            // The top row already goes home when there is no editor to go back to.
                            if (canEdit) QuietText(t("למסך הבית"), Tags.RESULT_HOME) { gate.run(actions.onHome) }
                        }
                    }
                }
                when {
                    view is ResultView.Failed -> {
                        head()
                        buttons()
                    }
                    side -> Row(horizontalArrangement = Arrangement.spacedBy(Space.L), verticalAlignment = Alignment.Top) {
                        // The first child is at the start edge: the right in Hebrew, as the web's grid.
                        Box(Modifier.weight(1f)) { ResultVideoFrame(aspect, room - Space.L, media) }
                        Column(Modifier.width(SideWidth), verticalArrangement = Arrangement.spacedBy(Space.M)) {
                            head()
                            buttons()
                        }
                    }
                    view is ResultView.Video -> {
                        MediaFirst(room, screenHeight * 0.42f, aspect, media, { ResultHead(view, title) }, { SubtitleLines(view) })
                        buttons()
                    }
                    else -> {
                        media(Modifier.fillMaxWidth())
                        head()
                        buttons()
                    }
                }
            }
        }
    }
}

/** The video on black, as wide as the column; up to [max] tall, the picture fitted inside. */
@Composable
private fun ResultVideoFrame(aspect: Float, max: Dp, media: @Composable (Modifier) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        VideoBox(Modifier.fillMaxWidth().height(minOf(maxWidth / aspect, max).coerceAtLeast(VideoForNote)), media)
    }
}

/** A 12 dp black box; [media] fills it and fits the picture inside, centred. */
@Composable
private fun VideoBox(modifier: Modifier, media: @Composable (Modifier) -> Unit) {
    Box(
        modifier.testTag(Tags.RESULT_VIDEO).clip(RoundedCornerShape(Radius.Card)).background(Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        media(Modifier.fillMaxSize())
    }
}

/**
 * The video above the title and the note ([top]), the subtitle lines under them ([rest]). The video
 * is at most [cap] tall and gives way so the share button, and before it the note, are on the first
 * screen ([room]). Where even the shortest video would push the note off (a very large font), the
 * video goes under the note instead.
 */
@Composable
private fun MediaFirst(room: Dp, cap: Dp, aspect: Float, media: @Composable (Modifier) -> Unit, top: @Composable () -> Unit, rest: @Composable () -> Unit) {
    Layout(
        content = {
            VideoBox(Modifier, media)
            Column(verticalArrangement = Arrangement.spacedBy(Space.M)) { top() }
            Column { rest() }
        },
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val gap = Space.M.roundToPx()
        val full = Constraints(minWidth = width, maxWidth = width)
        val above = measurables[1].measure(full)
        val after = measurables[2].measure(full)
        val afterTaken = if (after.height > 0) gap + after.height else 0
        val shortest = VideoForNote.roundToPx()
        val videoUnder = above.height + gap + shortest > room.roundToPx()
        val left = room.roundToPx() - above.height - afterTaken - gap
        val wanted = minOf((width / aspect).roundToInt(), cap.roundToPx())
        val forShare = maxOf(left - (PrimaryHeight.roundToPx() + gap), VideoForShare.roundToPx())
        val forNote = maxOf(left, shortest)
        val height = (if (videoUnder) minOf(wanted, VideoForShare.roundToPx()) else minOf(wanted, forShare, forNote)).coerceAtLeast(shortest)
        val video = measurables[0].measure(Constraints.fixed(width, height))
        layout(width, height + gap + above.height + afterTaken) {
            if (videoUnder) {
                above.placeRelative(0, 0)
                video.placeRelative(0, above.height + gap)
                after.placeRelative(0, above.height + gap + height + gap)
            } else {
                video.placeRelative(0, 0)
                above.placeRelative(0, height + gap)
                after.placeRelative(0, height + gap + above.height + gap)
            }
        }
    }
}

/** Moves up by [by] and takes that much less room. */
private fun Modifier.pullUp(by: Dp): Modifier = layout { measurable, constraints ->
    val placed = measurable.measure(constraints)
    val up = by.roundToPx()
    layout(placed.width, (placed.height - up).coerceAtLeast(0)) { placed.place(0, -up) }
}

/** Text that runs the way the app does, also when it starts with a file name or a number. */
@Composable
private fun dirStyle(style: TextStyle): TextStyle =
    style.copy(textDirection = if (LocalLayoutDirection.current == LayoutDirection.Rtl) TextDirection.Rtl else TextDirection.Ltr)

@Composable
private fun BackRow(label: String, onBack: () -> Unit) {
    Row(
        Modifier
            .heightIn(min = MinTouch)
            .clip(RoundedCornerShape(50))
            .clickable(role = Role.Button, onClick = onBack)
            .testTag(Tags.RESULT_BACK)
            .padding(horizontal = Space.S),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, null, Modifier.size(20.dp))
        Spacer(Modifier.width(Space.S))
        Text(label, style = MaterialTheme.typography.titleMedium)
    }
}

/** The title and what must be seen: the facts, then the privacy note. */
@Composable
private fun ResultHead(view: ResultView, title: String) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.XS)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (view is ResultView.Failed) {
                Icon(AppIcons.WarnLine, null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.error)
            } else {
                DrawnCheck(Feature.FACES.tint, Modifier.size(24.dp))
            }
            Spacer(Modifier.width(Space.S))
            Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.testTag(Tags.RESULT_TITLE).semantics { heading() })
        }
        val muted = MaterialTheme.colorScheme.onSurfaceVariant
        val small = dirStyle(MaterialTheme.typography.bodyMedium).tnum()
        when (view) {
            is ResultView.Video -> {
                FileName(view.name, small, muted)
                val facts = videoFacts(view.bytes, view.faces, view.keptHdr)
                // The folder is not on the screen; TalkBack still says where the video went.
                val said = listOf(facts.first() + " · " + ltr("Movies/ONIT")) + facts.drop(1)
                FactsLine(facts, said.joinToString(" · "), small, muted)
            }
            is ResultView.Audio -> {
                FileName(view.name, small, muted)
                val facts = audioFacts(view.bytes)
                FactsLine(facts, facts.joinToString(" · "), small, muted)
            }
            is ResultView.Failed -> Text(view.message, style = dirStyle(MaterialTheme.typography.bodyMedium), color = muted, modifier = Modifier.fillMaxWidth())
        }
    }
    if (view is ResultView.Video) NoteCard(view.note)
}

/** What was saved of the subtitles and what to watch for in it: under the note, as on the web. */
@Composable
private fun SubtitleLines(view: ResultView) {
    if (view !is ResultView.Video || view.subtitles.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(Space.XS)) {
        view.subtitles.forEach { SubtitleLine(it) }
    }
}

/** The file's name on a line of its own; a long one loses its middle, never its start or its extension. */
@Composable
private fun FileName(name: String, style: TextStyle, color: Color) {
    if (name.isEmpty()) return
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Text(
        name,
        style = style.copy(textDirection = TextDirection.Ltr),
        color = color,
        textAlign = if (rtl) TextAlign.Right else TextAlign.Left,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.MiddleEllipsis,
        modifier = Modifier.fillMaxWidth().testTag(Tags.RESULT_FILE),
    )
}

/** Facts with a dot between them; where they take a second line, no line starts or ends with a dot. */
@Composable
private fun FactsLine(facts: List<String>, said: String, style: TextStyle, color: Color) {
    Layout(
        content = {
            facts.forEach { Text(it, style = style, color = color, modifier = Modifier.clearAndSetSemantics { testTag = Tags.RESULT_FACT }) }
            repeat(facts.size - 1) {
                Text("·", style = style, color = color, modifier = Modifier.clearAndSetSemantics { testTag = Tags.RESULT_DOT }.padding(horizontal = Space.XS))
            }
        },
        modifier = Modifier.fillMaxWidth().testTag(Tags.RESULT_FACTS).semantics(mergeDescendants = true) { contentDescription = said },
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val items = measurables.take(facts.size).map { it.measure(Constraints(maxWidth = width)) }
        val dots = measurables.drop(facts.size).map { it.measure(Constraints()) }
        val rows = factRows(items.map { it.width }, dots.firstOrNull()?.width ?: 0, width)
        val heights = rows.map { row -> row.maxOf { items[it].height } }
        layout(width, heights.sum()) {
            var y = 0
            var dot = 0
            rows.forEachIndexed { line, row ->
                var x = 0
                row.forEachIndexed { k, i ->
                    if (k > 0) {
                        val d = dots[dot++]
                        d.placeRelative(x, y)
                        x += d.width
                    }
                    items[i].placeRelative(x, y)
                    x += items[i].width
                }
                y += heights[line]
            }
        }
    }
}

@Composable
private fun SubtitleLine(fact: SubtitleFact) {
    val color = if (fact.warn) MaterialTheme.colorScheme.warn else MaterialTheme.colorScheme.onSurfaceVariant
    Row(Modifier.fillMaxWidth().testTag(Tags.RESULT_SUBTITLES), horizontalArrangement = Arrangement.spacedBy(Space.S)) {
        Icon(if (fact.warn) AppIcons.WarnLine else AppIcons.SubsLine, null, Modifier.padding(top = 2.dp).size(16.dp), tint = color)
        Text(fact.text, style = dirStyle(MaterialTheme.typography.bodyMedium), color = color, modifier = Modifier.weight(1f))
    }
}

/** The web's `.review-note`: a quiet card with a warning mark. A detection notice is bolder and in full ink. */
@Composable
private fun NoteCard(note: ResultNote) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.Card))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .testTag(Tags.RESULT_NOTE)
            .padding(horizontal = Space.M, vertical = Space.S),
        horizontalArrangement = Arrangement.spacedBy(Space.S),
    ) {
        Icon(AppIcons.WarnLine, null, Modifier.padding(top = 2.dp).size(16.dp), tint = MaterialTheme.colorScheme.warn)
        val strong = note.tag != null
        Text(
            note.text,
            style = dirStyle(MaterialTheme.typography.bodyMedium),
            fontWeight = if (strong) androidx.compose.ui.text.font.FontWeight.SemiBold else null,
            color = if (strong) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f).then(note.tag?.let { Modifier.testTag(it) } ?: Modifier),
        )
    }
}

/** A check that draws itself once (whole at once with animations off). */
@Composable
private fun DrawnCheck(color: Color, modifier: Modifier) {
    val still = reducedMotion()
    val drawn = remember { Animatable(if (still) 1f else 0f) }
    LaunchedEffect(Unit) { drawn.animateTo(1f, tween(Motion.PANEL)) }
    Canvas(modifier) {
        val s = size.minDimension / 24f
        val path = Path().apply {
            moveTo(4f * s, 12.5f * s)
            lineTo(9.5f * s, 18f * s)
            lineTo(20f * s, 6.5f * s)
        }
        val part = Path()
        val measure = PathMeasure().apply { setPath(path, false) }
        measure.getSegment(0f, measure.length * drawn.value, part, true)
        drawPath(part, color, style = Stroke(2.75f * s, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/**
 * "Open" and "Save subtitles (SRT)": one row, each as wide as its words ask (the longer one wider).
 * Where both don't fit on one line each (a large font), one under the other, full width.
 */
@Composable
private fun QuietPair(open: () -> Unit, saveSrt: (() -> Unit)?) {
    if (saveSrt == null) {
        QuietButton(t("פתח"), Icons.Filled.PlayArrow, Modifier.fillMaxWidth().testTag(Tags.RESULT_OPEN), open)
        return
    }
    // Past this font size the two go one under the other even where the words would still fit.
    val large = LocalDensity.current.fontScale > 1.16f
    Layout(
        content = {
            QuietButton(t("פתח"), Icons.Filled.PlayArrow, Modifier.testTag(Tags.RESULT_OPEN), open)
            QuietButton(t("שמור כתוביות (SRT)"), AppIcons.Download, Modifier.testTag(Tags.SRT_SAVE_DONE), saveSrt)
        },
        modifier = Modifier.fillMaxWidth(),
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val gap = Space.S.roundToPx()
        val needs = measurables.map { it.maxIntrinsicWidth(Constraints.Infinity) }
        val room = width - gap
        if (!large && needs.sum() <= room) {
            val first = (room.toLong() * needs[0] / needs.sum()).toInt()
            val widths = listOf(first, room - first)
            val height = measurables.indices.maxOf { measurables[it].maxIntrinsicHeight(widths[it]) }
            val placed = measurables.indices.map { measurables[it].measure(Constraints.fixed(widths[it], height)) }
            layout(width, height) {
                placed[0].placeRelative(0, 0)
                placed[1].placeRelative(widths[0] + gap, 0)
            }
        } else {
            val placed = measurables.map { it.measure(Constraints(minWidth = width, maxWidth = width)) }
            layout(width, placed.sumOf { it.height } + gap) {
                placed[0].placeRelative(0, 0)
                placed[1].placeRelative(0, placed[0].height + gap)
            }
        }
    }
}

@Composable
private fun QuietButton(text: String, icon: ImageVector?, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = modifier.heightIn(min = MinTouch),
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        // The icon is part of the text, so it stays beside the first word when the label takes two lines.
        Box(Modifier.padding(horizontal = Space.S, vertical = Space.S), contentAlignment = Alignment.Center) {
            Text(
                buildAnnotatedString {
                    if (icon != null) {
                        appendInlineContent(ICON, " ")
                        append("\u00A0\u00A0")
                    }
                    append(text)
                },
                inlineContent = if (icon == null) emptyMap() else mapOf(
                    ICON to InlineTextContent(Placeholder(18.sp, 18.sp, PlaceholderVerticalAlign.TextCenter)) { Icon(icon, null, Modifier.fillMaxSize()) },
                ),
                style = dirStyle(MaterialTheme.typography.titleSmall),
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun QuietText(text: String, tag: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.heightIn(min = MinTouch).testTag(tag)) {
        Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** A failed export: the technical part folded, then the same actions as before. */
@Composable
private fun FailedActions(view: ResultView.Failed, canEdit: Boolean, actions: ResultActions, gate: OnceGate) {
    if (view.details != null) TechnicalDetails(view.details)
    val primary = if (canEdit && !view.retry) t("חזרה לעריכה") to actions.onBack else t("נסה שוב") to actions.onRetry
    GradientButton(primary.first, { gate.run(primary.second) }, Modifier.fillMaxWidth().testTag(Tags.RESULT_PRIMARY), height = PrimaryHeight)
    if (view.retry) QuietButton(t("חזרה לעריכה"), null, Modifier.fillMaxWidth().testTag(Tags.RESULT_SECONDARY), actions.onBack)
}

/** Technical details, folded away (to send if it keeps happening). */
@Composable
internal fun TechnicalDetails(details: String) {
    var open by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val quiet = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant)
    TextButton(onClick = { open = !open }, colors = quiet, contentPadding = PaddingValues(0.dp), modifier = Modifier.heightIn(min = MinTouch).testTag(Tags.RESULT_DETAILS)) {
        Text(if (open) t("הסתר פרטים טכניים") else t("פרטים טכניים"))
    }
    if (!open) return
    SelectionContainer {
        Text(
            details,
            style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Ltr),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(Radius.Card))
                .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                .padding(Space.M),
        )
    }
    TextButton(
        onClick = {
            val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(android.content.Intent.EXTRA_TEXT, "ONIT: $details")
            }
            runCatching { context.startActivity(android.content.Intent.createChooser(send, null)) }
        },
        colors = quiet,
        contentPadding = PaddingValues(0.dp),
        modifier = Modifier.heightIn(min = MinTouch),
    ) { Text(t("שלח את הפרטים")) }
}
