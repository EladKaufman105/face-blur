// The export's file writer: AVAssetReader + AVAssetWriter, because AVAssetExportSession's presets cannot be told a
// bitrate, a codec of the source's or a frame rate.
//
// PRIVACY: it is given the SAME prepared media the export session had (RenderPipeline.prepare): the picture is read
// ONLY through the video composition (every frame goes through the frame chain: background, face blur, subtitles...),
// and the sound ONLY from the prepared asset's tracks with its mix (bleeps, voice change and cuts applied). No source
// frame is ever read here past the composition. Compressed sound is copied as it is only when nothing at all is done to
// it (`passthroughAudio`, decided by ExportModel.makeSessionWithResources).
import AVFoundation
import CoreImage
import CoreGraphics
import VideoToolbox

final class VideoExportSession: @unchecked Sendable {
    typealias Status = AVAssetExportSession.Status

    struct Spec {
        var hevc: Bool
        /// Video bits a second.
        var bitrate: Int
        /// The sizes to try, the one asked for first (the next ones: the encoder does not take it).
        var sizes: [(Int, Int)]
        /// The composition writes HDR (its colour properties are set to match): 10 bit HEVC.
        var hdrTransfer: String?
        /// The composition converts an HDR source to standard colours.
        var toneMapped = false
        var passthroughAudio = false
    }

    enum Failure: Error { case noVideo, cannotRead, cannotEncode }

    let outputURL: URL
    /// What is really written (the encoder may not take what was asked).
    private(set) var width = 0
    private(set) var height = 0
    private(set) var hevc = false
    private(set) var usedHDR = false
    private(set) var usedPassthrough = false

    /// Now and then, a small copy of a finished (composed) frame. Called on the video queue; set before the start.
    var onPreview: ((CGImage) -> Void)?
    var wantsPreview: () -> Bool = { false }
    /// Counted for the stats panel. Set before the start.
    var counters: ExportCounters?

    private final class Pump {
        let input: AVAssetWriterInput
        let output: AVAssetReaderOutput
        let queue: DispatchQueue
        let isVideo: Bool
        /// Only touched on `queue`.
        var done = false
        var group: DispatchGroup?

        init(input: AVAssetWriterInput, output: AVAssetReaderOutput, isVideo: Bool) {
            self.input = input
            self.output = output
            self.isVideo = isVideo
            queue = DispatchQueue(label: isVideo ? "onit.export.video" : "onit.export.audio")
        }
    }

    private let reader: AVAssetReader
    private let writer: AVAssetWriter
    private var pumps: [Pump] = []
    private let duration: Double
    private let control = DispatchQueue(label: "onit.export.control")
    private let lock = NSLock()
    private var cancelled = false
    private var broken: Error?
    private var currentStatus: Status = .unknown
    private var done = 0.0
    private var watchdog: DispatchSourceTimer?
    private var lastPreview = 0.0
    private lazy var softwarePreview = CIContext(options: [.useSoftwareRenderer: true, .cacheIntermediates: false])
    private lazy var preview = CIContext(options: [.cacheIntermediates: false])
    var previewInSoftware = false

    var status: Status { lock.lock(); defer { lock.unlock() }; return currentStatus }
    var error: Error? { lock.lock(); defer { lock.unlock() }; return broken }
    var progress: Float { lock.lock(); defer { lock.unlock() }; return Float(done) }

    init(media: PreparedMedia, url: URL, spec: Spec) throws {
        outputURL = url
        let videoTracks = media.asset.tracks(withMediaType: .video)
        guard !videoTracks.isEmpty else { throw Failure.noVideo }
        duration = max(0.001, media.duration)
        reader = try AVAssetReader(asset: media.asset)
        writer = try AVAssetWriter(outputURL: url, fileType: .mp4)
        writer.metadata = []
        writer.shouldOptimizeForNetworkUse = true

        // The picture: through the composition, never a plain track output.
        let hdr = spec.hdrTransfer != nil && spec.hevc
        let pixels = hdr ? kCVPixelFormatType_420YpCbCr10BiPlanarVideoRange : kCVPixelFormatType_32BGRA
        let video = AVAssetReaderVideoCompositionOutput(videoTracks: videoTracks,
                                                        videoSettings: [kCVPixelBufferPixelFormatTypeKey as String: pixels])
        video.videoComposition = media.videoComposition
        video.alwaysCopiesSampleData = false
        guard reader.canAdd(video) else { throw Failure.cannotRead }
        reader.add(video)

        guard let videoInput = makeVideoInput(spec) else { throw Failure.cannotEncode }
        writer.add(videoInput)
        pumps.append(Pump(input: videoInput, output: video, isVideo: true))

        try addAudio(media: media, spec: spec)
    }

