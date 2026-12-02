package com.elad.faceblur.subs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** The journal of a subtitle run: atomic files, the rules for resuming, which chunks are missing, and the cleanup. */
class SubtitleJournalTest {
    @get:Rule val tmp = TemporaryFolder()
    private val j get() = SubtitleJournal(File(tmp.root, "subs-jobs"))

    private fun plan() = ChunkPlan.plan(1_000_000, null, 300)
    private fun job(key: String = "k1", plan: List<ChunkPlan.Chunk> = plan(), createdAt: Long = System.currentTimeMillis()) = SubtitleJournal.JobFile(
        key, "content://v/1", "ggml-ivrit.bin", 574_041_195, "he", 1_000_000, ChunkPlan.constants, plan, createdAt = createdAt,
    )
    private fun words(n: Int, at: Long) = (0 until n).map { RawWord(at + it * 700L, at + it * 700L + 400, "מילה$it", if (it % 2 == 0) DtwSpan.Word(at + it * 700L + 50, at + it * 700L + 350, if (it % 4 == 0) at + 380 else -1) else null) }
    private fun same(a: List<RawWord>, b: List<RawWord>) {
        assertEquals(a.size, b.size)
        for (i in a.indices) {
            assertEquals(a[i].startMs, b[i].startMs); assertEquals(a[i].endMs, b[i].endMs); assertEquals(a[i].text, b[i].text)
            assertEquals(a[i].dtw?.first, b[i].dtw?.first); assertEquals(a[i].dtw?.last, b[i].dtw?.last); assertEquals(a[i].dtw?.comma, b[i].dtw?.comma)
        }
    }

    @Test
    fun theJobAndItsPlanSurviveAWriteAndRead() {
        val journal = j
        val written = job()
        journal.create(written)
        val r = journal.read("k1")!!
        assertEquals(written.uri, r.uri); assertEquals(written.model, r.model); assertEquals(written.modelSize, r.modelSize)
        assertEquals(written.lang, r.lang); assertEquals(written.totalMs, r.totalMs); assertEquals(written.constants, r.constants)
        assertEquals(written.plan, r.plan)
        assertEquals(Long.MAX_VALUE, r.plan.last().ownEndMs)
        assertNull(journal.read("other"))
    }

    @Test
    fun aChunkIsReadBackWordForWord() {
        val journal = j
        val p = plan()
        journal.create(job(plan = p))
        val w = words(9, 12_000)
        journal.writeChunk("k1", p[1], w)
        journal.writeChunk("k1", p.last(), words(3, 900_000))
        val got = journal.readChunks("k1")
        assertEquals(setOf(p[1].ownStartMs to p[1].ownEndMs, p.last().ownStartMs to Long.MAX_VALUE), got.keys)
        same(w, got[p[1].ownStartMs to p[1].ownEndMs]!!)
        assertEquals(listOf("מילה0", "מילה1", "מילה2"), got[p.last().ownStartMs to Long.MAX_VALUE]!!.map { it.text })
    }

    @Test
    fun aTornTempFileIsNeverRead_andAKilledWriteLeavesTheOldFile() {
        val journal = j
        val p = plan()
        journal.create(job(plan = p))
        journal.writeChunk("k1", p[0], words(2, 100))
        // A kill in the middle of writing the next chunk: only a temp file, half written.
        File(journal.dir("k1"), SubtitleJournal.chunkName(p[1]) + ".tmp").writeText("{\"v\":1,\"own\":[1,2],\"wor")
        assertEquals(1, journal.readChunks("k1").size)
        // A kill in the middle of rewriting the job file leaves the old one in place.
        File(journal.dir("k1"), "job.json.tmp").writeText("{\"v\":1,\"ke")
        assertNotNull(journal.read("k1"))
    }

