package com.elad.faceblur.ui.egg

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Shader
import android.graphics.RenderEffect
import android.graphics.ColorMatrixColorFilter
import android.graphics.ColorMatrix
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.elad.faceblur.i18n.I18n
import com.elad.faceblur.i18n.t
import com.elad.faceblur.i18n.tc
import com.elad.faceblur.i18n.tn
import com.elad.faceblur.ui.AppType
import com.elad.faceblur.ui.Tags
import com.elad.faceblur.ui.tnum
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private val Ink = Color(0xFF0B0D1C)
private val Fg = Color(0xFFEEF0FF)
private val Coral = Color(0xFFFF4D6D)

/** The version row's tap, inside [EggHost]. */
internal val LocalEggTap = staticCompositionLocalOf<() -> Unit> { {} }

/**
 * Around Settings: five taps on its version ([LocalEggTap]) open the hidden game over it. The page under stays as it is;
 * on Android 12 and later a blurred picture of it, made once, is the game's background (if no picture can be made, the
 * page is blurred as it is), before that a dark scrim.
 * X and Back close the game.
 */
@Composable
internal fun EggHost(content: @Composable () -> Unit) {
    val context = LocalContext.current
    var open by rememberSaveable { mutableStateOf(false) }
    var page by remember { mutableStateOf<ImageBitmap?>(null) }
    var capture by remember { mutableStateOf(false) }
    // The picture of the page could not be made: the page itself is blurred instead.
    var soft by remember { mutableStateOf(false) }
    val layer = rememberGraphicsLayer()
    val taps = remember { TapCounter() }
    // Made at the first tap, nothing before it.
    val sounds = remember { arrayOfNulls<EggSounds>(1) }
    fun sound() = sounds[0] ?: EggSounds(context).also { sounds[0] = it }
    fun release() {
        sounds[0]?.release()
        sounds[0] = null
    }
    val tap = remember {
        {
            if (!open) {
                val (note, opens) = taps.tap(SystemClock.uptimeMillis())
                sound().note(note)
                if (opens) open = true
            }
        }
    }
    fun close() {
        open = false
        page = null
        soft = false
        release()
    }
    DisposableEffect(Unit) { onDispose { release() } }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val light = MaterialTheme.colorScheme.background.luminance() > 0.5f
    // Again after a rotation or a resized window, so the picture is of the page as it is now.
    LaunchedEffect(open, size, light) {
        if (!open || Build.VERSION.SDK_INT < 31) return@LaunchedEffect
        // The picture is of the page itself, not of its blurred stand-in.
        soft = false
        val picture = try {
            capture = true
            withFrameNanos {}
            withFrameNanos {}
            withTimeoutOrNull(1000) { runCatching { layer.toImageBitmap().asAndroidBitmap() }.getOrNull() }
        } finally {
            // Also when the game is closed while the picture is being made.
            capture = false
        }
        page = picture?.let { withContext(Dispatchers.Default) { runCatching { blurredPage(it, lift = !light) }.getOrNull() } }?.asImageBitmap()
        soft = page == null
    }
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .onSizeChanged { size = it }
                .drawWithContent {
                    if (capture) {
                        layer.record { this@drawWithContent.drawContent() }
                        drawLayer(layer)
                    } else {
                        drawContent()
                    }
                }
                .then(if (open && soft && Build.VERSION.SDK_INT >= 31) Modifier.softPage(lift = !light) else Modifier)
                // With the game over it, a screen reader reads the game only.
                .then(if (open) Modifier.clearAndSetSemantics {} else Modifier),
            propagateMinConstraints = true,
        ) {
            CompositionLocalProvider(LocalEggTap provides tap, content = content)
        }
        if (open) {
            val stage = remember {
                val still = Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
                EggStage(Egg(calm = still))
            }
            val art by produceState<EggArt?>(null) { value = withContext(Dispatchers.IO) { runCatching { EggArt.load(context) }.getOrNull() } }
            val pool = remember { sound().also { it.preload() } }
            // Back is also a swipe from the edge: in a round it only pauses, and the next one closes. Between the last life and
            // the end card it does nothing (the swipe that was meant for a face).
            BackHandler {
                when {
                    stage.mode == Mode.PLAY -> stage.pause()
                    !stage.ending -> close()
                }
            }
            EggScreen(stage, art, pool, page, onClose = { close() }, soft = soft)
        }
    }
}

