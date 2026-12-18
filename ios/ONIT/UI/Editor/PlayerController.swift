import SwiftUI
import AVFoundation
import Combine
import UIKit

/// An AVPlayer for the editor: current time, play state and zero-tolerance seeking that does not
/// pile up while the scrubber moves.
final class PlayerController: ObservableObject {
    let player = AVPlayer()
    let duration: Double

    @Published var time: Double = 0
    @Published var isPlaying = false

    private var timeObserver: Any?
    private var bag = Set<AnyCancellable>()
    private var seeking = false
    private var pendingSeek: Double?

    init(asset: AVAsset, composition: AVVideoComposition, duration: Double) {
        self.duration = duration
        let item = AVPlayerItem(asset: asset)
        item.videoComposition = composition
        player.replaceCurrentItem(with: item)
        player.actionAtItemEnd = .pause
        player.isMuted = false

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
        NotificationCenter.default.publisher(for: .AVPlayerItemDidPlayToEndTime, object: item)
            .receive(on: DispatchQueue.main)
            .sink { [weak self] _ in
                self?.player.pause()
                self?.isPlaying = false
            }
            .store(in: &bag)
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
