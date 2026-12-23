// The Picture group's live state: the "find the people" pass over the whole video (the web's picture worker pass; the
// app's people analysis). It runs in the BACKGROUND (the status strip shows it with Cancel), samples about 15 frames a
// second (at most 1500 in all), runs PeopleSeg on each, steadies the masks over time and keeps them on disk; the edit
// then gets `picture.maskKey` (applied to every undo snapshot: undo can never bring back a state without the masks).
//
// Privacy: while the people background is on and there is no mask file, the export is blocked
// (`PictureFeature.exportBlockers`, A/edit/MaskPolicy.kt). A cancelled or failed run leaves that gate shut.
// The pass belongs to the editor: it is cancelled when the editor is left (the session dies with its EditorModel).
import SwiftUI
import AVFoundation
import UIKit
import ObjectiveC

enum PictureIssue: Equatable {
    case modelMissing
    case cannotOpen
    /// The pass lost frames while the app was in the background.
    case interrupted
    case other(String)

    static func unreadable(wasInBackground: Bool) -> PictureIssue { return wasInBackground ? .interrupted : .cannotOpen }
}

private var pictureSessionKey: UInt8 = 0

final class PictureSession: ObservableObject {
    @Published private(set) var isRunning = false
    /// 0...1 over the whole pass.
    @Published private(set) var progress: Double = 0
    @Published private(set) var issue: PictureIssue?

    private weak var model: EditorModel?
    private var taskID = "picture-people"
    private var cancelFlag = CancelFlag()
    private var runID = 0
    /// The export of this project waits while the pass runs (`ProjectBusy`); this session's own entry.
    private var busyToken: UUID?

    /// The session of an editor, made on first use and kept as long as the editor lives.
    static func of(_ model: EditorModel) -> PictureSession {
        if let s = objc_getAssociatedObject(model, &pictureSessionKey) as? PictureSession { return s }
        let s = PictureSession()
        s.model = model
        s.taskID = "picture-people-\(model.projectID.uuidString)"
        objc_setAssociatedObject(model, &pictureSessionKey, s, .OBJC_ASSOCIATION_RETAIN_NONATOMIC)
        return s
    }

    deinit {
        cancelFlag.set(true)
        ProjectBusy.end(busyToken)
    }

    /// "Find people": the pass runs in the background.
    func findPeople() {
        guard let model = model, !isRunning else { return }
        issue = nil
        runID += 1
        let myRun = runID
        ProjectBusy.end(busyToken)
        busyToken = ProjectBusy.begin(model.projectID, .people)
        isRunning = true
        progress = 0
        let flag = CancelFlag()
        cancelFlag = flag
        let url = model.videoURL
        let cuts = PictureMasks.cutTimes(model.edit)
        let tasks = model.tasks
        let id = taskID
        tasks.set(ActiveTask(id: id, projectID: model.projectID, kind: .picture,
                             title: L.s("מזהה אנשים… %d%%", 0), progress: nil,
                             cancel: { [weak self] in self?.cancel() }))
        UIApplication.shared.isIdleTimerDisabled = true
        let mark = AppFront.shared.mark()
        Task.detached(priority: .userInitiated) { [weak self] in
            var result: PicturePeopleRun.Result?
            var failure: PictureIssue?
            do {
                result = try await PicturePeopleRun.run(url: url, cuts: cuts,
                                                        isCancelled: { flag.isSet || self?.model == nil },
                                                        progress: { p in
                    DispatchQueue.main.async {
                        guard let s = self, s.runID == myRun, s.isRunning else { return }
                        s.progress = max(s.progress, min(1, max(0, p)))
                        tasks.update(id, title: L.s("מזהה אנשים… %d%%", Int((s.progress * 100).rounded())), progress: s.progress)
                    }
                })
            } catch PicturePeopleError.modelMissing {
                failure = .modelMissing
            } catch PicturePeopleRun.RunError.cancelled {
                // Nothing to keep.
            } catch PicturePeopleRun.RunError.cannotOpen {
                failure = .cannotOpen
            } catch PicturePeopleRun.RunError.unreadable {
                failure = PictureIssue.unreadable(wasInBackground: AppFront.shared.wasInBackground(since: mark))
            } catch {
                failure = .other(error.localizedDescription)
            }
            let r = result
            let problem = failure
            await MainActor.run {
                tasks.remove(id)
                UIApplication.shared.isIdleTimerDisabled = false
                self?.finish(run: myRun, result: r, issue: problem, cancelled: flag.isSet)
            }
        }
    }

    func cancel() {
        cancelFlag.set(true)
    }

    private func finish(run: Int, result: PicturePeopleRun.Result?, issue problem: PictureIssue?, cancelled: Bool) {
        guard run == runID, isRunning else { return }
        isRunning = false
        ProjectBusy.end(busyToken)
        busyToken = nil
        if cancelled { return }
        if let p = problem { issue = p; return }
        guard let r = result, let model = model else { return }
        do {
            let key = try PictureMaskStore.write(w: r.w, h: r.h, times: r.times, masks: r.masks)
            let old = model.edit.picture?.maskKey
            model.mutateEverywhere { e in
                var p = e.picture ?? PictureEdit()
                p.maskKey = key
                e.picture = p
            }
            if let o = old, o != key { PictureMaskStore.remove(o) }
        } catch {
            issue = .other(error.localizedDescription)
        }
    }
}

