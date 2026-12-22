// The features, in one list. A feature adds ONE line to `Features.all` when it has alerts, export blockers or
// timeline lanes (the panel, the render stage, the strings and the edit slot have their own one-line places:
// see ios/ARCHITECTURE.md "How to add a feature").
import Foundation

protocol FeatureHooks {
    /// Lines for the editor's alert strip (privacy alerts first: use `.blocking`). Called often: keep it cheap.
    func alerts(model: EditorModel) -> [EditorAlert]
    /// Reasons an export must not run now. Pure in the edit: it is also asked by the exporter, which refuses a
    /// plan that has any (fail closed).
    func exportBlockers(_ edit: EditModel) -> [EditorAlert]
    /// The same, knowing the project: for blockers that depend on work running for THAT project (a re-run, a follow, a
    /// template, a people pass: `ProjectBusy`). The default asks the pure one. Every real export path uses this one.
    func exportBlockers(_ edit: EditModel, projectID: UUID?) -> [EditorAlert]
    /// The feature's timeline lanes.
    func lanes(model: EditorModel) -> [TimelineLane]
}

extension FeatureHooks {
    func alerts(model: EditorModel) -> [EditorAlert] { [] }
    func exportBlockers(_ edit: EditModel) -> [EditorAlert] { [] }
    func exportBlockers(_ edit: EditModel, projectID: UUID?) -> [EditorAlert] { exportBlockers(edit) }
    func lanes(model: EditorModel) -> [TimelineLane] { [] }
}

enum Features {
    /// The order is the order of the lanes and of the alerts.
    static let all: [FeatureHooks] = [
        FacesFeature(),
        SubsFeature(),
        SoundFeature(),
        PictureFeature(),
        CutFeature(),
    ]

    static func exportBlockers(_ edit: EditModel) -> [EditorAlert] {
        all.flatMap { $0.exportBlockers(edit) }
    }

    static func exportBlockers(_ edit: EditModel, projectID: UUID?) -> [EditorAlert] {
        all.flatMap { $0.exportBlockers(edit, projectID: projectID) }
    }

    static func alerts(model: EditorModel) -> [EditorAlert] {
        all.flatMap { $0.alerts(model: model) }
    }

    static func lanes(model: EditorModel) -> [TimelineLane] {
        all.flatMap { $0.lanes(model: model) }
    }
}
