package com.elad.faceblur.subs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TierDefaultTest {
    private val gb = 1024L * 1024 * 1024
    private val he = SpeechModel.HEBREW
    private val std = SpeechVariant.HE_STANDARD
    private val acc = SpeechVariant.HE_ACCURATE

    private fun pick(ram: Long, installed: Set<SpeechVariant>, user: SpeechTier? = null, offered: List<SpeechVariant> = listOf(std, acc)) =
        TierDefault.pick(he, user, ram, offered) { it in installed }

    @Test
    fun withEnoughRamAndAccurateInstalledItIsTheDefault() {
        for (installed in listOf(setOf(acc), setOf(std, acc))) {
            val p = pick(8 * gb, installed)
            assertEquals(acc, p.variant)
            assertNull(p.offerFaster)
        }
    }

    @Test
    fun withEnoughRamAndOnlyStandardInstalledItRunsOnStandardAndOffersAccurate() {
        val p = pick(8 * gb, setOf(std))
        assertEquals(std, p.variant)
        assertEquals(acc, p.offerFaster)
    }

    @Test
    fun withEnoughRamAndNothingInstalledTheDefaultIsAccurateToDownload() {
        val p = pick(8 * gb, emptySet())
        assertEquals(acc, p.variant)
        assertNull(p.offerFaster)
    }

    @Test
    fun underSixGbStandardStaysTheDefaultAndNothingIsOffered() {
        for (ram in listOf(4 * gb, 6 * gb - 1)) {
            for (installed in listOf(emptySet(), setOf(std), setOf(std, acc))) {
                val p = pick(ram, installed)
                assertEquals(std, p.variant)
                assertNull(p.offerFaster)
            }
        }
        assertEquals(acc, pick(6 * gb, setOf(acc)).variant)
    }

    @Test
    fun aTierTheUserPickedIsKept() {
        // Standard picked on a big phone with Accurate installed: Standard, no offer.
        val a = pick(8 * gb, setOf(std, acc), user = SpeechTier.STANDARD)
        assertEquals(std, a.variant)
        assertNull(a.offerFaster)
        // Accurate picked and not installed: it stays picked (its download card shows), even with Standard installed.
        val b = pick(8 * gb, setOf(std), user = SpeechTier.ACCURATE)
        assertEquals(acc, b.variant)
        assertNull(b.offerFaster)
        // Accurate picked on a phone under 6 GB that can still hold it (5.5 GB or more): kept.
        assertEquals(acc, pick(5632L * 1024 * 1024, setOf(acc), user = SpeechTier.ACCURATE).variant)
    }

    @Test
    fun aPickThatThePhoneCannotHoldFallsBackToStandard() {
        assertEquals(std, pick(4 * gb, setOf(std), user = SpeechTier.ACCURATE, offered = listOf(std)).variant)
        // Accurate is the default but not offered (not enough room to store it): Standard, nothing to offer.
        val p = pick(8 * gb, setOf(std), offered = listOf(std))
        assertEquals(std, p.variant)
        assertNull(p.offerFaster)
    }

    @Test
    fun theMultilingualModelKeepsStandardAsTheDefault() {
        val p = TierDefault.pick(SpeechModel.MULTILINGUAL, null, 12 * gb, SpeechVariant.entries.toList()) { true }
        assertEquals(SpeechVariant.ANY_STANDARD, p.variant)
    }

    @Test
    fun aBatchUsesTheDefaultOnlyWhenItIsInstalled() {
        assertEquals(acc, TierDefault.forBatch(he, null, 8 * gb) { it == acc || it == std })
        assertEquals(std, TierDefault.forBatch(he, null, 8 * gb) { it == std })
        assertEquals(std, TierDefault.forBatch(he, null, 8 * gb) { false })
        assertEquals(std, TierDefault.forBatch(he, null, 4 * gb) { true })
        assertEquals(std, TierDefault.forBatch(he, SpeechTier.STANDARD, 8 * gb) { true })
        assertEquals(acc, TierDefault.forBatch(he, SpeechTier.ACCURATE, 4 * gb) { true })
    }
}
