// Applies a template to the OPEN project (the editor's template sheet): what it includes replaces what the project has,
// in ONE undo step, and the work that takes time (faces, subtitles ...) starts through the features' own sessions, as a tap
// would. It shows in the status strip and can be cancelled. Face blur: a template with blur adds to the blurs (never fewer);
// a template without blur starts no detection and never removes the blur that is there (docs/parity.md).
import Foundation
import SwiftUI

@MainActor
final class TemplateSession: ObservableObject {
    static let shared = TemplateSession()

    /// The project a template is being applied to now.
    @Published private(set) var runningFor: UUID?
    private var runner: TemplateRunner?
    /// The export of that project waits while the template is applied (the web's `tplBusy`).
    private var busyToken: UUID?

    var isRunning: Bool { return runningFor != nil }

    private func taskID(_ p: UUID) -> String { return "template-" + p.uuidString }

    /// The settings a template gives over the project's: with face blur in the template, blur is turned on (the web's `startRerun`).
    static func settings(for t: Template, over edit: EditModel, export prefs: ExportPrefs, pictures: Bool = true) -> TemplateSettings {
        let hebrewUI = L.current == .he
        let base = speechBase(TemplateApply.current(of: edit, export: prefs, hebrewUI: hebrewUI, pictures: pictures), hebrewUI: hebrewUI)
        var s = TemplateSettings.apply(t, to: base)
        if t.blursFaces { s.blurOff = false }
        // Subtitles are made only when the template asks for them, not because the project has some (web `applyTpl`).
        s.createSubs = t.subs?.create == true && s.createSubs
        return s
    }

    /// The project's settings as a template is laid over them: the speech model is the template's to name (else it goes by
    /// the language, as in a batch), and a project with no language of its own has the batch's.
    static func speechBase(_ current: TemplateSettings, hebrewUI: Bool) -> TemplateSettings {
        var s = current
        s.speechModel = nil
        if s.language == nil { s.language = TemplateSettings.neutral(hebrewUI: hebrewUI).language }
        return s
    }

    func apply(_ t: Template, model: EditorModel, store: ProjectStore) {
        guard runningFor == nil else {
            model.notice = L.s("תבנית כבר נבחרה. אפשר לבטל אותה בפס המשימות.")
            return
        }
        let pid = model.projectID
        // Blocked from the first change on: the edit below is half a template until its work is done.
        ProjectBusy.end(busyToken)
        busyToken = ProjectBusy.begin(pid, .template)
        let prefs0 = store.project(pid)?.export ?? ExportPrefs()
        SubsModelStore.shared.refresh()
        // Text still being typed is part of the project the template is laid over.
        PendingTextEdits.shared.flush()
        let s = TemplateSession.settings(for: t, over: model.edit, export: prefs0)
        let cats = Set(t.categories)
        var prefs = prefs0
        var outcome = TemplateApply.Outcome()
        model.mutate(L.s("תבנית")) { e in
            outcome = TemplateApply.apply(s, included: cats, to: &e, export: &prefs)
        }
        if prefs != prefs0 {
            store.update(pid, bumpModified: false) { $0.export = prefs }
        }
        let r = TemplateRunner(model: model, settings: s, interactive: true, included: cats)
        runner = r
        runningFor = pid
        let id = taskID(pid)
        let tasks = model.tasks
        tasks.set(ActiveTask(id: id, projectID: pid, kind: .other, title: L.s("מחיל את התבנית…"), progress: nil, cancel: { [weak self] in
            self?.runner?.cancel()
        }))
        r.report = { [weak tasks] phase, p in
            tasks?.update(id, title: BatchProjectWorker.label(phase), progress: p)
        }
        let notes = outcome.notes
        Task { [weak self, weak model] in
            let done = await r.run()
            ProjectBusy.end(self?.busyToken)
            self?.busyToken = nil
            tasks.remove(id)
            self?.runner = nil
            self?.runningFor = nil
            guard let model = model else { return }
            var lines = notes + done.notes
            if done.cancelled {
                lines.append(L.s("התבנית נעצרה. מה שכבר הוחל נשאר."))
            }
            // A protective step that did not finish is said (the export is blocked by its own gate anyway).
            lines += done.failures
            if !lines.isEmpty { model.notice = lines.joined(separator: " ") }
        }
    }

    func cancel() {
        runner?.cancel()
    }

    /// The editor of this project is left: a template still running for it stops (its model is closed).
    func cancel(project: UUID) {
        if runningFor == project { runner?.cancel() }
    }
}