/** The page itself blurred (and in the dark theme made brighter, as [blurredPage] does), where no picture of it could be made. */
@RequiresApi(31)
private fun Modifier.softPage(lift: Boolean): Modifier = graphicsLayer {
    val radius = 16.dp.toPx()
    var effect = RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP)
    if (lift) {
        val matrix = ColorMatrix().apply { setSaturation(PAGE_COLOUR) }
        matrix.postConcat(ColorMatrix().apply { setScale(PAGE_BRIGHTNESS, PAGE_BRIGHTNESS, PAGE_BRIGHTNESS, 1f) })
        effect = RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(matrix), effect)
    }
    renderEffect = effect.asComposeRenderEffect()
}

private fun Context.activity(): Activity? = this as? Activity ?: (this as? ContextWrapper)?.baseContext?.activity()

/** The game, full screen, over whatever is under it. */
@Composable
internal fun EggScreen(stage: EggStage, art: EggArt?, sounds: EggSounds?, page: ImageBitmap?, onClose: () -> Unit, soft: Boolean = false) {
    val context = LocalContext.current
    val view = LocalView.current
    val density = LocalDensity.current.density
    val light = MaterialTheme.colorScheme.background.luminance() > 0.5f
    val resolver = LocalFontFamilyResolver.current
    val family = AppType.Display.fontFamily
    val typeface by remember(resolver, family) { resolver.resolve(family, FontWeight.ExtraBold) }
    (typeface as? android.graphics.Typeface)?.let { stage.typeface(it) }
    val prefs = remember { context.getSharedPreferences(EggSounds.PREFS, Context.MODE_PRIVATE) }
    var best by remember { mutableStateOf(prefs.getInt(EggSounds.BEST, 0)) }
    var muted by remember { mutableStateOf(sounds?.muted ?: false) }
    var newBest by remember { mutableStateOf(false) }

    stage.onSound = { sounds?.play(it) }
    stage.onBrush = { sounds?.brush() }
    stage.onHit = { view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY) }

    // The volume keys set the media volume while the game is up.
    DisposableEffect(Unit) {
        val activity = context.activity()
        val before = activity?.volumeControlStream
        activity?.volumeControlStream = AudioManager.STREAM_MUSIC
        onDispose { if (before != null) activity?.volumeControlStream = before }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { stage.pause() }
    LaunchedEffect(stage, art) {
        var last = 0L
        while (true) {
            withFrameNanos { now ->
                val dt = if (last == 0L) 0f else ((now - last) / 1e9f).coerceIn(0f, 0.033f)
                last = now
                stage.step(dt, art)
            }
        }
    }
    LaunchedEffect(stage.mode) {
        if (stage.mode != Mode.OVER) {
            stage.carded = false
            return@LaunchedEffect
        }
        newBest = stage.score > best && stage.egg.wall.size > 5
        if (stage.score > best) {
            best = stage.score
            prefs.edit().putInt(EggSounds.BEST, best).apply()
        }
        if (!stage.egg.calm) delay(700)
        stage.carded = true
    }

    val direction = if (I18n.lang.rtl) LayoutDirection.Rtl else LayoutDirection.Ltr
    CompositionLocalProvider(LocalLayoutDirection provides direction) {
        BoxWithConstraints(Modifier.fillMaxSize().testTag(Tags.EGG).semantics { paneTitle = t("טשטש!") }) {
            val width = maxWidth
            val height = maxHeight
            val field = t("שדה המשחק. מחליקים עם האצבע על הפרצופים.")
            Canvas(
                Modifier
                    .fillMaxSize()
                    .onSizeChanged { stage.resize(it.width / density, it.height / density) }
                    // In a round a stroke from the edge is the game's, as far as Android allows (Back still pauses).
                    .then(if (stage.mode == Mode.PLAY || stage.ending) Modifier.systemGestureExclusion() else Modifier)
                    .semantics { contentDescription = field }
                    .pointerInput(stage, art) {
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            down.consume()
                            var x = down.position.x / density
                            var y = down.position.y / density
                            fun move(px: Float, py: Float) {
                                val nx = px / density
                                val ny = py / density
                                val dx = nx - x
                                val dy = ny - y
                                if (dx * dx + dy * dy < 9f) return
                                stage.swipe(x, y, nx, ny, art)
                                x = nx
                                y = ny
                            }
                            while (true) {
                                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
                                for (h in change.historical) move(h.position.x, h.position.y)
                                if (!change.pressed) break
                                move(change.position.x, change.position.y)
                                change.consume()
                            }
                        }
                    },
            ) {
                stage.frame // drawn again for each new frame
                drawIntoCanvas {
                    val canvas = it.nativeCanvas
                    canvas.save()
                    canvas.scale(density, density)
                    stage.draw(canvas, art, page?.asAndroidBitmap(), light, soft)
                    canvas.restore()
                }
            }

            val panel = stage.mode == Mode.START || stage.mode == Mode.PAUSE || stage.carded
            if (panel) {
                val shown by animateFloatAsState(if (stage.mode != Mode.START || stage.opened) 1f else 0f, tween(350), label = "panel")
                Column(
                    Modifier
                        .fillMaxSize()
                        .alpha(shown)
                        .background(Brush.verticalGradient(0.2f to Color.Transparent, 0.6f to Ink.copy(alpha = 0.78f)))
                        .windowInsetsPadding(WindowInsets.safeDrawing)
                        .padding(horizontal = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Bottom,
                ) {
                    Column(
                        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(top = 72.dp, bottom = height * 0.07f),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        when (stage.mode) {
                            Mode.START -> {
                                Title(t("טשטש!"), maxOf(48.dp, minOf(width * 0.21f, height * 0.15f, 112.dp)))
                                Words(t("החלק עם האצבע על הפרצופים לפני שהם בורחים."))
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Animal(art, 0)
                                    Animal(art, 1)
                                    Text(t("באלה לא נוגעים"), color = Fg, style = AppType.Heading)
                                }
                                Go(t("שחק"), Tags.EGG_PLAY) { if (art != null) stage.begin() }
                                Best(best)
                            }
                            Mode.OVER -> {
                                val n = stage.egg.wall.size
                                Title(if (newBest) t("שיא חדש!") else t("נחשפת!"), maxOf(36.dp, minOf(width * 0.13f, height * 0.1f, 68.dp)))
                                val sum = if (n == 0) t("לא טשטשת אף פרצוף.") else tn(n, "טשטשת פרצוף אחד.", "טשטשת %d פרצופים.")
                                Words(if (stage.score > n) sum + " " + tc(stage.score, "עם הבונוס: %d נקודות.") else sum)
                                if (art != null) Wall(art, stage.egg.wall.takeLast(12))
                                Go(t("עוד סיבוב"), Tags.EGG_AGAIN) { stage.begin() }
                                Best(best)
                            }
                            else -> {
                                Title(t("הפסקה"), maxOf(36.dp, minOf(width * 0.13f, height * 0.1f, 68.dp)))
                                Go(t("המשך"), Tags.EGG_RESUME) { stage.resume() }
                            }
                        }
                    }
                }
            }

            // The top bar: the score and the lives during a round; the X is always there.
            val playing = stage.mode == Mode.PLAY || stage.mode == Mode.PAUSE || stage.ending
            Row(
                Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = maxOf(16.dp, width * 0.05f), vertical = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (playing) {
                    val px = with(LocalDensity.current) { 52.dp.toSp() }
                    Text(
                        stage.score.toString(),
                        color = Fg,
                        style = AppType.Display.tnum().copy(fontSize = px, lineHeight = px, fontWeight = FontWeight.ExtraBold, shadow = Shadow(Ink.copy(alpha = 0.55f), androidx.compose.ui.geometry.Offset(0f, 3f * density), 1f)),
                        modifier = Modifier.testTag(Tags.EGG_SCORE),
                    )
                }
                Spacer(Modifier.weight(1f))
                if (playing) {
                    val livesText = t("חיים: %d").format(maxOf(0, stage.lives))
                    Row(Modifier.semantics { contentDescription = livesText }, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        LIFE_FACES.forEachIndexed { i, face ->
                            val out = i < EggRules.LIVES - stage.lives
                            Box(Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)).background(if (out) Coral else Ink.copy(alpha = 0.5f))) {
                                if (art != null) Face(art, face, blurred = !out, Modifier.fillMaxSize())
                            }
                        }
                    }
                    val sound = t("צליל")
                    Square(Modifier.semantics { contentDescription = sound }, onClick = {
                        muted = !muted
                        sounds?.muted = muted
                    }) { Speaker(muted) }
                }
                val close = t("סגור")
                Square(Modifier.testTag(Tags.EGG_CLOSE), onClick = onClose) { Icon(Icons.Filled.Close, close, tint = Fg) }
            }
        }
    }
}

