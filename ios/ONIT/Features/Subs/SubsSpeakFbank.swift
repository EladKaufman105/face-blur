// Log mel filterbank features of a stretch of sound, as the web (web/src/lib/speakers.ts `fbank`) and Android (A/subs/Fbank.kt)
// compute them for the WeSpeaker model: 16 kHz, 25 ms frames every 10 ms (only whole frames), DC removed, pre-emphasis 0.97,
// Hamming window, 512-point FFT, 80 bins from 20 Hz to 8 kHz.
//
// The arithmetic mirrors the web's (JavaScript): every value lives in a Float32Array there (rounded to Float on each store),
// every intermediate expression is a Double. The same here, so the numbers agree to the last bits, not only to a tolerance.
import Foundation

enum SubsSpeakFbank {
    static let bins = 80
    static let rate = 16000
    private static let len = 400
    private static let hop = 160
    private static let n = 512
    private static let eps = 1.1920929e-7

    private static let win: [Float] = (0..<len).map { Float(0.54 - 0.46 * cos(2 * Double.pi * Double($0) / Double(len - 1))) }
    private static let cosT: [Float] = (0..<n / 2).map { Float(cos(-2 * Double.pi * Double($0) / Double(n))) }
    private static let sinT: [Float] = (0..<n / 2).map { Float(sin(-2 * Double.pi * Double($0) / Double(n))) }
    private static let rev: [Int] = (0..<n).map { i in
        var r = 0
        var x = i
        for _ in 0..<9 {
            r = (r << 1) | (x & 1)
            x >>= 1
        }
        return r
    }

    /// For each bin: the first FFT bin it covers and the weights from there.
    private static let mel: (start: [Int], weights: [[Float]]) = {
        func m(_ f: Double) -> Double { 1127 * log(1 + f / 700) }
        let lo = m(20), hi = m(Double(rate) / 2)
        let delta = (hi - lo) / Double(bins + 1)
        let binHz = Double(rate) / Double(n)
        var start = [Int](repeating: 0, count: bins)
        var weights: [[Float]] = []
        for b in 0..<bins {
            let left = lo + Double(b) * delta
            let center = left + delta
            let right = center + delta
            var first = -1
            var w: [Float] = []
            for k in 0..<n / 2 {
                let mk = m(binHz * Double(k))
                if mk > left && mk < right {
                    if first < 0 { first = k }
                    w.append(Float(mk <= center ? (mk - left) / (center - left) : (right - mk) / (right - center)))
                } else if first >= 0 {
                    break
                }
            }
            start[b] = max(first, 0)
            weights.append(w)
        }
        return (start, weights)
    }()

    /// The number of whole frames in `samples` samples.
    static func frames(_ samples: Int) -> Int { samples < len ? 0 : 1 + (samples - len) / hop }

    /// Features of samples [from, to) of `pcm` (mono, 16 kHz, -1...1): frames x 80, row by row.
    static func compute(_ pcm: [Float], from: Int, to: Int) -> [Float] {
        let a = max(0, from), b = min(pcm.count, to)
        let frameCount = frames(b - a)
        var out = [Float](repeating: 0, count: frameCount * bins)
        if frameCount == 0 { return out }
        var re = [Float](repeating: 0, count: n), im = [Float](repeating: 0, count: n)
        var frame = [Float](repeating: 0, count: len)
        var power = [Float](repeating: 0, count: n / 2 + 1)
        let cosT = SubsSpeakFbank.cosT, sinT = SubsSpeakFbank.sinT, win = SubsSpeakFbank.win, rev = SubsSpeakFbank.rev
        let melStart = SubsSpeakFbank.mel.start, melW = SubsSpeakFbank.mel.weights
        for f in 0..<frameCount {
            let at = a + f * hop
            var mean = 0.0
            for i in 0..<len {
                frame[i] = Float(Double(pcm[at + i]) * 32768)
                mean += Double(frame[i])
            }
            mean /= Double(len)
            for i in 0..<len { frame[i] = Float(Double(frame[i]) - mean) }
            var i = len - 1
            while i >= 1 {
                frame[i] = Float(Double(frame[i]) - 0.97 * Double(frame[i - 1]))
                i -= 1
            }
            frame[0] = Float(Double(frame[0]) - 0.97 * Double(frame[0]))
            for k in 0..<n {
                let j = rev[k]
                re[k] = j < len ? Float(Double(frame[j]) * Double(win[j])) : 0
                im[k] = 0
            }
            var size = 2
            while size <= n {
                let half = size / 2, step = n / size
                var s = 0
                while s < n {
                    var k = 0
                    for j in s..<(s + half) {
                        let l = j + half
                        let tr = Double(re[l]) * Double(cosT[k]) - Double(im[l]) * Double(sinT[k])
                        let ti = Double(re[l]) * Double(sinT[k]) + Double(im[l]) * Double(cosT[k])
                        re[l] = Float(Double(re[j]) - tr)
                        im[l] = Float(Double(im[j]) - ti)
                        re[j] = Float(Double(re[j]) + tr)
                        im[j] = Float(Double(im[j]) + ti)
                        k += step
                    }
                    s += size
                }
                size *= 2
            }
            for k in 0...(n / 2) { power[k] = Float(Double(re[k]) * Double(re[k]) + Double(im[k]) * Double(im[k])) }
            for m in 0..<bins {
                let w = melW[m], s = melStart[m]
                var e = 0.0
                for k in 0..<w.count { e += Double(w[k]) * Double(power[s + k]) }
                out[f * bins + m] = Float(log(max(e, eps)))
            }
        }
        return out
    }
}
