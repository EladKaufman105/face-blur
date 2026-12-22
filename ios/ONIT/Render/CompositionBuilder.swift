// Assembles the TimeMap's kept ranges into one asset. With nothing cut it is the source asset itself (no
// composition, so the source's own timing and metadata handling are untouched).
import AVFoundation

enum CompositionBuilder {
    static func build(asset: AVAsset, timeMap: TimeMap) throws -> AVAsset {
        if timeMap.isIdentity { return asset }
        let comp = AVMutableComposition()
        var cursor = CMTime.zero
        for r in timeMap.kept where r.length > 0.0005 {
            let range = CMTimeRange(start: CMTime(seconds: r.start, preferredTimescale: 600),
                                    duration: CMTime(seconds: r.length, preferredTimescale: 600))
            try comp.insertTimeRange(range, of: asset, at: cursor)
            cursor = CMTimeAdd(cursor, range.duration)
        }
        // The composition's video track must keep the source's rotation. (The synchronous track lookups are
        // deprecated but keep this builder synchronous; the Cut feature may move it to async.)
        if let src = asset.tracks(withMediaType: .video).first,
           let dst = comp.tracks(withMediaType: .video).first {
            dst.preferredTransform = src.preferredTransform
        }
        return comp
    }
}
