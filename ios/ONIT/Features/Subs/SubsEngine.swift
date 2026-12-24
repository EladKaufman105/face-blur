// Speech -> words -> subtitles, all on the device: decode the sound, cut it into chunks (SubsChunkPlan), run Whisper on
// each window, journal each finished chunk (a killed or interrupted run goes on from there), join the chunks' words, mend
// collapsed word times, give the words their DTW bleep spans and make the subtitles (Android's SubtitleEngine, SubtitleJournal).
import Foundation
import AVFoundation

/// Finished chunks saved on disk, so a run that was killed or interrupted goes on from where it stopped (Android's SubtitleJournal).
struct SubsJournal: Codable {
    var key: String
    var model: String
    var modelSize: Int64
    var lang: String
    var totalMs: Int
    var constants: String
    var plan: [SubsChunkPlan.Chunk]
    var locked: String
    var chunks: [String: [SubsRawWord]]
    /// A template asked for a translation of this run: "Continue" still makes it.
    var translateAfter: Bool?
    /// A template's line splitting: "Continue" still cuts the lines that way.
    var splitWords: Int?
    var splitChars: Int?

    static func directory() -> URL {
        let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first ?? URL(fileURLWithPath: NSTemporaryDirectory())
        let d = base.appendingPathComponent("SubsJournal", isDirectory: true)
        try? FileManager.default.createDirectory(at: d, withIntermediateDirectories: true)
        return d
    }

    static func url(_ key: String, in dir: URL = directory()) -> URL { dir.appendingPathComponent(key + ".json") }

    static func read(_ key: String, in dir: URL = directory()) -> SubsJournal? {
        guard let d = try? Data(contentsOf: url(key, in: dir)) else { return nil }
        return try? JSONDecoder().decode(SubsJournal.self, from: d)
    }

    func write(in dir: URL = SubsJournal.directory()) {
        if let d = try? JSONEncoder().encode(self) { try? d.write(to: SubsJournal.url(key, in: dir), options: .atomic) }
    }

    static func remove(_ key: String, in dir: URL = directory()) {
        try? FileManager.default.removeItem(at: url(key, in: dir))
    }

    /// Whether this journal belongs to a run with these numbers (else it is not resumed).
    func matches(model: String, modelSize: Int64, lang: String, totalMs: Int) -> Bool {
        self.model == model && self.modelSize == modelSize && self.lang == lang && abs(self.totalMs - totalMs) < 50
            && constants == SubsChunkPlan.constants
    }

    var doneChunks: Int { chunks.count }
}

struct SubsRunResult {
    var words: [SubsWord]
    var cues: [SubsCue]
    var language: String
}

enum SubsEngine {
    enum Stage { case audio, speech }

    /// The chunk length for this device.
    static func chunkSec() -> Int {
        ProcessInfo.processInfo.physicalMemory < 4 * 1024 * 1024 * 1024 ? SubsChunkPlan.chunkSecLow : SubsChunkPlan.chunkSec
    }

    /// Raw recognized words -> the recording's words: in time order, collapsed times mended (the recognizer's own kept in
    /// rs/re/fs/fe), each with the bleep span of its DTW times when the model gave them (Android's SubtitleEngine.run).
    static func buildWords(_ raw: [SubsRawWord]) -> [SubsWord] {
        let sortedRaw = raw.stableSorted()
        let spans = SubsDtw.spans(sortedRaw.map { $0.dtw })
        let plain = sortedRaw.map { SubsWord(text: $0.text, start: Double($0.startMs) / 1000, end: Double($0.endMs) / 1000) }
        let repaired = Subs.repairWordTimes(plain)
        let order = repaired.indices.sorted { repaired[$0].start != repaired[$1].start ? repaired[$0].start < repaired[$1].start : $0 < $1 }
        return order.map { i in
            var w = repaired[i]
            if let sp = spans[i] {
                let ws = Int((w.start * 1000).rounded()), we = Int((w.end * 1000).rounded())
                let old = Subs.bleepSpan(w)
                let c = SubsDtw.checked(dtw: sp, whisper: (ws, max(we, ws + 80)),
                                        old: (Int((old.start * 1000).rounded()), Int((old.end * 1000).rounded())))
                w.ds = Double(c.start) / 1000
                w.de = Double(c.end) / 1000
            }
            return w
        }
    }

