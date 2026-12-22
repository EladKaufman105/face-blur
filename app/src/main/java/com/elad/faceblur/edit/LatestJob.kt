package com.elad.faceblur.edit

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * The one background job of a kind that matters: starting another cancels the one before it (a regrouping of the subtitles whose
 * envelope is still being read is replaced by the next one), and [cancel] stops it (the subtitles were replaced, undone or the editor closed).
 * [active] counts as busy work for [EditorController.awaitIdle].
 */
class LatestJob(private val scope: CoroutineScope) {
    @Volatile private var job: Job? = null

    val active: Boolean get() = job?.isActive == true

    fun launch(block: suspend () -> Unit) {
        job?.cancel()
        job = scope.launch { block() }
    }

    fun cancel() {
        job?.cancel()
        job = null
    }
}
