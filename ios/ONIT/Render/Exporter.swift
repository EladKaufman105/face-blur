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

    private var session: AVAssetExportSession?
    private var timer: Timer?
    private var cancelRequested = false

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
        cancelRequested = false
    }

    func removeOutput() {
        if let u = outputURL { try? FileManager.default.removeItem(at: u) }
        outputURL = nil
    }

    /// Runs the whole export. Messages for failures come back as `.failed` with an empty string
    /// when the screen has its own text for it; the view maps `phase`.
    @MainActor func start(videoURL: URL, tracks: [Track], look: Look, times: [Double], upright: CGSize, prefs: ExportPrefs) async {
        guard !isBusy else { return }
        reset()
        phase = .exporting
        UIApplication.shared.isIdleTimerDisabled = true
        defer { UIApplication.shared.isIdleTimerDisabled = false }

        let asset = AVURLAsset(url: videoURL)
        let state = RenderState(tracks: tracks, look: look, times: times, blurEnabled: true)
        let size: CGSize? = prefs.resolution == .original
            ? nil
            : VideoCompositionFactory.exportSize(upright: upright, resolution: prefs.resolution)
        let composition = VideoCompositionFactory.make(asset: asset, state: state, outputSize: size)

        var preset = prefs.codec == .hevc ? AVAssetExportPresetHEVCHighestQuality : AVAssetExportPresetHighestQuality
        let compatible = AVAssetExportSession.exportPresets(compatibleWith: asset)
        if !compatible.contains(preset) { preset = AVAssetExportPresetHighestQuality }
        guard let session = AVAssetExportSession(asset: asset, presetName: preset) else {
            phase = .failed("")
            return
        }
        let fileType: AVFileType = prefs.codec == .hevc ? .mov : .mp4
        let ext = prefs.codec == .hevc ? "mov" : "mp4"
        let out = FileManager.default.temporaryDirectory.appendingPathComponent("ONIT-\(UUID().uuidString).\(ext)")
        try? FileManager.default.removeItem(at: out)
        session.outputURL = out
        session.outputFileType = session.supportedFileTypes.contains(fileType) ? fileType : .mov
        session.videoComposition = composition
        session.shouldOptimizeForNetworkUse = true
        self.session = session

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
        let status = session.status
        let error = session.error
        self.session = nil

        if cancelRequested || status == .cancelled {
            try? FileManager.default.removeItem(at: out)
            phase = .cancelled
            return
        }
        guard status == .completed else {
            try? FileManager.default.removeItem(at: out)
            phase = .failed(error?.localizedDescription ?? "")
            return
        }
        progress = 1
        outputURL = out
        phase = .saving
        do {
            try await ExportModel.saveToPhotos(out)
            savedToPhotos = true
        } catch {
            photosDenied = true
        }
        phase = .done
    }

    /// Adds the file to the Photos library (add-only permission).
    static func saveToPhotos(_ url: URL) async throws {
        let status = await PHPhotoLibrary.requestAuthorization(for: .addOnly)
        guard status == .authorized || status == .limited else { throw ExportFailure.noPhotosAccess }
        try await PHPhotoLibrary.shared().performChanges {
            let req = PHAssetCreationRequest.forAsset()
            req.addResource(with: .video, fileURL: url, options: nil)
        }
    }
}
