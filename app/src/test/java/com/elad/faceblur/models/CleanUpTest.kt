package com.elad.faceblur.models

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/** Clearing the models folder at start leaves what a running download is writing. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class CleanUpTest {
    @Before
    fun fresh() = ModelStore.resetForTest()

    @After
    fun drop() = ModelStore.resetForTest()

    @Test
    fun theFileBeingUnpackedStaysWhileItsPackDownloads() {
        val store = ModelStore.get(ApplicationProvider.getApplicationContext<Context>())
        while (!store.migrated) Thread.sleep(10)
        val name = store.registry[PackId.TRANSLATE_HE].files.first().name
        val writing = listOf("$name.part", "$name.unpack").map { File(store.dir, it) }
        writing.forEach { it.writeText("x") }

        store.setJob(PackId.TRANSLATE_HE, Job.Verifying)
        store.migrate()
        assertEquals(writing, writing.filter { it.isFile })

        // Nothing runs: what was left unpacked halfway goes, the partial download stays to resume.
        store.setJob(PackId.TRANSLATE_HE, null)
        store.migrate()
        assertEquals(listOf(writing[0]), writing.filter { it.isFile })
    }
}
