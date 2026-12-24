import SwiftUI
import AVFoundation
import Combine
import UIKit

/// An AVPlayer for the editor: current time, play state and zero-tolerance seeking that does not
/// pile up while the scrubber moves. Time is OUTPUT time (after the TimeMap's cuts); the item is replaced with
/// `load` when the cuts or the audio plan change.
final class PlayerController: ObservableObject {
    let player = AVPlayer()
    @Published private(set) var duration: Double

    @Published var time: Double = 0
    @Published var isPlaying = false

    private var timeObserver: Any?
    private var bag = Set<AnyCancellable>()
    private var seeking = false
    private var pendingSeek: Double?

    private var endObserver: AnyCancellable?

    init(media: PreparedMedia) {
        duration = media.duration
        player.actionAtItemEnd = .pause
        player.isMuted = false
        // The editor's sound is heard with the ring switch on silent too, as in any video editor: the default audio session
        // category is muted by that switch (the export was never affected).
        try? AVAudioSession.sharedInstance().setCategory(.playback, mode: .moviePlayback)
        install(media)

        timeObserver = player.addPeriodicTimeObserver(forInterval: CMTime(value: 1, timescale: 30), queue: .main) { [weak self] t in
            guard let self = self, !self.seeking else { return }
            let s = CMTimeGetSeconds(t)
            if s.isFinite { self.time = s }
        }
        player.publisher(for: \.timeControlStatus)
            .receive(on: DispatchQueue.main)
            .sink { [weak self] status in
                self?.isPlaying = (status != .paused)
            }
            .store(in: &bag)
    }

    private func install(_ media: PreparedMedia) {
        let item = AVPlayerItem(asset: media.asset)
        item.videoComposition = media.videoComposition
        item.audioMix = media.audioMix
        player.replaceCurrentItem(with: item)
        endObserver = NotificationCenter.default.publisher(for: .AVPlayerItemDidPlayToEndTime, object: item)
            .receive(on: DispatchQueue.main)
            .sink { [weak self] _ in
                self?.player.pause()
                self?.isPlaying = false
            }
    }

    /// Replaces what is played (new cuts or audio), keeping the playhead where it was (output time, clamped).
    func load(_ media: PreparedMedia) {
        let was = time
        pause()
        duration = media.duration
        install(media)
        seeking = false
        pendingSeek = nil
        seek(min(was, max(0, media.duration)))
    }

    deinit {
        if let o = timeObserver { player.removeTimeObserver(o) }
        player.pause()
    }

    func play() {
        if duration > 0, time >= duration - 0.05 { seek(0) }
        player.play()
    }

    func pause() {
        player.pause()
    }

    func toggle() {
        if isPlaying { pause() } else { play() }
    }

    /// Seeks to the exact frame at `t` seconds.
    func seek(_ t: Double) {
        let target = min(max(0, t), max(0, duration))
        time = target
        if seeking {
            pendingSeek = target
            return
        }
        seeking = true
        let cm = CMTime(seconds: target, preferredTimescale: 600)
        player.seek(to: cm, toleranceBefore: .zero, toleranceAfter: .zero) { [weak self] _ in
            DispatchQueue.main.async {
                guard let self = self else { return }
                self.seeking = false
                if let p = self.pendingSeek {
                    self.pendingSeek = nil
                    self.seek(p)
                }
            }
        }
    }

    /// Draws the paused frame again (after an edit changed the blurs).
    func refreshFrame() {
        if isPlaying { return }
        seek(time)
    }

    /// Composes the shown (and any queued) frames again, playing or paused: a seek to the same time may keep the old
    /// picture, a new composition object does not.
    func redraw() {
        // (Never set to nil: that would show the video without its blur.)
        guard let item = player.currentItem, let composition = item.videoComposition,
              let copy = composition.mutableCopy() as? AVVideoComposition else { return }
        item.videoComposition = copy
    }
}

final class PlayerLayerView: UIView {
    override class var layerClass: AnyClass { AVPlayerLayer.self }
    var playerLayer: AVPlayerLayer { layer as! AVPlayerLayer }
}

/// The video, aspect fit.
struct PlayerView: UIViewRepresentable {
    let player: AVPlayer

    func makeUIView(context: Context) -> PlayerLayerView {
        let v = PlayerLayerView()
        v.backgroundColor = .black
        v.playerLayer.player = player
        v.playerLayer.videoGravity = .resizeAspect
        return v
    }

    func updateUIView(_ uiView: PlayerLayerView, context: Context) {
        if uiView.playerLayer.player !== player { uiView.playerLayer.player = player }
    }
}
