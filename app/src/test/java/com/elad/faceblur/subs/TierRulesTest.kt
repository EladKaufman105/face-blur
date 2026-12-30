package com.elad.faceblur.subs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TierRulesTest {
    private val gb = 1024L * 1024 * 1024

    @Test
    fun accurateNeedsTheRamAndTheRoom() {
        val v = SpeechVariant.HE_ACCURATE
        assertFalse("3.8 GiB phone", TierRules.canHold(v, (3.8 * gb).toLong(), 10 * gb, false))
        assertTrue("5.3 GiB phone", TierRules.canHold(v, (5.3 * gb).toLong(), 10 * gb, false))
        assertTrue("8 GB phone, room", TierRules.canHold(v, 8 * gb, 10 * gb, false))
        assertFalse("no room for the download", TierRules.canHold(v, 8 * gb, 900_000_000L, false))
        assertTrue("installed: no room needed", TierRules.canHold(v, 8 * gb, 0, true))
    }

    @Test
    fun fastAndStandardOnlyNeedRoomToDownload() {
        assertTrue(TierRules.canHold(SpeechVariant.ANY_FAST, 3 * gb, 300_000_000L, false))
        assertFalse(TierRules.canHold(SpeechVariant.ANY_FAST, 3 * gb, 200_000_000L, false))
        assertTrue(TierRules.canHold(SpeechVariant.ANY_STANDARD, 3 * gb, 0, true))
    }

    @Test
    fun theEstimateUsesTheLearnedSpeedElseTheSizeFactor() {
        // 10 min of sound: a learned 0.5 against the Standard 0.6 times the Accurate factor.
        assertEquals(LongVideoPolicy.estimateSec(600, 0.5f), TierRules.estimateSec(600, 0.5f, 0.6f, SpeechVariant.HE_ACCURATE))
        assertEquals(LongVideoPolicy.estimateSec(600, 0.6f * 1.3f), TierRules.estimateSec(600, null, 0.6f, SpeechVariant.HE_ACCURATE))
        assertTrue(TierRules.estimateSec(600, null, 0.6f, SpeechVariant.ANY_FAST) < TierRules.estimateSec(600, null, 0.6f, SpeechVariant.ANY_STANDARD))
    }

    @Test
    fun everyFileNameIsFoundAgain() {
        for (v in SpeechVariant.entries) assertEquals(v, SpeechVariant.ofFile(v.fileName))
        assertEquals(SpeechVariant.HE_STANDARD, SpeechVariant.of(SpeechModel.HEBREW, SpeechTier.STANDARD))
        assertEquals(SpeechVariant.HE_FAST, SpeechVariant.of(SpeechModel.HEBREW, SpeechTier.FAST))
    }

    @Test
    fun accurateIsFasterThanStandardOnlyWithTheI8mmKernels() {
        // 33.9 s against 70.9 s on 60 s of Hebrew on an i8mm phone: about half. Without i8mm the old factor (bigger file, slower) holds.
        val std = TierRules.estimateSec(3600, null, 1.18f, SpeechVariant.HE_STANDARD, i8mm = true)
        val acc = TierRules.estimateSec(3600, null, 1.18f, SpeechVariant.HE_ACCURATE, i8mm = true)
        assertTrue(acc < std * 0.6)
        assertEquals(0.48f, TierRules.factor(SpeechVariant.HE_ACCURATE, true), 0f)
        assertEquals(1.3f, TierRules.factor(SpeechVariant.HE_ACCURATE, false), 0f)
        assertEquals(1f, TierRules.factor(SpeechVariant.HE_STANDARD, true), 0f)
        assertTrue(TierRules.estimateSec(3600, null, 1.18f, SpeechVariant.HE_ACCURATE) > std)
    }
}
