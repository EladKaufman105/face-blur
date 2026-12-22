package com.elad.faceblur.ui

import android.content.Context
import android.net.Uri
import android.view.TextureView
import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import com.elad.faceblur.i18n.t
import kotlinx.coroutines.delay

/** Over the picture: what keeps white controls readable on any frame. */
private val Scrim = Color.Black.copy(alpha = 0.55f)
/** The bar's pill: a dark tone that is not black, so it keeps its shape over the black beside a narrow video. */
private val Pill = Color(0xFF2A2F52).copy(alpha = 0.85f)
private val VideoPlay = 56.dp

/** The result's player as the screen reads it. */
internal class ResultPlayback(private val exo: Player, initialAspect: Float) {
    var playing by mutableStateOf(false)
    var positionMs by mutableLongStateOf(0L)
    var durationMs by mutableLongStateOf(0L)
    var failed by mutableStateOf(false)
    /** The saved file's own shape (an export can crop to another than the source's). */
    var aspect by mutableFloatStateOf(initialAspect)

    // By what was asked, not by what is heard: a player still buffering can be paused too.
    fun toggle() {
        if (exo.playbackState == Player.STATE_ENDED) {
            // At the end "play" starts over (the video doesn't loop).
            exo.seekTo(0)
            exo.play()
        } else if (exo.playWhenReady) {
            exo.pause()
        } else {
            exo.play()
        }
    }

    fun seek(fraction: Float) {
        val to = (fraction.coerceIn(0f, 1f) * durationMs).toLong()
        exo.seekTo(to)
        positionMs = to
    }

    fun show(view: TextureView) = exo.setVideoTextureView(view)
    fun hide(view: TextureView) = exo.clearVideoTextureView(view)
}

/**
 * A player for the saved file: ready with its first frame, not started, with sound, no loop. It
 * pauses when the app leaves the front and is released when the screen is left.
 */
@Composable
internal fun rememberResultPlayback(uri: Uri, initialAspect: Float): ResultPlayback {
    val context = LocalContext.current
    val exo = remember(uri) {
        val audio = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build()
        ExoPlayer.Builder(context)
            .setAudioAttributes(audio, true)
            .setHandleAudioBecomingNoisy(true)
            .build()
            .apply {
                setMediaItem(MediaItem.fromUri(uri))
                repeatMode = Player.REPEAT_MODE_OFF
                playWhenReady = false
                prepare()
            }
    }
    val state = remember(exo) { ResultPlayback(exo, initialAspect) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(exo, owner) {
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                // "Playing" from the press on, buffering included, until it pauses, ends or fails.
                state.playing = player.playWhenReady && player.playbackState != Player.STATE_ENDED && player.playbackState != Player.STATE_IDLE
                state.positionMs = player.currentPosition
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                state.durationMs = exo.duration.coerceAtLeast(0)
                state.positionMs = exo.currentPosition
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    state.aspect = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                state.failed = true
            }
        }
        exo.addListener(listener)
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_PAUSE) exo.pause() }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    DisposableEffect(exo) { onDispose { exo.release() } }
    LaunchedEffect(exo, state.playing) {
        while (state.playing) {
            state.positionMs = exo.currentPosition
            delay(200)
        }
    }
    return state
}

/** The video (its box already has its width and height) with the calm controls over it. */
@Composable
internal fun ResultVideo(playback: ResultPlayback, modifier: Modifier = Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            val a = playback.aspect
            val w = if (maxWidth / maxHeight > a) maxHeight * a else maxWidth
            // A new player (another file) gets a new surface.
            key(playback) {
                AndroidView(
                    factory = { ctx -> TextureView(ctx).also { playback.show(it) } },
                    // The display stays awake while it plays. On this view, not the window's: the
                    // export screen keeps its own flag there, and leaving takes this one along.
                    update = { it.keepScreenOn = playback.playing },
                    onRelease = { playback.hide(it) },
                    modifier = Modifier.size(w, w / a),
                )
            }
        }
        if (playback.failed) {
            Text(t("לא הצלחתי להציג את הסרטון"), color = Color.White, style = MaterialTheme.typography.bodyMedium)
        } else {
            VideoControls(playback.playing, playback.positionMs, playback.durationMs, playback::toggle, playback::seek)
        }
    }
}

/**
 * Play / pause in the middle, a thin bar and the time at the foot, as the editor's full preview.
 * While it plays they fade after a moment; a tap on the picture hides them or brings them back.
 * With TalkBack's touch exploration they stay. Left to right, as any player.
 */
