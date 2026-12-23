// Assembles the TimeMap's kept ranges into one asset: the video AND the audio of each kept range, one after the other.
// With nothing cut it is the source asset itself (no composition, so the source's own timing and metadata handling
// are untouched).
//
// Frame accuracy: the ranges are cut in the video track's own time scale (so a range that starts on a frame's time
// starts exactly on it: the frame is in, and a range that ends on one leaves that frame out). The Cut feature snaps
// the cuts it makes to frame times (CutSnap), as the web's export drops every frame whose time is in a cut.
// Only audio and video tracks are carried over (no location or other metadata tracks).
import AVFoundation

enum CompositionBuilderError: Error {
    case noTracks
}

enum CompositionBuilder {
    static func build(asset: AVAsset, timeMap: TimeMap) throws -> AVAsset {
        try buildWithMix(asset: asset, timeMap: timeMap, mix: nil).asset
    }

    /// Like `build`, and the audio mix of the audio chain (written in SOURCE time, for the tracks of `asset`) moved onto the cut
    /// composition: the same ramps over the kept ranges, for the composition's own tracks.
    /// `always`: a composition also with nothing cut (an export: only the video and audio tracks go into the file, never a
    /// timed-metadata track of the source, which can carry the location).
    static func buildWithMix(asset: AVAsset, timeMap: TimeMap, mix: AVAudioMix?, always: Bool = false) throws -> (asset: AVAsset, mix: AVAudioMix?) {
        if timeMap.isIdentity && !always { return (asset, mix) }
        let comp = AVMutableComposition()
        // The sound: only the tracks the source itself plays. One it has switched off (an alternate take, a second sound
        // format) stays out, so it is neither heard nor mixed in twice.
        // The picture: every video track, in the source's order, so the first one is still the track the faces were
        // searched on (Analyzer, BlurFollower, FacesReidRunner and the others read `tracks(withMediaType: .video).first`).
        let videoTracks = asset.tracks(withMediaType: .video)
        let audioTracks = asset.tracks(withMediaType: .audio).filter { $0.isEnabled }
        if videoTracks.isEmpty && audioTracks.isEmpty { throw CompositionBuilderError.noTracks }
        var scale: CMTimeScale = 600
        if let v = videoTracks.first, v.naturalTimeScale > 0 { scale = v.naturalTimeScale }
        // Fine enough for sample-accurate audio cuts too.
        if scale < 600 { scale = 600 }

        var pairs: [(src: AVAssetTrack, dst: AVMutableCompositionTrack)] = []
        var idMap: [CMPersistentTrackID: CMPersistentTrackID] = [:]
        for t in videoTracks + audioTracks {
            guard let d = comp.addMutableTrack(withMediaType: t.mediaType, preferredTrackID: kCMPersistentTrackID_Invalid) else { continue }
            // The composition's video track must keep the source's rotation.
            if t.mediaType == .video { d.preferredTransform = t.preferredTransform }
            pairs.append((t, d))
            idMap[t.trackID] = d.trackID
        }

        var cursor = CMTime.zero
        var placed: [(source: TimeRange, at: Double)] = []
        var outSeconds = 0.0
        for r in timeMap.kept where r.length > 0.0005 {
            let start = CMTime(seconds: r.start, preferredTimescale: scale)
            let end = CMTime(seconds: r.end, preferredTimescale: scale)
            let length = CMTimeSubtract(end, start)
            if length <= CMTime.zero { continue }
            let range = CMTimeRange(start: start, duration: length)
            for p in pairs {
                // A track that has nothing in this range (a short audio track) is skipped for it.
                let have = CMTimeRangeGetIntersection(range, otherRange: p.src.timeRange)
                if have.duration <= CMTime.zero { continue }
                try p.dst.insertTimeRange(have, of: p.src, at: CMTimeAdd(cursor, CMTimeSubtract(have.start, start)))
            }
            placed.append((TimeRange(start: r.start, end: r.end), outSeconds))
            cursor = CMTimeAdd(cursor, length)
            outSeconds += CMTimeGetSeconds(length)
        }
        let newMix = mix.flatMap { remap($0, ids: idMap, placed: placed) }
        return (comp, newMix)
    }

    // MARK: Audio mix

    private struct Ramp {
        var start: Double
        var end: Double
        var from: Float
        var to: Float
    }

    private static func ramps(of p: AVAudioMixInputParameters) -> [Ramp] {
        var out: [Ramp] = []
        var t = CMTime.zero
        var guardCount = 0
        while guardCount < 20000 {
            guardCount += 1
            var from: Float = 1, to: Float = 1
            var range = CMTimeRange.invalid
            guard p.getVolumeRamp(for: t, startVolume: &from, endVolume: &to, timeRange: &range) else { break }
            let s = CMTimeGetSeconds(range.start), d = CMTimeGetSeconds(range.duration)
            if !s.isFinite || !d.isFinite { break }
            out.append(Ramp(start: s, end: s + d, from: from, to: to))
            let next = CMTimeRangeGetEnd(range)
            if next <= t && d <= 0 {
                // A volume set at a point: look just after it.
                t = CMTimeAdd(t, CMTime(value: 1, timescale: 60000))
            } else {
                t = next
            }
        }
        return out
    }

    /// The volume at `t` (seconds) given the ramps: inside one, interpolated; after one, its end volume; before all, 1.
    private static func volume(at t: Double, _ ramps: [Ramp]) -> Float {
        var v: Float = 1
        for r in ramps {
            if r.start > t + 1e-9 { break }
            if t >= r.end - 1e-9 || r.end <= r.start {
                v = r.to
            } else {
                let k = Float((t - r.start) / (r.end - r.start))
                v = r.from + (r.to - r.from) * k
            }
        }
        return v
    }

    private static func remap(_ mix: AVAudioMix, ids: [CMPersistentTrackID: CMPersistentTrackID],
                              placed: [(source: TimeRange, at: Double)]) -> AVAudioMix {
        let out = AVMutableAudioMix()
        var list: [AVMutableAudioMixInputParameters] = []
        for p in mix.inputParameters {
            guard let newID = ids[p.trackID] else { continue }
            let rs = ramps(of: p)
            let np = AVMutableAudioMixInputParameters()
            np.trackID = newID
            for piece in placed {
                let at = CMTime(seconds: piece.at, preferredTimescale: 60000)
                // The volume the source has where this piece begins, held until the first ramp inside it.
                np.setVolume(volume(at: piece.source.start, rs), at: at)
                for r in rs {
                    if r.end <= piece.source.start || r.start >= piece.source.end || r.end <= r.start { continue }
                    let s = max(r.start, piece.source.start), e = min(r.end, piece.source.end)
                    let k0 = Float((s - r.start) / (r.end - r.start)), k1 = Float((e - r.start) / (r.end - r.start))
                    let v0 = r.from + (r.to - r.from) * k0, v1 = r.from + (r.to - r.from) * k1
                    let range = CMTimeRange(start: CMTime(seconds: piece.at + (s - piece.source.start), preferredTimescale: 60000),
                                            end: CMTime(seconds: piece.at + (e - piece.source.start), preferredTimescale: 60000))
                    np.setVolumeRamp(fromStartVolume: v0, toEndVolume: v1, timeRange: range)
                }
            }
            list.append(np)
        }
        out.inputParameters = list
        return out
    }
}
