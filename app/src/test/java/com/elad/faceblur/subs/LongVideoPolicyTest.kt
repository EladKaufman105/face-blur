package com.elad.faceblur.subs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LongVideoPolicyTest {
    private val L = LongVideoPolicy.Limits

    private fun kind(v: LongVideoPolicy.Verdict) = v::class.java.simpleName

    @Test fun shortIsGo() {
        assertEquals("Go", kind(LongVideoPolicy.check(120, 0.6f)))
    }

    @Test fun estimateIsAudioTimesSpeedPlusDecode() {
        // 1000 s at 0.6: 618 s of recognition + 20 s of decode.
        assertEquals(638, LongVideoPolicy.estimateSec(1000, 0.6f))
    }

    @Test fun warnsFromTenMinutes() {
        // The estimate just under 10 min: Go. At 10 min: Warn.
        val speed = 0.6f
        val under = (L.WARN_MIN * 60 / (speed * L.OVERHEAD + L.DECODE_PER_SEC)).toLong() - 2
        assertEquals("Go", kind(LongVideoPolicy.check(under, speed)))
        assertEquals("Warn", kind(LongVideoPolicy.check(under + 4, speed)))
    }

    @Test fun aSixteenMinuteVideoOnAnArmPhoneWarns() {
        val v = LongVideoPolicy.check(16 * 60, 0.6f)
        assertTrue(v is LongVideoPolicy.Verdict.Warn)
        assertEquals(10, (v as LongVideoPolicy.Verdict.Warn).estimateMin)
    }

    @Test fun estimateMinutesAreRounded() {
        assertEquals(1, LongVideoPolicy.minutes(10))
        assertEquals(2, LongVideoPolicy.minutes(90))
        assertEquals(25, LongVideoPolicy.minutes(1499))
    }

    @Test fun overFourHoursOfSoundIsBlockedWithItsNumbers() {
        val v = LongVideoPolicy.check(5 * 3600L + 600, 0.2f) as LongVideoPolicy.Verdict.Block
        assertEquals(LongVideoPolicy.Reason.AUDIO_TOO_LONG, v.reason)
        assertEquals(5 to 10, LongVideoPolicy.hm(v.audioSec))
        assertEquals(4 to 0, LongVideoPolicy.hm(v.limitSec))
    }

    @Test fun exactlyFourHoursIsNotBlockedByLength() {
        val v = LongVideoPolicy.check(4 * 3600L, 0.2f)
        assertTrue(v !is LongVideoPolicy.Verdict.Block)
    }

    @Test fun slowPhoneIsBlockedByTheEstimate() {
        // 3 h of sound at 1.5 (x86): 4.8 h + decode, over 5 h? 3h*1.5*1.03 = 4.64 h + 0.06 h = 4.7 h: still allowed.
        assertTrue(LongVideoPolicy.check(3 * 3600L, 1.5f) is LongVideoPolicy.Verdict.Warn)
        val v = LongVideoPolicy.check(4 * 3600L, 1.5f) as LongVideoPolicy.Verdict.Block
        assertEquals(LongVideoPolicy.Reason.ESTIMATE_TOO_LONG, v.reason)
        // The limit it names is the longest sound that fits the estimate limit: about 3 h 13 min.
        val (h, m) = LongVideoPolicy.hm(v.limitSec)
        assertEquals(3, h)
        assertTrue(m in 10..16)
        assertTrue(LongVideoPolicy.estimateSec(v.limitSec, 1.5f) <= L.MAX_ESTIMATE_H * 3600L + 2)
    }

    @Test fun lowStorageIsBlockedWithTheNeed() {
        val sec = 3600L
        val need = PcmFile.bytesFor(sec * PcmFile.RATE) * 3 / 2
        val v = LongVideoPolicy.check(sec, 0.6f, need - 1) as LongVideoPolicy.Verdict.Block
        assertEquals(LongVideoPolicy.Reason.STORAGE, v.reason)
        assertEquals(need, v.needBytes)
        assertEquals(need - 1, v.freeBytes)
        assertTrue(LongVideoPolicy.check(sec, 0.6f, need) is LongVideoPolicy.Verdict.Warn)
    }

    @Test fun hmRounds() {
        assertEquals(1 to 0, LongVideoPolicy.hm(3599))
        assertEquals(0 to 58, LongVideoPolicy.hm(3500))
        assertEquals(2 to 5, LongVideoPolicy.hm(2 * 3600 + 5 * 60 + 20))
    }
}
