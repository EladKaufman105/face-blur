package com.elad.faceblur.models

import org.junit.Assert.assertEquals
import org.junit.Test

/** A pack's download is "live" while it queues, runs, verifies or waits for a connection; a failed one is not (the Hebrew card follows live downloads only). */
class PackStatusLiveTest {
    private fun status(job: Job?) =
        PackStatus(Pack(PackId.SPEECH_HE_Q8, 1, 1, false, emptyList()), Installed.MISSING, job)

    @Test
    fun onlyRunningWorkIsLive() {
        assertEquals(false, status(null).live)
        assertEquals(true, status(Job.Queued).live)
        assertEquals(true, status(Job.Waiting(wifi = true)).live)
        assertEquals(true, status(Job.Downloading(1, 10)).live)
        assertEquals(true, status(Job.Verifying).live)
        assertEquals(false, status(Job.Failed(FailReason.NETWORK)).live)
    }
}