    @Test
    fun aDamagedChunkIsDeletedSoThatChunkRunsAgain() {
        val journal = j
        val p = plan()
        journal.create(job(plan = p))
        journal.writeChunk("k1", p[0], words(2, 100))
        journal.writeChunk("k1", p[1], words(2, 400_000))
        File(journal.dir("k1"), SubtitleJournal.chunkName(p[1])).writeText("not json")
        val got = journal.readChunks("k1")
        assertEquals(1, got.size)
        assertFalse(File(journal.dir("k1"), SubtitleJournal.chunkName(p[1])).exists())
    }

    @Test
    fun aDamagedJobFileIsDeletedWithTheJournal() {
        val journal = j
        journal.create(job())
        File(journal.dir("k1"), "job.json").writeText("{}")
        assertNull(journal.read("k1"))
        assertFalse(journal.dir("k1").exists())
    }

    @Test
    fun theMissingChunksAreThoseNotSaved() {
        val journal = j
        val p = plan()
        journal.create(job(plan = p))
        journal.writeChunk("k1", p[0], words(1, 0))
        journal.writeChunk("k1", p[2], words(1, 700_000))
        val done = journal.readChunks("k1")
        val missing = p.filter { !done.containsKey(it.ownStartMs to it.ownEndMs) }
        assertEquals(listOf(p[1], p[3]), missing)
        assertEquals((p[0].ownMs + p[2].ownMs) * 100 / 1_000_000, journal.percent(journal.read("k1")!!, done).toLong())
    }

    private fun now(job: SubtitleJournal.JobFile, key: String? = job.key, opens: Boolean = true, model: String? = job.model, size: Long = job.modelSize, constants: String = job.constants, at: Long = job.createdAt + 1000, lang: String? = null) =
        SubtitleJournal.Now(key, opens, model, size, constants, at, lang)

    @Test
    fun aJournalResumesOnlyWhenEverythingIsTheSame() {
        val journal = j
        val a = job()
        assertEquals(SubtitleJournal.Verdict.OK, journal.verdict(a, now(a)))
        assertEquals(SubtitleJournal.Verdict.VIDEO_GONE, journal.verdict(a, now(a, opens = false)))
        assertEquals(SubtitleJournal.Verdict.VIDEO_CHANGED, journal.verdict(a, now(a, key = "k2")))
        assertEquals(SubtitleJournal.Verdict.VIDEO_CHANGED, journal.verdict(a, now(a, key = null)))
        assertEquals(SubtitleJournal.Verdict.MODEL_CHANGED, journal.verdict(a, now(a, model = "other.bin")))
        assertEquals(SubtitleJournal.Verdict.MODEL_CHANGED, journal.verdict(a, now(a, size = 1)))
        assertEquals(SubtitleJournal.Verdict.MODEL_CHANGED, journal.verdict(a, now(a, model = null)))
        assertEquals(SubtitleJournal.Verdict.PLAN_CHANGED, journal.verdict(a, now(a, constants = "2|360")))
        assertEquals(SubtitleJournal.Verdict.OLD, journal.verdict(a, now(a, at = a.createdAt + SubtitleJournal.MAX_AGE_MS + 1)))
    }

    @Test
    fun aSplitChunkIsKeptInTheRewrittenPlan() {
        val journal = j
        val p = plan()
        journal.create(job(plan = p))
        val parts = ChunkPlan.split(p[0], null, 1_000_000)!!
        journal.update(job(plan = parts + p.drop(1)))
        val r = journal.read("k1")!!
        assertEquals(p.size + 1, r.plan.size)
        assertEquals(parts[0], r.plan[0])
    }

    @Test
    fun createReplacesAnEarlierRunOfTheSameVideo() {
        val journal = j
        val p = plan()
        journal.create(job(plan = p))
        journal.writeChunk("k1", p[0], words(2, 0))
        journal.create(job(plan = p))
        assertEquals(0, journal.readChunks("k1").size)
    }

