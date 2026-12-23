// How a long sound is cut for Whisper, and how the chunks' words are joined: the port of Android's ChunkPlan, WordMerge
// and ChunkRunner (A/subs; docs/specs/long-video.md). Whisper already works in independent 30 s windows (no_context), so
// a chunk boundary is the same kind of boundary it has anyway: chunking changes the memory peak and nothing else.
// Everything is in milliseconds, so a word's time is exact across chunks.
import Foundation

/// One recognized word with its time in ms of the whole sound, and its DTW times (also absolute) if the model has them.
struct SubsRawWord: Codable, Equatable {
    var startMs: Int
    var endMs: Int
    var text: String
    var dtwFirst: Int?
    var dtwLast: Int?
    var dtwComma: Int?

    var dtw: SubsDtw.Word? {
        guard let f = dtwFirst, let l = dtwLast else { return nil }
        return SubsDtw.Word(first: f, last: l, comma: dtwComma ?? -1)
    }

    func shifted(by d: Int) -> SubsRawWord {
        if d == 0 { return self }
        var o = self
        o.startMs += d
        o.endMs += d
        if let f = dtwFirst { o.dtwFirst = f + d }
        if let l = dtwLast { o.dtwLast = l + d }
        if let c = dtwComma, c >= 0 { o.dtwComma = c + d }
        return o
    }
}

enum SubsChunkPlan {
    /// Up to this long, one call.
    static let singlePassSec = 360
    /// The chunk length.
    static let chunkSec = 300
    /// On a device with little memory.
    static let chunkSecLow = 120
    /// The context read around a chunk in all (4 s each side of a cut).
    static let overlapSec = 8
    /// A cut moves to the quietest 200 ms within this far of its nominal place.
    static let snapSec = 3
    /// A shorter tail joins the previous chunk.
    static let minTailSec = 20
    /// After a memory failure a chunk is halved, down to this length.
    static let minChunkSec = 60
    /// The quietest 200 ms must be this far under the average of its neighbourhood to be a place to cut.
    static let snapMinDipDb: Float = 6
    /// Raised when the numbers above change: a journal made with another plan is not resumed.
    static let version = 1
    static let stepMs = 20
    static let quietSteps = 10

    static var constants: String {
        "\(version)|\(singlePassSec)|\(chunkSec)|\(overlapSec)|\(snapSec)|\(minTailSec)|\(minChunkSec)"
    }

    static let openEnd = Int.max

    struct Chunk: Codable, Equatable {
        var ownStartMs: Int
        var ownEndMs: Int
        var readStartMs: Int
        var readEndMs: Int
    }

    /// The plan for a sound of `totalMs` with the 20 ms dB envelope `env` (nil: cuts stay nominal).
    static func plan(totalMs: Int, env: [Float]?, chunkSec len: Int = chunkSec) -> [Chunk] {
        if totalMs <= singlePassSec * 1000 { return [Chunk(ownStartMs: 0, ownEndMs: openEnd, readStartMs: 0, readEndMs: totalMs)] }
        let l = len * 1000
        var cuts: [Int] = []
        var k = 1
        while k * l < totalMs {
            cuts.append(snap(nominalMs: k * l, env: env, totalMs: totalMs))
            k += 1
        }
        while let last = cuts.last, totalMs - last < minTailSec * 1000 { cuts.removeLast() }
        return fromCuts(cuts, totalMs: totalMs)
    }

    static func fromCuts(_ cuts: [Int], totalMs: Int) -> [Chunk] {
        let ctx = overlapSec * 500
        let bounds = [0] + cuts
        return bounds.indices.map { i in
            let a = bounds[i]
            let last = i == bounds.count - 1
            let b = last ? openEnd : bounds[i + 1]
            return Chunk(ownStartMs: a, ownEndMs: b, readStartMs: max(0, a - ctx), readEndMs: last ? totalMs : min(totalMs, b + ctx))
        }
    }

    /// The chunk cut in two after a memory failure; nil when it can't be made shorter.
    static func split(_ chunk: Chunk, env: [Float]?, totalMs: Int) -> [Chunk]? {
        let end = chunk.ownEndMs == openEnd ? totalMs : chunk.ownEndMs
        let len = end - chunk.ownStartMs
        let half = max(minChunkSec * 1000, len / 2)
        if len - half < minTailSec * 1000 { return nil }
        let lo = chunk.ownStartMs + minChunkSec * 1000 / 2
        let hi = end - minTailSec * 1000
        let raw = snap(nominalMs: chunk.ownStartMs + half, env: env, totalMs: totalMs)
        let cut = min(max(raw, lo), max(lo, hi))
        let ctx = overlapSec * 500
        return [
            Chunk(ownStartMs: chunk.ownStartMs, ownEndMs: cut, readStartMs: chunk.readStartMs, readEndMs: min(totalMs, cut + ctx)),
            Chunk(ownStartMs: cut, ownEndMs: chunk.ownEndMs, readStartMs: max(0, cut - ctx), readEndMs: chunk.readEndMs),
        ]
    }

