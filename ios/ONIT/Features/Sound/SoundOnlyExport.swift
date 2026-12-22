// "Sound only" export: the web's and Android's MP3, on iOS an .m4a (AAC), because iOS has no MP3 encoder. It goes
// through the same AudioPlan as the video export, so everything done to the sound applies (cuts, cleanup, voice
// change, bleeps, effects) and the privacy rules are the same: a voice change or a bleep whose processed sound is not
// there fails the export, the original sound is never saved instead. The file is checked for location/device metadata
// like the video (fail closed).
import SwiftUI
import AVFoundation
import UIKit

enum SoundOnlyExportError: Error {
    case noSound
    case cannotCreateSession
}

enum SoundOnlyPlan {
    /// The plan as a sound-only export: the picture's blockers (face blur pending ...) do not apply to a file
    /// that has no picture; the audio's do.
    static func apply(_ plan: ExportPlan) -> ExportPlan {
        var p = plan
        p.kind = .soundOnly
        p.blockers = ExportPlan.timeBlockers(edit: plan.edit, sourceDuration: plan.sourceDuration) + SoundFeature.audioBlockers(plan.edit)
        return p
    }
}

enum SoundOnlyExport {
    /// The export session for the sound of `plan`: the audio chain's sound (never the original when it replaces it),
    /// the time map's kept ranges one after the other, no metadata. Throws when the audio plan cannot be honoured.
    static func makeSession(plan: ExportPlan) throws -> (AVAssetExportSession, URL) {
        let source = AVURLAsset(url: plan.sourceURL)
        let prepared = try plan.audio.prepare(source: source, forExport: true)
        guard let track = prepared.asset.tracks(withMediaType: .audio).first else { throw SoundOnlyExportError.noSound }
        let comp = AVMutableComposition()
        guard let dst = comp.addMutableTrack(withMediaType: .audio, preferredTrackID: kCMPersistentTrackID_Invalid) else {
            throw SoundOnlyExportError.cannotCreateSession
        }
        var cursor = CMTime.zero
        for r in plan.timeMap.kept where r.length > 0.0005 {
            let start = CMTime(seconds: r.start, preferredTimescale: 48000)
            let end = CMTime(seconds: r.end, preferredTimescale: 48000)
            let wanted = CMTimeRange(start: start, duration: CMTimeSubtract(end, start))
            let have = CMTimeRangeGetIntersection(wanted, otherRange: track.timeRange)
            if have.duration <= CMTime.zero { continue }
            try dst.insertTimeRange(have, of: track, at: CMTimeAdd(cursor, CMTimeSubtract(have.start, start)))
            cursor = CMTimeAdd(cursor, wanted.duration)
        }
        guard let session = AVAssetExportSession(asset: comp, presetName: AVAssetExportPresetAppleM4A) else {
            throw SoundOnlyExportError.cannotCreateSession
        }
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent("ONIT-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let name = soundSafeFileName(plan.name)
        let out = dir.appendingPathComponent(name + ".m4a")
        session.outputURL = out
        session.outputFileType = .m4a
        session.audioMix = prepared.mix
        session.metadata = []
        session.metadataItemFilter = AVMetadataItemFilter.forSharing()
        return (session, out)
    }
}

extension ExportModel {
    /// The whole sound-only export (called by `start` for `ExportKind.soundOnly`, after it checked the blockers).
    @MainActor func startSoundOnly(plan: ExportPlan) async {
        phase = .exporting
        UIApplication.shared.isIdleTimerDisabled = true
        defer { UIApplication.shared.isIdleTimerDisabled = false }

        let made: (AVAssetExportSession, URL)
        do {
            made = try SoundOnlyExport.makeSession(plan: plan)
        } catch SoundOnlyExportError.noSound {
            phase = .failed(L.s("אין סאונד בסרטון"))
            return
        } catch {
            // The processed sound could not be made: nothing is written (fail closed).
            phase = .failed("")
            return
        }
        let (session, out) = made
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
            try? FileManager.default.removeItem(at: out.deletingLastPathComponent())
            phase = .cancelled
            return
        }
        guard status == .completed else {
            try? FileManager.default.removeItem(at: out.deletingLastPathComponent())
            phase = .failed(error?.localizedDescription ?? "")
            return
        }
        // Privacy: the file must carry no location or device details. Fail closed.
        let leaks = await ExportModel.privacyViolations(in: out)
        if !leaks.isEmpty {
            try? FileManager.default.removeItem(at: out.deletingLastPathComponent())
            phase = .failed(L.t(.exportPrivacyFailed))
            return
        }
        progress = 1
        outputURL = out
        let attrs = try? FileManager.default.attributesOfItem(atPath: out.path)
        outputBytes = (attrs?[.size] as? NSNumber)?.int64Value ?? 0
        // A sound file is not a photo or a video: it is shared or saved to Files from the done screen.
        savedToPhotos = false
        phase = .done
    }
}