    private func makeVideoInput(_ spec: Spec) -> AVAssetWriterInput? {
        // HEVC that this device cannot write falls back to H.264 (never to an unprocessed copy).
        for useHEVC in spec.hevc ? [true, false] : [false] {
            let hdr = useHEVC ? spec.hdrTransfer : nil
            // An HDR composition needs the 10 bit path: without it the whole export is made again without HDR.
            if spec.hdrTransfer != nil && hdr == nil { return nil }
            for (w, h) in spec.sizes {
                var compression: [String: Any] = [AVVideoAverageBitRateKey: spec.bitrate]
                if !useHEVC {
                    compression[AVVideoProfileLevelKey] = AVVideoProfileLevelH264HighAutoLevel
                } else if hdr != nil {
                    compression[AVVideoProfileLevelKey] = kVTProfileLevel_HEVC_Main10_AutoLevel as String
                }
                var settings: [String: Any] = [
                    AVVideoCodecKey: useHEVC ? AVVideoCodecType.hevc : AVVideoCodecType.h264,
                    AVVideoWidthKey: w,
                    AVVideoHeightKey: h,
                    AVVideoCompressionPropertiesKey: compression,
                ]
                if let t = hdr {
                    settings[AVVideoColorPropertiesKey] = [
                        AVVideoColorPrimariesKey: AVVideoColorPrimaries_ITU_R_2020,
                        AVVideoTransferFunctionKey: t,
                        AVVideoYCbCrMatrixKey: AVVideoYCbCrMatrix_ITU_R_2020,
                    ]
                } else if spec.toneMapped {
                    settings[AVVideoColorPropertiesKey] = [
                        AVVideoColorPrimariesKey: AVVideoColorPrimaries_ITU_R_709_2,
                        AVVideoTransferFunctionKey: AVVideoTransferFunction_ITU_R_709_2,
                        AVVideoYCbCrMatrixKey: AVVideoYCbCrMatrix_ITU_R_709_2,
                    ]
                }
                guard writer.canApply(outputSettings: settings, forMediaType: .video) else { continue }
                let input = AVAssetWriterInput(mediaType: .video, outputSettings: settings)
                input.expectsMediaDataInRealTime = false
                guard writer.canAdd(input) else { continue }
                width = w
                height = h
                hevc = useHEVC
                usedHDR = hdr != nil
                return input
            }
        }
        return nil
    }

    private func addAudio(media: PreparedMedia, spec: Spec) throws {
        let tracks = media.asset.tracks(withMediaType: .audio)
        guard let first = tracks.first else { return }
        let format = first.formatDescriptions.first.map { $0 as! CMFormatDescription }
        if spec.passthroughAudio, let format = format {
            let output = AVAssetReaderTrackOutput(track: first, outputSettings: nil)
            output.alwaysCopiesSampleData = false
            let input = AVAssetWriterInput(mediaType: .audio, outputSettings: nil, sourceFormatHint: format)
            input.expectsMediaDataInRealTime = false
            if reader.canAdd(output) && writer.canAdd(input) {
                reader.add(output)
                writer.add(input)
                usedPassthrough = true
                pumps.append(Pump(input: input, output: output, isVideo: false))
                return
            }
        }
        let asbd = format.flatMap { CMAudioFormatDescriptionGetStreamBasicDescription($0)?.pointee }
        let sourceRate = asbd?.mSampleRate ?? 48000
        let rate = sourceRate == 44100 ? 44100.0 : 48000.0
        let channels = min(2, max(1, Int(asbd?.mChannelsPerFrame ?? 2)))
        let output = AVAssetReaderAudioMixOutput(audioTracks: tracks, audioSettings: [
            AVFormatIDKey: kAudioFormatLinearPCM,
            AVSampleRateKey: rate,
            AVNumberOfChannelsKey: channels,
            AVLinearPCMBitDepthKey: 16,
            AVLinearPCMIsFloatKey: false,
            AVLinearPCMIsBigEndianKey: false,
            AVLinearPCMIsNonInterleaved: false,
        ])
        output.audioMix = media.audioMix
        output.alwaysCopiesSampleData = false
        let input = AVAssetWriterInput(mediaType: .audio, outputSettings: [
            AVFormatIDKey: kAudioFormatMPEG4AAC,
            AVSampleRateKey: rate,
            AVNumberOfChannelsKey: channels,
            AVEncoderBitRateKey: channels == 1 ? 96_000 : ExportOptions.audioBitrate,
        ])
        input.expectsMediaDataInRealTime = false
        // A sound that cannot be written fails the export: it is never left out silently.
        guard reader.canAdd(output), writer.canAdd(input) else { throw Failure.cannotEncode }
        reader.add(output)
        writer.add(input)
        pumps.append(Pump(input: input, output: output, isVideo: false))
    }