    /// The cut for a nominal place: the middle of the quietest 200 ms within `snapSec` of it, if that is clearly quieter
    /// than its surroundings, else the nominal place. Of equally quiet places the nearest wins.
    static func snap(nominalMs: Int, env: [Float]?, totalMs: Int) -> Int {
        guard let env = env else { return nominalMs }
        let lo = max(0, nominalMs - snapSec * 1000) / stepMs
        let hi = min(min(totalMs, nominalMs + snapSec * 1000) / stepMs - quietSteps, env.count - quietSteps)
        if hi <= lo { return nominalMs }
        let nomStep = nominalMs / stepMs - quietSteps / 2
        var best = -1
        var bestDb = Double.greatestFiniteMagnitude
        var sumAll = 0.0
        var n = 0
        var run = 0.0
        for j in 0..<quietSteps { run += Double(env[lo + j]) }
        var i = lo
        while i <= hi {
            let m = run / Double(quietSteps)
            sumAll += m
            n += 1
            if m < bestDb - 1e-9 || (abs(m - bestDb) <= 1e-9 && abs(i - nomStep) < abs(best - nomStep)) {
                bestDb = m
                best = i
            }
            if i < hi { run += Double(env[i + quietSteps]) - Double(env[i]) }
            i += 1
        }
        if best < 0 || sumAll / Double(n) - bestDb < Double(snapMinDipDb) { return nominalMs }
        return (best + quietSteps / 2) * stepMs
    }
}

/// Joining the chunks' words. The two chunks at a cut hear the same words with different times, so ownership by start
/// time alone could lose a word or double it. Each chunk keeps ALL the words of its window from `leadMs` before its own
/// start to `trailMs` after its own end, and the two lists are joined by aligning the words of the overlap by their text.
/// Where nothing aligns both copies are kept: a doubled word is acceptable, a lost one never is.
enum SubsWordMerge {
    static let leadMs = 4000
    static let trailMs = 4000
    static let matchMs = 2500
    static let dtSpreadMs = 400
    private static let big = 10_000_000

    struct Part {
        var ownStartMs: Int
        var ownEndMs: Int
        var words: [SubsRawWord]
    }

    /// The words of `window` (relative to it, shifted by `windowStartMs`) that a chunk keeps.
    static func owned(_ window: [SubsRawWord], windowStartMs: Int, ownStartMs: Int, ownEndMs: Int) -> [SubsRawWord] {
        let end = ownEndMs > Int.max - trailMs ? Int.max : ownEndMs + trailMs
        return window.map { $0.shifted(by: windowStartMs) }.stableSorted().filter { $0.startMs >= ownStartMs - leadMs && $0.startMs < end }
    }

    static func ownCount(_ words: [SubsRawWord], ownStartMs: Int, ownEndMs: Int) -> Int {
        words.filter { $0.startMs >= ownStartMs && $0.startMs < ownEndMs }.count
    }

    /// Letters and digits only, lower case.
    static func norm(_ t: String) -> String {
        String(subsScalars: t.unicodeScalars.filter { $0.subsIsLetter || $0.subsIsNumber }).lowercased()
    }

    /// The same word heard twice: equal text, or one has a Hebrew prefix letter or two more.
    static func sameWord(_ a: String, _ b: String) -> Bool {
        let x = norm(a), y = norm(b)
        if x.isEmpty || y.isEmpty { return false }
        if x == y { return true }
        // Kotlin's String is UTF-16: lengths and the prefix are counted in units (WordMerge.sameWord).
        let xs = Array(x.utf16), ys = Array(y.utf16)
        let (long, short) = xs.count >= ys.count ? (xs, ys) : (ys, xs)
        guard short.count >= 2, long.count - short.count >= 1, long.count - short.count <= 2 else { return false }
        guard Array(long.suffix(short.count)) == short else { return false }
        return long.prefix(long.count - short.count).allSatisfy { SubsM.isPrefixUnit($0) }
    }

