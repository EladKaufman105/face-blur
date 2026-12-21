package com.elad.faceblur.edit

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Test

/** Detection is marked unfinished and saved before it starts; ending early leaves the mark. */
class DetectionMarkTest {
    private val steps = ArrayList<String>()

    @Test
    fun theMarkIsSavedBeforeDetectionStarts() = runBlocking {
        val r = detectMarked(mark = { steps += "mark" }, save = { yield(); steps += "saved" }) { steps += "detect"; 7 }
        assertEquals(7, r)
        assertEquals(listOf("mark", "saved", "detect"), steps)
    }

    @Test
    fun aFailureLeavesTheMarkSaved() = runBlocking {
        val r = runCatching { detectMarked<Int>(mark = { steps += "mark" }, save = { steps += "saved" }) { error("no") } }
        assertEquals(true, r.isFailure)
        assertEquals(listOf("mark", "saved"), steps)
    }

    @Test
    fun aStopAtOnceStillSavesTheMarkAndDoesNotDetect() = runBlocking {
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                detectMarked<Unit>(mark = { steps += "mark" }, save = { yield(); steps += "saved" }) { steps += "detect"; awaitCancellation() }
            } catch (e: CancellationException) {
                steps += "stopped"
                throw e
            }
        }
        job.cancel()
        job.join()
        assertEquals(listOf("mark", "saved", "stopped"), steps)
    }
}
