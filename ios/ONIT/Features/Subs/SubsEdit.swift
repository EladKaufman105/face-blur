// The edit model's slot for subtitles (make, list, style). Empty on purpose: the engineer who builds the feature
// fills THIS file only (stored properties with defaults, a custom init(from:) with decodeIfPresent so
// older projects still load), and EditModel, ProjectStore and the other features stay untouched.
import Foundation

struct SubsEdit: Codable, Equatable {
}
