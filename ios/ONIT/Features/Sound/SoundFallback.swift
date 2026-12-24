// What the player gets when the processed sound of a plan that HIDES the original voice or words (voice change, bleeps)
// cannot be had (the render failed, the file is unreadable): the picture with NO audio at all, never the source's own
// sound. Used by the editor for its first media and when it reloads the media (EditorModel); the export never uses it
// (it throws and writes no file).
import AVFoundation

extension AudioPlan {
    /// The source's picture without any audio track (SoundComposition with no file). Never throws: when even that cannot
    /// be built the result is an EMPTY composition, which is silent too.
    static func silentFallback(source: AVAsset) -> AVAsset {
        if let c = try? SoundComposition.make(source: source, audioFile: nil) { return c }
        return AVMutableComposition()
    }

    /// The processed sound is there (or nothing replaces the original sound): the player may play audio.
    func processedReady(sourceURL: URL) -> Bool {
        guard replacesOriginal, let job = job else { return true }
        return SoundCache.readyFile(SoundCache.key(job, sourceURL: sourceURL)) != nil
    }
}

extension RenderPipeline {
    /// Like `prepare`, for display only, with the picture alone and no audio: the same cuts, chain and format. Never
    /// throws and never has the original sound; when the cut composition cannot be built it is an empty media.
    static func prepareSilentOrEmpty(source: AVAsset, edit: EditModel, sourceDuration: Double, state: RenderState,
                                     upright: CGSize) -> PreparedMedia {
        let timeMap = TimeMap.make(edit: edit, sourceDuration: sourceDuration)
        let silent = AudioPlan.silentFallback(source: source)
        if let built = try? CompositionBuilder.buildWithMix(asset: silent, timeMap: timeMap, mix: nil) {
            let formatted = outputSize(edit: edit, upright: upright)
            let size: CGSize? = formatted == upright ? nil : formatted
            let composition = VideoCompositionFactory.make(asset: built.asset, state: state, timeMap: timeMap,
                                                           chain: FrameEffectChain.standard(), outputSize: size)
            return PreparedMedia(asset: built.asset, videoComposition: composition, audioMix: nil, timeMap: timeMap)
        }
        let plain = TimeMap.identity(sourceDuration: sourceDuration)
        let empty = AVMutableComposition()
        return PreparedMedia(asset: empty,
                             videoComposition: VideoCompositionFactory.make(asset: empty, state: state, timeMap: plain),
                             audioMix: nil, timeMap: plain)
    }
}
