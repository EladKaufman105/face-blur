// The edit model's slot for cut and stabilize: the stretches taken out of the video (SOURCE seconds, sorted, not
// overlapping: nothing is lost from the source, every cut can be brought back) and the stabilizer's strength.
// Only what the user chose is stored here; the stabilizer's measured motion is a cached file (SteadyEngine).
import Foundation

struct CutEdit: Codable, Equatable {
    /// The cuts: [start, end) in source seconds, ascending and apart (CutRanges keeps them so).
    var ranges: [TimeSpan] = []
    /// Stabilize: 0 off, 1 light, 2 medium, 3 strong.
    var steady: Int = 0

    init() {}

    enum CodingKeys: String, CodingKey {
        case ranges, steady
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        ranges = try c.decodeIfPresent([TimeSpan].self, forKey: .ranges) ?? []
        steady = min(3, max(0, try c.decodeIfPresent(Int.self, forKey: .steady) ?? 0))
    }
}

extension EditModel {
    /// The cuts (empty when there are none).
    var cutRanges: [TimeSpan] { cut?.ranges ?? [] }

    /// The stabilizer's strength, 0 when off.
    var steadyLevel: Int { cut?.steady ?? 0 }
}
