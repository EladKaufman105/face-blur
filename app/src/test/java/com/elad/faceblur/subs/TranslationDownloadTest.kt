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
import com.elad.faceblur.edit.SplitRule
import com.elad.faceblur.edit.TimedWord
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
import com.elad.faceblur.models.Job
import com.elad.faceblur.models.MeteredQuestion
import com.elad.faceblur.template.ProcessingNotes
import com.elad.faceblur.template.TemplateRunner
import com.elad.faceblur.template.TemplateSettings
import com.elad.faceblur.edit.SubLang
import com.elad.faceblur.i18n.t
import com.elad.faceblur.pipeline.ExportOptions
import com.elad.faceblur.project.ProjectStore
import com.elad.faceblur.project.projectFields
import com.elad.faceblur.project.subsShowOf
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

    /** Every line the engine was given. */
    private val sent = java.util.Collections.synchronizedList(ArrayList<String>())

    private val engine = object : TranslationEngine {
        override fun open(first: String, second: String?): TranslationEngine.Session {
            if (broken) throw RuntimeException("no engine")
            return object : TranslationEngine.Session {
                override fun translate(line: String): String {
                    sent += line
                    return "Hello"
                }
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
        SubtitleJobs.recognizer = null
        TranslationWait.stallMs = TranslationWait.STALL_MS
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
    private fun controller(models: ModelManager? = null): EditorController {
        val analysis = AnalysisResult(LongArray(300) { it * 33_333L }, IntArray(0), FloatArray(600), emptyMap(), emptyList(), 1080, 1920, 0, 30f, null)
        val info = VideoInfo(android.net.Uri.EMPTY, "walk.mp4", 1080, 1920, 0, 10_000, 8_000_000, false, 30f, null)
        val ctrl = EditorController(EditSession(info, Settings(BlurMode.BLUR, 0.6f, 1.6f, false), analysis, 0), scope, ctx, models, null)
        ctrl.model.setSentences(listOf(NewCue(0, 3000, "שלום", "", "he", null)))
        ctrl.changeTranslateTo(SubLanguages.ENGLISH)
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

    /** Two words, the second a name, translated once with the pack already there. */
    private fun bleepable(): EditorController {
        val ctrl = controller()
        ctrl.model.setSentences(listOf(NewCue(0, 3000, "שלום דני", "", "he", listOf(TimedWord(0, 900), TimedWord(1500, 2400)))))
        return ctrl
    }

    @Test
    fun afterTheBleepsTheSentenceIsTranslatedAgainFromTheMaskedText() {
        downloads(unmetered = true)
        val ctrl = bleepable()
        translate(ctrl)
        sent.clear()
        // Quick taps: on, off, on. One run, after the last.
        ctrl.toggleBleepWord(1)
        ctrl.toggleBleepWord(1)
        ctrl.toggleBleepWord(1)
        assertEquals(1, ctrl.autoTranslate.coming.size)
        assertTrue(ctrl.translationHidden(ctrl.model.cues.single()))
        assertTrue(sent.isEmpty())
        until("translated again") { ctrl.autoTranslate.coming.isEmpty() }
        assertEquals(listOf("שלום XXXX"), sent.toList())
        assertTrue(!ctrl.translationHidden(ctrl.model.cues.single()))
    }

    @Test
    fun anExportWaitsForIt() {
        downloads(unmetered = true)
        val ctrl = bleepable()
        translate(ctrl)
        ctrl.toggleBleepWord(1)
        var left: Int? = null
        scope.launch { left = ctrl.autoTranslate.settle() }
        until("settled") { left != null }
        assertEquals(0, left)
        assertEquals("Hello", ctrl.model.exportCues(true).single().en)
    }

    /** The bleeped word typed another way: the warning's case. */
    private fun misspell(ctrl: EditorController) {
        ctrl.model.setCueTexts(ctrl.model.cues.single().id, "שלום היי לדן", ctrl.model.cues.single().en)
        assertTrue(ctrl.maskGate().warned.isNotEmpty())
    }

    @Test
    fun anEditDuringAVideoExportsWaitAsksAgain() {
        downloads(unmetered = true)
        val ctrl = bleepable()
        translate(ctrl)
        ctrl.toggleBleepWord(1)
        val confirmed = ctrl.maskGate()
        var out: Pair<Boolean, Int?> = false to null
        scope.launch { out = true to ctrl.settleThenCheck(confirmed) }
        misspell(ctrl)
        until("settled") { out.first }
        assertNull(out.second)
        // Asked again, with what is there now: it goes.
        out = false to null
        val again = ctrl.maskGate()
        scope.launch { out = true to ctrl.settleThenCheck(again) }
        until("settled again") { out.first }
        assertEquals(0, out.second)
    }

    private fun srtDuringAWait(meanwhile: (EditorController) -> Unit) {
        downloads(unmetered = true)
        val ctrl = bleepable()
        translate(ctrl)
        ctrl.toggleBleepWord(1)
        val written = ArrayList<String>()
        val save = { ctrl.saveSrtNow(ctrl.maskGate(), { "" }) { name, _ -> written += name; true to name } }
        save()
        meanwhile(ctrl)
        until("asked again") { ctrl.srtAsk != null }
        assertTrue(written.isEmpty())
        assertNull(ctrl.srtResult)
        save()
        until("saved") { ctrl.srtResult != null }
        assertEquals(1, written.size)
    }

    @Test
    fun anEditDuringTheSrtsWaitAsksAgain() = srtDuringAWait(::misspell)

    @Test
    fun switchingHidingOffDuringTheSrtsWaitAsksAgain() = srtDuringAWait { it.changeAudio(it.audio.copy(maskWords = false)) }

    @Test
    fun aCancelledSrtWaitSavesNothing() {
        downloads(unmetered = true)
        val ctrl = bleepable()
        translate(ctrl)
        ctrl.toggleBleepWord(1)
        var written = 0
        ctrl.saveSrtNow(ctrl.maskGate(), { "" }) { name, _ -> written++; true to name }
        turn()
        ctrl.cancelSrt()
        until("translated") { ctrl.autoTranslate.coming.isEmpty() }
        repeat(5) { turn() }
        assertEquals(0, written)
        assertTrue(!ctrl.srtWaiting)
    }

    /** Through the controller: a typed translation on another line is hidden by a bleep, everywhere, and that is said. */
    @Test
    fun aTypedTranslationIsHiddenByABleepAndSaid() {
        downloads(unmetered = true)
        val ctrl = bleepable()
        ctrl.model.setSentences(
            listOf(
                NewCue(0, 3000, "שלום דני", "", "he", listOf(TimedWord(0, 900), TimedWord(1500, 2400))),
                NewCue(4000, 6000, "נתראה מחר", "", "he", listOf(TimedWord(4000, 4900), TimedWord(5000, 5900))),
            ),
        )
        translate(ctrl)
        val other = ctrl.model.cues.maxBy { it.startMs }
        ctrl.model.setCueTexts(other.id, other.he, "À demain, Dany")
        assertTrue(!ctrl.translationHidden(other))
        ctrl.toggleBleepWord(1)
        assertTrue(ctrl.notice.orEmpty(), t("תרגום אחד שערכת ביד מוסתר עד שתבדוק אותו") in ctrl.notice.orEmpty())
        until("translated again") { ctrl.autoTranslate.coming.isEmpty() }
        assertTrue(ctrl.translationHidden(other))
        assertEquals("À demain, Dany", other.en)
        assertEquals("", ctrl.model.exportCues(true).last().en)
        assertTrue(ctrl.srtFiles().isNotEmpty() && ctrl.srtFiles().none { "demain" in it.text })
    }

    @Test
    fun aFailedOneIsLeftOutAndSaid() {
        downloads(unmetered = true)
        val ctrl = bleepable()
        translate(ctrl)
        broken = true
        ctrl.toggleBleepWord(1)
        var left: Int? = null
        scope.launch { left = ctrl.autoTranslate.settle() }
        until("settled") { left != null }
        assertEquals(1, left)
        assertEquals("", ctrl.model.exportCues(true).single().en)
    }

    @Test
    fun withoutThePackNothingIsDownloadedAndItStaysHidden() {
        downloads(unmetered = true)
        val ctrl = bleepable()
        ctrl.model.setSentences(listOf(NewCue(0, 3000, "שלום דני", "Hello Danny", "he", listOf(TimedWord(0, 900), TimedWord(1500, 2400)))))
        ctrl.toggleBleepWord(1)
        repeat(60) { turn() }
        assertTrue(ctrl.autoTranslate.coming.isEmpty())
        assertTrue(ctrl.translationHidden(ctrl.model.cues.single()))
        assertTrue(!ModelStore.get(ctx).isUsable(PackId.TRANSLATE_HE))
        assertTrue(sent.isEmpty())
    }

    @Test
    fun success() {
        downloads(unmetered = true)
        val ctrl = controller()
        translate(ctrl)
        assertTranslated(ctrl)
    }

    /** A translation the user asked for, held by "Wi-Fi only": asked about, and "Wait for Wi-Fi" leaves it waiting. */
    @Test
    fun wifiOnlyOnMobileDataAsksAndCanWait() {
        val d = downloads(rule = NetworkRule(wifiOnly = true))
        val ctrl = controller()
        translate(ctrl) {
            until("question") { d.question != null }
            assertNull(d.question!!.without)
            d.answer(downloadNow = false)
        }
        assertNotTranslated(ctrl, Translator.Reason.WIFI)
        assertTrue(ctrl.translationNeedsPack)
        assertEquals(Job.Waiting(wifi = true), d.store.status(PackId.TRANSLATE_HE).job)
    }

    @Test
    fun wifiOnlyOnMobileDataDownloadsNowWhenSaid() {
        val d = downloads(rule = NetworkRule(wifiOnly = true))
        val ctrl = controller()
        translate(ctrl) {
            until("question") { d.question != null }
            d.answer(downloadNow = true)
        }
        assertTranslated(ctrl)
        assertTrue(!ctrl.translationNeedsPack)
        // Once, for this pack: the setting stays.
        assertEquals(NetworkRule(wifiOnly = true), d.prefs.rule)
    }

    /** The panel's "Download and translate" (the same call) after "Wait for Wi-Fi": asked again, and it goes on. */
    private fun waitingThenNow(rule: NetworkRule) {
        val d = downloads(rule = rule)
        val ctrl = controller()
        translate(ctrl) {
            until("question") { d.question != null }
            d.answer(downloadNow = false)
        }
        assertNotTranslated(ctrl, Translator.Reason.WIFI)
        translate(ctrl) {
            until("question again") { d.question != null }
            d.answer(downloadNow = true)
        }
        assertTranslated(ctrl)
    }

    @Test
    fun aPackWaitingForWifiCanStillBeDownloadedNow() = waitingThenNow(NetworkRule(wifiOnly = true))

    /** Also with "ask above a size", where a pack that waits was once said to wait. */
    @Test
    fun aPackSaidToWaitCanStillBeDownloadedNow() = waitingThenNow(NetworkRule(askOverMb = 0))

    /** A download nobody asked a translation for never uses mobile data against the rule, and asks nothing new. */
    @Test
    fun anotherDownloadStillWaitsForWifiWithoutAQuestion() {
        val d = downloads(rule = NetworkRule(wifiOnly = true))
        d.request(listOf(PackId.TRANSLATE_HE))
        turn()
        assertNull(d.question)
        assertEquals(Job.Waiting(wifi = true), d.store.status(PackId.TRANSLATE_HE).job)
    }

    @Test
    fun offline() {
        downloads(internet = false)
        val ctrl = controller()
        translate(ctrl)
        assertNotTranslated(ctrl, Translator.Reason.OFFLINE)
        // Nothing to download over: no question, and no offer in the panel.
        assertNull(ModelDownloads.get(ctx).question)
        assertTrue(!ctrl.translationNeedsPack)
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

    /** The translation waits as long as its question is open; giving it up takes the question with it. */
    @Test
    fun anOpenQuestionIsWaitedForAndClosesWithItsTranslation() {
        TranslationWait.stallMs = 500
        val d = downloads()
        val ctrl = controller()
        translate(ctrl) {
            until("question") { d.question != null }
            repeat(50) { turn() }
            assertTrue(d.question != null)
            assertNull(ctrl.translationNote)
            // As closing the editor does.
            ctrl.detachSubtitles()
        }
        assertNull(d.question)
    }

    /** A tap on "add translation" asks, also on a video a batch or a template processed without the pack. */
    @Test
    fun aTapAsksEvenAfterARunThatDidNot() {
        val d = downloads()
        val ctrl = controller()
        ctrl.askForTranslationPacks = false
        translate(ctrl) {
            until("question") { d.question != null }
            d.answer(downloadNow = true)
        }
        assertTranslated(ctrl)
    }

    /** A batch setup that is left while it asks: no question stays behind. */
    @Test
    fun aCancelledBatchQuestionCloses() {
        val d = downloads()
        val job = scope.launch { BatchTranslation.ask(d, listOf(PackId.TRANSLATE_HE), MeteredQuestion.Without.VIDEOS) }
        until("question") { d.question != null }
        job.cancel()
        until("closed") { d.question == null }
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

    /**
     * "Translate" under one line: only its sentence, from the masked text, across the sentence's subtitles, in one undo step; and
     * dropped when the line was edited while it was on its way.
     */
    @Test
    fun oneSentenceIsTranslatedByItsButton() {
        downloads(unmetered = true)
        val ctrl = controller()
        val three = listOf(TimedWord(0, 1000), TimedWord(1000, 2000), TimedWord(2000, 3000))
        ctrl.model.setSentences(listOf(NewCue(0, 3000, "שלום עולם יפה", "Old words here", "he", three), NewCue(4000, 6000, "להתראות", "", "he", null)))
        val whole = ctrl.model.cues.first()
        val group = whole.group
        ctrl.model.toggleBleep(whole.id, 1)
        ctrl.model.regroup(SplitRule(words = 1))
        // It goes on waiting for its automatic translation after the regroup; the button is what is tested here.
        ctrl.model.cues.forEach { it.pend = 0 }
        val sentence = ctrl.model.cues.filter { it.group == group }
        // (Regrouping makes new subtitles: the one tapped is the sentence's first.)
        val id = sentence.minBy { it.startMs }.id
        assertEquals(3, sentence.size)
        fun translations() = ctrl.model.cues.sortedBy { it.startMs }.map { it.en }
        val before = translations()
        fun run(meanwhile: () -> Unit = {}) {
            ctrl.translateLine(id)
            assertEquals(EditorController.LineTranslate.RUNNING, ctrl.lineTranslate(id))
            meanwhile()
            until("translation") { ctrl.subsProgress == null }
            repeat(5) { turn() }
        }

        // Edited meanwhile: nothing comes in, and the button stays.
        run { ctrl.model.setCueTexts(id, "היי", ctrl.model.cue(id)!!.en) }
        assertEquals(before, translations())
        assertEquals(EditorController.LineTranslate.READY, ctrl.lineTranslate(id))

        sent.clear()
        run()
        assertTrue(sent.isNotEmpty() && sent.none { "עולם" in it || "להתראות" in it })
        // The other sentence is left alone, and every subtitle of this one has its source.
        assertEquals("", translations().last())
        assertTrue(ctrl.model.cues.filter { it.group == ctrl.model.cue(id)!!.group }.all { it.trm != null })
        assertEquals(EditorController.LineTranslate.HIDDEN, ctrl.lineTranslate(id))
        ctrl.model.undo()
        assertEquals(before, translations())
    }

    /** A translation that was asked for is shown with the spoken text, in this video only. */
    @Test
    fun aNewTranslationIsShownWithTheSpokenText() {
        downloads(unmetered = true)
        val ctrl = controller()
        val base = ExportOptions()
        assertEquals(SubLang.ORIGINAL, ctrl.shownExport(base).subs)
        translate(ctrl)
        assertEquals(SubLang.BOTH, ctrl.shownExport(base).subs)
        assertEquals(SubLang.BOTH, subsShowOf(ctrl.projectFields(SubtitleStyle())))
        // Another option changed on the export screen: the user's own default does not take this video's "both".
        val kept = ctrl.changedExport(ctrl.shownExport(base).copy(saveSrt = false), base)
        assertEquals(base.copy(saveSrt = false), kept)
        // "As spoken" said afterwards stays, also through a later translation.
        ctrl.changedExport(ctrl.shownExport(base).copy(subs = SubLang.ORIGINAL), base)
        ctrl.model.setSentences(listOf(NewCue(4000, 6000, "שוב", "", "he", null)))
        translate(ctrl)
        assertEquals("Hello", ctrl.model.cues.single().en)
        assertEquals(SubLang.ORIGINAL, ctrl.shownExport(base).subs)
    }

    @Test
    fun aChoiceOfTranslationOrNoneIsNotChanged() {
        downloads(unmetered = true)
        for (choice in listOf(SubLang.TRANSLATED, SubLang.BOTH, SubLang.NONE)) {
            val ctrl = controller()
            ctrl.baseSubs = { choice }
            translate(ctrl)
            // Kept as this video's choice, as it was.
            assertEquals(choice, ctrl.subsShow)
            // "None": the notice says where to turn it on.
            assertEquals(choice == SubLang.NONE, ctrl.notice!!.contains(t("התרגום לא מוצג בסרטון, כי נבחר \"בלי\" כתוביות. אפשר לשנות בלוח הכתוביות, תחת \"כתוביות בסרטון המיוצא\".")))
        }
    }

    /** Saving keeps what it isn't given, so a choice taken back has to be written over the old one. */
    @Test
    fun aChoiceTakenBackStaysTakenBackAfterReopening() {
        downloads(unmetered = true)
        val ctrl = controller()
        val dir = ProjectStore.dir(ctx, "p1").apply { mkdirs() }
        fun saveAndLoad() = run {
            ProjectStore.save(ctx, "p1", ctrl.projectFields(SubtitleStyle()), ctrl.model.exportState())
            org.json.JSONObject(java.io.File(dir, "project.json").readText())
        }
        ctrl.subsShow = SubLang.BOTH
        ctrl.subsPicked = true
        ctrl.changeTranslateTo("ar")
        assertEquals(SubLang.BOTH, subsShowOf(saveAndLoad()))
        ctrl.subsShow = null
        ctrl.subsPicked = false
        ctrl.restoreTranslateTo("")
        val after = saveAndLoad()
        assertNull(subsShowOf(after))
        assertTrue(!after.optBoolean("subsPicked"))
        assertEquals("", after.optString("translateTo"))
    }

    /** A translation that arrives after its sentence was edited is not used, and the notice says so. */
    @Test
    fun aLateTranslationThatWasDroppedIsSaid() {
        val d = downloads()
        val ctrl = controller()
        translate(ctrl) {
            until("question") { d.question != null }
            ctrl.model.editCueTexts(ctrl.model.cues.single().id, "להתראות", "")
            d.answer(downloadNow = true)
        }
        assertEquals("", ctrl.model.cues.single().en)
        assertEquals(TranslationNotes.skipped(1), ctrl.translationNote)
        assertEquals(TranslationNotes.skipped(1), ctrl.notice)
    }

    @Test
    fun aTranslationStoppedBeforeAnyLineSaysTheyAllStayed() {
        val d = downloads()
        val ctrl = controller()
        translate(ctrl) {
            until("question") { d.question != null }
            ctrl.stopSubtitleRun()
        }
        assertEquals(TranslationNotes.stopped(partly = false), ctrl.translationNote)
        assertTrue(TranslationNotes.stopped(partly = false) != TranslationNotes.stopped(partly = true))
    }

    /** Asks as a batch or a template does before it starts; the answer once [reply] has given it. */
    private fun batchAsks(d: ModelDownloads, reply: () -> Unit): BatchTranslation.Answer {
        var answer: BatchTranslation.Answer? = null
        scope.launch { answer = BatchTranslation.ask(d, listOf(PackId.TRANSLATE_HE), MeteredQuestion.Without.VIDEOS) }
        until("question") { d.question != null }
        assertEquals(MeteredQuestion.Without.VIDEOS, d.question!!.without)
        repeat(5) { turn() }
        assertNull(answer)
        reply()
        until("answer") { answer != null }
        return answer!!
    }

    /** Closed without an answer: the batch is told not to start, and nothing is queued. */
    private fun closingDoesNotStart(rule: NetworkRule) {
        val d = downloads(rule = rule)
        assertEquals(BatchTranslation.Answer.CLOSED, batchAsks(d) { d.dismissQuestion() })
        assertNull(d.store.status(PackId.TRANSLATE_HE).job)
    }

    @Test
    fun closingTheBatchQuestionDoesNotStartIt() = closingDoesNotStart(NetworkRule(askOverMb = 0))

    @Test
    fun closingTheBatchQuestionOnWifiOnlyDoesNotStartIt() = closingDoesNotStart(NetworkRule(wifiOnly = true))

    /** "Continue without translation": the videos run untranslated, and none of them asks or waits. */
    @Test
    fun aBatchWithoutTranslationAsksOnce() {
        val d = downloads()
        assertEquals(BatchTranslation.Answer.WITHOUT, batchAsks(d) { d.answer(downloadNow = false) })
        assertNull(d.store.status(PackId.TRANSLATE_HE).job)
        // Two videos, processed as BatchRunner does.
        val (first, settings) = templated()
        for (ctrl in listOf(first, controller(ModelManager(ctx)))) {
            ctrl.askForTranslationPacks = false
            var notes: ProcessingNotes? = null
            scope.launch { notes = TemplateRunner.applyProcessing(ctrl, settings) }
            until("processed") { notes != null }
            assertNull(d.question)
            assertEquals(listOf(TranslationNotes.failed(Translator.Reason.NOT_DOWNLOADED)), notes!!.allFailures)
        }
    }

    @Test
    fun aBatchDownloadingNowIsTranslated() {
        val d = downloads(rule = NetworkRule(wifiOnly = true))
        assertEquals(BatchTranslation.Answer.GO_ON, batchAsks(d) { d.answer(downloadNow = true) })
        val ctrl = controller()
        ctrl.askForTranslationPacks = false
        translate(ctrl)
        assertTranslated(ctrl)
    }

    /**
     * A template's steps as BatchRunner runs them, with the pack missing: nothing is asked per video, and the note that it was
     * not translated reaches the video's flags. (Only the recognition is stood in.)
     */
    @Test
    fun aProcessedVideoCarriesTheTranslationNoteWithoutAsking() {
        val d = downloads()
        val (ctrl, settings) = templated()
        ctrl.askForTranslationPacks = false
        var notes: ProcessingNotes? = null
        scope.launch { notes = TemplateRunner.applyProcessing(ctrl, settings) }
        until("processed") { notes != null }
        assertNull(d.question)
        assertEquals(listOf(TranslationNotes.failed(Translator.Reason.NOT_DOWNLOADED)), notes!!.allFailures)
    }

    /** A template's translation leaves what is burned in as the template says. */
    @Test
    fun aTemplatesTranslationKeepsItsOwnBurnChoice() {
        downloads(unmetered = true)
        val (ctrl, settings) = templated()
        var notes: ProcessingNotes? = null
        scope.launch { notes = TemplateRunner.applyProcessing(ctrl, settings) }
        until("processed") { notes != null }
        assertEquals("Hello", ctrl.model.cues.single().en)
        assertNull(ctrl.subsShow)
        assertTrue(ctrl.showNewTranslations)
    }

    /** A controller and a translating template's settings, with the recognition stood in. */
    private fun templated(): Pair<EditorController, TemplateSettings> {
        val models = ModelManager(ctx)
        val settings = TemplateSettings(createSubs = true, translate = true, language = "he")
        val store = ModelStore.get(ctx)
        val pack = store.registry[models.runVariant(settings.speechModel).pack]
        store.replacePackForTest(Pack(pack.id, pack.version, pack.compat, pack.recommended, pack.files.map { file(it.name) }))
        for (f in pack.files) store.file(f.name).apply { parentFile!!.mkdirs() }.writeBytes(f.name.toByteArray())
        assertTrue(store.markInstalled(pack.id))
        SubtitleJobs.recognizer = { SubResult(listOf(SubLine(0, 3000, "שלום", "", "he")), "he", false) }
        return controller(models) to settings
    }
}
