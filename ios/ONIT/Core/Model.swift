// The data model the engine (analysis) and the app (editor, rendering, projects) share.
// Mirrors web/src/lib/types.ts: boxes are (cx, cy, w, h) as fractions of the upright frame.
import Foundation

/// A face found on one frame: center and size as fractions of the upright frame.
struct Det: Codable, Equatable {
    var cx: Float
    var cy: Float
    var w: Float
    var h: Float
    var score: Float
    /// Score of the same face re-detected on a centered, upscaled crop (0 if not re-checked).
    var verify: Float = 0
}

/// Contiguous boxes from frame `first` (4 floats per frame).
struct BoxRun: Codable, Equatable {
    var first: Int
    var boxes: [Float]

    var count: Int { boxes.count / 4 }
    var last: Int { first + count - 1 }
}

/// A face followed through the video: one box per frame from `first`, contiguous.
struct Track: Codable, Equatable, Identifiable {
    var id: Int
    /// First frame index the track covers.
    var first: Int
    /// 4 floats per frame (cx, cy, w, h), fractions of the upright frame.
    var boxes: [Float]
    /// The best detection's frame (for the thumbnail).
    var best: Int
    /// Placed by hand, not found by the detector.
    var manual: Bool = false
    /// The blur's size relative to the face, set by the user (1 if not).
    var scale: Float = 1
    /// An automatic blur the user changed.
    var edited: Bool = false
    /// The user turned this blur off (it stays in the project, is not drawn or exported).
    var off: Bool = false
    /// The person this blur belongs to (blurs of one face seen in several stretches share it; nil: its own person).
    /// A label only: it never changes a frame a blur covers (web `Track.person`, docs/face-reid.md).
    var person: Int? = nil
    /// Guessed boxes beside `boxes` (web `Track.guess`, Core/HoleCover.swift): where the face is likely to be while the detector
    /// lost it. They are blurred like any box, and are not part of `first`, `last` or `boxes`, so grouping, thumbnails and the
    /// re-run's identity never read them. Nil: none (an older project: no such key).
    var guess: [BoxRun]? = nil
    /// A short piece the extra coverage added (web `Track.piece`): the grouping into people puts it with a person after
    /// the others are grouped. Nil: not one.
    var piece: Bool? = nil

    var count: Int { boxes.count / 4 }
    var last: Int { first + count - 1 }

    /// The box at frame `i`, or nil outside the track.
    func box(at i: Int) -> (cx: Float, cy: Float, w: Float, h: Float)? {
        let k = i - first
        guard k >= 0, k < count else { return nil }
        return (boxes[k * 4], boxes[k * 4 + 1], boxes[k * 4 + 2], boxes[k * 4 + 3])
    }

    /// Every box this track blurs on frame `i`: its own and its guessed ones. What draws, hits and exports.
    func blurBoxes(at i: Int) -> [(cx: Float, cy: Float, w: Float, h: Float)] {
        var out: [(cx: Float, cy: Float, w: Float, h: Float)] = []
        if let b = box(at: i) { out.append(b) }
        for r in guess ?? [] {
            let k = i - r.first
            if k >= 0 && k < r.count { out.append((r.boxes[k * 4], r.boxes[k * 4 + 1], r.boxes[k * 4 + 2], r.boxes[k * 4 + 3])) }
        }
        return out
    }

    /// The box at frame `i`, or the nearest one when `i` is outside the track.
    func boxNear(_ i: Int) -> (cx: Float, cy: Float, w: Float, h: Float) {
        let k = min(count - 1, max(0, i - first))
        return (boxes[k * 4], boxes[k * 4 + 1], boxes[k * 4 + 2], boxes[k * 4 + 3])
    }
}

/// A face crop the grouping into people embeds (web `ReidPick`): track `id`, video frame `frame`, the face found there
/// (cx, cy, w, h as fractions of the frame).
struct ReidPick: Codable, Equatable {
    var id: Int
    var frame: Int
    var box: [Float]
}

/// The result of analysing one video.
struct Analysis: Codable, Equatable {
    /// Presentation time of each frame of the video (seconds), ascending. Every frame, not only detected ones.
    var times: [Double]
    /// Upright (display) size in pixels, after the track's rotation.
    var width: Int
    var height: Int
    var fps: Double
    var tracks: [Track]
    /// First frames of the shots after the first (hard cuts).
    var cuts: [Int] = []
    /// Those of `cuts` after which the shapes are the same (Core/Cuts.swift): the suspected holes look across them. Nil:
    /// none, or an older project (no such key): every cut is hard then.
    var softCuts: [Int]? = nil
    /// Automatic blurs with weak evidence behind them (the "check the faces" hint).
    var lowConfidence: Int = 0
    /// Detection mode it ran in (DetectMode.rawValue: "normal", "extended", "fast" or "selfie").
    var mode: String = "normal"
    /// The sensitivity it ran at, 0...100 in steps of 5 (nil: 0; an Optional so that an older project file, which has no
    /// such key, still decodes). Read it as `sensitivityPercent`.
    var sensitivity: Int? = nil
    /// Detection ran lighter than the app's (web: `reduced`). The iOS engine assumes the device keeps up and never sets it.
    var reduced: Bool? = nil
    /// The crops the faces can be grouped into people from (web `reidPlan`), made at detection time so that a grouping
    /// that did not finish can be asked for later. Nil: none (an older project: no such key).
    var reidPlan: [ReidPick]? = nil