/// The pass itself (no UI): frames of the video, the people in each, the masks steadied.
enum PicturePeopleRun {
    enum RunError: Error {
        case cancelled
        case cannotOpen
        /// Frames could not be read: the masks would not cover the video (nothing is kept).
        case unreadable
    }

    /// The most sampled frames in a row that may be missing (the masks around them stand in). One more and the pass fails:
    /// a mask stands in for a stretch with no limit of distance, so a long gap would show the original background.
    static let maxMissed = 3
    /// And the longest stretch with no mask that misses may leave, in seconds (a long video's samples are far apart).
    static let maxGapSeconds = 1.0

    /// Counts the sampled frames in a row that gave no mask (frames before the picture's own start or past its end are not counted).
    struct Coverage {
        private(set) var missed = 0
        /// The time of the last frame that gave a mask (before the first: where the picture starts).
        private var since: Double

        init(from start: Double = 0) { since = start }

        /// false: the gap is too long, in frames or in seconds.
        mutating func miss(at time: Double) -> Bool {
            missed += 1
            return missed <= PicturePeopleRun.maxMissed && time - since <= PicturePeopleRun.maxGapSeconds
        }

        mutating func hit(at time: Double) {
            missed = 0
            since = time
        }
    }

    /// One frame. nil: it cannot be read and is skipped. A read that failed while the app was in the background (iOS may
    /// refuse the decoder there for a long stretch) is tried once more, and a second failure ends the pass. `hasPicture` false: the time is outside the video
    /// track's own range, where a read always fails and there is nothing to cover, so it is only skipped.
    static func readFrame<T>(app: AppFront, hasPicture: Bool = true, _ read: () async throws -> T) async throws -> T? {
        let mark = app.mark()
        do {
            return try await read()
        } catch {
            if !hasPicture || !app.wasInBackground(since: mark) { return nil }
            do {
                return try await read()
            } catch {
                throw RunError.unreadable
            }
        }
    }

    struct Result {
        var w: Int
        var h: Int
        var times: [Double]
        var masks: [[UInt8]]
    }

    /// Long side of the frames looked at and of the masks (web picture.worker.ts GRAB, MASK).
    static let grab = 576.0
    static let maskSide = 256.0
    /// At most this many people masks a second, and in all (a long video gets them further apart).
    static let maskRate = 15.0
    static let maxMasks = 1500.0

    /// The frames to look at: every `stride`-th of `total`.
    static func stride(total: Int, nominal: Double) -> Int {
        max(1, Int(PictureGeometry.jsRound(nominal / maskRate)), Int((Double(total) / maxMasks).rounded(.up)))
    }

    /// The times asked for: every `step`-th frame, and the first frame of every shot, so each shot has a mask of its own.
    static func sampleTimes(count: Int, step: Int, nominal: Double, duration: Double, cuts: [Double]) -> [Double] {
        var all = (0..<count).map { (Double($0 * step) + 0.25) / nominal }
        all += cuts.filter { $0 > 0 && $0 < duration }.map { $0 + 0.25 / nominal }
        var out: [Double] = []
        for t in all.map({ min(duration - 0.001, $0) }).sorted() {
            if let last = out.last, t - last < 0.25 / nominal { continue }
            out.append(t)
        }
        return out
    }

