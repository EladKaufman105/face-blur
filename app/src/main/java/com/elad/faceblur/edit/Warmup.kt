package com.elad.faceblur.edit

import java.io.Closeable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

/**
 * At most one heavy thing made ahead of its use. Whatever is made and not taken is closed, also when it is let go while still being
 * made (the making itself is never cancelled: a half-made one could not be closed). Used from one thread (the main one).
 */
class Warmup<K, T : Closeable>(private val dispatcher: CoroutineDispatcher = Dispatchers.IO, private val make: (K) -> T) {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private var key: K? = null
    private var job: Deferred<T>? = null

    /** Starts making the one for [k] (letting another go); null when it is already made or being made. */
    fun prepare(k: K): Deferred<T>? {
        if (job != null && key == k && !failed(job)) return null
        drop()
        key = k
        return scope.async { make(k) }.also { job = it }
    }

    /**
     * Hands over the one for [k], waiting while it is made; null if there is none (one made for something else, or one that had already
     * failed, is let go). One that fails while it is waited for fails here.
     */
    suspend fun take(k: K): T? {
        val j = job ?: return null
        if (key != k || failed(j)) {
            drop()
            return null
        }
        job = null
        key = null
        try {
            return j.await()
        } catch (e: CancellationException) {
            discard(j)
            throw e
        }
    }

    fun drop() {
        job?.let(::discard)
        job = null
        key = null
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun failed(j: Deferred<T>?): Boolean = j != null && j.isCompleted && j.getCompletionExceptionOrNull() != null

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun discard(j: Deferred<T>) {
        // Closed on [dispatcher]: closing a detector takes a while, and one already made would else close on the caller's thread.
        j.invokeOnCompletion { e -> if (e == null) scope.launch { runCatching { j.getCompleted().close() } } }
    }
}
