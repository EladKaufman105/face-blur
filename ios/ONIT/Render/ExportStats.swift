// The export's stats panel numbers (Android pipeline/ExportStats.kt; web lib/exportstats.ts) and the time left
// (Android ui/Eta.kt). Android's "blur per frame" is not measured here: the frames are drawn by the system's
// composition, so there is no per-frame blur time to read.
import Foundation

/// What the sound goes through in the export.
enum AudioStep: String, Equatable {
    case copy, reencode, pitch, voice, sfx, cuts, muted
}

/// What is known when the export starts.
struct ExportFacts: Equatable {
    var srcWidth: Int
    var srcHeight: Int
    var width: Int
    var height: Int
    var hevc: Bool
    /// nil: not known (the simulator).
    var hardware: Bool?
    /// Bits a second asked of the encoder.
    var bitrate: Int
    var fps: Double
    var outFps: Double
    var totalFrames: Int
    var audio: [AudioStep]

    var codecName: String { hevc ? "HEVC" : "H.264" }
}

struct ExportSnapshot: Equatable {
    var atMs: Int
    /// Frames written since the export began (or since its last try).
    var frames: Int
    var facts: ExportFacts?
}

/// Counted while the export runs (written on its queue, read on the main thread).
final class ExportCounters: @unchecked Sendable {
    private let lock = NSLock()
    private var count = 0
    private var known: ExportFacts?

    var facts: ExportFacts? {
        get { lock.lock(); defer { lock.unlock() }; return known }
        set { lock.lock(); known = newValue; lock.unlock() }
    }

    var frames: Int { lock.lock(); defer { lock.unlock() }; return count }

    func onFrame() { lock.lock(); count += 1; lock.unlock() }

    /// A new try of the export counts from zero.
    func reset() { lock.lock(); count = 0; known = nil; lock.unlock() }

    func snapshot(atMs: Int) -> ExportSnapshot { ExportSnapshot(atMs: atMs, frames: frames, facts: facts) }
}

struct ExportSeries: Equatable {
    var values: [Double]
    var avg: Double { values.isEmpty ? 0 : values.reduce(0, +) / Double(values.count) }
    var min: Double { values.min() ?? 0 }
    var max: Double { values.max() ?? 0 }
}

struct ExportStats: Equatable {
    var facts: ExportFacts
    var latest: ExportSnapshot
    /// Frames a second now and over the whole export so far.
    var fps: Double
    var fpsAvg: Double
    var fpsHistory: ExportSeries
}

/// Turns the snapshots of one export into `ExportStats`: the rate over the last `windowMs`, a chart sample about every
/// `stepMs`; past `keep` samples every second one goes and new ones are kept half as often.
struct ExportHistory {
    let keep: Int
    let stepMs: Int
    let windowMs: Int
    private var first: ExportSnapshot?
    private var recent: [ExportSnapshot] = []
    private var fps = 0.0
    private var history: [Double] = []
    private var keptAt = 0
    private var stride = 1
    private var passed = 0

    init(keep: Int = 120, stepMs: Int = 190, windowMs: Int = 1000) {
        self.keep = keep
        self.stepMs = stepMs
        self.windowMs = windowMs
    }

    /// nil until the export's facts are known.
    mutating func add(_ s: ExportSnapshot) -> ExportStats? {
        guard let facts = s.facts else { return nil }
        if recent.isEmpty || s.frames < (recent.last?.frames ?? 0) {
            recent = [s]
            first = s
            keptAt = s.atMs
        } else {
            recent.append(s)
            // The window's base: the newest snapshot at least `windowMs` old, else the first.
            while recent.count > 2 && recent[1].atMs <= s.atMs - windowMs { recent.removeFirst() }
            let base = recent[0]
            let dt = s.atMs - base.atMs, df = s.frames - base.frames
            if dt > 0 && df >= 0 { fps = Double(df) * 1000 / Double(dt) }
            if s.atMs - keptAt >= stepMs {
                keptAt = s.atMs
                keepSample()
            }
        }
        let start = first ?? s
        let whole = s.atMs - start.atMs
        return ExportStats(facts: facts, latest: s, fps: fps,
                           fpsAvg: whole > 0 ? Double(s.frames - start.frames) * 1000 / Double(whole) : 0,
                           fpsHistory: ExportSeries(values: history))
    }

    private mutating func keepSample() {
        passed += 1
        if passed < stride { return }
        passed = 0
        history.append(fps)
        if history.count > keep {
            history = history.enumerated().filter { $0.offset % 2 == 0 }.map { $0.element }
            stride *= 2
        }
    }
}

/// Time left from how fast the progress has moved since the step began; nothing until there is enough to go on.
struct ExportEta {
    private var started: Int?
    private var p0 = 0.0
    private var shown: Int?
    private var shownAt = 0

    mutating func remainingMs(_ p: Double, now: Int) -> Int? {
        if started == nil {
            started = now
            p0 = p
        }
        let elapsed = now - (started ?? now)
        let dp = p - p0
        if elapsed < 2000 || dp < 0.02 { return nil }
        return max(0, Int(((1 - p) / dp * Double(elapsed)).rounded()))
    }

    /// `raw` eased into the last estimate counted down by the time since: no jumps between readings.
    mutating func smooth(_ raw: Int?, now: Int) -> Int? {
        let counted = shown.map { max(0, $0 - (now - shownAt)) }
        let v: Int
        if let raw = raw {
            v = counted.map { Int((Double($0) * 0.85 + Double(raw) * 0.15).rounded()) } ?? raw
        } else {
            guard let c = counted else { return nil }
            v = c
        }
        shown = v
        shownAt = now
        return v
    }
}
