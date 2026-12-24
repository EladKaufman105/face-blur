/// The detection pass's counters as they are at one moment (A/analysis/AnalysisStats.kt `StatsSnapshot`): totals since
/// the pass started. The app's also counts waits for a free detector and the GPU's calls; here one detector runs at a
/// time and Core ML does not say what it spent on the GPU, so those are left out.
struct StatsSnapshot: Equatable {
    var atMs: Int
    var frames = 0
    var frameMs = 0
    var detections = 0
    var detectMs = 0
    // The parts of the detections, summed, in microseconds.
    var fineUs = 0
    var coarseUs = 0
    var yunetUs = 0
    var cropUs = 0
    var crops = 0
    /// The app is in the background: the models run on the CPU alone.
    var background = false
    /// The fine pass's long side, in px.
    var side = 0
    var mode = "normal"
    /// 0...100.
    var sensitivity = 0
    var width = 0
    var height = 0
    var fps = 0.0

    var backend: String { background ? "CPU · fp32" : "CPU+GPU · fp32" }
}
