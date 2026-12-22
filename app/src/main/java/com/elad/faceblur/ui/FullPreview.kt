package com.elad.faceblur.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.elad.faceblur.MainActivity
import com.elad.faceblur.edit.EditorController
import com.elad.faceblur.i18n.t
import kotlinx.coroutines.delay

/**
 * The full-screen preview: the editor's own video (the same player, moved here, so it plays on from the same time) fills the screen on
 * black, letterboxed or pillarboxed, and shows what is exported (blurs, subtitles, the cuts skipped) with no outlines, handles or
 * safe zone ([video] is drawn with `full = true`). A phone may turn to landscape here (it is locked upright elsewhere); the system bars
 * hide. The controls are minimal and hide by themselves while it plays: play / pause, a seek bar with the time, and exit. Back or the exit
 * button returns to the editor at the same time.
 */
@Composable
internal fun FullPreview(ctrl: EditorController, video: @Composable (Modifier) -> Unit) {
    val context = LocalContext.current
    DisposableEffect(Unit) {
        val activity = context.findActivity()
        val controller = activity?.window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        MainActivity.fullPreview = true
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
        controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            MainActivity.fullPreview = false
            controller?.show(WindowInsetsCompat.Type.systemBars())
            (activity as? MainActivity)?.lockPhoneUpright()
        }
    }
    BackHandler { ctrl.fullPreview = false }
    var shown by remember { mutableStateOf(true) }
    var touches by remember { mutableIntStateOf(0) }
    // Playing, the controls go 2.5 s after the last touch; paused, they stay.
    LaunchedEffect(ctrl.playing, shown, touches) {
        if (ctrl.playing && shown) {
            delay(2500)
            shown = false
        }
    }
    val total = ctrl.exportedTotalUs().coerceAtLeast(1L)
    Box(Modifier.fillMaxSize().background(Color.Black).testTag(Tags.FULL_SCREEN)) {
        video(Modifier.fillMaxSize())
        // A tap on the picture only shows or hides the controls (no blur is selected or added, nothing plays).
        Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { shown = !shown; touches++ } })
        // (During a first search the video's own column holds them, under the label that says the faces are not blurred yet.)
        if (!ctrl.firstSearch || ctrl.searchPlayerFailed) {
            FullNotice(ctrl, Modifier.align(Alignment.TopCenter).windowInsetsPadding(WindowInsets.safeDrawing).padding(top = 56.dp, start = 16.dp, end = 16.dp))
            FullUnsupported(ctrl, Modifier.align(AbsoluteAlignment.TopRight).windowInsetsPadding(WindowInsets.safeDrawing).absolutePadding(left = 64.dp, right = 16.dp, top = 20.dp))
        }
        FullPreviewControls(
            visible = shown || !ctrl.playing,
            playing = ctrl.playing,
            fraction = ctrl.exportedUs(ctrl.frame).toFloat() / total,
            timeText = timecode(ctrl.exportedUs(ctrl.frame)) + " / " + timecode(total),
            onPlayPause = { touches++; ctrl.playToggler() },
            onSeek = { touches++; ctrl.seekExportedUs((it.toDouble() * total).toLong()) },
            onExit = { ctrl.fullPreview = false },
        )
    }
}

/** A notice (a failed effect, a message with its time) is seen in full screen too: the strip under the editor is covered. */
@Composable
private fun FullNotice(ctrl: EditorController, modifier: Modifier = Modifier) {
    val msg = ctrl.notice ?: return
    Surface(
        shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
        color = Color(0xE6202233),
        contentColor = Color.White,
        modifier = modifier.testTag(Tags.FULL_NOTICE),
    ) { Text(msg.lineSequence().first(), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) }
}

/** Where the live blur failed on this device the blurs are solid shapes: said once (the notice of the failure says it too, then this waits). */
@Composable
private fun FullUnsupported(ctrl: EditorController, modifier: Modifier = Modifier) {
    if (ctrl.effectsLevel < 2 || ctrl.model.tracks.isEmpty() || (ctrl.notice != null && ctrl.noticeIsEffectFailure)) return
    Text(t("תצוגת הטשטוש לא נתמכת כאן"), color = Color.White, style = MaterialTheme.typography.labelMedium, modifier = modifier.testTag(Tags.FULL_UNSUPPORTED))
}

/** Both of them, one after the other (the column of a first search, see [NotYetBlurred]). */
@Composable
internal fun FullPreviewNotices(ctrl: EditorController) {
    FullNotice(ctrl, Modifier.padding(horizontal = 16.dp))
    FullUnsupported(ctrl, Modifier.padding(horizontal = 16.dp))
}

/** The preview's controls over the picture: exit at the top, and at the foot play / pause, the seek bar and the time. Left to right, as any player. */
@Composable
internal fun FullPreviewControls(
    visible: Boolean,
    playing: Boolean,
    fraction: Float,
    timeText: String,
    onPlayPause: () -> Unit,
    onSeek: (Float) -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        AnimatedVisibility(visible, modifier.fillMaxSize(), enter = fadeIn(tween(Motion.STATE)), exit = fadeOut(tween(Motion.CONTENT))) {
            Box(Modifier.fillMaxSize().testTag(Tags.FULL_CONTROLS)) {
                Box(Modifier.fillMaxWidth().align(Alignment.TopCenter).background(Brush.verticalGradient(listOf(Color(0x99000000), Color.Transparent))).windowInsetsPadding(WindowInsets.safeDrawing).padding(8.dp)) {
                    IconButton(onClick = onExit, modifier = Modifier.align(Alignment.CenterStart).testTag(Tags.FULL_EXIT), colors = IconButtonDefaults.iconButtonColors(contentColor = Color.White)) {
                        Icon(Icons.Filled.Close, t("צא ממסך מלא"))
                    }
                }
                Row(
                    Modifier.fillMaxWidth().align(Alignment.BottomCenter).background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xB3000000)))).windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        onClick = onPlayPause,
                        shape = CircleShape,
                        color = Brand.Coral,
                        contentColor = Brand.Ink,
                        modifier = Modifier.size(48.dp).testTag(Tags.FULL_PLAY),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(if (playing) EditorIcons.Pause else Icons.Filled.PlayArrow, if (playing) t("השהה") else t("נגן"), modifier = Modifier.size(28.dp))
                        }
                    }
                    Slider(
                        value = fraction.coerceIn(0f, 1f),
                        onValueChange = onSeek,
                        modifier = Modifier.weight(1f).padding(horizontal = 8.dp).testTag(Tags.FULL_SEEK),
                        colors = SliderDefaults.colors(thumbColor = Brand.Coral, activeTrackColor = Brand.Coral, inactiveTrackColor = Color(0x55FFFFFF)),
                    )
                    Text(timeText, color = Color.White, style = MaterialTheme.typography.labelMedium.tnum(), modifier = Modifier.testTag(Tags.FULL_TIME))
                }
            }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
