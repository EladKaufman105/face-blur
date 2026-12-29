package com.elad.faceblur.subs

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elad.faceblur.analysis.AnalysisResult
import com.elad.faceblur.batch.BatchTranslation
import com.elad.faceblur.edit.EditSession
import com.elad.faceblur.edit.EditorController
import com.elad.faceblur.edit.NewCue
import com.elad.faceblur.edit.TranslationNotes
import com.elad.faceblur.effects.BlurMode
import com.elad.faceblur.models.Downloader
import com.elad.faceblur.models.ModelDownloads
import com.elad.faceblur.models.ModelFile
import com.elad.faceblur.models.ModelStore
import com.elad.faceblur.models.Net
import com.elad.faceblur.models.NetworkRule
import com.elad.faceblur.models.Pack
import com.elad.faceblur.models.PackId
import com.elad.faceblur.models.TestHttpServer
import com.elad.faceblur.pipeline.Settings
import com.elad.faceblur.pipeline.VideoInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities
import org.robolectric.shadows.ShadowStatFs
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * A translation from the editor's controller down to the app's own downloader, queue and
 * mobile-data rule (the files come from a local server; only the native engine is stood in).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class TranslationDownloadTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var server: TestHttpServer

    /** The server answers 404 while set. */
    @Volatile private var gone = false

    /** The engine fails to load while set. */
    @Volatile private var broken = false

    private val big = ByteArray(4 shl 20) { it.toByte() }

    private val engine = object : TranslationEngine {
        override fun open(first: String, second: String?): TranslationEngine.Session {
            if (broken) throw RuntimeException("no engine")
            return object : TranslationEngine.Session {
                override fun translate(line: String) = "Hello"
                override fun close() {}
            }
        }
    }

    @Before
    fun start() {
        ModelDownloads.resetForTest()
        ModelStore.resetForTest()
        server = TestHttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { ex ->
            val name = ex.requestURI.path.removePrefix("/")
            val data = if (name == "big") big else name.toByteArray()
            if (gone) {
                ex.sendResponseHeaders(404, -1)
            } else {
                ex.sendResponseHeaders(200, data.size.toLong())
                if (name == "big") {
                    // A slow download: a quarter of a megabyte at a time.
                    for (from in data.indices step (256 shl 10)) {
                        ex.responseBody.write(data, from, minOf(256 shl 10, data.size - from))
                        ex.responseBody.flush()
                        Thread.sleep(150)
                    }
                } else {
                    ex.responseBody.write(data)
                }
            }
        }
        server.start()
        Translator.engine = engine
    }

    @After
    fun stop() {
        scope.cancel()
        repeat(10) { turn() }
        Translator.engine = Translator.NativeEngine
        TranslationWait.stallMs = TranslationWait.STALL_MS
        TranslationWait.answerMs = TranslationWait.ANSWER_MS
        server.stop(0)
        ModelDownloads.resetForTest()
        ModelStore.resetForTest()
    }

    private fun turn() {
        shadowOf(Looper.getMainLooper()).idleFor(20, TimeUnit.MILLISECONDS)
        Thread.sleep(20)
    }

    private fun until(what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 30_000
        while (!done()) {
            assertTrue("timed out: $what", System.currentTimeMillis() < end)
            turn()
        }
    }

    private fun file(name: String, data: ByteArray = name.toByteArray()): ModelFile {
        val sha = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }
        return ModelFile(name, "http://127.0.0.1:${server.address.port}/$name", data.size.toLong(), sha)
    }

    private fun network(internet: Boolean, unmetered: Boolean) {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val caps = ShadowNetworkCapabilities.newInstance()
        if (internet) shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        if (unmetered) shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, caps)
    }

    /** The app's downloader on this network and rule, with a small Hebrew pack from the local server. */
    private fun downloads(internet: Boolean = true, unmetered: Boolean = false, rule: NetworkRule = NetworkRule(askOverMb = 0)): ModelDownloads {
        network(internet, unmetered)
        val store = ModelStore.get(ctx)
        ShadowStatFs.registerStats(store.dir.path, 1_000_000, 900_000, 900_000)
        val real = store.registry[PackId.TRANSLATE_HE]
        store.replacePackForTest(Pack(PackId.TRANSLATE_HE, real.version, real.compat, real.recommended, real.files.map { file(it.name) }))
        val d = ModelDownloads.get(ctx)
        d.downloader = Downloader(allowUrl = { true }, sleep = {})
        d.updateRule(rule)
        return d
    }

    /** A controller with one Hebrew subtitle, waiting for its translation. */
    private fun controller(): EditorController {
        val analysis = AnalysisResult(LongArray(300) { it * 33_333L }, IntArray(0), FloatArray(600), emptyMap(), emptyList(), 1080, 1920, 0, 30f, null)
        val info = VideoInfo(android.net.Uri.EMPTY, "walk.mp4", 1080, 1920, 0, 10_000, 8_000_000, false, 30f, null)
        val ctrl = EditorController(EditSession(info, Settings(BlurMode.BLUR, 0.6f, 1.6f, false), analysis, 0), scope, ctx)
        ctrl.model.setSentences(listOf(NewCue(0, 3000, "שלום", "", "he", null)))
        return ctrl
    }

    private fun translate(ctrl: EditorController, meanwhile: () -> Unit = {}) {
        ctrl.translateSubtitles()
        turn()
        meanwhile()
        until("translation") { ctrl.subsProgress == null }
        repeat(5) { turn() }
    }

    private fun assertNotTranslated(ctrl: EditorController, reason: Translator.Reason) {
        assertEquals(TranslationNotes.failed(reason), ctrl.translationNote)
        assertEquals("", ctrl.model.cues.single().en)
    }

    private fun assertTranslated(ctrl: EditorController) {
        assertNull(ctrl.translationNote)
        assertEquals("Hello", ctrl.model.cues.single().en)
    }

    @Test
    fun success() {
        downloads(unmetered = true)
        val ctrl = controller()
        translate(ctrl)
        assertTranslated(ctrl)
    }

    @Test
    fun wifiOnlyOnMobileData() {
        downloads(rule = NetworkRule(wifiOnly = true))
        val ctrl = controller()
        translate(ctrl)
        assertNotTranslated(ctrl, Translator.Reason.WIFI)
    }

    @Test
    fun offline() {
        downloads(internet = false)
        val ctrl = controller()
        translate(ctrl)
        assertNotTranslated(ctrl, Translator.Reason.OFFLINE)
    }

    @Test
    fun questionDismissed() {
        val d = downloads()
        val ctrl = controller()
        translate(ctrl) {
            until("question") { d.question != null }
            d.dismissQuestion()
        }
        assertNotTranslated(ctrl, Translator.Reason.NOT_DOWNLOADED)
    }

    @Test
    fun questionUnanswered() {
        TranslationWait.answerMs = 500
        downloads()
        val ctrl = controller()
        translate(ctrl)
        assertNotTranslated(ctrl, Translator.Reason.NOT_DOWNLOADED)
    }

    @Test
    fun engineFailure() {
        broken = true
        downloads(unmetered = true)
        val ctrl = controller()
        translate(ctrl)
        assertNotTranslated(ctrl, Translator.Reason.ENGINE)
    }

    /** A failed download stays on the pack; the next try's open question is not that failure. */
    @Test
    fun theQuestionAfterAFailedDownloadIsWaitedFor() {
        gone = true
        val d = downloads(unmetered = true)
        val first = controller()
        translate(first)
        assertNotTranslated(first, Translator.Reason.DOWNLOAD)
        gone = false
        network(internet = true, unmetered = false)
        // As a real phone's network callback would.
        d.changed(Net.METERED)
        val second = controller()
        translate(second) {
            until("question") { d.question != null }
            repeat(20) { turn() }
            assertNull(second.translationNote)
            d.answer(downloadNow = true)
        }
        assertTranslated(second)
    }

    /** Waiting behind another pack's download is not a stall while that one moves. */
    @Test
    fun queuedBehindAnotherDownloadIsNotStalled() {
        TranslationWait.stallMs = 1_000
        val d = downloads(unmetered = true)
        val store = ModelStore.get(ctx)
        val real = store.registry[PackId.SPEECH_ANY_SMALL]
        store.replacePackForTest(Pack(PackId.SPEECH_ANY_SMALL, real.version, real.compat, false, listOf(file("big", big))))
        d.request(listOf(PackId.SPEECH_ANY_SMALL))
        assertEquals(PackId.SPEECH_ANY_SMALL, d.current)
        val ctrl = controller()
        val started = System.currentTimeMillis()
        translate(ctrl)
        // (The download ahead took longer than the stall time: the test is about that.)
        assertTrue(System.currentTimeMillis() - started > 1_000)
        assertTranslated(ctrl)
    }

    /** A batch asks once, before it starts; per video nothing is asked and nothing is waited for. */
    @Test
    fun aBatchAsksOnceAndRunsWhenDeclined() {
        val d = downloads()
        var asked = false
        scope.launch {
            BatchTranslation.ask(d, listOf(PackId.TRANSLATE_HE))
            asked = true
        }
        until("question") { d.question != null }
        assertTrue(!asked)
        d.dismissQuestion()
        until("the batch goes on") { asked }
        repeat(2) {
            val ctrl = controller()
            ctrl.askForTranslationPacks = false
            val started = System.currentTimeMillis()
            translate(ctrl)
            assertNull(d.question)
            assertTrue(System.currentTimeMillis() - started < 10_000)
            assertNotTranslated(ctrl, Translator.Reason.NOT_DOWNLOADED)
        }
    }
}
