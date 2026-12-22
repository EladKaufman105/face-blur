// The Faces feature's live state: the detection run (in the BACKGROUND, the editor stays usable), the face
// thumbnails, and "add a blur by hand" mode. Owned by EditorModel (`model.faces`).
//
// Privacy rules kept here:
//  - Turning blur on marks the project pending (`FacesEdit.faceBlurPending`: blur on, no analysis) and saves it
//    BEFORE the run starts. Whatever ends the run early (a failure, Cancel, leaving the editor, the app killed)
//    leaves the mark; only a finished analysis, or the user's explicit "No face blur", removes it. The export is
//    blocked while it is there (FacesFeature.exportBlockers).
//  - A finished analysis is never overwritten by a stale run: a result is adopted only into an edit that still
//    wants blur and has no analysis, and only from the run that is still current.
//  - The run is cancelled when the editor is left.
import SwiftUI
import AVFoundation
import UIKit

enum FacesIssue: Equatable {
    case cannotOpen
    case modelMissing
    case readFailed
    case other(String)
}

final class FacesSession: ObservableObject {
    @Published private(set) var isRunning = false
    /// 0...1 over the whole detection.
    @Published private(set) var progress: Double = 0
    @Published private(set) var issue: FacesIssue?
    /// "Add blur" is on: the next tap on the video puts a blur there.
    @Published var addMode = false
    @Published private(set) var chipImages: [Int: UIImage] = [:]

    private weak var model: EditorModel?
    private var tasks: TaskCenter?
    private var taskID = "faces"
    private var cancelFlag = CancelFlag()
    private var runID = 0
    private var thumbTask: Task<Void, Never>?
    /// The track being dragged on the stage, as it was when the drag began.
    var moveBase: Track?

    func attach(_ m: EditorModel) {
        model = m
        tasks = m.tasks
        taskID = "faces-\(m.projectID.uuidString)"
        loadMissingChips()
    }

    /// The editor is gone.
    func shutdown() {
        cancelFlag.set(true)
        thumbTask?.cancel()
        if isRunning {
            UIApplication.shared.isIdleTimerDisabled = false
            tasks?.remove(taskID)
        }
    }

    // MARK: Detection

    /// "Find faces": blur is wanted, the pending mark is saved, then the detection runs in the background.
    func startDetection() {
        guard let model = model, !isRunning else { return }
        issue = nil
        if !model.edit.faces.blurOn {
            model.mutate(L.s("זהה פנים")) { $0.faces.blurOn = true }
        }
        // The faces are known already (blur was turned back on): nothing to look for.
        guard model.edit.faces.analysis == nil else { return }
        model.saveNow()
        run()
    }

    /// An editor that opens on a project whose blur is pending goes on with it (as the app does).
    func resumeIfPending() {
        guard let model = model, model.edit.faces.faceBlurPending, !isRunning, issue == nil else { return }
        run()
    }

    private func run() {
        guard let model = model else { return }
        runID += 1
        let myRun = runID
        isRunning = true
        progress = 0
        let flag = CancelFlag()
        cancelFlag = flag
        let url = model.videoURL
        tasks?.set(ActiveTask(id: taskID, projectID: model.projectID, kind: .faces,
                                  title: L.s("טוען את מנוע הזיהוי…"), progress: nil,
                                  cancel: { [weak self] in self?.cancelDetection() }))
        UIApplication.shared.isIdleTimerDisabled = true
        Task { [weak self] in
            var result: Analysis?
            var failure: FacesIssue?
            do {
                let analyzer = try await AnalyzerProvider.shared.analyzer()
                let a = try await withTaskCancellationHandler {
                    try await analyzer.analyze(url: url, progress: { p in
                        DispatchQueue.main.async { self?.apply(p, run: myRun) }
                    }, isCancelled: { flag.isSet })
                } onCancel: {
                    flag.set(true)
                }
                if a.times.isEmpty || a.width <= 0 || a.height <= 0 {
                    failure = .cannotOpen
                } else {
                    result = a
                }
            } catch let e as AnalyzeError {
                switch e {
                case .cancelled: break
                case .noVideoTrack: failure = .cannotOpen
                case .modelMissing: failure = .modelMissing
                case .readFailed: failure = .readFailed
                }
            } catch {
                failure = .other(error.localizedDescription)
            }
            let analysis = result
            let problem = failure
            await MainActor.run { self?.finish(run: myRun, result: analysis, issue: problem, cancelled: flag.isSet) }
        }
    }