/** The round is over and its end card is not up yet. */
private val EggStage.ending get() = mode == Mode.OVER && !carded

/** The faces that stand for the three lives. */
private val LIFE_FACES = intArrayOf(3, 1, 6)

@Composable
private fun Square(modifier: Modifier, onClick: () -> Unit, content: @Composable () -> Unit) {
    Box(
        Modifier.size(48.dp).clip(RoundedCornerShape(10.dp)).background(Ink.copy(alpha = 0.5f)).clickable(onClick = onClick).then(modifier),
        Alignment.Center,
    ) { content() }
}

@Composable
private fun Speaker(muted: Boolean) {
    Canvas(Modifier.size(24.dp)) {
        scale(size.width / 24f, pivot = androidx.compose.ui.geometry.Offset.Zero) {
            val body = Path().apply {
                moveTo(4f, 9.5f)
                lineTo(4f, 14.5f)
                lineTo(7.5f, 14.5f)
                lineTo(12f, 18.5f)
                lineTo(12f, 5.5f)
                lineTo(7.5f, 9.5f)
                close()
            }
            drawPath(body, Fg)
            val line = Stroke(2f, cap = StrokeCap.Round)
            val marks = Path().apply {
                if (muted) {
                    moveTo(16f, 9.5f)
                    lineTo(21f, 14.5f)
                    moveTo(21f, 9.5f)
                    lineTo(16f, 14.5f)
                } else {
                    moveTo(15.5f, 9f)
                    quadraticTo(18f, 12f, 15.5f, 15f)
                    moveTo(18f, 6.5f)
                    quadraticTo(23f, 12f, 18f, 17.5f)
                }
            }
            drawPath(marks, Fg, style = line)
        }
    }
}

