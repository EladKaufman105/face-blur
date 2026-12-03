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
        assertFalse("4 GB phone", TierRules.canHold(v, 4 * gb, 10 * gb, false))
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
        assertEquals(LongVideoPolicy.estimateSec(600, 0.6f * SpeechVariant.HE_ACCURATE.sizeFactor), TierRules.estimateSec(600, null, 0.6f, SpeechVariant.HE_ACCURATE))
        assertTrue(TierRules.estimateSec(600, null, 0.6f, SpeechVariant.ANY_FAST) < TierRules.estimateSec(600, null, 0.6f, SpeechVariant.ANY_STANDARD))
    }

    @Test
    fun everyFileNameIsFoundAgain() {
        for (v in SpeechVariant.entries) assertEquals(v, SpeechVariant.ofFile(v.fileName))
        assertEquals(SpeechVariant.HE_STANDARD, SpeechVariant.of(SpeechModel.HEBREW, SpeechTier.STANDARD))
        assertEquals(null, SpeechVariant.of(SpeechModel.HEBREW, SpeechTier.FAST))
    }

    @Test
    fun accurateIsFasterThanStandardByTheMeasuredFactor() {
        // 33.9 s against 70.9 s on 60 s of Hebrew: the estimate for a phone that ran Standard at 1.18 is about half.
        val std = TierRules.estimateSec(3600, null, 1.18f, SpeechVariant.HE_STANDARD)
        val acc = TierRules.estimateSec(3600, null, 1.18f, SpeechVariant.HE_ACCURATE)
        assertTrue(acc < std * 0.6)
        assertEquals(0.48f, SpeechVariant.HE_ACCURATE.sizeFactor, 0f)
    }
}