    private static func align(_ a: [SubsRawWord], _ b: [SubsRawWord]) -> [(Int, Int)] {
        let n = a.count, m = b.count
        func ok(_ i: Int, _ j: Int) -> Bool { sameWord(a[i].text, b[j].text) && abs(a[i].startMs - b[j].startMs) <= matchMs }
        func gain(_ i: Int, _ j: Int) -> Int { big - abs(a[i].startMs - b[j].startMs) }
        var d = [[Int]](repeating: [Int](repeating: 0, count: m + 1), count: n + 1)
        if n > 0 && m > 0 {
            for i in stride(from: n - 1, through: 0, by: -1) {
                for j in stride(from: m - 1, through: 0, by: -1) {
                    var best = max(d[i + 1][j], d[i][j + 1])
                    if ok(i, j) { best = max(best, d[i + 1][j + 1] + gain(i, j)) }
                    d[i][j] = best
                }
            }
        }
        var out: [(Int, Int)] = []
        var i = 0, j = 0
        while i < n && j < m {
            if ok(i, j) && d[i][j] == d[i + 1][j + 1] + gain(i, j) {
                out.append((i, j))
                i += 1
                j += 1
            } else if d[i + 1][j] >= d[i][j + 1] {
                i += 1
            } else {
                j += 1
            }
        }
        if out.isEmpty { return out }
        let dts = out.map { b[$0.1].startMs - a[$0.0].startMs }.sorted()
        let med = dts.count % 2 == 1 ? dts[dts.count / 2] : (dts[dts.count / 2 - 1] + dts[dts.count / 2]) / 2
        return out.filter { abs((b[$0.1].startMs - a[$0.0].startMs) - med) <= dtSpreadMs }
    }

    /// The chunks' parts in order, joined (see the file's note).
    static func merge(_ rawParts: [Part]) -> [SubsRawWord] {
        if rawParts.isEmpty { return [] }
        let parts = rawParts.map { Part(ownStartMs: $0.ownStartMs, ownEndMs: $0.ownEndMs, words: $0.words.stableSorted()) }
        var out: [SubsRawWord] = []
        let first = parts[0]
        out += first.words.filter { $0.startMs >= first.ownStartMs && $0.startMs < first.ownEndMs }
        if parts.count > 1 {
            for k in 1..<parts.count {
                let a = parts[k - 1], b = parts[k]
                let cut = b.ownStartMs
                let ao = a.words.filter { $0.startMs >= cut - leadMs && $0.startMs <= cut + trailMs }
                let bOwn = b.words.filter { $0.startMs < b.ownEndMs }
                let bo = bOwn.filter { $0.startMs >= cut - leadMs && $0.startMs <= cut + trailMs }
                let pairs = align(ao, bo)
                if pairs.isEmpty {
                    out += ao.filter { $0.startMs >= cut }
                    out += bOwn.filter { $0.startMs >= cut - leadMs }
                    continue
                }
                var jp = 0
                var jpBest = Int.max
                for q in pairs.indices {
                    let d = min(abs(ao[pairs[q].0].startMs - cut), abs(bo[pairs[q].1].startMs - cut))
                    if d < jpBest { jpBest = d; jp = q }
                }
                // The earlier part's words of the overlap are replaced by the joined ones.
                out = out.filter { w in !ao.contains(where: { $0 == w }) }
                var pa = -1, pb = -1
                for q in 0...pairs.count {
                    let na = q < pairs.count ? pairs[q].0 : ao.count
                    let nb = q < pairs.count ? pairs[q].1 : bo.count
                    let ag = Array(ao[(pa + 1)..<na]), bg = Array(bo[(pb + 1)..<nb])
                    let (prim, sec) = q <= jp ? (ag, bg) : (bg, ag)
                    out += prim
                    out += sec
                    if q < pairs.count { out.append((q < jp && ao[na].startMs < cut) ? ao[na] : bo[nb]) }
                    pa = na
                    pb = nb
                }
                out += bOwn.filter { w in !bo.contains(where: { $0 == w }) && w.startMs > cut + trailMs }
            }
        }
        return out.stableSorted()
    }
}

extension Array where Element == SubsRawWord {
    /// Sorted by start; words with the same start stay in their order (the web's and Kotlin's sorts are stable).
    func stableSorted() -> [SubsRawWord] {
        enumerated().sorted { $0.element.startMs != $1.element.startMs ? $0.element.startMs < $1.element.startMs : $0.offset < $1.offset }.map { $0.element }
    }
}

