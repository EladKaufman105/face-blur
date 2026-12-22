package com.elad.faceblur.subs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TierDefaultTest {
    private val gb = 1024L * 1024 * 1024
    private val he = SpeechModel.HEBREW
    private val std = SpeechVariant.HE_STANDARD
    private val acc = SpeechVariant.HE_ACCURATE

    private fun pick(ram: Long, installed: Set<SpeechVariant>, user: SpeechTier? = null, offered: List<SpeechVariant> = listOf(std, acc), i8mm: Boolean = true) =
        TierDefault.pick(he, user, ram, i8mm, offered) { it in installed }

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
    fun underFiveGibStandardStaysTheDefaultAndNothingIsOffered() {
        val gib38 = (3.8 * gb).toLong()
        val gib53 = (5.3 * gb).toLong()
        // A phone sold as 6 GB reports about 5.3 GiB: Accurate. One sold as 4 GB reports about 3.8 GiB: Standard.
        assertEquals(acc, pick(gib53, setOf(acc)).variant)
        assertEquals(std, pick(gib38, setOf(std, acc)).variant)
        for (ram in listOf(4 * gb, 5 * gb - 1)) {
            for (installed in listOf(emptySet(), setOf(std), setOf(std, acc))) {
                val p = pick(ram, installed)
                assertEquals(std, p.variant)
                assertNull(p.offerFaster)
            }
        }
        assertEquals(acc, pick(5 * gb, setOf(acc)).variant)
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
        val p = TierDefault.pick(SpeechModel.MULTILINGUAL, null, 12 * gb, true, SpeechVariant.entries.toList()) { true }
        assertEquals(SpeechVariant.ANY_STANDARD, p.variant)
    }

    @Test
    fun aBatchUsesTheDefaultOnlyWhenItIsInstalled() {
        assertEquals(acc, TierDefault.forBatch(he, 8 * gb, true) { it == acc || it == std })
        assertEquals(std, TierDefault.forBatch(he, 8 * gb, true) { it == std })
        assertEquals(std, TierDefault.forBatch(he, 8 * gb, true) { false })
        assertEquals(std, TierDefault.forBatch(he, 3 * gb, true) { true })
    }

    @Test
    fun withoutTheI8mmKernelsStandardStaysTheDefault() {
        val p = pick(8 * gb, setOf(std), i8mm = false)
        assertEquals(std, p.variant)
        assertNull(p.offerFaster)
        assertEquals(std, pick(8 * gb, emptySet(), i8mm = false).variant)
        assertEquals(acc, pick(8 * gb, setOf(acc), user = SpeechTier.ACCURATE, i8mm = false).variant)
        assertEquals(true, TierDefault.isI8mm("android_armv8.6_1"))
        assertEquals(true, TierDefault.isI8mm("android_armv9.0_1"))
        assertEquals(false, TierDefault.isI8mm("android_armv8.2_2"))
        assertEquals(false, TierDefault.isI8mm("none"))
    }

    @Test
    fun theInstalledTierRunsWhenTheDefaultIsNotThere() {
        // Standard is the default (no i8mm) but only Accurate is installed: Accurate runs, nothing is offered.
        val a = pick(8 * gb, setOf(acc), i8mm = false)
        assertEquals(acc, a.variant)
        assertNull(a.offerFaster)
        // Accurate is the default, only Standard is installed: Standard runs and Accurate is offered.
        val b = pick(8 * gb, setOf(std))
        assertEquals(std, b.variant)
        assertEquals(acc, b.offerFaster)
    }

    @Test
    fun aBatchNeverRunsAccurateOnAPhoneTooSmallForIt() {
        assertEquals(std, TierDefault.forBatch(he, 4 * gb, true) { true })
        assertEquals(std, TierDefault.forBatch(he, 4 * gb, true) { it == acc })
        assertEquals(acc, TierDefault.forBatch(he, 8 * gb, true) { true })
    }

    @Test
    fun aModelIsOnThePhoneWhenAnyOfItsTiersIs() {
        assertEquals(true, TierDefault.anyReady(he) { it == acc })
        assertEquals(true, TierDefault.anyReady(he) { it == std })
        assertEquals(false, TierDefault.anyReady(he) { false })
        assertEquals(false, TierDefault.anyReady(he) { it.model == SpeechModel.MULTILINGUAL })
    }

    @Test
    fun onlyAccurateInstalledABatchStartsWithHebrewAndNeedsNoStandard() {
        val onlyAcc = { v: SpeechVariant -> v == acc }
        val ready = { m: SpeechModel -> TierDefault.anyReady(m, onlyAcc) }
        // The run uses the installed Accurate file; its pack is the only one asked for.
        val run = TierDefault.forBatch(he, 8 * gb, true, onlyAcc)
        assertEquals(acc, run)
        // Even on a phone where Accurate is not the default (no i8mm) the only installed file is used, not a download of Standard.
        assertEquals(acc, TierDefault.forBatch(he, 8 * gb, false, onlyAcc))
        // The Hebrew template is kept (not swapped for the multilingual model), also when the multilingual one is installed.
        val s = com.elad.faceblur.template.TemplateSettings(createSubs = true, speechModel = he, language = "he")
        assertEquals(he, com.elad.faceblur.template.fitSpeechModel(s, ready).speechModel)
        val both = { m: SpeechModel -> TierDefault.anyReady(m) { it == acc || it == SpeechVariant.ANY_STANDARD } }
        assertEquals(he, com.elad.faceblur.template.fitSpeechModel(s, both).speechModel)
        assertEquals(listOf(acc.pack), s.neededPacksFor(run.pack).filter { it == acc.pack || it == std.pack })
        assertEquals(false, s.neededPacksFor(run.pack).contains(std.pack))
    }

    @Test
    fun theDownloadIsTheDefaultTierWhenThePhoneCanHoldIt() {
        assertEquals(acc, TierDefault.toDownload(he, null, 8 * gb, true) { true })
        assertEquals(std, TierDefault.toDownload(he, null, 8 * gb, true) { it == std })
        assertEquals(std, TierDefault.toDownload(he, null, 3 * gb, true) { true })
        assertEquals(std, TierDefault.toDownload(he, null, 8 * gb, false) { true })
    }

    @Test
    fun aTemplateOrABatchRunsTheDefaultRuleAndNeverASavedPick() {
        // The multilingual model: Standard, whatever tier was picked in the panel (forBatch has no pick to read).
        assertEquals(SpeechVariant.ANY_STANDARD, TierDefault.forBatch(SpeechModel.MULTILINGUAL, 8 * gb, true) { true })
        assertEquals(SpeechVariant.ANY_STANDARD, TierDefault.forBatch(SpeechModel.MULTILINGUAL, 8 * gb, true) { it == SpeechVariant.ANY_STANDARD })
        // Hebrew on a big i8mm phone: Accurate when installed, even if the panel's pick was Standard.
        assertEquals(acc, TierDefault.forBatch(he, 8 * gb, true) { true })
    }

    @Test
    fun aStandardPickDownloadsStandardAndTheDefaultDownloadsAccurate() {
        assertEquals(std, TierDefault.toDownload(he, SpeechTier.STANDARD, 8 * gb, true) { true })
        assertEquals(acc, TierDefault.toDownload(he, null, 8 * gb, true) { true })
    }

    @Test
    fun theCardFollowsALiveDownloadAndNotALeftoverPartFile() {
        // Only a live job counts: with none (a bare .part after a cancel) nothing is followed and the user's tier decides.
        assertNull(TierDefault.followLive(he) { false })
        assertEquals(std, TierDefault.followLive(he) { it == std })
        assertEquals(acc, TierDefault.followLive(he) { it == acc })
        assertNull(TierDefault.followLive(he) { it.model == SpeechModel.MULTILINGUAL })
    }
}
