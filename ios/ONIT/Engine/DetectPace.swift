// Port of the parts of web/src/lib/pace.ts that pick which frames get a detection in the normal
// mode (the device is assumed to keep up: always the full rate).
import Foundation

enum DetectPace {
    /// JavaScript's Math.round for positive numbers.
    private static func jsRound(_ v: Double) -> Double { return (v + 0.5).rounded(.down) }

    static let rate = decimalDouble(DetectConst.RATE)

    /// The app's detections per second of video at `fps`: every n-th frame, n = fps / 15 rounded, at least 1.
    static func appRate(_ fps: Double) -> Double {
        return fps / max(1, jsRound(fps / rate))
    }

    /// The full rate of normal detection at a nominal `fps`: 15 a second, or the app's cadence where that is more.
    static func fullRate(_ fps: Double) -> Double {
        return max(rate, appRate(fps))
    }

    /// How far before its due time a frame still counts as due (s).
    static let gateSlackS = 1e-3
}

/// Which frames get a detection: `rate` a second on a fixed schedule, together with the old gate
/// (at most 15 a second) alongside it; a cut's frame always (pace.ts DetectGate).
final class DetectGate {
    private var anchor = -Double.infinity
    private var oldLast = -Double.infinity
    private let oldMax: Double?

    init(oldMax: Double?) {
        self.oldMax = oldMax
    }

    func take(_ ts: Double, rate: Double, cut: Bool = false, all: Bool = false) -> Bool {
        let due = anchor + 1 / rate
        let restart = cut || all || anchor == -Double.infinity
        let own = restart || ts >= due - DetectPace.gateSlackS
        var old = false
        if let om = oldMax {
            old = cut || ts - oldLast >= 1 / min(rate, om) - DetectPace.gateSlackS
        }
        if old { oldLast = ts }
        if own {
            anchor = restart ? ts : min(ts, max(due, ts - 1 / rate))
        } else if old {
            anchor = ts
        }
        return own || old
    }
}
