package com.elad.faceblur.ui.egg

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The hidden game's rules, seeded (the web's twin is web/tests/egg.cjs). */
class EggLogicTest {
    private val dt = 1f / 60

    private fun game(calm: Boolean = false, seed: Int = 7) = Egg(seeded(seed), calm).apply {
        resize(390f, 800f)
        begin()
    }

    /** One thing on an otherwise quiet field, standing at a place. */
    private fun Egg.put(kind: Kind, x: Float = 195f, y: Float = 400f): Thing {
        next = 1e9f
        return launch(kind, 2).also {
            it.x = x
            it.y = y
            it.vx = 0f
            it.vy = 0f
        }
    }

    private fun Egg.run(seconds: Float): List<Ev> {
        val out = ArrayList<Ev>()
        var t = 0f
        while (t < seconds) {
            out.addAll(step(dt))
            t += dt
        }
        return out
    }

    private fun Egg.drop() = put(Kind.FACE, 195f, 900f).also { it.vy = 10f }

    @Test fun aMissedFaceCostsALifeAndTheThirdEndsTheRound() {
        val g = game()
        for (i in 0 until 3) {
            g.drop()
            assertTrue(g.step(dt).any { it is Ev.Miss })
            assertEquals(2 - i, g.lives)
            assertEquals(if (i == 2) Mode.OVER else Mode.PLAY, g.mode)
        }
        g.drop()
        g.step(dt)
        assertEquals(0, g.lives)
    }

    @Test fun aTouchedDogOrCatCostsALifeOnceAndAFallingOneCostsNothing() {
        val g = game()
        g.put(Kind.DOG, 195f, 900f).vy = 10f
        g.step(dt)
        assertEquals(3, g.lives)
        for (kind in listOf(Kind.DOG, Kind.CAT)) {
            val before = g.lives
            g.put(kind)
            assertEquals(1, g.swipe(100f, 400f, 300f, 400f).count { it is Ev.Animal })
            g.swipe(300f, 400f, 100f, 400f)
            assertEquals(before - 1, g.lives)
            assertEquals(0, g.score)
            g.things.clear()
        }
    }

    @Test fun aFastFingersWholeSegmentHits() {
        val g = game()
        g.put(Kind.FACE)
        g.swipe(-500f, 400f, 900f, 400f)
        assertEquals(1, g.score)
        assertEquals(listOf(2), g.wall)
        g.put(Kind.FACE)
        g.swipe(0f, 400f - g.r - 2, 390f, 400f - g.r - 2)
        assertEquals(1, g.score)
        val dog = g.put(Kind.DOG)
        g.things.retainAll { it === dog }
        g.swipe(0f, 400f - g.r * 0.8f, 390f, 400f - g.r * 0.8f)
        assertEquals("an animal has the smaller reach", 3, g.lives)
    }

    @Test fun threeInOneStrokeEarnABonus() {
        val g = game()
        for (x in listOf(80f, 195f, 300f)) g.put(Kind.FACE, x)
        g.swipe(0f, 400f, 390f, 400f)
        assertEquals(3, g.score)
        assertTrue(g.run(0.6f).any { it is Ev.Combo && it.n == 3 })
        assertEquals(6, g.score)
        g.things.clear()
        for (x in listOf(80f, 300f)) g.put(Kind.FACE, x)
        g.swipe(0f, 400f, 390f, 400f)
        g.run(0.6f)
        assertEquals("no bonus for two", 8, g.score)
    }

    @Test fun theMagicCubeBlursEveryFaceAndNoAnimal() {
        val g = game()
        g.put(Kind.FACE, 60f, 100f)
        g.put(Kind.FACE, 330f, 700f)
        val dog = g.put(Kind.DOG, 60f, 700f)
        g.put(Kind.MAGIC)
        assertTrue(g.swipe(150f, 400f, 240f, 400f).any { it is Ev.Magic })
        assertEquals(2, g.score)
        assertEquals(3, g.lives)
        assertFalse(dog.done)
    }

    @Test fun itGetsHarder() {
        assertEquals(1, EggRules.waveMax(0f))
        assertEquals(3, EggRules.waveMax(20f))
        assertEquals(4, EggRules.waveMax(500f))
        assertEquals(0.1f, EggRules.animalChance(0f), 1e-6f)
        assertEquals(0.24f, EggRules.animalChance(1000f), 1e-6f)
        assertTrue(EggRules.waveGap(0f, 1) > EggRules.waveGap(30f, 1))
        assertEquals(0.76f, EggRules.waveGap(500f, 1), 1e-6f)
        assertEquals(38f, EggRules.radius(100f, 100f), 0f)
        assertEquals(72f, EggRules.radius(2000f, 2000f), 0f)
        // The first three waves are one face each.
        val g = game()
        val first = ArrayList<Thing>()
        while (g.waves < 3) {
            val n = g.things.size
            val w = g.waves
            g.step(dt)
            if (g.waves > w) first.addAll(g.things.drop(n))
        }
        assertEquals(listOf(Kind.FACE, Kind.FACE, Kind.FACE), first.map { it.kind })
        val a = game(seed = 3)
        val b = game(seed = 3)
        a.run(8f)
        b.run(8f)
        assertEquals(a.things.map { Triple(it.kind, it.x, it.y) }, b.things.map { Triple(it.kind, it.x, it.y) })
    }

