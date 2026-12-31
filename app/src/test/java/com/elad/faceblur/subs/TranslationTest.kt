package com.elad.faceblur.subs

import com.elad.faceblur.models.FailReason
import com.elad.faceblur.models.Job
import com.elad.faceblur.models.Net
import com.elad.faceblur.models.NetDecision
import com.elad.faceblur.models.NetworkPolicy
import com.elad.faceblur.models.NetworkRule
import com.elad.faceblur.models.PackId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Translation around the native engine: which models, the text's shape and numbers, failures, the wait for a pack. */
class TranslationTest {
    private val thread = Executors.newSingleThreadExecutor()

    @After
    fun stop() {
        thread.shutdownNow()
    }

    private val template = "models: [\"{model}\"]\nvocabs: [\"{vocab}\", \"{vocab}\"]\nshortlist: [\"{shortlist}\", 50, 50]"

    /** Stands in for the engine: [translate] gets the configs it was opened with and the line. */
    private class Engine(val onClose: () -> Unit = {}, val translate: (String, String) -> String) : TranslationEngine {
        val log = ArrayList<String>()

        override fun open(first: String, second: String?): TranslationEngine.Session {
            val models = listOfNotNull(first, second).joinToString("+") { Regex("model\\.(\\w+)\\.").find(it)!!.groupValues[1] }
            log += "open $models"
            return object : TranslationEngine.Session {
                override fun translate(line: String): String {
                    log += line
                    return translate(models, line)
                }

                override fun close() {
                    log += "close $models"
                    onClose()
                }
            }
        }
    }

    private class Packs : TranslationPackAccess {
        val asked = ArrayList<List<PackId>>()
        var released = 0

        override suspend fun <T> use(ids: List<PackId>, onDownload: () -> Unit, block: suspend (Map<String, File>) -> T): T {
            asked += ids
            val files = HashMap<String, File>()
            for (lang in listOf("he", "ar", "ru")) for (leg in listOf(TranslationRoute.Leg(lang, "en"), TranslationRoute.Leg("en", lang))) {
                for (n in listOf(leg.model, leg.vocab, leg.shortlist)) files[n] = File("/models/$n")
            }
            try {
                return block(files)
            } finally {
                released++
            }
        }
    }

    private fun run(
        engine: Engine,
        packs: Packs,
        items: List<SubtitleEngine.Item>,
        lineTimeoutMs: Long = 5_000,
        onSkipped: (Int) -> Unit = {},
        onLine: (Int, String) -> Unit = { _, _ -> },
    ) = runBlocking {
        TranslationRun(engine, packs, template, thread.asCoroutineDispatcher(), lineTimeoutMs = lineTimeoutMs).translate(items, {}, {}, onSkipped, onLine)
    }

    private fun item(text: String, from: String, to: String) = SubtitleEngine.Item(text, from, to)

    @Test
    fun routesAndPivot() {
        assertEquals(listOf(TranslationRoute.Leg("he", "en")), TranslationRoute.legs("he", "en"))
        assertEquals(listOf(TranslationRoute.Leg("he", "en"), TranslationRoute.Leg("en", "ar")), TranslationRoute.legs("he", "ar"))
        assertEquals(listOf(PackId.TRANSLATE_RU, PackId.TRANSLATE_HE), TranslationRoute.legs("ru", "he").map { it.pack })
        // Persian is no longer translated: no route.
        for ((a, b) in listOf("fa" to "he", "he" to "fa", "fa" to "en")) assertTrue("$a>$b", TranslationRoute.legs(a, b).isEmpty())
        for ((a, b) in listOf("he" to "he", "" to "en", "fr" to "en", "en" to "auto")) assertTrue("$a>$b", TranslationRoute.legs(a, b).isEmpty())
        assertEquals(
            "models: [\"/m/model.enru.intgemm.alphas.bin\"]\nvocabs: [\"/m/vocab.enru.spm\", \"/m/vocab.enru.spm\"]\nshortlist: [\"/m/lex.50.50.enru.s2t.bin\", 50, 50]",
            TranslationRoute.config(template, TranslationRoute.Leg("en", "ru")) { "/m/$it" },
        )
    }

    /** The settings the app ships: the precision that keeps numbers right on arm64. */
    @Test
    fun shippedSettings() {
        val text = listOf("src/main/assets/translate-config.yml", "app/src/main/assets/translate-config.yml")
            .map { File(it) }.first { it.isFile }.readText()
        assertTrue("\ngemm-precision: int8shiftAll\n" in text)
        for (place in listOf("{model}", "{vocab}", "{shortlist}")) assertTrue(place, place in text)
    }

