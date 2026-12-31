package com.elad.faceblur.ui.egg

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.elad.faceblur.i18n.t
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

private const val GRID = 13f
private const val TRAIL = 260
private const val INK = 0x0B0D1C

/**
 * What is seen and heard of a round: the particles, the words, the finger's mosaic stroke and the drawing, around the rules
 * ([Egg]). Drawn in dp. Nothing is made anew for a frame: what the frame loop needs is kept here.
 */
internal class EggStage(val egg: Egg, private val random: () -> Float = { Random.nextFloat() }) {
    /** What the screen's controls show; written when it changes, so a frame alone recomposes nothing. */
    var mode by mutableStateOf(egg.mode)
        private set
    var score by mutableIntStateOf(egg.score)
        private set
    var lives by mutableIntStateOf(egg.lives)
        private set
    var opened by mutableStateOf(egg.open >= 1f)
        private set

    /** The end card is up (a moment after the last life). */
    var carded by mutableStateOf(false)

    /** Read by the canvas: a new value draws it again. */
    var frame by mutableIntStateOf(0)
        private set

    var onSound: (String) -> Unit = {}
    var onBrush: () -> Unit = {}
    var onHit: () -> Unit = {}

    private class Bit(var x: Float, var y: Float, val vx: Float, var vy: Float, val colour: Int, val s: Float, val life: Float, var t: Float = 0f)
    private class Word(val x: Float, val y: Float, val text: String, val colour: Int, val size: Float, var t: Float = 0f)

    private val bits = ArrayList<Bit>()
    private val words = ArrayList<Word>()

    // The stroke's points, oldest first, in a ring.
    private val tx = FloatArray(TRAIL)
    private val ty = FloatArray(TRAIL)
    private val tt = FloatArray(TRAIL)
    private var head = 0
    private var count = 0

