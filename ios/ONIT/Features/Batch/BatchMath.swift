// The time a batch needs, from what the app has learned about this phone's speed (A/batch/BatchMath.kt, the estimate
// and time-left texts of A/ui/BatchScreens.kt and A/batch/BatchState.kt). Pure but for `BatchSpeeds`' storage.
import Foundation

enum BatchMath {
    /// `analysisRatio` analysis time per second of video, `renderRatio` export time per unit of analysis time,
    /// `subsSpeed` seconds of work per second of audio (the speech model's).
    struct Speeds: Equatable {
        var analysisRatio = 1.0
        var renderRatio = 0.8
        var subsSpeed = 0.8
    }

    /// The shares of a video's progress bar: the analysis, then the template's processing, then the export.
    static let analysisShare = 0.4
    static let processingShare = 0.15
    /// The analysis share when face blur is off.
    static let framesOnlyShare = 0.03

    static func analysisShare(_ s: TemplateSettings) -> Double { s.blurOff ? framesOnlyShare : analysisShare }

    private static let overheadMs = 4_000.0

    private static func clamp(_ v: Double, _ a: Double, _ b: Double) -> Double { min(b, max(a, v)) }

    /// Estimated time of each stage of one video, in ms.
    struct Stages: Equatable {
        let analysis: Double
        let processing: Double
        let render: Double
        var total: Double { analysis + processing + render }
    }

    static func stages(_ durationMs: Double, _ s: TemplateSettings, _ sp: Speeds) -> Stages {
        let analysis = durationMs * clamp(sp.analysisRatio, 0.1, 20)
        // Without face blur the analysis is a quick read of the frame times only.
        let first = s.blurOff ? durationMs * 0.02 : analysis
        let render = analysis * clamp(sp.renderRatio, 0.2, 5)
        var extra = 0.0
        if s.createSubs { extra += durationMs * clamp(sp.subsSpeed, 0.05, 10) * (s.translate ? 1.15 : 1) }
        if s.loud { extra += durationMs * 0.03 }
        if s.cutSilences { extra += durationMs * 0.03 }
        // The people are found in every frame: about half an analysis pass.
        if s.background.fill != .none && s.background.key == .person { extra += analysis * 0.5 }
        // A pass over the video for the camera's motion, when face blur didn't measure it.
        if s.stabilize > 0 && s.blurOff { extra += analysis * 0.4 }
        return Stages(analysis: first + overheadMs, processing: extra, render: render)
    }

    static func videoMs(_ durationMs: Double, _ s: TemplateSettings, _ sp: Speeds) -> Double {
        stages(durationMs, s, sp).total
    }

    static func totalMs(_ durationsMs: [Double], _ s: TemplateSettings, _ sp: Speeds) -> Double {
        durationsMs.reduce(0) { $0 + videoMs($1, s, sp) }
    }

    enum Phase: Equatable { case waiting, running, done }
    enum Stage: Equatable { case analyzing, processing, exporting }

    struct ItemTiming {
        var durationMs: Double
        var progress: Double = 0
        var phase: Phase
        /// How long it has worked (or worked in all, when done).
        var elapsedMs: Double = 0
        /// Ended with a saved video (only those teach the estimate's scale).
        var saved = false
        var stage: Stage = .analyzing
        var stageElapsedMs: Double = 0
    }

    /// Time left for the whole batch, in ms.
    static func remainingMs(_ items: [ItemTiming], _ s: TemplateSettings, _ sp: Speeds) -> Double {
        var est = 0.0
        var actual = 0.0
        for i in items where i.phase == .done && i.saved && i.elapsedMs > 0 {
            est += videoMs(i.durationMs, s, sp)
            actual += i.elapsedMs
        }
        let scale = est > 0 ? clamp(actual / est, 0.4, 2.5) : 1
        var total = 0.0
        for i in items {
            switch i.phase {
            case .waiting: total += videoMs(i.durationMs, s, sp) * scale
            case .running: total += runningMs(i, stages(i.durationMs, s, sp), scale, analysisShare(s))
            case .done: break
            }
        }
        return max(0, total)
    }

