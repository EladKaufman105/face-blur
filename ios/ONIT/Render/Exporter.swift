import AVFoundation
import Photos
import UIKit

enum ExportFailure: Error {
    case cannotCreateSession
    case noPhotosAccess
    case failed(String)
    case cancelled
}

/// Writes the video with the blurs burned in, saves it to Photos and keeps the screen awake meanwhile.
final class ExportModel: ObservableObject {
    enum Phase: Equatable {
        case idle
        case exporting
        case saving
        case done
        case failed(String)
        case cancelled
    }

    @Published var phase: Phase = .idle
    @Published var progress: Double = 0
    /// The finished file in the temp folder, for the share sheet.
    @Published var outputURL: URL?
    /// Saved to the Photos library.
    @Published var savedToPhotos = false
    /// Photos refused: the video is still there to share.
    @Published var photosDenied = false
    /// The finished file's size in bytes (the done screen).
    @Published var outputBytes: Int64 = 0

    // (internal, not private: the sound-only export, Features/Sound/SoundOnlyExport.swift, runs on the same state.)
    var session: AVAssetExportSession?
    var timer: Timer?
    var cancelRequested = false

    var isBusy: Bool { phase == .exporting || phase == .saving }

    deinit {
        timer?.invalidate()
    }

    func cancel() {
        cancelRequested = true
        session?.cancelExport()
    }

    func reset() {
        phase = .idle
        progress = 0
        outputURL = nil
        savedToPhotos = false
        photosDenied = false
        outputBytes = 0
        cancelRequested = false
    }

    func removeOutput() {
        if let u = outputURL { try? FileManager.default.removeItem(at: u) }
        outputURL = nil
    }

    /// Runs the whole export of `plan`. Messages for failures come back as `.failed` with an empty string
    /// when the screen has its own text for it; the view maps `phase`.
    /// Fail closed: a plan with blockers (face blur turned on and not finished ...), a plan whose audio cannot be
    /// produced, or a kind that is not implemented, never writes a file.
    @MainActor func start(plan: ExportPlan) async {
        guard !isBusy else { return }
        reset()
        // The blockers are asked again here, from the plan's edit: a plan built before a feature's state changed
        // (or by hand) is never trusted.
        // A sound-only export has no picture: only the audio's blockers apply (Sound).
        let blockers = ExportPlan.timeBlockers(edit: plan.edit, sourceDuration: plan.sourceDuration)
            + (plan.kind == .soundOnly ? SoundFeature.audioBlockers(plan.edit)
                                       : plan.blockers + Features.exportBlockers(plan.edit, projectID: plan.projectID))
        if let blocker = blockers.first {
            phase = .failed(blocker.message)
            return
        }
        if plan.kind == .soundOnly {
            await startSoundOnly(plan: plan)
            return
        }
        guard plan.kind == .video else {
            phase = .failed("")
            return
        }
        phase = .exporting
        UIApplication.shared.isIdleTimerDisabled = true
        // Mask files dropped while this runs stay until it ends (and the export holds the masks it started with anyway).
        PictureMaskStore.beginExport()
        defer {
            UIApplication.shared.isIdleTimerDisabled = false
            PictureMaskStore.endExport()
        }

        // No GPU in the background: an attempt that drew on it while the app moved there is not kept, whatever it said
        // (RenderContexts.swift). On iOS 17-25 there is one attempt, as before.
        let app = AppFront.shared
        let supported = BackgroundWork.isSupported
        var attempt = 0
        var out: URL
        var resources: RenderResources
        var status: AVAssetExportSession.Status
        var error: Error?
        while true {
            let softwareOnly = ExportRedo.softwareOnly(attempt: attempt, inBackground: app.inBackground, supported: supported)
            let made: (AVAssetExportSession, URL, RenderResources)
            do {
                made = try ExportModel.makeSessionWithResources(plan: plan)
            } catch {
                phase = .failed("")
                return
            }
            let session = made.0
            out = made.1
            resources = made.2
            resources.softwareOnly = softwareOnly
            self.session = session
            let mark = app.mark()
            progress = 0

            timer?.invalidate()
            let t = Timer(timeInterval: 0.25, repeats: true) { [weak self, weak session] _ in
                guard let self = self, let session = session else { return }
                self.progress = Double(session.progress)
            }
            RunLoop.main.add(t, forMode: .common)
            timer = t

            await withCheckedContinuation { (cont: CheckedContinuation<Void, Never>) in
                session.exportAsynchronously {
                    cont.resume()
                }
            }
            timer?.invalidate()
            timer = nil
            status = session.status
            error = session.error
            self.session = nil

            if ExportRedo.mustRedo(softwareOnly: softwareOnly, cancelled: cancelRequested,
                                   backgrounded: app.wasInBackground(since: mark), supported: supported) {
                try? FileManager.default.removeItem(at: out)
                attempt += 1
                continue
            }
            break
        }

        if let kept = await ExportModel.rejection(of: out, cancelled: cancelRequested, status: status, error: error,
                                                  resources: resources) {
            phase = kept
            return
        }
        progress = 1
        outputURL = out
        let attrs = try? FileManager.default.attributesOfItem(atPath: out.path)
        outputBytes = (attrs?[.size] as? NSNumber)?.int64Value ?? 0
        phase = .saving
        do {
            try await ExportModel.saveToPhotos(out)
            savedToPhotos = true
        } catch {
            photosDenied = true
        }
        phase = .done
    }

