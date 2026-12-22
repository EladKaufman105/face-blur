// The Picture group's hooks into the editor: the people-background export gate (a PRIVACY gate: while the people
// background has no masks the export is blocked, A/edit/MaskPolicy.kt `exportBlocked`) and its alert.
import Foundation

struct PictureFeature: FeatureHooks {
    private static func findPeople() -> AlertAction {
        AlertAction(id: "picture-find-people", title: L.s("זהה אנשים")) { model in
            model.open(.picture)
            model.setTab(.background, for: .picture)
            PictureSession.of(model).findPeople()
        }
    }

    private static func backgroundOff() -> AlertAction {
        AlertAction(id: "picture-bg-off", title: L.s("בלי רקע")) { model in
            model.mutatePicture(L.s("רקע")) { $0.background.fill = .none }
        }
    }

    /// The people background is on and the people are not found: the export would silently keep the background
    /// that was meant to be replaced.
    private static func blockAlert() -> EditorAlert {
        EditorAlert(id: "picture-people-block", severity: .blocking,
                    message: L.s("הרקע של האנשים לא מוכן: אי אפשר לייצא"),
                    actions: [findPeople(), backgroundOff()])
    }

    func exportBlockers(_ edit: EditModel) -> [EditorAlert] {
        guard PictureMaskPolicy.exportBlocked(edit.pic.background, masksReady: PictureMaskStore.ready(edit)) else { return [] }
        return [PictureFeature.blockAlert()]
    }

    func alerts(model: EditorModel) -> [EditorAlert] {
        exportBlockers(model.edit)
    }
}