    @Test
    fun aPivotPairOpensBothModelsAndAsksForBothPacks() {
        val engine = Engine { _, s -> "<$s>" }
        val packs = Packs()
        val out = run(engine, packs, listOf(item("שלום", "he", "ar"), item("привет", "ru", "he"), item("תודה", "he", "ar")))
        assertEquals(listOf("<שלום>", "<привет>", "<תודה>"), out)
        assertEquals(listOf(listOf(PackId.TRANSLATE_HE, PackId.TRANSLATE_AR, PackId.TRANSLATE_RU)), packs.asked)
        // Each pair's models are loaded once and freed before the next.
        assertEquals(listOf("open heen+enar", "שלום", "תודה", "close heen+enar", "open ruen+enhe", "привет", "close ruen+enhe"), engine.log)
        assertEquals(1, packs.released)
    }

    @Test
    fun whatNeedsNoTranslationLoadsNothing() {
        val engine = Engine { _, _ -> "x" }
        val packs = Packs()
        val out = run(engine, packs, listOf(item("  ", "he", "en"), item("2027", "he", "en"), item("hello", "en", "en"), item("bonjour", "", "en")))
        assertEquals(listOf("", "2027", "hello", "bonjour"), out)
        assertTrue(engine.log.isEmpty() && packs.asked.isEmpty())
    }

    @Test
    fun lineBreaksEmptyLinesAndNumberLinesStay() {
        val engine = Engine { _, s -> "In $s." }
        val out = run(engine, Packs(), listOf(item("ב-2027\n\n50%\nשלום.", "he", "en")))
        assertEquals("In ב-2027\n\n50%\nIn שלום..", out.single())
        assertEquals(listOf("open heen", "ב-2027", "שלום.", "close heen"), engine.log)
    }

    @Test
    fun noFullStopWhenTheSourceHasNone() {
        val p = TranslationText::polish
        assertEquals("Hello", p("שלום", "Hello."))
        assertEquals("Hello.", p("שלום.", "Hello."))
        assertEquals("Hello?", p("שלום", "Hello?"))
        assertEquals("Wait...", p("רגע", "Wait..."))
        assertEquals("He said \"no\"", p("הוא אמר \"לא\"", "He said \"no.\""))
        assertEquals("I live in the U.S.", p("אני גר בארצות הברית", "I live in the U.S."))
        assertEquals("Bags, shoes, etc.", p("תיקים, נעליים וכו'", "Bags, shoes, etc."))
        assertEquals("It costs $3.5 million", p("זה עולה 3.5 מיליון דולר", "It costs $3.5 million."))
        assertEquals("מה שלומך", p("How are you", "מה שלומך."))
        assertEquals("So,", p("אז,", "So,"))
    }

    /** A line the engine fails on, or gives nothing for, is left untranslated: no made-up text for it, and the others go on. */
    @Test
    fun aFailingLineIsSkippedAndNeverPassedOffAsTranslated() {
        for (bad in listOf<() -> String>({ throw RuntimeException("engine") }, { "  " })) {
            val engine = Engine { _, s -> if (s == "שתיים") bad() else "<$s>" }
            val packs = Packs()
            val got = ArrayList<Pair<Int, String>>()
            val skipped = ArrayList<Int>()
            val out = run(engine, packs, listOf(item("אחת", "he", "en"), item("שתיים", "he", "en"), item("שלוש", "he", "en")), onSkipped = { skipped += it }) { i, t -> got += i to t }
            // Neither blank in a subtitle nor the source as its own translation: the line is not reported at all.
            assertEquals(listOf(0 to "<אחת>", 2 to "<שלוש>"), got)
            assertEquals(listOf(1), skipped)
            assertEquals(listOf("<אחת>", "", "<שלוש>"), out)
            assertEquals("close heen", engine.log.last())
            assertEquals(1, packs.released)
        }
    }

    @Test
    fun runningOutOfMemoryEndsTheRun() {
        val engine = Engine { _, _ -> throw OutOfMemoryError() }
        try {
            run(engine, Packs(), listOf(item("אחת", "he", "en")))
            fail("no error")
        } catch (e: Translator.Failed) {
            assertEquals(Translator.Reason.ENGINE, e.reason)
        }
        assertEquals("close heen", engine.log.last())
    }