    @Test
    fun deleteAndTheSweepClearJournals() {
        val journal = j
        val now = System.currentTimeMillis()
        journal.create(job("fresh", createdAt = now))
        journal.create(job("old", createdAt = now - SubtitleJournal.MAX_AGE_MS - 10_000))
        File(journal.root, "orphan").mkdirs()
        File(journal.root, "orphan/chunk-1-2.json.tmp").writeText("x")
        File(journal.dir("fresh"), "chunk-0-5.json.tmp").writeText("torn")
        journal.sweep(now + SubtitleJournal.FRESH_MS + 1000)   // the leftovers are a few minutes old
        assertEquals(listOf("fresh"), journal.keys())
        assertFalse(File(journal.dir("fresh"), "chunk-0-5.json.tmp").exists())
        assertFalse(File(journal.root, "orphan").exists())
        journal.delete("fresh")
        assertTrue(journal.keys().isEmpty())
    }

    @Test
    fun theSweepKeepsTheTotalUnderTheCap() {
        val journal = j
        val now = System.currentTimeMillis()
        val p = plan()
        for (k in listOf("a", "b", "c")) {
            journal.create(job(k, plan = p, createdAt = now))
            journal.writeChunk(k, p[0], words(500, 0))
        }
        File(journal.dir("a"), "job.json").setLastModified(now - 3000)
        File(journal.dir("a"), SubtitleJournal.chunkName(p[0])).setLastModified(now - 3000)
        val one = journal.dir("b").walkTopDown().filter { it.isFile }.sumOf { it.length() }
        journal.sweep(now, maxBytes = one * 2 + 10)
        assertEquals(setOf("b", "c"), journal.keys().toSet())
    }

    @Test
    fun aDifferentLanguageIsNotResumed() {
        val j = SubtitleJournal(java.io.File(System.getProperty("java.io.tmpdir"), "jl-" + System.nanoTime()).also { it.mkdirs() })
        val p = ChunkPlan.plan(1_000_000, null, 300)
        val job = SubtitleJournal.JobFile("kl", "content://v", "m.bin", 100, "he", 1_000_000, ChunkPlan.constants, p)
        assertEquals(SubtitleJournal.Verdict.OK, j.verdict(job, now(job, lang = "he")))
        assertEquals(SubtitleJournal.Verdict.LANG_CHANGED, j.verdict(job, now(job, lang = "en")))
        assertEquals(SubtitleJournal.Verdict.OK, j.verdict(job, now(job)))
        j.root.deleteRecursively()
    }

    @Test
    fun deleteByUriRemovesOnlyThatVideosJournals() {
        val journal = j
        journal.create(job("a")); journal.create(job("b").let { SubtitleJournal.JobFile("b", "content://v/2", it.model, it.modelSize, it.lang, it.totalMs, it.constants, it.plan) }); journal.create(job("c"))
        assertEquals(setOf("a", "c"), journal.deleteByUri("content://v/1").toSet())
        assertEquals(setOf("b"), journal.keys().toSet())
    }

    @Test
    fun sweepLeavesTheJournalOfTheRunThatIsGoing() {
        val journal = j
        val old = System.currentTimeMillis() - 30L * 24 * 3600_000
        journal.create(job("live", createdAt = old)); journal.create(job("dead", createdAt = old))
        File(journal.dir("live"), "x.tmp").writeText("in use")
        journal.sweep(keep = setOf("live"))
        assertEquals(setOf("live"), journal.keys().toSet())
        assertTrue(File(journal.dir("live"), "x.tmp").exists())
    }

    @Test
    fun aFolderAndATempFileMadeJustNowAreNotLeftovers() {
        val journal = j
        val now = System.currentTimeMillis()
        journal.root.mkdirs()
        File(journal.root, "starting").mkdirs()                       // a run that has made its folder and not its job file yet
        journal.create(job("run"))
        File(journal.dir("run"), "chunk.tmp").writeText("being written")
        journal.sweep(now)
        assertTrue(File(journal.root, "starting").exists())
        assertTrue(File(journal.dir("run"), "chunk.tmp").exists())
        journal.sweep(now + SubtitleJournal.FRESH_MS + 1000)           // a while later they are leftovers
        assertFalse(File(journal.root, "starting").exists())
        assertFalse(File(journal.dir("run"), "chunk.tmp").exists())
    }
}
