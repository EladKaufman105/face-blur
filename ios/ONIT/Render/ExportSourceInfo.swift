// What the export reads about the source file (Android VideoInfo.probe).
import AVFoundation
import CoreGraphics

extension ExportSourceInfo {
    /// `upright` and `duration` are the project's (the same the plan and the sheet use).
    static func probe(_ asset: AVAsset, upright: CGSize, duration: Double) -> ExportSourceInfo {
        let video = asset.tracks(withMediaType: .video).first
        let rate = Int(Double(video?.estimatedDataRate ?? 0).rounded())
        let fps = Double(video?.nominalFrameRate ?? 0)
        let codec = video?.formatDescriptions.first.map { CMFormatDescriptionGetMediaSubType($0 as! CMFormatDescription) }
        let hevc = codec == kCMVideoCodecType_HEVC || codec == kCMVideoCodecType_HEVCWithAlpha
            || codec == kCMVideoCodecType_DolbyVisionHEVC
        return ExportSourceInfo(
            width: Double(upright.width), height: Double(upright.height),
            durationMs: Int((duration * 1000).rounded()),
            bitrate: rate > 0 ? rate + ExportOptions.audioBitrate : 0,
            fps: fps > 0 ? fps : 30,
            isHevc: hevc,
            hasAudio: asset.tracks(withMediaType: .audio).contains { $0.isEnabled },
            isHdr: hdrTransfer(asset) != nil)
    }

    /// The source's HDR transfer function (PQ or HLG), nil for standard colours.
    static func hdrTransfer(_ asset: AVAsset) -> String? {
        guard let d = asset.tracks(withMediaType: .video).first?.formatDescriptions.first else { return nil }
        let format = d as! CMFormatDescription
        let value = CMFormatDescriptionGetExtension(format, extensionKey: kCMFormatDescriptionExtension_TransferFunction)
        guard let t = value as? String else { return nil }
        if t == AVVideoTransferFunction_ITU_R_2100_HLG || t == AVVideoTransferFunction_SMPTE_ST_2084_PQ { return t }
        return nil
    }

    static func isAAC(_ track: AVAssetTrack) -> Bool {
        guard let d = track.formatDescriptions.first else { return false }
        return CMFormatDescriptionGetMediaSubType(d as! CMFormatDescription) == kAudioFormatMPEG4AAC
    }
}
