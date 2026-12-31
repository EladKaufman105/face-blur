package com.elad.faceblur.ui.egg

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color

/** The faces (a 5x4 sheet of 360 px cells), the dog, the cat and the magic cube (3x1), and each face's mosaic. */
internal class EggArt(val faces: Bitmap, val animals: Bitmap, val mosaics: List<Bitmap>, val colours: List<IntArray>) {
    companion object {
        const val CELL = 360
        private const val N = 10

        fun load(context: Context): EggArt {
            val options = BitmapFactory.Options().apply { inScaled = false }
            fun decode(path: String) = context.assets.open(path).use { BitmapFactory.decodeStream(it, null, options)!! }
            val faces = decode("game/faces.webp")
            val mosaics = ArrayList<Bitmap>(EggRules.FACES)
            val colours = ArrayList<IntArray>(EggRules.FACES)
            val cell = IntArray(CELL * CELL)
            for (i in 0 until EggRules.FACES) {
                faces.getPixels(cell, 0, CELL, (i % 5) * CELL, (i / 5) * CELL, CELL, CELL)
                val blocks = mosaic(cell, CELL, N)
                mosaics.add(Bitmap.createBitmap(blocks, N, N, Bitmap.Config.ARGB_8888))
                colours.add(blocks.filter { Color.alpha(it) > 0 }.toIntArray())
            }
            return EggArt(faces, decode("game/animals.webp"), mosaics, colours)
        }

        /** The mosaic: each of [n] x [n] blocks is its pixels' average; a block mostly empty stays empty, the rest are solid. */
        fun mosaic(pixels: IntArray, size: Int, n: Int): IntArray {
            val block = size / n
            return IntArray(n * n) { k ->
                var a = 0L
                var r = 0L
                var g = 0L
                var b = 0L
                for (y in (k / n) * block until (k / n + 1) * block) for (x in (k % n) * block until (k % n + 1) * block) {
                    val p = pixels[y * size + x]
                    val pa = Color.alpha(p)
                    a += pa
                    r += Color.red(p).toLong() * pa
                    g += Color.green(p).toLong() * pa
                    b += Color.blue(p).toLong() * pa
                }
                if (a <= 95L * block * block) 0 else Color.rgb((r / a).toInt(), (g / a).toInt(), (b / a).toInt())
            }
        }
    }
}

/** The approved look of the blurred page in the dark theme: its colour times this, then its brightness times that. */
internal const val PAGE_COLOUR = 1.4f
internal const val PAGE_BRIGHTNESS = 1.9f

private fun lifted(p: Int): Int {
    val r = Color.red(p)
    val g = Color.green(p)
    val b = Color.blue(p)
    val grey = 0.299f * r + 0.587f * g + 0.114f * b
    fun one(c: Int) = ((grey + (c - grey) * PAGE_COLOUR).coerceIn(0f, 255f) * PAGE_BRIGHTNESS).coerceAtMost(255f).toInt()
    return Color.rgb(one(r), one(g), one(b))
}

/**
 * The page behind the game, blurred once: shrunk, then three box passes each way, and in the dark theme ([lift]) made
 * brighter. Drawn back enlarged and filtered.
 */
internal fun blurredPage(page: Bitmap, lift: Boolean): Bitmap {
    val soft = if (page.config == Bitmap.Config.HARDWARE) page.copy(Bitmap.Config.ARGB_8888, false) else page
    val w = (soft.width / 8).coerceAtLeast(1)
    val h = (soft.height / 8).coerceAtLeast(1)
    val small = Bitmap.createScaledBitmap(soft, w, h, true)
    var from = IntArray(w * h)
    var to = IntArray(w * h)
    small.getPixels(from, 0, w, 0, 0, w, h)
    repeat(3) {
        box(from, to, w, h, 1, w)
        box(to, from, h, w, w, 1)
    }
    if (lift) for (i in from.indices) from[i] = lifted(from[i])
    return Bitmap.createBitmap(from, w, h, Bitmap.Config.ARGB_8888)
}

/** One box pass of radius 2 along [lines] lines of [length] pixels, [step] apart, the lines [stride] apart. Opaque. */
private fun box(src: IntArray, dst: IntArray, length: Int, lines: Int, step: Int, stride: Int) {
    for (line in 0 until lines) for (i in 0 until length) {
        var r = 0
        var g = 0
        var b = 0
        for (d in -2..2) {
            val p = src[line * stride + (i + d).coerceIn(0, length - 1) * step]
            r += Color.red(p)
            g += Color.green(p)
            b += Color.blue(p)
        }
        dst[line * stride + i * step] = Color.rgb(r / 5, g / 5, b / 5)
    }
}
