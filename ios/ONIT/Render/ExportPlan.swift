// Everything an export needs, derived from the EditModel (and the export sheet's choices) in ONE place.
// The exporter does no deciding of its own: it runs a plan, and refuses a plan that has blockers.
import Foundation
import CoreGraphics

enum ExportKind: Equatable {
    /// The edited video.
    case video
    /// The sound only: the web's MP3, on iOS an .m4a (no MP3 encoder). Features/Sound/SoundOnlyExport.swift.
    case soundOnly
}

struct ExportPlan {
    var kind: ExportKind
    var sourceURL: URL
    var name: String
    var edit: EditModel
    /// The project this plan is for: the export blockers that depend on work running for it (`ProjectBusy`) use it.
    var projectID: UUID?
    var prefs: ExportPrefs
    /// The source's upright size.
    var uprightSize: CGSize
    var sourceDuration: Double
    var timeMap: TimeMap
    var audio: AudioPlan
    /// The size to render at: nil keeps the picture's own size (the original resolution choice).
    var renderSize: CGSize?
    /// Why this export must not run (any feature's `exportBlockers`). Empty: it may run.
    var blockers: [EditorAlert]
    /// Blurs that are drawn in the output (for the done screen: 0 shows the blur did nothing).
    var faceCount: Int
    /// Face blur is part of this export (the done screen shows the count only then).
    var blurred: Bool

    var isBlocked: Bool { !blockers.isEmpty }

    /// Cuts that leave nothing: nothing to export (the time map falls back to the whole video for display only).
    static func timeBlockers(edit: EditModel, sourceDuration: Double) -> [EditorAlert] {
        TimeMap.cutsEverything(edit: edit, sourceDuration: sourceDuration) ? [CutFeature.allCutAlert()] : []
    }

    static func make(kind: ExportKind = .video, sourceURL: URL, name: String, edit: EditModel, prefs: ExportPrefs,
                     uprightSize: CGSize, sourceDuration: Double, projectID: UUID? = nil) -> ExportPlan {
        let timeMap = TimeMap.make(edit: edit, sourceDuration: sourceDuration)
        let audio = AudioPlan.make(edit: edit, timeMap: timeMap)
        let picture = RenderPipeline.outputSize(edit: edit, upright: uprightSize)
        let size: CGSize? = prefs.resolution == .original
            ? (picture == uprightSize ? nil : picture)
            : VideoCompositionFactory.exportSize(upright: picture, resolution: prefs.resolution)
        return ExportPlan(kind: kind, sourceURL: sourceURL, name: name, edit: edit, projectID: projectID, prefs: prefs,
                          uprightSize: uprightSize, sourceDuration: sourceDuration, timeMap: timeMap, audio: audio,
                          renderSize: size,
                          blockers: ExportPlan.timeBlockers(edit: edit, sourceDuration: sourceDuration)
                              + (kind == .soundOnly ? SoundFeature.audioBlockers(edit) : Features.exportBlockers(edit, projectID: projectID)),
                          faceCount: edit.faces.enabledCount, blurred: edit.faces.blurActive)
    }
}
