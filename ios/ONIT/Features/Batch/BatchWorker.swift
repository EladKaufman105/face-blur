// The real worker of a batch: one project per video, a headless EditorModel (the same object the editor uses, so every
// feature's session and the single-project export are reused as they are), the template's steps through TemplateRunner,
// and the export through ExportPlan / ExportModel (no second exporter).
import Foundation
import UIKit

@MainActor
final class BatchProjectWorker: BatchWorker {
    private let store: ProjectStore
    private let tasks: TaskCenter
    private let settings: TemplateSettings
    private let folder: ProjectBatch
    private var model: EditorModel?
    private var runner: TemplateRunner?
    private var exporter: ExportModel?
    private var prefs = ExportPrefs()
    /// A cancel that came while there was nothing yet to cancel (the import).
    private var cancelAsked = false

    init(store: ProjectStore, tasks: TaskCenter, settings: TemplateSettings, folder: ProjectBatch) {
        self.store = store
        self.tasks = tasks
        self.settings = settings
        self.folder = folder
    }

    static func label(_ p: TemplatePhase) -> String {
        switch p {
        case .faces: return L.s("מזהה פנים")
        case .comparing: return L.s("משווה פנים…")
        case .subtitles: return L.s("יוצר כתוביות")
        case .languagePack: return L.s("מוריד את חבילת השפה…")
        case .translate: return L.s("מתרגם…")
        case .cuts, .sound: return L.s("מעבד סאונד")
        case .people, .steady: return L.s("מעבד תמונה")
        case .export: return L.s("מייצא")
        }
    }

    func process(_ item: BatchItem, projectReady: @escaping (UUID) -> Void, progress: @escaping (String, Double) -> Void) async -> BatchProcessResult {
        var res = BatchProcessResult()
        cancelAsked = false
        // 1. The project: found again (a run that went on) or imported from the picked file (which moves it).
        var project: Project
        if let pid = item.projectID, let p = store.project(pid) {
            project = p
        } else {
            guard let f = item.tempFile else {
                res.failures = [L.s("קובץ הסרטון לא נמצא")]
                return res
            }
            let url = BatchFiles.dir(folder.id).appendingPathComponent(f)
            progress(L.s("קורא את הסרטון"), 0)
            do {
                project = try await store.importVideo(from: url, name: item.name)
            } catch {
                res.failures = [L.s("לא הצלחנו לפתוח את הסרטון")]
                return res
            }
            let b = folder
            store.update(project.id, bumpModified: false) { $0.batch = b }
            if let p = store.project(project.id) { project = p }
        }
        projectReady(project.id)
        if cancelAsked {
            res.cancelled = true
            return res
        }
        // 2. The headless editor, and the template's instant part in ONE change.
        let m = EditorModel(project: project, store: store, tasks: tasks)
        model = m
        var p = project.export
        var outcome = TemplateApply.Outcome()
        m.mutate(L.s("תבנית")) { e in
            outcome = TemplateApply.apply(settings, included: nil, to: &e, export: &p)
        }
        // The subtitle files are saved by the export itself (Android: the template's `saveSrt`).
        p.saveSrt = settings.saveSrt
        prefs = p
        store.update(project.id, bumpModified: false) { $0.export = p }
        // 3. The steps that take time, each waited for.
        let r = TemplateRunner(model: m, settings: settings, interactive: false)
        r.report = { phase, frac in progress(BatchProjectWorker.label(phase), frac) }
        runner = r
        let done = await r.run()
        store.flushPendingSaves()
        res.failures = done.failures
        res.notes = outcome.notes + done.notes
        res.faceCheck = done.faceCheck
        res.noFaces = done.noFaces
        res.cancelled = done.cancelled
        res.stepFailed = done.stepFailed
        res.mayExport = BatchGate.mayExport(failures: done.failures, cancelled: done.cancelled, settings: settings, edit: m.edit)
        return res
    }

    func export(_ item: BatchItem, progress: @escaping (Double) -> Void) async -> BatchExportResult {
        guard let m = model else { return .failed(L.s("הסרטון לא מוכן")) }
        // Asked again from the edit as it is NOW (the same blockers the editor's export sheet uses).
        if !BatchGate.missingProtection(settings: settings, edit: m.edit).isEmpty {
            return .failed(L.s("שלבי הפרטיות לא הסתיימו, ולכן הסרטון לא נשמר."))
        }
        let plan = m.exportPlan(prefs: prefs)
        if let b = plan.blockers.first { return .failed(b.message) }
        let ex = ExportModel()
        exporter = ex
        let watcher = Task { @MainActor in
            while !Task.isCancelled {
                progress(ex.progress)
                try? await Task.sleep(nanoseconds: 300_000_000)
            }
        }
        await ex.start(plan: plan)
        watcher.cancel()
        defer {
            ex.removeOutput()
            exporter = nil
        }
        switch ex.phase {
        case .done:
            return ex.savedToPhotos ? .saved : .failed(L.s("אין הרשאת שמירה לגלריה"))
        case .cancelled:
            return .cancelled
        case .failed(let msg):
            return .failed(msg)
        case .idle, .exporting, .saving:
            return .failed("")
        }
    }

    func cancelCurrent() {
        cancelAsked = true
        runner?.cancel()
        exporter?.cancel()
    }

    func release(_ item: BatchItem) {
        model?.close()
        model = nil
        runner = nil
        exporter = nil
    }
}