@Composable
private fun Title(text: String, height: Dp) {
    val density = LocalDensity.current
    val size = with(density) { height.toSp() }
    Text(
        text,
        color = Fg,
        textAlign = TextAlign.Center,
        style = AppType.Display.copy(
            fontSize = size,
            lineHeight = size,
            fontWeight = FontWeight.Black,
            shadow = Shadow(Ink.copy(alpha = 0.5f), androidx.compose.ui.geometry.Offset(0f, 5f * density.density), 1f),
        ),
    )
}

@Composable
private fun Words(text: String) {
    Text(text, color = Fg, textAlign = TextAlign.Center, style = TextStyle(fontFamily = AppType.Heading.fontFamily, fontSize = AppType.Title.fontSize * 0.9f, lineHeight = AppType.Title.lineHeight), modifier = Modifier.widthIn(max = 396.dp))
}

@Composable
private fun Best(best: Int) {
    Text(if (best > 0) t("השיא שלך: %d").format(best) else "", color = Color(0xFFC9CCE6), style = AppType.Heading)
}

@Composable
private fun Go(text: String, tag: String, onClick: () -> Unit) {
    Box(
        Modifier.padding(top = 6.dp).widthIn(max = 320.dp).fillMaxWidth().heightIn(min = 60.dp)
            .clip(RoundedCornerShape(14.dp)).background(Coral).clickable(onClick = onClick).testTag(tag),
        Alignment.Center,
    ) {
        Text(text, color = Color(0xFF2A0711), style = AppType.Title.copy(fontWeight = FontWeight.ExtraBold))
    }
}

@Composable
private fun Face(art: EggArt, face: Int, blurred: Boolean, modifier: Modifier) {
    val picture = remember(art, face, blurred) { (if (blurred) art.mosaics[face] else art.faces).asImageBitmap() }
    Canvas(modifier) {
        val to = IntSize(size.width.toInt(), size.height.toInt())
        if (blurred) {
            drawImage(picture, dstSize = to, filterQuality = androidx.compose.ui.graphics.FilterQuality.None)
        } else {
            val cell = EggArt.CELL
            drawImage(picture, IntOffset((face % 5) * cell, (face / 5) * cell), IntSize(cell, cell), dstSize = to)
        }
    }
}

@Composable
private fun Animal(art: EggArt?, which: Int) {
    Box(Modifier.size(46.dp)) {
        if (art != null) {
            val picture = remember(art) { art.animals.asImageBitmap() }
            Canvas(Modifier.fillMaxSize()) {
                val cell = EggArt.CELL
                drawImage(picture, IntOffset(which * cell, 0), IntSize(cell, cell), dstSize = IntSize(size.width.toInt(), size.height.toInt()))
            }
        }
    }
}

/** The round's blurred faces, up to twelve. */
@Composable
private fun Wall(art: EggArt, faces: List<Int>) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        faces.chunked(6).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { Face(art, it, blurred = true, Modifier.width(44.dp).size(44.dp)) }
            }
        }
    }
}