    /// Runs the whole job. `recognizer` makes the model's recognizer, on the GPU or not, when a chunk needs it (a resumed
    /// run with every chunk saved never loads it). `resume`: go on from a valid journal of this project; else start afresh.
    static func run(
        asset: AVAsset,
        key: String,
        modelURL: URL,
        modelSize: Int64,
        lang: String,
        videoDuration: Double,
        firstCueID: Int,
        resume: Bool,
        translateAfter: Bool = false,
        split: (words: Int, chars: Int) = (0, 0),
        recognizer: @escaping (_ gpu: Bool) throws -> SubsRecognizer,
        isActive: @escaping () -> Bool,
        onStage: @escaping (Stage, Double) -> Void,
        onChunk: @escaping (_ done: Int, _ total: Int) -> Void = { _, _ in }
    ) async throws -> SubsRunResult {
        let tmp = FileManager.default.temporaryDirectory.appendingPathComponent("onit-subs-\(key).pcm")
        let sound = try await SubsPcm.decode(asset: asset, to: tmp, isActive: isActive) { onStage(.audio, $0) }
        defer { sound.remove() }
        onStage(.speech, 0)
        return try await Task.detached(priority: .userInitiated) { () -> SubsRunResult in
            let totalMs = sound.durationMs
            let env: [Float]? = totalMs > SubsChunkPlan.singlePassSec * 1000 ? sound.env : nil
            var plan = SubsChunkPlan.plan(totalMs: totalMs, env: env, chunkSec: chunkSec())
            var journal: SubsJournal
            var saved: [String: [SubsRawWord]] = [:]
            var locked = ""
            if resume, let old = SubsJournal.read(key),
               old.matches(model: modelURL.lastPathComponent, modelSize: modelSize, lang: lang, totalMs: totalMs) {
                plan = old.plan
                saved = old.chunks
                locked = old.locked
                journal = old
                // This run's split, not the stopped one's ("Continue" passes the journal's own).
                journal.splitWords = split.words
                journal.splitChars = split.chars
                journal.write()
            } else {
                journal = SubsJournal(key: key, model: modelURL.lastPathComponent, modelSize: modelSize, lang: lang, totalMs: totalMs,
                                      constants: SubsChunkPlan.constants, plan: plan, locked: "", chunks: [:],
                                      translateAfter: translateAfter, splitWords: split.words, splitChars: split.chars)
                journal.write()
            }
            let rec = SubsRecognizerSwitch(make: recognizer)
            let threads = min(6, max(2, ProcessInfo.processInfo.activeProcessorCount - 2))
            let res = try SubsChunkRunner.run(
                totalMs: totalMs, env: sound.env, plan: plan, lang: lang, saved: saved, lockedLanguage: locked,
                transcribe: { chunk, useLang, onWin in
                    let a = chunk.readStartMs * SubsPcm.rate / 1000
                    let b = chunk.readEndMs * SubsPcm.rate / 1000
                    let samples = try sound.read(start: a, count: b - a)
                    return try rec.chunk(isActive: isActive) { r, stale in
                        try r.transcribe(samples: samples, lang: useLang, threads: threads, beam: 3,
                                         progress: { onWin(Double($0) / 100) }, cancelled: { !isActive() || stale() })
                    }
                },
                onChunkDone: { c, w in
                    journal.chunks[SubsChunkRunner.key(c)] = w
                    journal.write()
                },
                onPlan: { p in
                    journal.plan = p
                    journal.write()
                },
                onLanguage: { l in
                    journal.locked = l
                    journal.write()
                },
                onChunkStart: onChunk,
                isActive: isActive,
                onProgress: { onStage(.speech, $0) })
            SubsJournal.remove(key)
            let words = buildWords(res.words)
            let cues = Subs.wordsToCues(words, duration: videoDuration, firstID: firstCueID)
            return SubsRunResult(words: words, cues: cues, language: res.language)
        }.value
    }
}