    private static func stageLeft(_ estimateMs: Double, _ p: Double, _ elapsedMs: Double) -> Double {
        let byEstimate = estimateMs * (1 - p)
        let byPace = p > 0.02 ? elapsedMs * (1 - p) / p : byEstimate
        let w = clamp(p / 0.3, 0, 1)
        return w * byPace + (1 - w) * byEstimate
    }

    private static func runningMs(_ i: ItemTiming, _ st: Stages, _ scale: Double, _ share: Double) -> Double {
        let a = st.analysis * scale
        let pr = st.processing * scale
        let r = st.render * scale
        let p = clamp(i.progress, 0, 1)
        switch i.stage {
        case .analyzing:
            return stageLeft(a, clamp(p / share, 0, 1), i.stageElapsedMs) + pr + r
        case .processing:
            // No progress inside this stage: count down its estimate, keeping a little for what may still be going on.
            return max(pr - i.stageElapsedMs, pr * 0.15) + r
        case .exporting:
            let start = share + processingShare
            return stageLeft(r, clamp((p - start) / (1 - start), 0, 1), i.stageElapsedMs)
        }
    }

    /// A video's progress over all its stages, from the progress of the step that runs.
    static func itemProgress(_ stage: Stage, step: Double, _ s: TemplateSettings) -> Double {
        let share = analysisShare(s)
        let p = clamp(step, 0, 1)
        switch stage {
        case .analyzing: return share * p
        case .processing: return share + processingShare * p
        case .exporting: return share + processingShare + (1 - share - processingShare) * p
        }
    }

    /// Space the outputs need: each saved to Photos, the same again while it is written, the project's data, a margin.
    static func neededBytes(_ outputs: [Int64]) -> Int64 {
        let sum = outputs.reduce(0, +)
        let biggest = outputs.max() ?? 0
        return Int64(Double(sum + biggest) * 1.25) + Int64(outputs.count) * 8_000_000
    }

    // MARK: texts

    /// "About 12 minutes" / "About 1:20 hours".
    static func estimateText(_ ms: Double) -> String {
        let min = max(1, Int((ms / 60_000).rounded(.up)))
        if min < 60 { return min == 1 ? L.s("כדקה") : L.s("כ-%d דקות", min) }
        return L.s("כ-%d:%02d שעות", min / 60, min % 60)
    }

    /// "About 3 minutes left".
    static func remainingText(_ ms: Double) -> String {
        if ms < 45_000 { return L.s("נותרה פחות מדקה") }
        let min = Int((ms / 60_000).rounded(.up))
        if min >= 60 { return L.s("נותרו כ-%d:%02d שעות", min / 60, min % 60) }
        return min == 1 ? L.s("נותרה כדקה") : L.s("נותרו כ-%d דקות", min)
    }
}

/// The speeds measured on this phone, kept between runs (A/prefs/AppPrefs.kt `analysisRatio`, `renderRatio`).
enum BatchSpeeds {
    private static let analysisKey = "onit.batch.analysisRatio"
    private static let renderKey = "onit.batch.renderRatio"

    static func analysis(_ d: UserDefaults = .standard) -> Double { d.object(forKey: analysisKey) as? Double ?? 1.0 }
    static func render(_ d: UserDefaults = .standard) -> Double { d.object(forKey: renderKey) as? Double ?? 0.8 }

    private static func blend(_ v: Double, _ key: String, _ d: UserDefaults) {
        let old = d.object(forKey: key) as? Double ?? -1
        d.set(old <= 0 ? v : old * 0.5 + v * 0.5, forKey: key)
    }

    static func learnAnalysis(_ v: Double, _ d: UserDefaults = .standard) {
        guard v > 0, v <= 50 else { return }
        blend(v, analysisKey, d)
    }

    static func learnRender(_ v: Double, _ d: UserDefaults = .standard) {
        guard v > 0, v.isFinite else { return }
        blend(v, renderKey, d)
    }

    /// What the estimate for a run with `s` counts on.
    static func current(for s: TemplateSettings, _ d: UserDefaults = .standard) -> BatchMath.Speeds {
        var out = BatchMath.Speeds(analysisRatio: analysis(d), renderRatio: render(d))
        if let v = BatchSpeech.variant(for: s) { out.subsSpeed = SubsLongVideo.speed(v) }
        return out
    }
}