@Composable
internal fun VideoControls(
    playing: Boolean,
    positionMs: Long,
    durationMs: Long,
    onToggle: () -> Unit,
    onSeek: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var shown by remember { mutableStateOf(true) }
    var touches by remember { mutableIntStateOf(0) }
    fun explores() = (context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager)?.isTouchExplorationEnabled == true
    // Using a control keeps them up (and starts their time again).
    fun used() {
        shown = true
        touches++
    }
    LaunchedEffect(playing, shown, touches) {
        if (playing && shown && !explores()) {
            delay(2500)
            shown = false
        }
    }
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Box(
            modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, indication = null, onClickLabel = t("פקדי הנגן")) {
                // Only a playing picture can hide them; otherwise a tap would hide them for the next "play".
                shown = !playing || explores() || !shown
                touches++
            },
        ) {
            AnimatedVisibility(shown || !playing, Modifier.fillMaxSize(), enter = fadeIn(tween(Motion.STATE)), exit = fadeOut(tween(Motion.CONTENT))) {
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    // On a short picture the button sits above the bar, not over it.
                    val lift = if (maxHeight < 180.dp) MinTouch else 0.dp
                    Box(Modifier.fillMaxSize().padding(bottom = lift), contentAlignment = Alignment.Center) {
                        PlayCircle(playing, { used(); onToggle() }, Scrim, Color.White, Modifier.size(VideoPlay))
                    }
                    // A dark pill, not a band: its whole rounded shape shows over black bars and the picture alike, and the time reads on a white one.
                    Row(
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(start = Space.S, end = Space.S, bottom = Space.XS)
                            .drawBehind {
                                val inset = Space.XS.toPx()
                                drawRoundRect(Pill, Offset(0f, inset), Size(size.width, size.height - 2 * inset), CornerRadius(size.height / 2))
                            }
                            .padding(horizontal = Space.M),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SeekBar(positionMs, durationMs, { used(); onSeek(it) }, Color.White.copy(alpha = 0.35f), Color.White, Modifier.weight(1f))
                        Text(
                            mmss(positionMs) + " / " + mmss(durationMs),
                            color = Color.White,
                            style = MaterialTheme.typography.bodyMedium.tnum(),
                            modifier = Modifier.padding(start = Space.M),
                        )
                    }
                }
            }
        }
    }
}

/** The sound's player: play, a thin bar and the time, in a quiet card. */
@Composable
internal fun AudioControls(playing: Boolean, positionMs: Long, durationMs: Long, onToggle: () -> Unit, onSeek: (Float) -> Unit, modifier: Modifier = Modifier) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(
            modifier
                .testTag(Tags.RESULT_AUDIO)
                .background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(Radius.Card))
                .padding(horizontal = Space.M, vertical = Space.S),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PlayCircle(playing, onToggle, MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.colorScheme.onSurface, Modifier.size(MinTouch))
            SeekBar(positionMs, durationMs, onSeek, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.colorScheme.onSurface, Modifier.weight(1f).padding(horizontal = Space.M))
            Text(mmss(positionMs) + " / " + mmss(durationMs), style = MaterialTheme.typography.bodyMedium.tnum(), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun PlayCircle(playing: Boolean, onToggle: () -> Unit, color: Color, content: Color, modifier: Modifier) {
    Surface(
        onClick = onToggle,
        shape = CircleShape,
        color = color,
        contentColor = content,
        modifier = modifier.testTag(Tags.RESULT_PLAY),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(if (playing) EditorIcons.Pause else Icons.Filled.PlayArrow, if (playing) t("השהה") else t("נגן"), Modifier.size(28.dp))
        }
    }
}

/** A 4 dp bar in a 48 dp touch area: tap or drag to move. */
@Composable
private fun SeekBar(positionMs: Long, durationMs: Long, onSeek: (Float) -> Unit, track: Color, played: Color, modifier: Modifier) {
    val fraction = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    val seek by rememberUpdatedState(onSeek)
    val label = t("מיקום")
    Canvas(
        modifier
            .height(MinTouch)
            .testTag(Tags.RESULT_SEEK)
            .semantics {
                contentDescription = label
                progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
                setProgress { seek(it); true }
            }
            .pointerInput(Unit) { detectTapGestures { seek(it.x / size.width) } }
            .pointerInput(Unit) { detectHorizontalDragGestures { change, _ -> change.consume(); seek(change.position.x / size.width) } },
    ) {
        val h = 4.dp.toPx()
        val y = (size.height - h) / 2
        val r = CornerRadius(h / 2)
        drawRoundRect(track, Offset(0f, y), Size(size.width, h), r)
        drawRoundRect(played, Offset(0f, y), Size(size.width * fraction, h), r)
        drawCircle(played, 6.dp.toPx(), Offset((size.width * fraction).coerceIn(6.dp.toPx(), (size.width - 6.dp.toPx()).coerceAtLeast(6.dp.toPx())), size.height / 2))
    }
}
