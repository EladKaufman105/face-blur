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

    var count: Int { boxes.count / 4 }
    var last: Int { first + count - 1 }

    /// The box at frame `i`, or nil outside the track.
    func box(at i: Int) -> (cx: Float, cy: Float, w: Float, h: Float)? {
        let k = i - first
        guard k >= 0, k < count else { return nil }
        return (boxes[k * 4], boxes[k * 4 + 1], boxes[k * 4 + 2], boxes[k * 4 + 3])
    }

    /// The box at frame `i`, or the nearest one when `i` is outside the track.
    func boxNear(_ i: Int) -> (cx: Float, cy: Float, w: Float, h: Float) {
        let k = min(count - 1, max(0, i - first))
        return (boxes[k * 4], boxes[k * 4 + 1], boxes[k * 4 + 2], boxes[k * 4 + 3])
    }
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
    /// Automatic blurs with weak evidence behind them (the "check the faces" hint).
    var lowConfidence: Int = 0
    /// Detection mode it ran in ("normal" for now).
    var mode: String = "normal"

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
}

enum AnalyzeError: Error {
    case noVideoTrack
    case modelMissing(String)
    case cancelled
    case readFailed(String)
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
