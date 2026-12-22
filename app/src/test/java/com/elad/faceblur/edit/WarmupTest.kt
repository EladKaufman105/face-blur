package com.elad.faceblur.edit

import java.io.Closeable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** The detector made ahead: handed over once, only for what it was made for, and closed when nobody takes it. */
class WarmupTest {
    private class Thing(val of: String) : Closeable {
        var closed = false
        override fun close() {
            closed = true
        }
    }

    private val made = ArrayList<Thing>()
    private var broken = false

    private fun warmup() = Warmup<String, Thing>(Dispatchers.Unconfined) { k ->
        if (broken) error("no model")
        Thing(k).also { made += it }
    }

    @Test
    fun madeOnceAndHandedOverOnce() = runBlocking {
        val w = warmup()
        assertNotNull(w.prepare("a"))
        assertNull(w.prepare("a"))
        assertEquals("a", w.take("a")?.of)
        assertNull(w.take("a"))
        assertEquals(1, made.size)
        assertTrue(!made[0].closed)
    }

    @Test
    fun whatNobodyTakesIsClosed() = runBlocking {
        val w = warmup()
        w.prepare("a")
        w.prepare("b")
        assertTrue(made[0].closed)
        assertNull(w.take("c"))
        assertTrue(made[1].closed)
        w.prepare("d")
        w.drop()
        assertTrue(made[2].closed)
    }

    @Test
    fun whatIsLetGoIsClosedOffTheCallersThread() {
        val closedOn = java.util.concurrent.LinkedBlockingQueue<Thread>()
        val w = Warmup<String, Closeable>(Dispatchers.IO) { Closeable { closedOn.add(Thread.currentThread()) } }
        runBlocking { w.prepare("a")!!.await() }
        w.drop()
        val on = closedOn.poll(5, java.util.concurrent.TimeUnit.SECONDS)
        assertNotNull(on)
        assertTrue(on !== Thread.currentThread())
    }

    @Test
    fun anEarlierFailureIsTriedAgain() = runBlocking {
        val w = warmup()
        broken = true
        w.prepare("a")
        assertNull(w.take("a"))
        broken = false
        assertNotNull(w.prepare("a"))
        assertEquals("a", w.take("a")?.of)
    }

    @Test
    fun aFailureThatIsWaitedForIsTheWaiters() {
        val gate = java.util.concurrent.CountDownLatch(1)
        val w = Warmup<String, Thing>(Dispatchers.IO) {
            gate.await()
            error("no model")
        }
        w.prepare("a")
        Thread { Thread.sleep(200); gate.countDown() }.start()
        try {
            runBlocking { w.take("a") }
            fail("the failure was lost")
        } catch (e: IllegalStateException) {
            assertEquals("no model", e.message)
        }
    }
}