    // The stroke's blocks: the strength of each cell of the screen's grid, and which cells are lit.
    private var cols = 0
    private var rows = 0
    private var cells = FloatArray(0)
    private var lit = IntArray(0)
    private var litCount = 0

    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    // (New paints filter by default since Android 10.)
    private val blockPaint = Paint().apply { isFilterBitmap = false }
    private val rect = Paint()
    private val wordFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val wordEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 6f
    }
    private val src = Rect()
    private val dst = RectF()

    fun typeface(value: Typeface) {
        wordFill.typeface = value
        wordEdge.typeface = value
    }

    fun resize(w: Float, h: Float) {
        egg.resize(w, h)
        cols = ceil(w / GRID).toInt() + 1
        rows = ceil(h / GRID).toInt() + 1
        cells = FloatArray(cols * rows)
        lit = IntArray(cols * rows)
        litCount = 0
        sync()
    }

    private fun rnd(a: Float, b: Float) = a + random() * (b - a)

    /** One of [n], also from a source that returns 1. */
    private fun index(n: Int) = (random() * n).toInt().coerceAtMost(n - 1)

    private fun say(x: Float, y: Float, text: String, colour: Int, size: Float) {
        words.add(Word(max(70f, min(egg.w - 70f, x)), max(110f, y), text, colour, size))
    }

    private fun burst(x: Float, y: Float, colours: IntArray, n: Int, speed: Float) {
        if (colours.isEmpty()) return
        repeat(n) {
            val a = rnd(0f, (2 * PI).toFloat())
            val v = rnd(0.3f, 1f) * speed
            bits.add(Bit(x, y, cos(a) * v, sin(a) * v - speed * 0.3f, colours[index(colours.size)], rnd(6f, 13f), rnd(0.4f, 0.8f)))
        }
    }

    private fun pick(vararg texts: String) = texts[index(texts.size)]

    private fun sync() {
        mode = egg.mode
        score = egg.score
        lives = egg.lives
        if (egg.open >= 1f) opened = true
    }

    private fun handle(events: List<Ev>, art: EggArt?) {
        for (i in events.indices) {
            when (val e = events[i]) {
                is Ev.Hide -> {
                    onSound("crumble_${index(4)}")
                    onSound("note_${min(e.streak, 7)}")
                    onHit()
                    art?.let { burst(e.x, e.y, it.colours[e.face], 14, egg.r * 7) }
                    say(e.x, e.y - e.r, pick(t("טשש!"), t("טושטש!"), t("פףף!")), if (e.streak > 1) AMBER else Color.WHITE, 20f + min(e.streak + 1, 6) * 3)
                }
                is Ev.Magic -> {
                    onSound("magic")
                    burst(e.x, e.y, MAGIC_COLOURS, 30, egg.r * 10)
                    say(e.x, e.y, t("טשטוש לכולם!"), CYAN, 30f)
                }
                is Ev.Animal -> {
                    val dog = e.kind == Kind.DOG
                    onSound(if (dog) "dog" else "cat")
                    say(e.x, egg.h * 0.72f, if (dog) pick(t("זה כלב!"), t("הכלב לא ביקש צנזורה")) else pick(t("זה חתול!"), t("החתול של השכונה")), PINK, 24f)
                }
                is Ev.Miss -> {
                    onSound("miss")
                    say(e.x, egg.h * 0.72f, t("צולם!"), PINK, 24f)
                }
                is Ev.Combo -> {
                    say(egg.w / 2, egg.h * 0.34f, t("%d בהחלקה אחת! +%d").format(e.n, e.n), AMBER, 32f)
                    onSound("combo_${min(e.n, 8)}")
                }
                Ev.Over -> onSound("end")
            }
        }
    }

    fun begin() {
        bits.clear()
        words.clear()
        count = 0
        egg.begin()
        sync()
    }

    fun pause() {
        egg.pause()
        sync()
    }

    fun resume() {
        egg.resume()
        sync()
    }

    /** A move of the finger, in dp. */
    fun swipe(ax: Float, ay: Float, bx: Float, by: Float, art: EggArt?) {
        val far = hypot(bx - ax, by - ay)
        val n = ceil(far / 9f).toInt()
        if (egg.mode == Mode.PLAY && far > 9f) onBrush()
        for (i in 1..n) {
            val k = (head + count) % TRAIL
            tx[k] = ax + (bx - ax) * i / n
            ty[k] = ay + (by - ay) * i / n
            tt[k] = 0f
            if (count < TRAIL) count++ else head = (head + 1) % TRAIL
        }
        handle(egg.swipe(ax, ay, bx, by), art)
        sync()
    }

    fun step(dt: Float, art: EggArt?) {
        for (i in 0 until count) tt[(head + i) % TRAIL] += dt
        while (count > 0 && tt[head] > 0.26f) {
            head = (head + 1) % TRAIL
            count--
        }
        for (i in words.indices) words[i].t += dt
        words.removeAll { it.t >= 0.9f }
        val fall = EggRules.gravity(egg.h) * 0.8f * dt
        for (i in bits.indices) {
            val b = bits[i]
            b.t += dt
            b.vy += fall
            b.x += b.vx * dt
            b.y += b.vy * dt
        }
        bits.removeAll { it.t >= it.life }
        // The faces wait for their pictures.
        if (art != null) handle(egg.step(dt), art)
        sync()
        frame++
    }

    /**
     * [canvas] is scaled so that a unit is a dp. [page] is the blurred picture of the page behind. Without one, [soft] says the
     * page itself is blurred under the canvas; else it is sharp there and a dark scrim goes over it.
     */
    fun draw(canvas: Canvas, art: EggArt?, page: Bitmap?, light: Boolean, soft: Boolean = false) {
        val w = egg.w
        val h = egg.h
        val seen = egg.open.coerceIn(0f, 1f)
        val shake = if (egg.shake > 0f) egg.shake * 26f else 0f
        canvas.save()
        if (shake > 0f) canvas.translate(rnd(-shake, shake) * 0.5f, rnd(-shake, shake) * 0.5f)
        if (page != null) {
            bitmapPaint.alpha = (seen * 255).toInt()
            // Covering the field, never stretched (the field and the picture can differ for a moment after a rotation).
            val k = max((w + 28f) / page.width, (h + 28f) / page.height)
            dst.set((w - page.width * k) / 2, (h - page.height * k) / 2, (w + page.width * k) / 2, (h + page.height * k) / 2)
            canvas.drawBitmap(page, null, dst, bitmapPaint)
            bitmapPaint.alpha = 255
        }
        // In the light theme the veil is the app's deep indigo (Night), so the game looks as it does in the dark one.
        val dim = if (page == null && !soft) (if (light) 0.94f else 0.8f) else (if (light) 0.88f else 0.12f)
        rect.color = (if (light) NIGHT else INK) and 0xFFFFFF or ((dim * seen * 255).toInt() shl 24)
        canvas.drawRect(-20f, -20f, w + 20f, h + 20f, rect)
        if (art != null) drawThings(canvas, art)
        for (i in bits.indices) {
            val b = bits[i]
            rect.color = b.colour
            rect.alpha = ((1 - b.t / b.life).coerceIn(0f, 1f) * 255).toInt()
            canvas.drawRect(b.x - b.s / 2, b.y - b.s / 2, b.x + b.s / 2, b.y + b.s / 2, rect)
        }
        drawStroke(canvas)
        for (i in words.indices) {
            val word = words[i]
            val size = word.size * (0.6f + 0.4f * min(1f, word.t / 0.09f))
            val alpha = ((0.9f - word.t) * 4).coerceIn(0f, 1f)
            wordEdge.textSize = size
            wordFill.textSize = size
            wordEdge.color = INK or ((alpha * 0.75f * 255).toInt() shl 24)
            wordFill.color = word.colour
            wordFill.alpha = (alpha * 255).toInt()
            canvas.drawText(word.text, word.x, word.y - word.t * 36, wordEdge)
            canvas.drawText(word.text, word.x, word.y - word.t * 36, wordFill)
        }
        canvas.restore()
        if (egg.flash > 0f) {
            rect.color = Color.argb((egg.flash * 255).toInt(), 255, 255, 255)
            canvas.drawRect(0f, 0f, w, h, rect)
        }
    }

    private fun drawThings(canvas: Canvas, art: EggArt) {
        val cell = EggArt.CELL
        for (i in egg.things.indices) {
            val o = egg.things[i]
            val face = o.kind == Kind.FACE
            val z = o.r * (if (face) 2.72f else 2.2f) * (1 + o.pop * 1.8f)
            canvas.save()
            canvas.translate(o.x, o.y)
            canvas.rotate(Math.toDegrees((if (o.done && face) o.a * 0.35f else o.a).toDouble()).toFloat())
            dst.set(-z / 2, -z / 2, z / 2, z / 2)
            if (face && o.done) {
                // The blocks stay blocks: stretched without filtering.
                canvas.drawBitmap(art.mosaics[o.face], null, dst, blockPaint)
            } else if (face) {
                val x = (o.face % 5) * cell
                val y = (o.face / 5) * cell
                src.set(x, y, x + cell, y + cell)
                canvas.drawBitmap(art.faces, src, dst, bitmapPaint)
            } else {
                val x = (o.kind.ordinal - 1) * cell
                src.set(x, 0, x + cell, cell)
                canvas.drawBitmap(art.animals, src, dst, bitmapPaint)
            }
            canvas.restore()
        }
    }

    /** The stroke is a mosaic too: blocks on a grid. */
    private fun drawStroke(canvas: Canvas) {
        if (cells.isEmpty()) return
        for (i in 0 until count) {
            val k = (head + i) % TRAIL
            val f = 1 - tt[k] / 0.26f
            if (f <= 0f) continue
            val reach = f * 15
            var x = -reach
            while (x <= reach) {
                var y = -reach
                while (y <= reach) {
                    if (x * x + y * y <= reach * reach + 1) {
                        val cx = floor((tx[k] + x) / GRID).toInt()
                        val cy = floor((ty[k] + y) / GRID).toInt()
                        if (cx in 0 until cols && cy in 0 until rows) {
                            val c = cy * cols + cx
                            if (cells[c] == 0f) lit[litCount++] = c
                            if (cells[c] < f) cells[c] = f
                        }
                    }
                    y += GRID
                }
                x += GRID
            }
        }
        for (i in 0 until litCount) {
            val c = lit[i]
            val x = c % cols
            val y = c / cols
            rect.color = if ((x * 7 + y * 13) % 5 == 0) CYAN else if ((x * 5 + y * 3) % 4 == 0) PALE else Color.WHITE
            rect.alpha = (cells[c] * 0.95f * 255).toInt()
            canvas.drawRect(x * GRID, y * GRID, x * GRID + GRID - 1, y * GRID + GRID - 1, rect)
            cells[c] = 0f
        }
        litCount = 0
    }

    private companion object {
        /** The app's Night (ui/Theme.kt). */
        val NIGHT = Color.rgb(0x2B, 0x1E, 0x66)
        val AMBER = Color.rgb(0xFF, 0xC5, 0x3D)
        val CYAN = Color.rgb(0x3D, 0xDC, 0xFF)
        val PINK = Color.rgb(0xFF, 0xD9, 0xE1)
        val PALE = Color.rgb(0xCF, 0xE9, 0xFF)
        val MAGIC_COLOURS = intArrayOf(CYAN, Color.rgb(0x8B, 0x6C, 0xFF), Color.WHITE)
    }
}
