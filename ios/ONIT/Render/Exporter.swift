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
    /// The last exported picture (composed: blurred, as it is being written), for the progress screen.
    @Published var preview: CGImage?
    /// The progress screen's stats panel; nil until the export knows what it is making.
    @Published var stats: ExportStats?
    /// The file is HDR (the done screen says so).
    @Published var keptHdr = false
    /// The short side the encoder gave instead of the one asked for; 0: as asked.
    @Published var resizedTo = 0
    /// The .srt files the export saved by itself (`ExportPrefs.saveSrt`); nil: it was not asked to.
    @Published var srt: ExportSrtSaved?

    // (internal, not private: the sound-only export, Features/Sound/SoundOnlyExport.swift, runs on the same state.)
    var session: AVAssetExportSession?
    var writing: VideoExportSession?
    private let counters = ExportCounters()
    private var history = ExportHistory()
    /// Which run a late preview frame belongs to.
    private var run = 0
    var timer: Timer?
    var cancelRequested = false

    var isBusy: Bool { phase == .exporting || phase == .saving }

    deinit {
        timer?.invalidate()
        if let u = outputURL { ExportModel.discard(u) }
    }

    func cancel() {
        cancelRequested = true
        session?.cancelExport()
        writing?.cancelExport()
    }

    func reset() {
        removeOutput()
        phase = .idle
        progress = 0
        savedToPhotos = false
        photosDenied = false
        outputBytes = 0
        preview = nil
        stats = nil
        keptHdr = false
        resizedTo = 0
        srt = nil
        cancelRequested = false
        run += 1
    }

    func removeOutput() {
        if let u = outputURL { ExportModel.discard(u) }
        outputURL = nil
    }

    /// Deletes an export's file, with the folder that was made for that one export (`tmp/ONIT-<uuid>`).
    static func discard(_ out: URL) {
        try? FileManager.default.removeItem(at: out)
        let dir = out.deletingLastPathComponent()
        if dir.lastPathComponent.hasPrefix("ONIT-") { try? FileManager.default.removeItem(at: dir) }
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
        // (RenderContexts.swift). On iOS 17-25 there is one attempt, and a file finished after the app was left is not kept.
        let app = AppFront.shared
        let supported = BackgroundWork.isSupported
        var attempt = 0
        // HDR and copying the sound as it is are tried first. A failed writing that used either is made once more without
        // both, unless what stopped it has nothing to do with them (`failedFromOutside`).
        var plain = false
        var out: URL
        var resources: RenderResources
        var status: AVAssetExportSession.Status
        var error: Error?
        var made: VideoExportSession
        var leftApp = false
        while true {
            let softwareOnly = ExportRedo.softwareOnly(attempt: attempt, inBackground: app.inBackground, supported: supported)
            let built: (VideoExportSession, URL, RenderResources)
            do {
                built = try ExportModel.makeSessionWithResources(plan: plan, plain: plain)
            } catch {
                phase = .failed("")
                return
            }
            let writing = built.0
            made = writing
            out = built.1
            resources = built.2
            resources.softwareOnly = softwareOnly
            self.writing = writing
            let mark = app.mark()
            progress = 0
            preview = nil
            stats = nil

            counters.reset()
            counters.facts = ExportModel.facts(plan: plan, session: writing)
            writing.counters = counters
            writing.previewInSoftware = softwareOnly
            run += 1
            let thisRun = run
            // No picture while the app is in the back (no GPU there), nor once a stage has failed to draw its part.
            writing.wantsPreview = { [weak resources] in !app.inBackground && resources?.failed == false }
            writing.onPreview = { [weak self] image in
                DispatchQueue.main.async {
                    guard let self = self, self.run == thisRun, self.phase == .exporting else { return }
                    self.preview = image
                }
            }

            timer?.invalidate()
            history = ExportHistory()
            let t = Timer(timeInterval: 0.25, repeats: true) { [weak self, weak writing] _ in
                guard let self = self, let writing = writing else { return }
                self.progress = Double(writing.progress)
                let ms = Int(ProcessInfo.processInfo.systemUptime * 1000)
                if let s = self.history.add(self.counters.snapshot(atMs: ms)) { self.stats = s }
            }
            RunLoop.main.add(t, forMode: .common)
            timer = t
            if cancelRequested { writing.cancelExport() }

            await withCheckedContinuation { (cont: CheckedContinuation<Void, Never>) in
                writing.exportAsynchronously {
                    cont.resume()
                }
            }
            timer?.invalidate()
            timer = nil
            status = writing.status
            error = writing.error
            self.writing = nil
            leftApp = app.wasInBackground(since: mark)

            if ExportRedo.mustRedo(softwareOnly: softwareOnly, cancelled: cancelRequested,
                                   backgrounded: app.wasInBackground(since: mark), supported: supported) {
                ExportModel.discard(out)
                attempt += 1
                continue
            }
            if status == .failed && !cancelRequested && !plain && (writing.usedHDR || writing.usedPassthrough)
                && !app.wasInBackground(since: mark) && !ExportModel.failedFromOutside(error) {
                ExportModel.discard(out)
                plain = true
                continue
            }
            break
        }
        preview = nil
        stats = nil

        if !cancelRequested && ExportRedo.untrusted(completed: status == .completed, backgrounded: leftApp, supported: supported) {
            ExportModel.discard(out)
            phase = .failed(L.t(.exportFailed))
            return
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
        keptHdr = made.usedHDR
        resizedTo = ExportModel.resized(plan: plan, session: made)
        phase = .saving
        do {
            try await ExportModel.saveToPhotos(out)
            savedToPhotos = true
        } catch {
            photosDenied = true
        }
        if plan.prefs.saveSrt {
            srt = ExportSrt.saveAutomatic(edit: plan.edit, base: out.deletingPathExtension().lastPathComponent)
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
        discard(out)
        return phase
    }

    /// The writing was stopped by the device, not by what it was asked to make: a full disk or an interruption.
    static func failedFromOutside(_ error: Error?) -> Bool {
        var next = error.map { $0 as NSError }
        while let e = next {
            switch (e.domain, e.code) {
            case (AVFoundationErrorDomain, AVError.Code.diskFull.rawValue),
                 (AVFoundationErrorDomain, AVError.Code.operationInterrupted.rawValue),
                 (AVFoundationErrorDomain, AVError.Code.sessionWasInterrupted.rawValue),
                 (NSCocoaErrorDomain, NSFileWriteOutOfSpaceError),
                 (NSPOSIXErrorDomain, Int(ENOSPC)):
                return true
            default:
                next = e.userInfo[NSUnderlyingErrorKey] as? NSError
            }
        }
        return false
    }

    /// Builds the export: the render chain's picture, the audio plan, the choices' size, codec and bitrate, and none
    /// of the source's metadata (GPS location, make, model, software ...). Throws when the media cannot be prepared
    /// (the audio plan).
    static func makeSession(plan: ExportPlan) throws -> (VideoExportSession, URL) {
        let made = try makeSessionWithResources(plan: plan)
        return (made.0, made.1)
    }

    /// The same, and the render's resources: the export's own masks and stabilizer path (read once, here) and the failures
    /// its stages report (checked after the writing ends). `plain`: no HDR and the sound encoded anew.
    static func makeSessionWithResources(plan: ExportPlan, plain: Bool = false) throws -> (VideoExportSession, URL, RenderResources) {
        let source = AVURLAsset(url: plan.sourceURL)
        let resources = RenderResources(projectKey: plan.projectID.map { SteadyEngine.storeKey($0) } ?? "", isExport: true)
        resources.burnSubs = plan.prefs.burnSubs
        let state = RenderState(edit: plan.edit, outlinesOnly: false, resources: resources)
        let media = try RenderPipeline.prepare(source: source, edit: plan.edit, sourceDuration: plan.sourceDuration,
                                               state: state, upright: plan.uprightSize, renderSize: plan.renderSize, forExport: true)
        ExportModel.limitFrameRate(media.videoComposition, to: plan.prefs.fps)
        // The encoders want even sides.
        let asked = media.videoComposition.renderSize
        let w = max(2, Int((asked.width / 2).rounded()) * 2), h = max(2, Int((asked.height / 2).rounded()) * 2)
        media.videoComposition.renderSize = CGSize(width: w, height: h)

        let info = ExportSourceInfo.probe(source, upright: plan.uprightSize, duration: plan.sourceDuration)
        let options = ExportOptions(prefs: plan.prefs, aspect: plan.edit.pic.aspect)
        var hdrTransfer: String?
        var toneMapped = false
        if info.isHdr {
            if !plain && options.canKeepHdr(info) {
                hdrTransfer = ExportSourceInfo.hdrTransfer(source)
            }
            let c = media.videoComposition
            if let t = hdrTransfer {
                c.colorPrimaries = AVVideoColorPrimaries_ITU_R_2020
                c.colorTransferFunction = t
                c.colorYCbCrMatrix = AVVideoYCbCrMatrix_ITU_R_2020
            } else {
                c.colorPrimaries = AVVideoColorPrimaries_ITU_R_709_2
                c.colorTransferFunction = AVVideoTransferFunction_ITU_R_709_2
                c.colorYCbCrMatrix = AVVideoYCbCrMatrix_ITU_R_709_2
                toneMapped = true
            }
        }
        var sizes = [(w, h)]
        for short in [1080, 720] where short < min(w, h) {
            let k = Double(short) / Double(min(w, h))
            sizes.append((Int((Double(w) * k / 2).rounded()) * 2, Int((Double(h) * k / 2).rounded()) * 2))
        }
        // The sound goes as it is only when nothing is done to it: no processing, no cuts, no volume, one AAC track.
        let audioTracks = media.asset.tracks(withMediaType: .audio)
        let passthrough = !plain && plan.audio.isIdentity && media.timeMap.isIdentity && media.audioMix == nil
            && audioTracks.count == 1 && ExportSourceInfo.isAAC(audioTracks[0])
        let spec = VideoExportSession.Spec(hevc: options.hevcOut(info), bitrate: options.videoBitrate(info), sizes: sizes,
                                           hdrTransfer: hdrTransfer, toneMapped: toneMapped, passthroughAudio: passthrough)
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent("ONIT-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let out = dir.appendingPathComponent(ExportModel.fileName(plan.name, at: Date()) + ".mp4")
        do {
            return (try VideoExportSession(media: media, url: out, spec: spec), out, resources)
        } catch {
            discard(out)
            if hdrTransfer == nil { throw error }
            return try makeSessionWithResources(plan: plan, plain: true)
        }
    }

    /// "<name>_blur_yyyyMMdd_HHmmss" (Android).
    static func fileName(_ name: String, at date: Date) -> String {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.dateFormat = "yyyyMMdd_HHmmss"
        // (Shorter than the default: "_blur_<time>" comes after it, and the SRT files take the whole as their stem.)
        return "\(soundSafeFileName(name, maxBytes: 160))_blur_\(f.string(from: date))"
    }

    /// What the stats panel says is being made.
    static func facts(plan: ExportPlan, session: VideoExportSession) -> ExportFacts {
        let source = AVURLAsset(url: plan.sourceURL)
        let info = ExportSourceInfo.probe(source, upright: plan.uprightSize, duration: plan.sourceDuration)
        let options = ExportOptions(prefs: plan.prefs, aspect: plan.edit.pic.aspect)
        #if targetEnvironment(simulator)
        let hardware: Bool? = nil
        #else
        let hardware: Bool? = true
        #endif
        // The frames that will be written (cut ones are not rendered here, and a lower frame rate makes fewer).
        let frames = Int((plan.timeMap.outputDuration * options.outputFps(info)).rounded())
        var audio = ExportModel.audioSteps(plan: plan, hasAudio: info.hasAudio)
        // Nothing done to the sound, but the writer encodes it anew (not AAC, several tracks, a second try).
        if audio == [.copy] && !session.usedPassthrough { audio = [.reencode] }
        return ExportFacts(srcWidth: Int(info.width.rounded()), srcHeight: Int(info.height.rounded()),
                           width: session.width, height: session.height, hevc: session.hevc, hardware: hardware,
                           bitrate: options.videoBitrate(info), fps: info.fps, outFps: options.outputFps(info),
                           totalFrames: frames, audio: audio)
    }

    static func audioSteps(plan: ExportPlan, hasAudio: Bool) -> [AudioStep] {
        let job = plan.audio.job
        if let j = job, j.voice == .mute && j.sfx.isEmpty { return [.muted] }
        if !hasAudio && (job?.sfx.isEmpty ?? true) { return [.muted] }
        var steps: [AudioStep] = []
        if let j = job {
            let preset = SoundVoice.preset(j.voice)
            if preset.pitch != 1 { steps.append(.pitch) }
            if preset.ringHz != 0 || !j.bleeps.isEmpty || j.cleanup.isOn { steps.append(.voice) }
            if !j.sfx.isEmpty { steps.append(.sfx) }
        }
        if !plan.timeMap.isIdentity { steps.append(.cuts) }
        return steps.isEmpty ? [.copy] : steps
    }

    static func resized(plan: ExportPlan, session: VideoExportSession) -> Int {
        let size = ExportOptions(prefs: plan.prefs, aspect: plan.edit.pic.aspect)
            .outputSize(ExportSourceInfo.probe(AVURLAsset(url: plan.sourceURL), upright: plan.uprightSize,
                                               duration: plan.sourceDuration))
        return encoderResizedTo(askedW: size.w, askedH: size.h, gotW: session.width, gotH: session.height)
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
