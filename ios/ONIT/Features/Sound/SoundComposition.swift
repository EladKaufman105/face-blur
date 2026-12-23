// The asset the audio chain hands to the render pipeline: the source's picture and the PROCESSED sound file as its only
// audio track, both in SOURCE time (the cuts' TimeMap is applied after this, unchanged).
import AVFoundation

enum SoundComposition {
    /// `audioFile` nil: the picture alone (no sound at all). Used while the processed sound is being made, so the
    /// original voice is never played in its place.
    static func make(source: AVAsset, audioFile: URL?) throws -> AVMutableComposition {
        let comp = AVMutableComposition()
        let duration = source.duration
        if let v = source.tracks(withMediaType: .video).first,
           let d = comp.addMutableTrack(withMediaType: .video, preferredTrackID: kCMPersistentTrackID_Invalid) {
            try d.insertTimeRange(v.timeRange, of: v, at: v.timeRange.start)
            // The composition's video track must keep the source's rotation.
            d.preferredTransform = v.preferredTransform
        }
        if let f = audioFile {
            let a = AVURLAsset(url: f)
            guard let track = a.tracks(withMediaType: .audio).first,
                  let d = comp.addMutableTrack(withMediaType: .audio, preferredTrackID: kCMPersistentTrackID_Invalid) else {
                throw AudioPlanError.processedAudioUnavailable
            }
            let length = duration.isValid && duration > .zero ? CMTimeMinimum(track.timeRange.duration, duration) : track.timeRange.duration
            try d.insertTimeRange(CMTimeRange(start: .zero, duration: length), of: track, at: .zero)
        }
        return comp
    }
}
