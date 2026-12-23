// The ONE place the preview and the export get their media from: the source asset, the audio chain, the time
// map's cuts and the video composition (the frame chain), all derived from the EditModel.
import AVFoundation
import CoreGraphics

/// What the player or the export session is given.
struct PreparedMedia {
    let asset: AVAsset
    let videoComposition: AVMutableVideoComposition
    let audioMix: AVAudioMix?
    let timeMap: TimeMap
    /// Output seconds.
    var duration: Double { timeMap.outputDuration }
}

enum RenderPipeline {
    /// The size of the final picture (before the export's resolution choice). The source's upright size until the
    /// Picture feature's frame format changes it (9:16, 1:1, 4:5): that engineer edits this function and adds the
    /// matching stage to FrameEffectChain.
    static func outputSize(edit: EditModel, upright: CGSize) -> CGSize {
        let aspect = edit.picture?.aspect ?? .original
        if aspect == .original || upright.width <= 0 || upright.height <= 0 { return upright }
        // Picture: the frame format's crop (web exportopts.ts outputSize), both sides even.
        let s = PictureGeometry.outputSize(w: Double(upright.width), h: Double(upright.height), aspect: aspect)
        return CGSize(width: s.0, height: s.1)
    }

    /// Throws when the audio plan cannot be honoured (see AudioPlan): callers must not fall back to the source.
    static func prepare(source: AVAsset, edit: EditModel, sourceDuration: Double, state: RenderState,
                        upright: CGSize, renderSize: CGSize? = nil, forExport: Bool = false) throws -> PreparedMedia {
        // An export reads its masks and path once, here (a no-op for the preview).
        state.resources.pin(edit: edit)
        let timeMap = TimeMap.make(edit: edit, sourceDuration: sourceDuration)
        let audio = AudioPlan.make(edit: edit, timeMap: timeMap)
        let withAudio = try audio.prepare(source: source, forExport: forExport)
        let built = try CompositionBuilder.buildWithMix(asset: withAudio.asset, timeMap: timeMap, mix: withAudio.mix, always: forExport)
        let cut = built.asset
        // The composition keeps the video's own size unless the format or the export's resolution changes it.
        let formatted = outputSize(edit: edit, upright: upright)
        let size: CGSize? = renderSize ?? (formatted == upright ? nil : formatted)
        let composition = VideoCompositionFactory.make(asset: cut, state: state, timeMap: timeMap,
                                                       chain: FrameEffectChain.standard(), outputSize: size)
        return PreparedMedia(asset: cut, videoComposition: composition, audioMix: built.mix, timeMap: timeMap)
    }
}
