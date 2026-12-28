// What the user did about face blur: whether blur is wanted, the analysis (the faces found, the user's
// changes to them) and how blurs look.
import Foundation

struct FacesEdit: Codable, Equatable {
    /// The user turned face blur on ("Find faces"). Never on by itself.
    var blurOn = false
    /// The faces found. nil until the detection finished: that is also the pending mark.
    var analysis: Analysis?
    var look = Look.default
    /// How faces are looked for the NEXT time (the first run's choice and "Run detection again"): the mode and the
    /// sensitivity. Saved with the project, as the other platforms keep it. What a finished run used is in `analysis`.
    var detect = FacesDetectChoice()
    /// The "check these faces" notices that were closed (FacesNotice.swift).
    var notices = FacesNotices()

    init() {}

    init(blurOn: Bool, analysis: Analysis?, look: Look, detect: FacesDetectChoice = FacesDetectChoice()) {
        self.blurOn = blurOn
        self.analysis = analysis
        self.look = look
        self.detect = detect
    }

    enum CodingKeys: String, CodingKey {
        case blurOn, analysis, look, detect, notices
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        blurOn = try c.decodeIfPresent(Bool.self, forKey: .blurOn) ?? false
        analysis = try c.decodeIfPresent(Analysis.self, forKey: .analysis)
        look = try c.decodeIfPresent(Look.self, forKey: .look) ?? Look.default
        detect = try c.decodeIfPresent(FacesDetectChoice.self, forKey: .detect) ?? FacesDetectChoice()
        notices = try c.decodeIfPresent(FacesNotices.self, forKey: .notices) ?? FacesNotices()
    }

    /// Blur was asked for and the detection has not finished (it never started, was cancelled, failed, or is
    /// running): the faces are NOT blurred, so the export is blocked (A/edit/DetectionMark.kt, the web's `unfinished`).
    /// Derived, so it cannot be lost: a project in this state can only leave it by finishing the detection or by
    /// the user choosing "No face blur".
    var faceBlurPending: Bool { blurOn && analysis == nil }

    /// Blur is on and the faces are known: the render chain draws the blurs.
    var blurActive: Bool { blurOn && analysis != nil }

    var tracks: [Track] { analysis?.tracks ?? [] }

    /// Blurs that are drawn: tracks the user did not turn off, when blur is active.
    var enabledCount: Int { blurActive ? tracks.filter { !$0.off }.count : 0 }

    mutating func setTracks(_ list: [Track]) {
        analysis?.tracks = list
    }
}

/// The detection the person chose: a mode and a sensitivity (0...100 in steps of 5). The default is normal at 0.
struct FacesDetectChoice: Codable, Equatable {
    var mode: DetectMode = .normal
    var sensitivity: Int = 0

    init() {}

    init(mode: DetectMode, sensitivity: Int) {
        self.mode = mode
        self.sensitivity = Sensitivity.quantize(sensitivity)
    }

    enum CodingKeys: String, CodingKey {
        case mode, sensitivity
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        mode = (try? c.decodeIfPresent(DetectMode.self, forKey: .mode)) ?? .normal
        sensitivity = Sensitivity.quantize(try c.decodeIfPresent(Int.self, forKey: .sensitivity) ?? 0)
    }

    var options: DetectOptions { DetectOptions(mode: mode, sensitivity: sensitivity) }

    /// How a finished analysis was made.
    static func of(_ a: Analysis) -> FacesDetectChoice {
        FacesDetectChoice(mode: a.detectMode, sensitivity: a.sensitivityPercent)
    }
}
