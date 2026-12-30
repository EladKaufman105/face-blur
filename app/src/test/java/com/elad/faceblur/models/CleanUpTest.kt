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

    /** Packs this version no longer has (Persian translation and fast speech): their files and their lines in installed.json go at start. */
    @Test
    fun aRetiredPackIsDeleted() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val first = ModelStore.get(context)
        while (!first.migrated) Thread.sleep(10)
        val dir = first.dir
        ModelStore.resetForTest()
        val old = listOf("model.faen.intgemm.alphas.bin", "vocab.enfa.spm", "tinyasr-fa.tzf", "tinyasr-fa-silero_vad.onnx").map { File(dir, it) }
        old.forEach { it.writeText("x") }
        File(dir, "installed.json").writeText(
            """{"translate-fa":{"version":1,"files":{"${old[0].name}":{"size":1,"sha256":""},"${old[1].name}":{"size":1,"sha256":""}}},""" +
                """"speech-fa-fast":{"version":1,"files":{"${old[2].name}":{"size":1,"sha256":""},"${old[3].name}":{"size":1,"sha256":""}}}}""",
        )
        val store = ModelStore.get(context)
        while (!store.migrated) Thread.sleep(10)
        store.migrate()
        assertEquals(emptyList<File>(), old.filter { it.exists() })
    }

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
