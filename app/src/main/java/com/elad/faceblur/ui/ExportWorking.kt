package com.elad.faceblur.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutModifier
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.elad.faceblur.i18n.t
import com.elad.faceblur.pipeline.ExportStats
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/*
 * The export's progress screen, stateless: the picture being exported and the progress card under it (beside it on a tablet).
 */

/** The live picture is never shorter than this (or than its own height at full width, if that is less): else it isn't shown. */
internal val MIN_LIVE_HEIGHT = 200.dp

internal const val LIVE_FRAME_TAG = "progress.liveFrame"

/** What the card keeps for the stats' tiles, on top of its own lines, before the picture gets any room. */
private val MIN_STATS_SLICE = 100.dp

/** The card's intrinsic height then counts its own lines only (header, bar, Cancel), at whatever size the font makes them. */
private object NoIntrinsicHeight : LayoutModifier {
    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val p = measurable.measure(constraints)
        return layout(p.width, p.height) { p.place(0, 0) }
    }

    override fun IntrinsicMeasureScope.minIntrinsicHeight(measurable: IntrinsicMeasurable, width: Int) = 0
    override fun IntrinsicMeasureScope.maxIntrinsicHeight(measurable: IntrinsicMeasurable, width: Int) = 0
}

/**
 * The frame and the progress card, on a screen that doesn't scroll: the card's last lines (the bar and Cancel) are always on it,
 * and a card too tall for its room scrolls its tiles. On a phone they sit together in the middle: the frame gets what the card
 * leaves and at least [MIN_LIVE_HEIGHT] (or its own height at full width, [frameAspect] being its width over its height); on a
 * screen with no room for both, it isn't shown at all (never a sliver). The card's own lines are measured first, never squeezed.
 */
@Composable
internal fun WorkingLayout(wide: Boolean, frameAspect: Float?, frame: @Composable (Modifier) -> Unit, progress: @Composable () -> Unit) {
    if (wide) {
        // Side by side: the video as tall as the screen allows, the progress beside it.
        Row(
            Modifier.fillMaxSize().padding(horizontal = Space.XL, vertical = Space.L),
            horizontalArrangement = Arrangement.spacedBy(Space.XL),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) { frame(Modifier.fillMaxWidth()) }
            Box(Modifier.width(400.dp)) { progress() }
        }
    } else {
        Layout(
            content = {
                Box { frame(Modifier.fillMaxWidth()) }
                Box(propagateMinConstraints = true) { progress() }
            },
            modifier = Modifier.fillMaxSize().padding(horizontal = Space.XL, vertical = Space.L),
        ) { (picture, card), c ->
            val room = c.maxHeight
            val gap = Space.L.roundToPx()
            val own = if (frameAspect != null && frameAspect > 0f) (c.maxWidth / frameAspect).roundToInt() else Int.MAX_VALUE
            val least = min(MIN_LIVE_HEIGHT.roundToPx(), own)
            val lines = card.minIntrinsicHeight(c.maxWidth)
            val most = min(room, max(room - gap - least, lines + MIN_STATS_SLICE.roundToPx()))
            val below = card.measure(Constraints(minWidth = c.maxWidth, maxWidth = c.maxWidth, maxHeight = most))
            val left = room - below.height - gap
            val top = if (left >= least) picture.measure(Constraints(minWidth = c.maxWidth, maxWidth = c.maxWidth, maxHeight = left)) else null
            val content = below.height + (top?.let { it.height + gap } ?: 0)
            layout(c.maxWidth, room) {
                val y = max((room - content) / 2, 0)
                top?.placeRelative(0, y)
                below.placeRelative(0, y + (top?.let { it.height + gap } ?: 0))
            }
        }
    }
}

/**
 * The export's card: what is being made, the time, the percentage (a tap opens the stats), the bar and Cancel. Where the card is
 * short on room the stats' tiles scroll between the header and the bar.
 */
@Composable
internal fun ExportProgressCard(
    mp3: Boolean,
    progress: Float,
    elapsedMs: Long,
    leftMs: Long?,
    showStats: Boolean,
    stats: ExportStats?,
    onPercent: () -> Unit,
    onCancel: () -> Unit,
) {
    SectionCard {
        Column(verticalArrangement = Arrangement.spacedBy(Space.M)) {
            val percent = (progress * 100).roundToInt()
            // The bar and Cancel are measured first and get their whole height; what's above takes the rest.
            Column(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(Space.M)) {
                WorkHeader(
                    icon = if (mp3) AppIcons.Music else AppIcons.Download,
                    tint = MaterialTheme.colorScheme.primary,
                    title = if (mp3) t("ממיר את הסאונד ל-MP3") else t("מייצא"),
                    elapsedMs = elapsedMs,
                    leftMs = leftMs,
                    percent = percent,
                    onPercent = onPercent,
                )
                ExportStatsPanel(
                    visible = showStats, stats = stats, percent = percent, elapsedMs = elapsedMs, leftMs = leftMs,
                    modifier = Modifier.weight(1f, fill = false).then(NoIntrinsicHeight),
                )
            }
            WorkBar(progress)
            KeepOpenRow(onCancel)
        }
    }
}

/** A frame fitted into the space, with a small label while it is the export's own. */
@Composable
internal fun LiveFrame(frame: Bitmap?, isLive: Boolean, label: String?, modifier: Modifier = Modifier) {
    if (frame == null) return
    val image = remember(frame) { frame.asImageBitmap() }
    val a = frame.width.toFloat() / frame.height.coerceAtLeast(1)
    BoxWithConstraints(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val w: Dp = if (maxHeight != Dp.Infinity && maxWidth / maxHeight > a) maxHeight * a else maxWidth
        val h = w / a
        Box(
            Modifier
                .size(w, h)
                .testTag(LIVE_FRAME_TAG)
                .clip(MaterialTheme.shapes.large)
                .background(Color.Black),
        ) {
            Image(
                image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit,
                alpha = if (isLive) 1f else 0.55f,
            )
            if (label != null && isLive) {
                Row(
                    Modifier
                        .align(Alignment.TopStart)
                        .padding(Space.M)
                        .clip(RoundedCornerShape(50))
                        .background(Color.Black.copy(alpha = 0.55f))
                        .padding(horizontal = Space.M, vertical = Space.XS),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(7.dp).clip(RoundedCornerShape(50)).background(Brand.Coral))
                    Spacer(Modifier.width(Space.S))
                    Text(
                        label,
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White,
                    )
                }
            }
        }
    }
}