    private func apply(_ p: AnalyzeProgress, run: Int) {
        guard run == runID, isRunning else { return }
        progress = max(progress, min(1, max(0, p.fraction)))
        if p.stage == .preparing {
            tasks?.update(taskID, title: L.s("טוען את מנוע הזיהוי…"), progress: nil)
        } else {
            tasks?.update(taskID, title: L.s("מזהה פנים…"), progress: progress)
        }
    }

    private func finish(run: Int, result: Analysis?, issue problem: FacesIssue?, cancelled: Bool) {
        guard run == runID, isRunning else { return }
        isRunning = false
        UIApplication.shared.isIdleTimerDisabled = false
        tasks?.remove(taskID)
        if cancelled { return }
        if let a = result {
            adopt(a)
        } else {
            issue = problem ?? .other("")
        }
    }

    /// Takes the faces in, into every snapshot that wants blur and has no faces yet (so undo never brings the
    /// pending state back). Never over an analysis that is already there.
    private func adopt(_ a: Analysis) {
        guard let model = model else { return }
        model.mutateEverywhere { e in
            if e.faces.blurOn && e.faces.analysis == nil {
                e.faces.analysis = a
            }
        }
        loadMissingChips()
    }

    /// Stops a running detection. Blur stays pending (the user chose to stop, not to go without blur).
    func cancelDetection() {
        cancelFlag.set(true)
        guard isRunning else { return }
        runID += 1
        isRunning = false
        UIApplication.shared.isIdleTimerDisabled = false
        tasks?.remove(taskID)
    }

    /// "No face blur": the user's explicit choice to go on without blur. Ends the pending state.
    func dropFaceBlur() {
        guard let model = model else { return }
        cancelDetection()
        issue = nil
        model.selection = nil
        model.mutate(L.s("בלי טשטוש פנים")) { $0.faces.blurOn = false }
    }

    // MARK: Called by the editor

    /// The edit changed: thumbnails for new faces, and a selection of a face that is gone is dropped.
    func editChanged() {
        loadMissingChips()
        if let model = model, let id = model.selectedTrackID, !model.edit.faces.tracks.contains(where: { $0.id == id }) {
            model.selection = nil
        }
    }

    /// Undo or redo replaced the whole edit.
    func editReplaced() {
        // A detection that is running for a state that no longer wants blur has nothing to bring.
        if let model = model, isRunning, !model.edit.faces.blurOn {
            cancelDetection()
        }
    }

    // MARK: Face thumbnails

    func loadMissingChips() {
        guard let model = model, let analysis = model.edit.faces.analysis else { return }
        let missing = analysis.tracks.filter { chipImages[$0.id] == nil }
        if missing.isEmpty { return }
        let asset = model.asset
        let times = analysis.times
        thumbTask?.cancel()
        thumbTask = Task { [weak self] in
            for t in missing {
                if Task.isCancelled { return }
                if let img = await FacesSession.faceThumb(asset: asset, times: times, track: t) {
                    await MainActor.run { self?.chipImages[t.id] = img }
                }
            }
        }
    }

    private static func faceThumb(asset: AVURLAsset, times: [Double], track: Track) async -> UIImage? {
        guard !times.isEmpty, track.count > 0 else { return nil }
        let frame = min(max(track.best, track.first), track.last)
        let at = times[min(max(0, frame), times.count - 1)]
        let gen = AVAssetImageGenerator(asset: asset)
        gen.appliesPreferredTrackTransform = true
        gen.requestedTimeToleranceBefore = CMTime(seconds: 0.05, preferredTimescale: 600)
        gen.requestedTimeToleranceAfter = CMTime(seconds: 0.05, preferredTimescale: 600)
        gen.maximumSize = CGSize(width: 1280, height: 1280)
        do {
            let result = try await gen.image(at: CMTime(seconds: at, preferredTimescale: 600))
            let cg = result.image
            let W = CGFloat(cg.width), H = CGFloat(cg.height)
            let b = track.boxNear(frame)
            let side = max(CGFloat(b.w) * W, CGFloat(b.h) * H) * 1.5
            let s = min(max(8, side), min(W, H))
            var x = CGFloat(b.cx) * W - s / 2
            var y = CGFloat(b.cy) * H - s / 2
            x = min(max(0, x), W - s)
            y = min(max(0, y), H - s)
            guard let cropped = cg.cropping(to: CGRect(x: x, y: y, width: s, height: s)) else { return nil }
            return UIImage(cgImage: cropped)
        } catch {
            return nil
        }
    }
}