    /// `start` as a task in the status strip: while it shows, the app asks to go on in the background
    /// (App/BackgroundWork.swift), as for a batch's export. An export caught by the move there is made again by `start`
    /// (`ExportRedo`).
    @MainActor func start(plan: ExportPlan, showingIn tasks: TaskCenter, project: UUID) async {
        guard !isBusy else { return }
        let id = "export-" + project.uuidString
        tasks.set(ActiveTask(id: id, projectID: project, kind: .other, title: L.s("מייצא"), progress: 0,
                             cancel: { [weak self] in self?.cancel() }, long: true))
        let watcher = Task { @MainActor [weak self] in
            while !Task.isCancelled {
                guard let self = self else { return }
                tasks.update(id, progress: self.progress)
                try? await Task.sleep(nanoseconds: 300_000_000)
            }
        }
        await start(plan: plan)
        watcher.cancel()
        tasks.remove(id)
    }

    /// Why a finished export is not kept (and then its file is deleted); nil: keep it.
    static func rejection(of out: URL, cancelled: Bool, status: AVAssetExportSession.Status, error: Error?,
                          resources: RenderResources) async -> Phase? {
        let phase: Phase
        if cancelled || status == .cancelled {
            phase = .cancelled
        } else if status != .completed {
            phase = .failed(error?.localizedDescription ?? "")
        } else if resources.failed {
            // A stage said it could not draw its part for some frame (a people background without a matte): the file is
            // not kept, never delivered with the original picture in it.
            phase = .failed(L.s("הרקע לא הוחל על כל הסרטון, ולכן הוא לא נשמר."))
        } else if (try? ExportScrub.removeUserData(in: out)) == nil {
            // Privacy: the user data (make, model, software) could not be taken out. Fail closed.
            phase = .failed(L.t(.exportPrivacyFailed))
        } else if await !ExportModel.privacyViolations(in: out).isEmpty {
            // Privacy: the file must carry no location or device details. Fail closed.
            phase = .failed(L.t(.exportPrivacyFailed))
        } else {
            return nil
        }
        try? FileManager.default.removeItem(at: out)
        return phase
    }

    /// Builds the export session: the render chain's picture, the audio plan, and the source's metadata (GPS
    /// location, make, model, software ...) left out. Throws when the media cannot be prepared (the audio plan).
    static func makeSession(plan: ExportPlan) throws -> (AVAssetExportSession, URL) {
        let made = try makeSessionWithResources(plan: plan)
        return (made.0, made.1)
    }

    /// The same, and the render's resources: the export's own masks and stabilizer path (read once, here) and the failures
    /// its stages report (checked after the session ends).
    static func makeSessionWithResources(plan: ExportPlan) throws -> (AVAssetExportSession, URL, RenderResources) {
        let source = AVURLAsset(url: plan.sourceURL)
        let resources = RenderResources(projectKey: plan.projectID.map { SteadyEngine.storeKey($0) } ?? "", isExport: true)
        resources.burnSubs = plan.prefs.burnSubs
        let state = RenderState(edit: plan.edit, outlinesOnly: false, resources: resources)
        let media = try RenderPipeline.prepare(source: source, edit: plan.edit, sourceDuration: plan.sourceDuration,
                                               state: state, upright: plan.uprightSize, renderSize: plan.renderSize, forExport: true)
        var preset = plan.prefs.codec == .hevc ? AVAssetExportPresetHEVCHighestQuality : AVAssetExportPresetHighestQuality
        let compatible = AVAssetExportSession.exportPresets(compatibleWith: media.asset)
        if !compatible.contains(preset) { preset = AVAssetExportPresetHighestQuality }
        guard let session = AVAssetExportSession(asset: media.asset, presetName: preset) else {
            throw ExportFailure.cannotCreateSession
        }
        let fileType: AVFileType = plan.prefs.codec == .hevc ? .mov : .mp4
        let ext = plan.prefs.codec == .hevc ? "mov" : "mp4"
        let out = FileManager.default.temporaryDirectory.appendingPathComponent("ONIT-\(UUID().uuidString).\(ext)")
        try? FileManager.default.removeItem(at: out)
        session.outputURL = out
        session.outputFileType = session.supportedFileTypes.contains(fileType) ? fileType : .mov
        ExportModel.limitFrameRate(media.videoComposition, to: plan.prefs.fps)
        session.videoComposition = media.videoComposition
        session.audioMix = media.audioMix
        session.shouldOptimizeForNetworkUse = true
        session.metadata = []
        session.metadataItemFilter = AVMetadataItemFilter.forSharing()
        return (session, out, resources)
    }

