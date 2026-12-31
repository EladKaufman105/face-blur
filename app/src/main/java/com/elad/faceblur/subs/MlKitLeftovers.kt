package com.elad.faceblur.subs

import android.content.Context
import java.io.File

/**
 * Up to 1.x the app translated with Google's ML Kit. After an update its leftovers are deleted from
 * the app's private storage: its language packs (kept in no-backup files, the Firebase name before
 * the ML Kit one), what it remembered about them (with its own id of this install), and the queue of
 * usage reports its transport library had not sent. Only these names; nothing of ONIT's.
 */
object MlKitLeftovers {
    private val FOLDERS = listOf("com.google.mlkit.translate.models", "com.google.firebase.ml.translate.models")
    private val PREFS = listOf("com.google.mlkit.internal", "com.google.mlkit.translate.download_manager")
    private const val DATABASE = "com.google.android.datatransport.events"

    /** Cheap when there is nothing (every start calls it); call off the main thread. */
    fun delete(context: Context) {
        for (name in FOLDERS) File(context.noBackupFilesDir, name).let { if (it.exists()) it.deleteRecursively() }
        PREFS.forEach { context.deleteSharedPreferences(it) }
        context.deleteDatabase(DATABASE)
    }
}
