package com.elad.faceblur.ui.egg

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.random.Random

/*
 * The hidden game's rules (Settings, five taps on the version): spawn, physics, difficulty, hit test, combo, lives, score.
 * Pure: no Android, no sound, no drawing. The web app's copy is web/src/lib/egg.ts (and egg-taps.ts), with the same constants:
 * change both together. Units are dp (CSS px on the web), seconds.
 */

internal object EggRules {
    const val FACES = 20
    const val LIVES = 3

    /** Taps on the version that open the game, all within [TAP_WINDOW] ms. */
    const val TAPS = 5
    const val TAP_WINDOW = 4000L

    /** The least time between white flashes: at most three in a second (photosensitivity). */
    const val FLASH_GAP = 0.4f
    const val FLASH = 0.75f
    const val FLASH_FADE = 3.2f
    const val SHAKE = 0.35f
    const val COMBO_TIME = 0.4f
    const val COMBO_MIN = 3

    /** The attract mode's pause between faces behind the start card. */
    const val IDLE_GAP = 0.75f
    const val MAGIC_ABOVE = 0.972f

    fun radius(w: Float, h: Float) = max(38f, min(72f, min(w, h) * 0.142f))
    fun gravity(h: Float) = h * 1.25f
    fun startsEasy(wave: Int) = wave <= 3

    /** The curve of a wave's size: it throws up to this many things, or one more while the curve is between two whole numbers. */
    fun waveMax(clock: Float) = min(4, (1.6f + clock / 13f).toInt())

    /** The chance that a thing is a dog or a cat. */
    fun animalChance(clock: Float) = min(0.24f, 0.1f + clock / 500f)
    fun waveGap(clock: Float, n: Int) = max(0.62f, 1.45f - clock * 0.011f) + n * 0.14f
}

/** A small seeded random source (mulberry32): the tests replay a round. */
internal fun seeded(seed: Int): () -> Float {
    var a = seed
    return {
        a += 0x6d2b79f5
        var t = (a xor (a ushr 15)) * (a or 1)
        t = t xor (t + (t xor (t ushr 7)) * (t or 61))
        // The top 24 bits: a Float below 1.
        ((t xor (t ushr 14)) ushr 8) / 16777216f
    }
}

internal enum class Kind { FACE, DOG, CAT, MAGIC }
internal enum class Mode { START, PLAY, OVER, PAUSE }

internal class Thing(
    val kind: Kind,
    /** Which of the faces (a face only). */
    val face: Int,
    var x: Float, var y: Float, var vx: Float, var vy: Float, var r: Float, var a: Float, val va: Float,
) {
    /** Blurred, or touched: a second stroke does nothing. */
    var done = false
    var gone = false
    var pop = 0f
}

internal sealed interface Ev {
    data class Hide(val x: Float, val y: Float, val r: Float, val face: Int, val streak: Int) : Ev
    data class Animal(val kind: Kind, val x: Float) : Ev
    data class Magic(val x: Float, val y: Float) : Ev
    data class Miss(val x: Float) : Ev
    data class Combo(val n: Int) : Ev
    data object Over : Ev
}

/** Whether the finger's segment a-b crosses the thing: the whole segment, so a fast finger hits too. */
internal fun crosses(ax: Float, ay: Float, bx: Float, by: Float, o: Thing): Boolean {
    val dx = bx - ax
    val dy = by - ay
    val l = dx * dx + dy * dy
    val u = if (l > 0f) (((o.x - ax) * dx + (o.y - ay) * dy) / l).coerceIn(0f, 1f) else 0f
    return hypot(ax + dx * u - o.x, ay + dy * u - o.y) < o.r * (if (o.kind == Kind.FACE) 1f else 0.72f)
}

/** The version row's taps: [tap] says which note to play (0 to 4) and whether this tap opens the game. */
internal class TapCounter {
    private val times = ArrayList<Long>()

    fun tap(now: Long): Pair<Int, Boolean> {
        times.removeAll { now - it >= EggRules.TAP_WINDOW }
        times.add(now)
        val note = times.size - 1
        val open = times.size >= EggRules.TAPS
        if (open) times.clear()
        return note to open
    }
}

internal class Egg(private val rand: () -> Float = { Random.nextFloat() }, val calm: Boolean = false) {
    var w = 360f
        private set
    var h = 640f
        private set
    var r = 51f
        private set
    var mode = Mode.START
        private set
    val things = ArrayList<Thing>()

    /** The faces blurred this round, in order. */
    val wall = ArrayList<Int>()
    var score = 0
        private set
    var lives = EggRules.LIVES
        private set
    var clock = 0f
        private set
    var next = 0f
    var waves = 0
        private set
    var combo = 0
        private set
    var comboT = 0f
        private set
    var flash = 0f
        private set
    var shake = 0f
        private set
    var stop = 0f
        private set

    /** How far the page behind has blurred (0 to 1); the first faces come when it has. */
    var open = if (calm) 1f else -0.35f
        private set
    private var time = 0f
    private var flashAt = -EggRules.FLASH_GAP

    /** The events of the last [step] or [swipe]: one list, cleared by each call. */
    private val out = ArrayList<Ev>()

    private var sized = false

    /**
     * The field's size. A change (a rotation, a resized window) pauses a round, and what is in the air keeps its place and its
     * path in proportion, so no face is lost to it.
     */
    fun resize(width: Float, height: Float) {
        val radius = EggRules.radius(width, height)
        if (sized && (abs(width - w) >= 1f || abs(height - h) >= 1f)) {
            val kx = width / w
            val ky = height / h
            for (i in things.indices) {
                val o = things[i]
                o.x *= kx
                o.vx *= kx
                // Below the bottom edge: as far below it, in radii.
                o.y = if (o.y <= h) o.y * ky else height + (o.y - h) * radius / o.r
                o.vy *= ky
                o.r = radius
            }
            pause()
        }
        sized = true
        w = width
        h = height
        r = radius
    }