    /// A lower frame rate than the source's was chosen: the composition makes that many frames a second. Never raises it.
    static func limitFrameRate(_ composition: AVMutableVideoComposition, to fps: Int) {
        let now = CMTimeGetSeconds(composition.frameDuration)
        guard fps > 0, now.isFinite, now > 0, Double(fps) < 1 / now - 0.5 else { return }
        composition.frameDuration = CMTime(value: 1, timescale: CMTimeScale(fps))
        // (With a source track for the timing, the frame duration would be ignored.)
        composition.sourceTrackIDForFrameTiming = kCMPersistentTrackID_Invalid
    }

    /// Names of the location / make / model / software items found in the file's metadata (the file's,
    /// its tracks' and the common ones). Empty: clean.
    static func privacyViolations(in url: URL) async -> [String] {
        let asset = AVURLAsset(url: url)
        var items: [AVMetadataItem] = []
        do {
            items += try await asset.load(.metadata)
            items += try await asset.load(.commonMetadata)
            let tracks = try await asset.load(.tracks)
            for t in tracks {
                items += try await t.load(.metadata)
            }
            // A timed-metadata track (some cameras and drones write the location there, sample by sample) is not read
            // item by item: the file must have none.
            if tracks.contains(where: { $0.mediaType == .metadata }) { return ["a metadata track"] }
        } catch {
            return ["unreadable metadata: \(error.localizedDescription)"]
        }
        let exact: Set<String> = [
            AVMetadataIdentifier.quickTimeMetadataLocationISO6709.rawValue,
            AVMetadataIdentifier.commonIdentifierLocation.rawValue,
            AVMetadataIdentifier.quickTimeMetadataMake.rawValue,
            AVMetadataIdentifier.quickTimeMetadataModel.rawValue,
            AVMetadataIdentifier.quickTimeMetadataSoftware.rawValue,
            AVMetadataIdentifier.commonIdentifierMake.rawValue,
            AVMetadataIdentifier.commonIdentifierModel.rawValue,
            AVMetadataIdentifier.commonIdentifierSoftware.rawValue,
            // QuickTime user data (udta): its names are codes ("udta/%A9mak") the words below don't match.
            AVMetadataIdentifier.quickTimeUserDataLocationISO6709.rawValue,
            AVMetadataIdentifier.quickTimeUserDataMake.rawValue,
            AVMetadataIdentifier.quickTimeUserDataModel.rawValue,
            AVMetadataIdentifier.quickTimeUserDataSoftware.rawValue,
            AVMetadataIdentifier.identifier3GPUserDataLocation.rawValue,
        ]
        let words = ["location", "make", "model", "software", "manufacturer"]
        var found: [String] = []
        for item in items {
            var names: [String] = []
            if let id = item.identifier?.rawValue { names.append(id) }
            if let ck = item.commonKey?.rawValue { names.append(ck) }
            if let k = item.key as? String { names.append(k) }
            let hit = names.contains { n in
                exact.contains(n) || words.contains { n.lowercased().contains($0) }
            }
            if hit { found.append(names.first ?? "unknown") }
        }
        return found
    }

    /// Adds the file to the Photos library (add-only permission). No location is set on the asset.
    static func saveToPhotos(_ url: URL) async throws {
        let status = await PHPhotoLibrary.requestAuthorization(for: .addOnly)
        guard status == .authorized || status == .limited else { throw ExportFailure.noPhotosAccess }
        try await PHPhotoLibrary.shared().performChanges {
            let req = PHAssetCreationRequest.forAsset()
            req.addResource(with: .video, fileURL: url, options: nil)
        }
    }
}