    // MARK: running

    func exportAsynchronously(completionHandler: @escaping () -> Void) {
        control.async {
            if self.isCancelled {
                self.set(.cancelled)
                completionHandler()
                return
            }
            self.set(.exporting)
            guard self.reader.startReading(), self.writer.startWriting() else {
                self.fail(self.reader.error ?? self.writer.error ?? Failure.cannotEncode)
                self.reader.cancelReading()
                self.set(.failed)
                completionHandler()
                return
            }
            self.writer.startSession(atSourceTime: .zero)
            let group = DispatchGroup()
            for pump in self.pumps {
                group.enter()
                pump.group = group
                pump.input.requestMediaDataWhenReady(on: pump.queue) { self.step(pump) }
            }
            // A writer that fails on its own (an interruption) may never ask for more: end the pumps then.
            let timer = DispatchSource.makeTimerSource(queue: self.control)
            timer.schedule(deadline: .now() + 0.5, repeating: 0.5)
            timer.setEventHandler {
                if self.writer.status == .failed || self.reader.status == .failed {
                    self.fail(self.writer.error ?? self.reader.error ?? Failure.cannotEncode)
                    self.endAll()
                }
            }
            timer.resume()
            self.watchdog = timer
            group.notify(queue: self.control) { self.finish(completionHandler) }
        }
    }

    func cancelExport() {
        lock.lock()
        cancelled = true
        lock.unlock()
        control.async { self.endAll() }
    }

    private var isCancelled: Bool { lock.lock(); defer { lock.unlock() }; return cancelled }
    private var shouldStop: Bool { lock.lock(); defer { lock.unlock() }; return cancelled || broken != nil }

    private func set(_ s: Status) { lock.lock(); currentStatus = s; lock.unlock() }

    private func fail(_ e: Error) {
        lock.lock()
        if broken == nil { broken = e }
        lock.unlock()
    }

    /// Ends every pump (on its own queue). Only once the export has started.
    private func endAll() {
        for pump in pumps {
            pump.queue.async { self.end(pump) }
        }
    }

    private func end(_ pump: Pump) {
        guard !pump.done, let group = pump.group else { return }
        pump.done = true
        if writer.status == .writing { pump.input.markAsFinished() }
        group.leave()
    }

    private func step(_ pump: Pump) {
        while !pump.done && pump.input.isReadyForMoreMediaData {
            if shouldStop {
                end(pump)
                return
            }
            autoreleasepool {
                guard let sample = pump.output.copyNextSampleBuffer() else {
                    end(pump)
                    return
                }
                if pump.isVideo { observe(sample) }
                if !pump.input.append(sample) {
                    fail(writer.error ?? Failure.cannotEncode)
                    end(pump)
                    control.async { self.endAll() }
                }
            }
        }
    }

    /// The progress, the frame count and the live picture, from the composed frame about to be written.
    private func observe(_ sample: CMSampleBuffer) {
        let t = CMTimeGetSeconds(CMSampleBufferGetPresentationTimeStamp(sample))
        if t.isFinite {
            lock.lock()
            done = min(0.99, max(done, t / duration))
            lock.unlock()
        }
        counters?.onFrame()
        guard let show = onPreview, wantsPreview() else { return }
        let now = ProcessInfo.processInfo.systemUptime
        guard now - lastPreview >= 0.4, let buffer = CMSampleBufferGetImageBuffer(sample) else { return }
        lastPreview = now
        let image = CIImage(cvPixelBuffer: buffer)
        let k = min(1, 640 / max(image.extent.width, image.extent.height, 1))
        let small = image.transformed(by: CGAffineTransform(scaleX: k, y: k))
        let context = previewInSoftware ? softwarePreview : preview
        if let cg = context.createCGImage(small, from: small.extent.integral) { show(cg) }
    }

    private func finish(_ completionHandler: @escaping () -> Void) {
        watchdog?.cancel()
        watchdog = nil
        pumps = []
        // A file is kept only when everything was read to its end and written.
        if isCancelled || error != nil || reader.status != .completed || writer.status != .writing {
            if !isCancelled { fail(reader.error ?? writer.error ?? Failure.cannotEncode) }
            if reader.status == .reading { reader.cancelReading() }
            if writer.status == .writing { writer.cancelWriting() }
            set(isCancelled ? .cancelled : .failed)
            completionHandler()
            return
        }
        writer.finishWriting {
            if self.writer.status == .completed {
                self.lock.lock()
                self.done = 1
                self.lock.unlock()
                self.set(.completed)
            } else {
                self.fail(self.writer.error ?? Failure.cannotEncode)
                self.set(.failed)
            }
            completionHandler()
        }
    }
}