    /** The same numbers as in web/tests/egg.cjs. */
    @Test fun theWavesAreAsBigAsOnTheWeb() {
        val g = game(seed = 5)
        val sizes = StringBuilder()
        repeat(60) {
            g.next = 0f
            g.step(0.25f)
            sizes.append(g.things.size)
            g.things.clear()
        }
        assertEquals("111112111221122221222212121221211132132212231111211212231333", sizes.toString())
    }

    @Test fun behindTheStartCardOnlyFacesFlyAndNothingIsLost() {
        val g = Egg(seeded(1))
        g.resize(390f, 800f)
        assertTrue(g.run(6f).isEmpty())
        assertTrue(g.things.isNotEmpty() && g.things.all { it.kind == Kind.FACE })
        assertEquals(3, g.lives)
    }

    @Test fun neverMoreThanThreeFlashesInASecond() {
        val g = game()
        val flashes = ArrayList<Float>()
        var time = 0f
        repeat(600) {
            if (g.mode != Mode.PLAY) g.begin()
            g.drop()
            val was = g.flash
            time += dt
            g.step(dt)
            if (g.flash > was) flashes.add(time)
        }
        assertTrue(flashes.size > 5)
        for (t in flashes) assertTrue(flashes.count { it >= t && it < t + 1 } <= 3)
    }

    @Test fun lessMotionMeansNoFlashAndNoShake() {
        val g = game(calm = true)
        g.drop()
        g.step(dt)
        assertEquals(2, g.lives)
        assertEquals(0f, g.flash, 0f)
        assertEquals(0f, g.shake, 0f)
    }

    @Test fun pausedNothingMovesOrHits() {
        val g = game()
        val o = g.put(Kind.FACE)
        o.vy = 100f
        g.pause()
        g.run(1f)
        assertEquals(400f, o.y, 0f)
        g.swipe(0f, 400f, 390f, 400f)
        assertEquals(0, g.score)
        g.resume()
        g.run(0.1f)
        assertTrue(o.y > 400f)
    }

    @Test fun aNewSizePausesAndLosesNothing() {
        for ((w, h) in listOf(800f to 390f, 390f to 1600f, 300f to 500f)) {
            val g = game()
            val up = g.put(Kind.FACE, 100f, 200f)
            val low = g.put(Kind.FACE, 300f, 800f + g.r)
            low.vy = 10f
            g.resize(w, h)
            assertEquals(Mode.PAUSE, g.mode)
            assertEquals(100f * w / 390f, up.x, 0.01f)
            assertEquals(200f * h / 800f, up.y, 0.01f)
            assertEquals(g.r, up.r, 0f)
            assertTrue(low.y > h && low.y < h + low.r * 1.3f)
            g.resume()
            up.vy = 0f
            assertTrue(g.step(1f / 600).isEmpty())
            assertEquals(3, g.lives)
            assertEquals(2, g.things.size)
        }
        val same = game()
        same.resize(390f, 800f)
        assertEquals(Mode.PLAY, same.mode)
    }

    @Test fun aSourceThatReturnsItsLargestValueStaysInRange() {
        val g = Egg({ 1f })
        g.resize(390f, 800f)
        g.begin()
        var t = 0f
        while (t < 20f && g.mode == Mode.PLAY) {
            g.step(dt)
            t += dt
        }
        assertTrue(g.waves > 3)
        val start = Egg({ 1f })
        start.resize(390f, 800f)
        start.run(2f)
        assertTrue(start.things.isNotEmpty() && start.things.all { it.face == EggRules.FACES - 1 })
    }

    @Test fun fiveTapsWithinFourSecondsOpenIt() {
        val taps = TapCounter()
        assertEquals(listOf(0, 1, 2, 3), listOf(0L, 300, 600, 900).map { taps.tap(it).also { (_, open) -> assertFalse(open) }.first })
        assertEquals(4 to true, taps.tap(1200))
        assertEquals(0 to false, taps.tap(1300))
        val slow = TapCounter()
        for (i in 0L until 12) assertFalse(slow.tap(i * 1100).second)
    }

    @Test fun theSeededSourceStaysInRange() {
        val r = seeded(12)
        repeat(10000) { r().let { v -> assertTrue(v >= 0f && v < 1f) } }
    }
}