// MARK: - the export sheet's pieces

/// "What to save": the video or only its sound.
struct SoundExportFormatPicker: View {
    @Binding var soundOnly: Bool

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(L.s("מה לשמור")).font(.allo(15, .semibold))
            Picker(L.s("מה לשמור"), selection: $soundOnly) {
                Text(L.s("סרטון")).tag(false)
                Text(L.s("סאונד בלבד (M4A)")).tag(true)
            }
            .pickerStyle(.segmented)
            .accessibilityIdentifier("export-format")
        }
    }
}

/// What a sound-only export is (shown instead of the video's resolution and codec).
struct SoundExportNote: View {
    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(L.s("רק הסאונד, עם כל מה שעשית בו: חיתוכים, ניקוי, שינוי קול ואפקטים."))
                .font(.allo(13))
                .foregroundColor(Pal.muted)
            Text(L.s("באייפון הקובץ נשמר כ-M4A (AAC) ולא כ-MP3."))
                .font(.allo(13))
                .foregroundColor(Pal.muted)
        }
        .accessibilityIdentifier("export-sound-note")
    }
}

/// "The M4A is ready": its name and size, and Share (there is no Photos for a sound).
struct SoundExportDone: View {
    let name: String
    let bytes: Int64
    let onShare: () -> Void
    let onDone: () -> Void

    var body: some View {
        VStack(spacing: 14) {
            Image(systemName: "checkmark.circle.fill")
                .font(.system(size: 52))
                .foregroundColor(Pal.primary)
            Text(L.s("קובץ ה-M4A מוכן"))
                .font(.allo(20, .semibold, relativeTo: .title3))
            HStack(spacing: 6) {
                Text(name).lineLimit(1)
                Text("·")
                Text(ByteCountFormatter.string(fromByteCount: bytes, countStyle: .file))
                    .environment(\.layoutDirection, .leftToRight)
            }
            .font(.allo(14))
            .foregroundColor(Pal.muted)
            Button {
                onShare()
            } label: {
                Label(L.t(.share), systemImage: "square.and.arrow.up")
            }
            .buttonStyle(PrimaryButtonStyle())
            .accessibilityIdentifier("export-sound-share")
            Button(L.t(.done)) { onDone() }
                .buttonStyle(SoftButtonStyle())
        }
        .frame(maxWidth: .infinity)
        .padding(.top, 16)
        .accessibilityIdentifier("export-sound-done")
    }
}

/// A project's name as a file name: no path separators, so it can never name a place outside the folder it is written to
/// ("ONIT" when nothing is left). The sound-only export and the SRT files use it.
func soundSafeFileName(_ raw: String) -> String {
    let name = raw
        .replacingOccurrences(of: "/", with: "-")
        .replacingOccurrences(of: "\\", with: "-")
        .replacingOccurrences(of: ":", with: "-")
        .trimmingCharacters(in: .whitespacesAndNewlines)
    return name.isEmpty ? "ONIT" : name
}
