package com.elad.faceblur.subs

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** What the old translator left is deleted; the app's own files next to it stay. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MlKitLeftoversTest {
    @Test
    fun onlyTheOldTranslatorsFilesGo() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        fun file(dir: File, name: String) = File(dir, name).apply { parentFile!!.mkdirs(); writeText("x") }
        val old = listOf(
            file(ctx.noBackupFilesDir, "com.google.mlkit.translate.models/en_he/nmt.bin"),
            file(ctx.noBackupFilesDir, "com.google.firebase.ml.translate.models/en_he/nmt.bin"),
        )
        val own = listOf(file(ctx.noBackupFilesDir, "keep.bin"), file(ctx.filesDir, "models/model.heen.intgemm.alphas.bin"))
        ctx.getSharedPreferences("com.google.mlkit.internal", Context.MODE_PRIVATE).edit().putString("ml_sdk_instance_id", "id").commit()
        ctx.getSharedPreferences("faceblur", Context.MODE_PRIVATE).edit().putString("k", "v").commit()
        ctx.openOrCreateDatabase("com.google.android.datatransport.events", Context.MODE_PRIVATE, null).close()

        MlKitLeftovers.delete(ctx)
        MlKitLeftovers.delete(ctx)

        for (f in old) assertFalse(f.path, f.exists())
        for (f in own) assertTrue(f.path, f.exists())
        assertEquals(null, ctx.getSharedPreferences("com.google.mlkit.internal", Context.MODE_PRIVATE).getString("ml_sdk_instance_id", null))
        assertEquals("v", ctx.getSharedPreferences("faceblur", Context.MODE_PRIVATE).getString("k", null))
        assertFalse(ctx.getDatabasePath("com.google.android.datatransport.events").exists())
    }
}
