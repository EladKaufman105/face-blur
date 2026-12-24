// Port of `steady` in web/src/lib/camera.ts (the Android app's Stabilizer): from the camera's measured motion, how far to
// move each frame so the picture follows a smooth path, and one zoom that keeps the moved edges out of view. Float32 where
// the web has Float32Array, so the numbers match.
import Foundation

/// Per frame how far to move the picture (fractions of its width / height) and the one zoom (1 = none).
struct SteadyPath: Equatable {
    var sx: [Float]
    var sy: [Float]
    var zoom: Double
}

enum SteadyMath {
    /// How long a stretch the path is smoothed over (Gaussian sigma, seconds), per level (1 light, 2 medium, 3 strong).
    static func sigmaSeconds(_ level: Int) -> Double { level == 1 ? 0.25 : (level == 3 ? 0.9 : 0.5) }
    /// The most a frame is moved (fraction of the picture; more shake than that stays).
    static func maxShift(_ level: Int) -> Double { level == 1 ? 0.03 : (level == 3 ? 0.09 : 0.06) }

    /// A correction eased toward `margin` instead of stopped at it (a hard limit makes the picture stick, then jump).
    static func soft(_ c: Double, _ margin: Double) -> Double {
        let knee = 0.6 * margin
        let a = abs(c)
        if a <= knee { return c }
        let r = margin - knee
        let sign: Double = c > 0 ? 1 : (c < 0 ? -1 : 0)
        return sign * (knee + r * tanh((a - knee) / r))
    }

    /// `motion`: per frame (dx / width, dy / height) since the one before, two numbers a frame; `cuts`: the first frames of
    /// the shots after the first; `aspect`: height / width; `fps`: the frame rate. nil when there is nothing to steady.
    static func steady(motion: [Float], cuts: [Int], aspect: Double, fps: Double, level: Int) -> SteadyPath? {
        let n = motion.count / 2
        if n < 3 || motion.allSatisfy({ $0 == 0 }) { return nil }
        let cutSet = Set(cuts)
        var ox = [Float](repeating: 0, count: n)
        var oy = [Float](repeating: 0, count: n)
        for i in 1..<n {
            if cutSet.contains(i) { continue }
            ox[i] = Float(Double(ox[i - 1]) + Double(motion[2 * i]))
            oy[i] = Float(Double(oy[i - 1]) + Double(motion[2 * i + 1]) * aspect)
        }
        for i in 0..<n { oy[i] = Float(Double(oy[i]) / aspect) }
        var starts: [Int] = [0]
        starts.append(contentsOf: cutSet.filter { $0 > 0 && $0 < n }.sorted())
        starts.append(n)
        var sx = [Float](repeating: 0, count: n)
        var sy = [Float](repeating: 0, count: n)
        let sigma = max(1, sigmaSeconds(level) * fps)
        let reach = Int((3 * sigma).rounded(.down))
        for s in 0..<(starts.count - 1) {
            let a = starts[s], b = starts[s + 1]
            if b <= a { continue }
            for i in a..<b {
                var ax = 0.0, ay = 0.0, w = 0.0
                var j = max(a, i - reach)
                let end = min(b, i + reach + 1)
                while j < end {
                    let d = Double(j - i) / sigma
                    let k = exp(-0.5 * d * d)
                    ax += Double(ox[j]) * k
                    ay += Double(oy[j]) * k
                    w += k
                    j += 1
                }
                // The picture follows the smooth path instead of the shaky one.
                sx[i] = Float(ax / w - Double(ox[i]))
                sy[i] = Float(ay / w - Double(oy[i]))
            }
        }
        // Room for what nearly every frame needs (not the one wildest jolt), never more than the level allows.
        var need = [Double](repeating: 0, count: n)
        for i in 0..<n { need[i] = max(abs(Double(sx[i])), abs(Double(sy[i]))) }
        need.sort()
        let margin = min(maxShift(level), need[Int((Double(n - 1) * 0.98).rounded(.down))] * 1.05)
        if margin < 0.002 { return nil }
        for i in 0..<n {
            sx[i] = Float(soft(Double(sx[i]), margin))
            sy[i] = Float(soft(Double(sy[i]), margin))
        }
        // One zoom for the whole video (no "breathing").
        return SteadyPath(sx: sx, sy: sy, zoom: 1 / (1 - 2 * margin))
    }
}