    private fun rnd(a: Float, b: Float) = a + rand() * (b - a)
    private fun face() = (rand() * EggRules.FACES).toInt().coerceAtMost(EggRules.FACES - 1)

    fun launch(kind: Kind, face: Int = 0): Thing {
        val g = EggRules.gravity(h)
        val up = h * rnd(0.55f, 0.8f)
        val vy = -sqrt(2 * g * up)
        val air = 2 * -vy / g
        val to = rnd(w * 0.2f, w * 0.8f)
        val x = rnd(r, w - r)
        val o = Thing(kind, face, x, h + r, (to - x) / air, vy, r, rnd(-0.4f, 0.4f), rnd(-1.6f, 1.6f))
        things.add(o)
        return o
    }

    private fun wave() {
        waves++
        val t = clock
        val easy = EggRules.startsEasy(waves)
        val n = if (easy) 1 else 1 + (rand() * min(4f, 1.6f + t / 13f)).toInt().coerceAtMost(3)
        repeat(n) {
            val p = rand()
            val bad = if (easy) 0f else EggRules.animalChance(t)
            when {
                p < bad -> launch(if (rand() < 0.5f) Kind.DOG else Kind.CAT)
                p > EggRules.MAGIC_ABOVE && !easy -> launch(Kind.MAGIC)
                else -> launch(Kind.FACE, face())
            }
        }
        next = EggRules.waveGap(t, n)
    }

    fun begin() {
        things.clear()
        wall.clear()
        score = 0
        lives = EggRules.LIVES
        clock = 0f
        next = 0.4f
        waves = 0
        combo = 0
        comboT = 0f
        flash = 0f
        shake = 0f
        stop = 0f
        mode = Mode.PLAY
    }

    fun pause() {
        if (mode == Mode.PLAY) mode = Mode.PAUSE
    }

    fun resume() {
        if (mode == Mode.PAUSE) mode = Mode.PLAY
    }

    private fun endCombo() {
        if (combo >= EggRules.COMBO_MIN) {
            score += combo
            out.add(Ev.Combo(combo))
        }
        combo = 0
    }

    private fun lose() {
        lives--
        shake = if (calm) 0f else EggRules.SHAKE
        if (lives > 0) return
        endCombo()
        mode = Mode.OVER
        out.add(Ev.Over)
    }

    private fun hide(o: Thing) {
        o.done = true
        o.pop = 0.16f
        score++
        wall.add(o.face)
        combo++
        comboT = EggRules.COMBO_TIME
        stop = if (calm) 0f else 0.035f
        out.add(Ev.Hide(o.x, o.y, o.r, o.face, combo - 1))
    }

    private fun hit(o: Thing) {
        if (o.done) return
        when (o.kind) {
            Kind.FACE -> hide(o)
            Kind.MAGIC -> {
                o.done = true
                o.gone = true
                out.add(Ev.Magic(o.x, o.y))
                for (i in things.indices) things[i].let { if (!it.done && it.kind == Kind.FACE) hide(it) }
            }
            // A dog or a cat: it flies off, and a life with it.
            else -> {
                o.done = true
                o.vy = -h * (if (o.kind == Kind.DOG) 0.5f else 0.55f)
                out.add(Ev.Animal(o.kind, o.x))
                lose()
            }
        }
    }

    /** A move of the finger from a to b: what the stroke crosses is blurred. Nothing outside a round. */
    fun swipe(ax: Float, ay: Float, bx: Float, by: Float): List<Ev> {
        out.clear()
        for (i in things.indices) if (mode == Mode.PLAY && crosses(ax, ay, bx, by, things[i])) hit(things[i])
        things.removeAll { it.gone }
        return out
    }

    /** One frame of [dt] seconds. */
    fun step(dt: Float): List<Ev> {
        out.clear()
        time += dt
        flash = max(0f, flash - dt * EggRules.FLASH_FADE)
        shake = max(0f, shake - dt)
        if (mode == Mode.PAUSE) return out
        if (open < 1f) open = min(1f, open + dt * 1.6f)
        if (stop > 0f) {
            stop -= dt
            return out
        }
        if (comboT > 0f) {
            comboT -= dt
            if (comboT <= 0f) endCombo()
        }
        if (mode == Mode.PLAY) {
            clock += dt
            next -= dt
            if (next <= 0f) wave()
        } else if (mode == Mode.START && open >= 1f) {
            next -= dt
            if (next <= 0f) {
                launch(Kind.FACE, face())
                next = EggRules.IDLE_GAP
            }
        }
        val g = EggRules.gravity(h)
        for (i in things.indices) {
            val o = things[i]
            o.vy += g * dt
            o.x += o.vx * dt
            o.y += o.vy * dt
            o.a += o.va * dt
            o.pop = max(0f, o.pop - dt)
            if (o.y > h + o.r * 1.3f && o.vy > 0) {
                o.gone = true
                if (mode == Mode.PLAY && !o.done && o.kind == Kind.FACE) {
                    if (!calm && time - flashAt >= EggRules.FLASH_GAP) {
                        flash = EggRules.FLASH
                        flashAt = time
                    }
                    out.add(Ev.Miss(o.x))
                    lose()
                }
            }
        }
        things.removeAll { it.gone }
        return out
    }
}