    static func run(url: URL, cuts: [Double], app: AppFront = .shared, isCancelled: @escaping () -> Bool,
                    progress: @escaping (Double) -> Void) async throws -> Result {
        let asset = AVURLAsset(url: url)
        guard let track = try await asset.loadTracks(withMediaType: .video).first else { throw RunError.cannotOpen }
        let duration = try await asset.load(.duration).seconds
        let natural = try await track.load(.naturalSize)
        let transform = try await track.load(.preferredTransform)
        let rate = Double(try await track.load(.nominalFrameRate))
        let range = try await track.load(.timeRange)
        let pictureEnd = range.end.seconds.isFinite ? min(duration, range.end.seconds) : duration
        // A video track may start late (sound from 0): there is no picture before it, so nothing to cover.
        let pictureStart = range.start.seconds.isFinite ? max(0, range.start.seconds) : 0
        let nominal = rate > 1 ? rate : 30
        let size = natural.applying(transform)
        let W = Double(abs(size.width)), H = Double(abs(size.height))
        guard W > 0, H > 0, duration.isFinite, duration > 0 else { throw RunError.cannotOpen }
        let finder = try PicturePeopleFinder()

        let ms = maskSide / max(W, H)
        let mw = max(8, Int(PictureGeometry.jsRound(W * ms)))
        let mh = max(8, Int(PictureGeometry.jsRound(H * ms)))
        let total = max(1, Int(PictureGeometry.jsRound(duration * nominal)))
        let step = stride(total: total, nominal: nominal)
        let count = (total + step - 1) / step

        let gen = AVAssetImageGenerator(asset: asset)
        gen.appliesPreferredTrackTransform = true
        gen.requestedTimeToleranceBefore = CMTime(seconds: 0.5 / nominal, preferredTimescale: 6000)
        gen.requestedTimeToleranceAfter = CMTime(seconds: 0.5 / nominal, preferredTimescale: 6000)
        let gs = grab / max(W, H)
        gen.maximumSize = CGSize(width: max(16, (W * gs).rounded()), height: max(16, (H * gs).rounded()))

        var times: [Double] = []
        var masks: [[UInt8]] = []
        var slot: [Int: Int] = [:]
        let smoother = PictureMaskSmoother(n: mw * mh) { index, m in
            slot[index] = masks.count
            masks.append(m)
        }
        var indexTimes: [Double] = []
        var prevGray: [Float]?
        var prevTime = -1.0
        let space = CGColorSpaceCreateDeviceRGB()
        let gray = CGColorSpaceCreateDeviceGray()
        let asked = sampleTimes(count: count, step: step, nominal: nominal, duration: duration, cuts: cuts)
        var coverage = Coverage(from: pictureStart)
        /// A sampled frame that gave no mask.
        func hasPicture(_ at: Double) -> Bool { return at >= pictureStart && at < pictureEnd }
        func missed(_ at: Double) throws {
            if hasPicture(at) && !coverage.miss(at: at) { throw RunError.unreadable }
        }
        for (i, at) in asked.enumerated() {
            if isCancelled() { throw RunError.cancelled }
            let t = CMTime(seconds: at, preferredTimescale: 6000)
            let cg: CGImage
            let actual: Double
            if let got = try await readFrame(app: app, hasPicture: hasPicture(t.seconds), { try await gen.image(at: t) }) {
                cg = got.image
                actual = got.actualTime.seconds.isFinite ? got.actualTime.seconds : t.seconds
            } else {
                // A frame that cannot be read is skipped (the masks around it stand in), a few in a row at most.
                try missed(t.seconds)
                progress(Double(i + 1) / Double(asked.count))
                continue
            }
            let w = cg.width, h = cg.height
            var bgra = [UInt8](repeating: 0, count: w * h * 4)
            let drew = bgra.withUnsafeMutableBytes { raw -> Bool in
                guard let ctx = CGContext(data: raw.baseAddress, width: w, height: h, bitsPerComponent: 8, bytesPerRow: w * 4, space: space,
                                          bitmapInfo: CGImageAlphaInfo.premultipliedFirst.rawValue | CGBitmapInfo.byteOrder32Little.rawValue) else { return false }
                ctx.interpolationQuality = .high
                ctx.draw(cg, in: CGRect(x: 0, y: 0, width: w, height: h))
                return true
            }
            if !drew { try missed(t.seconds); continue }
            var g8 = [UInt8](repeating: 0, count: mw * mh)
            let drewGray = g8.withUnsafeMutableBytes { raw -> Bool in
                guard let ctx = CGContext(data: raw.baseAddress, width: mw, height: mh, bitsPerComponent: 8, bytesPerRow: mw, space: gray,
                                          bitmapInfo: CGImageAlphaInfo.none.rawValue) else { return false }
                ctx.interpolationQuality = .high
                ctx.draw(cg, in: CGRect(x: 0, y: 0, width: mw, height: mh))
                return true
            }
            if !drewGray { try missed(t.seconds); continue }
            let g = g8.map { Float($0) }
            // A new shot: an analysis cut between the last sampled frame and this one, or a picture that changed wholesale.
            var cut = false
            if let p = prevGray {
                var diff = 0.0
                for q in 0..<g.count { diff += Double(abs(g[q] - p[q])) }
                cut = diff / Double(g.count) > 40
                if !cut { cut = cuts.contains { $0 > prevTime && $0 <= actual + 1e-4 } }
            }
            prevGray = g
            prevTime = actual
            let p = try finder.people(PicturePixels(width: w, height: h, bgra: bgra), mw: mw, mh: mh)
            indexTimes.append(actual)
            coverage.hit(at: actual)
            smoother.add(index: indexTimes.count - 1, mask: p, gray: g, newShot: cut)
            progress(min(0.99, Double(i + 1) / Double(asked.count)))
        }
        smoother.flush()
        // The smoother gives the masks in order: mask k is for the k-th sampled frame.
        var ordered: [(Double, [UInt8])] = []
        for (idx, k) in slot.sorted(by: { $0.key < $1.key }) {
            ordered.append((indexTimes[idx], masks[k]))
        }
        times = ordered.map { $0.0 }
        let outMasks = ordered.map { $0.1 }
        if outMasks.isEmpty { throw RunError.cannotOpen }
        return Result(w: mw, h: mh, times: times, masks: outMasks)
    }
}
