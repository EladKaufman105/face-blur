// What the user did about face blur: whether blur is wanted, the analysis (the faces found, the user's
// changes to them) and how blurs look.
import Foundation

struct FacesEdit: Codable, Equatable {
    /// The user turned face blur on ("Find faces"). Never on by itself.
    var blurOn = false
    /// The faces found. nil until the detection finished: that is also the pending mark.
    var analysis: Analysis?
    var look = Look.default

    init() {}

    init(blurOn: Bool, analysis: Analysis?, look: Look) {
        self.blurOn = blurOn
        self.analysis = analysis
        self.look = look
    }

    enum CodingKeys: String, CodingKey {
        case blurOn, analysis, look
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        blurOn = try c.decodeIfPresent(Bool.self, forKey: .blurOn) ?? false
        analysis = try c.decodeIfPresent(Analysis.self, forKey: .analysis)
        look = try c.decodeIfPresent(Look.self, forKey: .look) ?? Look.default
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