/// What one Whisper call on a window gave: its words (ms relative to the window) and the language it spoke or detected.
struct SubsWindowResult {
    var words: [SubsRawWord]
    var language: String
}

struct SubsWindowOutOfMemory: Error {}
struct SubsNotEnoughMemory: Error {}

/// The loop over the chunks of a long sound. Pure (the Whisper call is `transcribe`), so it is tested with a fake recognizer.
enum SubsChunkRunner {
    static let minWordsToLock = 3

    struct Result {
        var words: [SubsRawWord]
        var language: String
        var chunks: [SubsChunkPlan.Chunk]
    }

    /// - lang: "auto" or a language code: with auto, the first chunk that gives at least `minWordsToLock` words decides the
    ///   language and the rest are forced to it; anything else is forced as it is.
    /// - saved: the words of chunks done before, by their own start and end (ms).
    static func run(
        totalMs: Int,
        env: [Float]?,
        plan: [SubsChunkPlan.Chunk],
        lang: String,
        saved: [String: [SubsRawWord]] = [:],
        lockedLanguage: String = "",
        transcribe: (_ chunk: SubsChunkPlan.Chunk, _ lang: String, _ onWindowProgress: @escaping (Double) -> Void) throws -> SubsWindowResult,
        onChunkDone: (SubsChunkPlan.Chunk, [SubsRawWord]) -> Void = { _, _ in },
        onPlan: ([SubsChunkPlan.Chunk]) -> Void = { _ in },
        onLanguage: (String) -> Void = { _ in },
        onChunkStart: (Int, Int) -> Void = { _, _ in },
        isActive: () -> Bool = { true },
        onProgress: @escaping (Double) -> Void = { _ in }
    ) throws -> Result {
        var queue = plan
        var done: [SubsChunkPlan.Chunk] = []
        var words: [Int: [SubsRawWord]] = [:]
        var language = lockedLanguage.isEmpty ? lang : lockedLanguage
        var locked = lang != "auto" || !lockedLanguage.isEmpty
        var detected = lang == "auto" ? lockedLanguage : lang
        var doneMs = 0
        func report(_ f: Double) { onProgress(min(1, max(0, f))) }
        while !queue.isEmpty {
            if !isActive() { throw CancellationError() }
            let c = queue.removeFirst()
            let ownEnd = c.ownEndMs == SubsChunkPlan.openEnd ? totalMs : c.ownEndMs
            let ownMs = max(1, ownEnd - c.ownStartMs)
            if let prior = saved[key(c)] {
                words[c.ownStartMs] = prior
                done.append(c)
                doneMs += ownMs
                report(Double(doneMs) / Double(max(1, totalMs)))
                continue
            }
            onChunkStart(done.count, done.count + queue.count + 1)
            let use = locked ? language : lang
            let result: SubsWindowResult
            do {
                let base = doneMs
                result = try transcribe(c, use) { p in report((Double(base) + min(1, max(0, p)) * Double(ownMs)) / Double(max(1, totalMs))) }
            } catch is SubsWindowOutOfMemory {
                guard let parts = SubsChunkPlan.split(c, env: env, totalMs: totalMs) else { throw SubsNotEnoughMemory() }
                queue = parts + queue
                onPlan(done + queue)
                continue
            }
            let mine = SubsWordMerge.owned(result.words, windowStartMs: c.readStartMs, ownStartMs: c.ownStartMs, ownEndMs: c.ownEndMs)
            if !locked {
                if !result.language.isEmpty { detected = result.language }
                if SubsWordMerge.ownCount(mine, ownStartMs: c.ownStartMs, ownEndMs: c.ownEndMs) >= minWordsToLock && !detected.isEmpty {
                    locked = true
                    language = detected
                    onLanguage(detected)
                }
            }
            words[c.ownStartMs] = mine
            done.append(c)
            doneMs += ownMs
            onChunkDone(c, mine)
            report(Double(doneMs) / Double(max(1, totalMs)))
        }
        let parts = done.compactMap { c in words[c.ownStartMs].map { SubsWordMerge.Part(ownStartMs: c.ownStartMs, ownEndMs: c.ownEndMs, words: $0) } }
        let merged = SubsWordMerge.merge(parts)
        return Result(words: merged, language: detected.isEmpty ? (lang == "auto" ? "" : lang) : detected, chunks: done)
    }

    /// The key a chunk's saved words are kept under.
    static func key(_ c: SubsChunkPlan.Chunk) -> String { "\(c.ownStartMs)-\(c.ownEndMs)" }
}
