// The timeline's lane protocol. Each feature that has something on the timeline (faces now; subtitles, sound
// effects, cuts later) returns lanes from its FeatureHooks.lanes(model:). The timeline draws a ruler and the
// lanes, the playhead over them, and turns touches into the lane's tap / drag calls.
import SwiftUI

/// One bar (or mark) on a lane. Times are SOURCE seconds: the timeline maps them through the TimeMap, so a cut
/// part of the video simply has no bar.
struct LaneItem: Identifiable, Equatable {
    enum Style: Equatable {
        case normal
        /// Drawn dashed (a blur placed by hand).
        case dashed
        /// Drawn faded (switched off).
        case dimmed
    }

    /// Unique within the lane.
    var id: String
    /// The row inside the lane (0 ..< rows).
    var row: Int = 0
    var start: Double
    /// Equal to `start` for a marker.
    var end: Double
    var style: Style = .normal
    var selected = false
}

enum LaneDragEdge {
    case start, end, move
}

enum LaneDragPhase {
    case began, changed, ended
}

protocol TimelineLane {
    /// Unique among lanes ("faces").
    var id: String { get }
    /// Whose color the bars have.
    var group: EditorGroup { get }
    /// How many rows of bars the lane has (at least 1 is drawn).
    var rows: Int { get }
    func items() -> [LaneItem]
    /// A tap on the lane: `item` is the bar under the finger (nil: empty space) at SOURCE time `time`.
    func tap(item: LaneItem?, time: Double, model: EditorModel)
    /// The lane's bars can be dragged (their ends to change them, the middle to move them).
    var supportsDrag: Bool { get }
    /// A drag that began on `item`: `time` is the SOURCE time under the finger now. One undo step per drag
    /// (call model.beginGesture on `.began` and model.endGesture on `.ended`).
    func drag(item: LaneItem, edge: LaneDragEdge, time: Double, phase: LaneDragPhase, model: EditorModel)
}

extension TimelineLane {
    var supportsDrag: Bool { false }
    func drag(item: LaneItem, edge: LaneDragEdge, time: Double, phase: LaneDragPhase, model: EditorModel) {}
}
