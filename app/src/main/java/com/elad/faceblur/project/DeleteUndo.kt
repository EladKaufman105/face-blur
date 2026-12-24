package com.elad.faceblur.project

/** How long "Undo" is offered after a project is deleted. */
const val UNDO_MS = 6000L

/** The ids of projects waiting to be erased, kept where they survive the app being killed. */
interface Tombstones {
    fun read(): Set<String>
    fun write(ids: Set<String>)
}

/**
 * Deleting a project with an undo (the web's lib/projectdelete.ts). The project is hidden at once
 * and erased only on [commit]: when the time is up, when another one is deleted, or when the app
 * leaves the screen. Its id is kept in [tombstones] until it is really gone, so a killed app
 * finishes the delete on its next start ([finishLeftovers]). Used on one thread.
 */
class DeleteUndo(
    private val tombstones: Tombstones,
    /** Erases the project's files, then calls `gone` (on this thread) if nothing of it is left. */
    private val erase: (id: String, gone: () -> Unit) -> Unit,
) {
    /** The project whose delete can still be undone. */
    var waiting: String? = null
        private set

    /** Projects the list must not show. */
    fun hidden(): Set<String> = tombstones.read()

    fun schedule(id: String) {
        if (waiting != id) commit()
        waiting = id
        tombstones.write(tombstones.read() + id)
    }

    /** True if a project came back. */
    fun undo(): Boolean {
        val id = waiting ?: return false
        waiting = null
        forget(id)
        return true
    }

    /** The project is about to be used: a delete waiting for it is called off. */
    fun cancel(id: String) {
        if (waiting == id) waiting = null
        forget(id)
    }

    fun commit() {
        val id = waiting ?: return
        waiting = null
        erase(id) { forget(id) }
    }

    /** Finishes the deletes an earlier run of the app left waiting. */
    fun finishLeftovers() {
        for (id in tombstones.read()) if (id != waiting) erase(id) { forget(id) }
    }

    private fun forget(id: String) {
        val ids = tombstones.read()
        if (id in ids) tombstones.write(ids - id)
    }
}
