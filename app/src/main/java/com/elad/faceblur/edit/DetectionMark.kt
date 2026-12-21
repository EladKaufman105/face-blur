package com.elad.faceblur.edit

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Face detection asked of a session that had none: [mark]ed unfinished and saved BEFORE it starts
 * (the save is finished even if the run is stopped at once). Whatever ends it early (a failure,
 * Cancel, Back, the app killed) leaves the mark; only taking the faces in removes it
 * ([EditSession.adoptDetection]).
 */
internal suspend fun <T> detectMarked(mark: () -> Unit, save: suspend () -> Unit, detect: suspend () -> T): T {
    mark()
    withContext(NonCancellable) { save() }
    currentCoroutineContext().ensureActive()
    return detect()
}