    /// The frame shown at `time` (seconds): the last one that starts at or before it.
    func frame(at time: Double) -> Int {
        Analysis.frameAt(times, time)
    }

    static func frameAt(_ times: [Double], _ time: Double) -> Int {
        guard !times.isEmpty else { return 0 }
        let t = time + 1e-4
        if t < times[0] { return 0 }
        var lo = 0, hi = times.count - 1
        while lo < hi {
            let mid = (lo + hi + 1) >> 1
            if times[mid] <= t { lo = mid } else { hi = mid - 1 }
        }
        return lo
    }
}

enum BlurMode: String, Codable, CaseIterable {
    case blur, pixelate, solid
}

/// How blurs look (web/src/lib/types.ts Look).
struct Look: Codable, Equatable {
    var mode: BlurMode = .blur
    /// 0...1
    var strength: Float = 0.6
    /// Ellipse size relative to the face box.
    var padding: Float = 1.6

    static let `default` = Look()
}

/// Progress reported by the analysis.
struct AnalyzeProgress {
    enum Stage { case preparing, detecting, tracking, done }
    var stage: Stage
    /// 0...1 over the whole analysis.
    var fraction: Double
    /// Faces (tracks) known so far, for the progress screen. May be 0 until tracking.
    var facesSoFar: Int = 0
    /// The pass's counters at this moment, for the statistics panel (nil from an analyzer that counts none).
    var stats: StatsSnapshot? = nil
}

enum AnalyzeError: Error {
    case noVideoTrack
    case modelMissing(String)
    case cancelled
    case readFailed(String)
}

/// How faces are looked for (web: lib/sensitivity.ts DetectMode; the raw values are those of the template and project JSON).
enum DetectMode: String, Codable, CaseIterable {
    /// The default: about 15 detections a second, RetinaFace + YuNet.
    case normal
    /// Every frame, weaker evidence, and a frame bigger than the fine pass also in tiles at its own size ("sensitive" on the web).
    case extended
    /// The hybrid: YuNet at the frame's full size on every n-th frame plus the fused pass 2.5 a second.
    case fast
    /// MediaPipe's BlazeFace full range on every frame, nothing else (a talking head).
    case selfie
}

/// What the person chose under "Run detection" (web: mode + sensitivity of the analysis request).
struct DetectOptions: Equatable {
    var mode: DetectMode = .normal
    /// 0...100 in steps of 5 (anything else is clamped and rounded to a step). 0 is the mode's own detection exactly.
    var sensitivity: Int = 0

    init(mode: DetectMode = .normal, sensitivity: Int = 0) {
        self.mode = mode
        self.sensitivity = sensitivity
    }

    /// The sensitivity on its steps of 5, within 0...100.
    var quantized: Int { return Sensitivity.quantize(sensitivity) }
}

/// The engine's entry point (implemented in Engine/Analyzer.swift).
protocol FaceAnalyzing: AnyObject {
    /// Analyses the video at `url` (a local file): every frame's time, detections at about 15 per
    /// second of video, then the offline tracker. Runs off the main thread. Throws
    /// AnalyzeError.cancelled when `isCancelled` turns true.
    func analyze(url: URL,
                 progress: @escaping (AnalyzeProgress) -> Void,
                 isCancelled: @escaping () -> Bool) async throws -> Analysis
}

/// An analyzer that takes the detection mode and sensitivity (Engine/Analyzer.swift). `FaceAnalyzing.analyze` is this with the default options.
protocol ModeAnalyzing: FaceAnalyzing {
    func analyze(url: URL,
                 options: DetectOptions,
                 progress: @escaping (AnalyzeProgress) -> Void,
                 isCancelled: @escaping () -> Bool) async throws -> Analysis
}

extension Analysis {
    /// The mode it ran in (an unknown or empty `mode` reads as normal).
    var detectMode: DetectMode { return DetectMode(rawValue: mode) ?? .normal }
    /// The sensitivity it ran at, 0...100.
    var sensitivityPercent: Int { return sensitivity ?? 0 }
    /// Fast detection ran (its notice, a batch's flag).
    var ranFast: Bool { return detectMode == .fast }
    /// Selfie detection ran (its notice, a batch's flag).
    var ranSelfie: Bool { return detectMode == .selfie }
    /// Extended detection ran.
    var ranExtended: Bool { return detectMode == .extended }
    /// Detection ran lighter than the app's, or fast or selfie ran: the whole video is worth a look. A face that was found
    /// and is blurred is no reason, however weak its detections were (the suspected holes are told apart, `FacesHoles`).
    var needsFaceCheck: Bool { return (reduced ?? false) || ranFast || ranSelfie }
}