    /** Closing the engine must not crash the app: nothing would catch what its coroutine throws. */
    @Test
    fun aCloseThatThrowsIsSwallowed() {
        val uncaught = java.util.concurrent.CopyOnWriteArrayList<Throwable>()
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> uncaught += e }
        try {
            val engine = Engine(onClose = { throw RuntimeException("close") }) { _, _ -> "ok" }
            assertEquals(listOf("ok"), run(engine, Packs(), listOf(item("אחת", "he", "en"))))
            thread.submit {}.get(5, TimeUnit.SECONDS)
            assertEquals(emptyList<Throwable>(), uncaught.toList())
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(before)
        }
    }

    @Test
    fun aStuckLineTimesOutAndTheModelsAreStillFreed() {
        val go = CountDownLatch(1)
        val engine = Engine { _, _ -> go.await(20, TimeUnit.SECONDS); "late" }
        try {
            run(engine, Packs(), listOf(item("אחת", "he", "en")), lineTimeoutMs = 200)
            fail("no timeout")
        } catch (e: Translator.Failed) {
            assertEquals(Translator.Reason.ENGINE, e.reason)
        }
        go.countDown()
        thread.submit {}.get(5, TimeUnit.SECONDS)
        assertEquals("close heen", engine.log.last())
    }

    @Test
    fun cancelTakesEffectBetweenLines() {
        val engine = Engine { _, _ -> "ok" }
        try {
            runBlocking {
                val me = coroutineContext[kotlinx.coroutines.Job]!!
                TranslationRun(engine, Packs(), template, thread.asCoroutineDispatcher())
                    .translate(listOf(item("אחת", "he", "en"), item("שתיים", "he", "en")), {}, {}) { _, _ -> me.cancel() }
            }
            fail("not cancelled")
        } catch (e: CancellationException) {
            // expected
        }
        assertEquals(listOf("open heen", "אחת", "close heen"), engine.log)
    }

    // ------------------------------------------------------------------ the pack's download

    private fun pack(usable: Boolean = false, job: Job? = null, asked: Boolean = false, ahead: Job? = null) = TranslationWait.Pack(usable, job, asked, ahead)

    private fun reason(vararg packs: TranslationWait.Pack): Translator.Reason? = try {
        TranslationWait.check(packs.toList())
        null
    } catch (e: Translator.Failed) {
        e.reason
    }

    @Test
    fun theWaitForAPackEndsByWhatItsDownloadDoes() {
        assertNull(TranslationWait.check(listOf(pack(usable = true))))
        assertEquals(true, TranslationWait.check(listOf(pack(job = Job.Queued), pack(usable = true))))
        assertEquals(true, TranslationWait.check(listOf(pack(job = Job.Downloading(1, 2)))))
        assertEquals(true, TranslationWait.check(listOf(pack(asked = true))))
        assertEquals(Translator.Reason.WIFI, reason(pack(job = Job.Waiting(wifi = true))))
        assertEquals(Translator.Reason.OFFLINE, reason(pack(job = Job.Waiting(wifi = false))))
        assertEquals(Translator.Reason.DOWNLOAD, reason(pack(job = Job.Queued), pack(job = Job.Failed(FailReason.NETWORK))))
        // The question is open: a download that failed earlier is not its answer.
        assertEquals(true, TranslationWait.check(listOf(pack(job = Job.Failed(FailReason.NETWORK), asked = true))))
        // The mobile-data question was closed: nothing downloads, so nothing to wait for.
        assertEquals(Translator.Reason.NOT_DOWNLOADED, reason(pack()))
    }

    @Test
    fun aStalledDownloadTimesOutButAnOpenQuestionIsWaitedFor() {
        try {
            runBlocking { TranslationWait.await({ listOf(pack(job = Job.Downloading(1, 2))) }, stepMs = 1, stallMs = 20) }
            fail("no timeout")
        } catch (e: Translator.Failed) {
            assertEquals(Translator.Reason.DOWNLOAD, e.reason)
        }
        // Open far longer than the stall time, then answered "download now".
        var looks = 0
        runBlocking { TranslationWait.await({ listOf(if (++looks < 100) pack(asked = true) else pack(usable = true)) }, stepMs = 1, stallMs = 20) }
        assertEquals(100, looks)
    }

    /** ML Kit downloaded on any network; the packs now follow the user's rule like every model. */
    @Test
    fun aTranslationPackFollowsTheMobileDataRule() {
        val bytes = 30_000_000L
        assertEquals(NetDecision.ASK, NetworkPolicy.decide(NetworkRule(wifiOnly = false, askOverMb = 20), Net.METERED, bytes, mobileOk = false, asking = true))
        assertTrue(NetworkPolicy.decide(NetworkRule(wifiOnly = true, askOverMb = 0), Net.METERED, bytes, mobileOk = false, asking = true) != NetDecision.START)
    }
}
