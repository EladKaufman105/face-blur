// Cleaning up the sound: a port of web/src/lib/cleanup.ts (itself the Android app's Denoiser, VoiceEnhancer and
// Loudness): background noise lowered (a streaming Wiener filter over short-time spectra), the voice made clearer (EQ
// and an even level), and the loudness brought to what social networks expect (ITU-R BS.1770), under a limiter.
// Arrays are Float (the web's Float32Array), arithmetic Double, so the output matches the web's
// (ONITTests/Fixtures/sound_cases.json).
import Foundation

struct SoundCleanupSettings: Codable, Equatable {
    /// 0 off, 1 light, 2 medium, 3 strong.
    var denoise = 0
    var enhance = false
    var loud = false

    var isOn: Bool { denoise > 0 || enhance || loud }
}

enum SoundCleanup {
    /// What TikTok, Instagram and YouTube aim for (LUFS).
    static let targetLUFS = -14.0

    /// Gain (dB) from `lufs` to the target, kept reasonable.
    static func loudnessGain(_ lufs: Double) -> Double {
        min(20, max(-12, targetLUFS - lufs))
    }

    /// `x` (mono at `rate`) cleaned up: the same length, in step with the video. The loudness is measured on the
    /// cleaned sound, so it lands on the target whatever the noise reduction and the voice did.
    static func cleanup(_ x: [Float], rate: Double, _ c: SoundCleanupSettings,
                        beat: SoundBeat? = nil) throws -> (data: [Float], lufs: Double?, gainDb: Double) {
        var y = [Float](repeating: 0, count: x.count)
        let den: SoundDenoiser? = c.denoise > 0 ? SoundDenoiser(rate: rate, level: c.denoise) : nil
        let eq: SoundVoiceEnhancer? = c.enhance ? SoundVoiceEnhancer(rate: rate) : nil
        let comp: SoundCompressor? = c.enhance ? SoundCompressor(rate: rate) : nil
        // The denoiser's output is late by one window: read that much further on.
        let lag = den?.latency ?? 0
        var i = 0
        while i < x.count + lag {
            if let beat = beat, (i & 0xffff) == 0 { try beat() }
            var v = i < x.count ? Double(x[i]) : 0
            if let d = den { v = d.process(v) }
            if i >= lag {
                if let e = eq { v = e.process(v) }
                if let cp = comp { v *= cp.gainFor(abs(v)) }
                y[i - lag] = Float(v)
            }
            i += 1
        }
        try beat?()
        let lufs: Double? = c.loud ? measureLoudness(y, rate: rate, channels: 1) : nil
        let gainDb = lufs.map { loudnessGain($0) } ?? 0
        let gain = pow(10, gainDb / 20)
        let lim = SoundLimiter(rate: rate)
        let limit = gain > 1 || comp != nil
        try beat?()
        for j in 0..<y.count {
            let v = Double(y[j]) * gain
            let limited = v * (limit ? lim.gainFor(abs(v)) : 1)
            y[j] = Float(max(-1, min(1, soft(limited))))
        }
        return (y, lufs, gainDb)
    }

    /// A soft ceiling for what the limiter's attack lets through: never past 1.
    static func soft(_ x: Double) -> Double {
        let a = abs(x)
        if a <= 0.9 { return x }
        let over = a - 0.9
        let y = 0.9 + 0.1 * (over / (over * over + 0.01).squareRoot())
        return x < 0 ? -y : y
    }

    // MARK: loudness

    /// Integrated loudness (LUFS) of `x` (mono at `rate`): K-weighting, 400 ms blocks, gated. A stereo source mixed
    /// down to mono measures ~3 dB lower: pass `channels` to make up for it.
    static func measureLoudness(_ x: [Float], rate: Double, channels: Int = 1) -> Double? {
        if Double(x.count) < rate / 2 { return nil }
        let k = kWeight(x, rate: rate)
        let block = Int((0.4 * rate).rounded(.down))
        let step = Int((0.1 * rate).rounded(.down))
        if block <= 0 || step <= 0 { return nil }
        var powers: [Double] = []
        var i = 0
        while i + block <= k.count {
            var s = 0.0
            for j in i..<(i + block) {
                let v = Double(k[j])
                s += v * v
            }
            powers.append(s / Double(block))
            i += step
        }
        if powers.isEmpty { return nil }
        let boost: Double = channels >= 2 ? 2 : 1
        func lufs(_ p: Double) -> Double { -0.691 + 10 * log10(max(p * boost, 1e-12)) }
        func mean(_ v: [Double]) -> Double { v.reduce(0, +) / Double(v.count) }
        let abs70 = powers.filter { lufs($0) > -70 }
        if abs70.isEmpty { return nil }
        let rel = lufs(mean(abs70)) - 10
        let kept = abs70.filter { lufs($0) > rel }
        return kept.isEmpty ? nil : lufs(mean(kept))
    }

    private static func kWeight(_ x: [Float], rate: Double) -> [Float] {
        // A high shelf (+4 dB above ~1.7 kHz) and a high-pass at ~38 Hz.
        var k = tan((Double.pi * 1681.974450955533) / rate)
        let q = 0.7071752369554196
        let vh = pow(10, 3.999843853973347 / 20)
        let vb = pow(vh, 0.4996667741545416)
        var a0 = 1 + k / q + k * k
        let shelf = SoundBiquad(b0: (vh + (vb * k) / q + k * k) / a0, b1: (2 * (k * k - vh)) / a0,
                                b2: (vh - (vb * k) / q + k * k) / a0, a1: (2 * (k * k - 1)) / a0,
                                a2: (1 - k / q + k * k) / a0)
        k = tan((Double.pi * 38.13547087602444) / rate)
        let q2 = 0.5003270373238773
        a0 = 1 + k / q2 + k * k
        let hp = SoundBiquad(b0: 1, b1: -2, b2: 1, a1: (2 * (k * k - 1)) / a0, a2: (1 - k / q2 + k * k) / a0)
        var y = [Float](repeating: 0, count: x.count)
        for i in 0..<x.count { y[i] = Float(hp.process(shelf.process(Double(x[i])))) }
        return y
    }

    // MARK: FFT

    /// In-place radix-2 FFT; `inverse` also divides by the size.
    static func fft(_ re: inout [Float], _ im: inout [Float], inverse: Bool) {
        re.withUnsafeMutableBufferPointer { rp in
            im.withUnsafeMutableBufferPointer { ip in
                fft(rp, ip, inverse: inverse)
            }
        }
    }

    static func fft(_ re: UnsafeMutableBufferPointer<Float>, _ im: UnsafeMutableBufferPointer<Float>, inverse: Bool) {
        let n = re.count
        var j = 0
        if n > 1 {
            for i in 1..<n {
                var bit = n >> 1
                while (j & bit) != 0 {
                    j ^= bit
                    bit >>= 1
                }
                j ^= bit
                if i < j {
                    let t = re[i]; re[i] = re[j]; re[j] = t
                    let u = im[i]; im[i] = im[j]; im[j] = u
                }
            }
        }
        var len = 2
        while len <= n {
            let ang = ((2 * Double.pi) / Double(len)) * (inverse ? 1 : -1)
            let wr = cos(ang), wi = sin(ang)
            var i = 0
            while i < n {
                var cr = 1.0, ci = 0.0
                for k in 0..<(len / 2) {
                    let a = i + k, b = a + len / 2
                    let xr = Double(re[b]) * cr - Double(im[b]) * ci
                    let xi = Double(re[b]) * ci + Double(im[b]) * cr
                    re[b] = Float(Double(re[a]) - xr)
                    im[b] = Float(Double(im[a]) - xi)
                    re[a] = Float(Double(re[a]) + xr)
                    im[a] = Float(Double(im[a]) + xi)
                    let ncr = cr * wr - ci * wi
                    ci = cr * wi + ci * wr
                    cr = ncr
                }
                i += len
            }
            len <<= 1
        }
        if inverse {
            let dn = Double(n)
            for i in 0..<n {
                re[i] = Float(Double(re[i]) / dn)
                im[i] = Float(Double(im[i]) / dn)
            }
        }
    }
}

// MARK: - noise

/// Background noise reduction, streaming: the noise in each band estimated from its quietest moments of the last
/// ~1.5 s (an air conditioner, wind, traffic, hum), and a gain per band that keeps speech and lowers what's only
/// noise ("decision-directed" Wiener gain). Output is delayed by `latency` samples.
final class SoundDenoiser {
    private static let alpha = 0.96

    private let floorGain: Double
    private let bias: Double
    private let n: Int
    private let hop: Int
    private var win: [Float]
    private let bins: Int
    private var inBuf: [Float]
    private var inFill = 0
    private var outBuf: [Float]
    private var ready: [Float]
    private var readyPos: Int
    private var re: [Float]
    private var im: [Float]
    private var smooth: [Float]
    private var minCur: [Float]
    private var minPrev: [Float]
    private var noise: [Float]
    private var gainPrev: [Float]
    private var snrPrev: [Float]
    private var gain: [Float]
    private var frames = 0
    private let span: Int

    init(rate: Double, level: Int = 2) {
        floorGain = level == 1 ? 0.32 : (level == 3 ? 0.07 : 0.16)
        bias = level == 1 ? 1.6 : (level == 3 ? 3.2 : 2.2)
        n = rate >= 32000 ? 1024 : 512
        hop = n / 2
        // sqrt-Hann in and out: at 50% overlap the product sums to 1.
        var w = [Float](repeating: 0, count: n)
        for i in 0..<n { w[i] = Float((0.5 - 0.5 * cos((2 * Double.pi * Double(i)) / Double(n))).squareRoot()) }
        win = w
        bins = n / 2 + 1
        inBuf = [Float](repeating: 0, count: n)
        outBuf = [Float](repeating: 0, count: n + hop)
        ready = [Float](repeating: 0, count: hop)
        readyPos = hop
        re = [Float](repeating: 0, count: n)
        im = [Float](repeating: 0, count: n)
        smooth = [Float](repeating: 0, count: bins)
        // The web fills these with Number.MAX_VALUE, which a Float32Array stores as Infinity.
        minCur = [Float](repeating: Float.infinity, count: bins)
        minPrev = [Float](repeating: Float.infinity, count: bins)
        noise = [Float](repeating: 0, count: bins)
        gainPrev = [Float](repeating: 1, count: bins)
        snrPrev = [Float](repeating: 1, count: bins)
        gain = [Float](repeating: 0, count: bins)
        span = max(8, Int(((0.75 * rate) / Double(n / 2)).rounded(.down)))
    }

    var latency: Int { n }

    /// One sample in, one (delayed, cleaned) sample out.
    func process(_ x: Double) -> Double {
        if readyPos >= hop { readyPos = 0 }
        let y = ready[readyPos]
        inBuf[inFill] = Float(x)
        inFill += 1
        readyPos += 1
        if inFill == n {
            frame()
            for i in 0..<(n - hop) { inBuf[i] = inBuf[hop + i] }
            inFill = n - hop
        }
        return Double(y)
    }

    private func frame() {
        for i in 0..<n {
            re[i] = Float(Double(inBuf[i]) * Double(win[i]))
            im[i] = 0
        }
        SoundCleanup.fft(&re, &im, inverse: false)
        frames += 1
        let first = frames == 1
        for k in 0..<bins {
            let p = Double(re[k]) * Double(re[k]) + Double(im[k]) * Double(im[k])
            smooth[k] = Float(first ? p : 0.7 * Double(smooth[k]) + 0.3 * p)
            if smooth[k] < minCur[k] { minCur[k] = smooth[k] }
            let m = min(minCur[k], minPrev[k])
            noise[k] = frames < 6 ? max(noise[k], smooth[k]) : Float(Double(m) * bias)
        }
        if frames % span == 0 {
            minPrev = minCur
            for k in 0..<bins { minCur[k] = Float.infinity }
        }
        let alpha = SoundDenoiser.alpha
        for k in 0..<bins {
            let p = Double(re[k]) * Double(re[k]) + Double(im[k]) * Double(im[k])
            let nk = max(Double(noise[k]), 1e-12)
            let post = p / nk
            let gp = Double(gainPrev[k])
            let prior = alpha * gp * gp * Double(snrPrev[k]) + (1 - alpha) * max(post - 1, 0)
            gain[k] = Float(max(prior / (1 + prior), floorGain))
            snrPrev[k] = Float(post)
        }
        // A little smoothing across bands against musical noise.
        for k in 0..<bins {
            let a = Double(gain[max(0, k - 1)]), b = Double(gain[min(bins - 1, k + 1)])
            let g = 0.25 * a + 0.5 * Double(gain[k]) + 0.25 * b
            gainPrev[k] = gain[k]
            re[k] = Float(Double(re[k]) * g)
            im[k] = Float(Double(im[k]) * g)
            if k >= 1 && k < n - k {
                re[n - k] = Float(Double(re[n - k]) * g)
                im[n - k] = Float(Double(im[n - k]) * g)
            }
        }
        SoundCleanup.fft(&re, &im, inverse: true)
        for i in 0..<n { outBuf[i] = Float(Double(outBuf[i]) + Double(re[i]) * Double(win[i])) }
        for i in 0..<hop { ready[i] = outBuf[i] }
        for i in 0..<n { outBuf[i] = outBuf[hop + i] }
        for i in n..<(n + hop) { outBuf[i] = 0 }
        readyPos = 0
    }
}

// MARK: - voice

/// A biquad filter (RBJ's cookbook), direct form I.
final class SoundBiquad {
    private let b0: Double, b1: Double, b2: Double, a1: Double, a2: Double
    private var x1 = 0.0, x2 = 0.0, y1 = 0.0, y2 = 0.0

    init(b0: Double, b1: Double, b2: Double, a1: Double, a2: Double) {
        self.b0 = b0; self.b1 = b1; self.b2 = b2; self.a1 = a1; self.a2 = a2
    }

    func process(_ x: Double) -> Double {
        let y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
        x2 = x1; x1 = x; y2 = y1; y1 = y
        return y
    }

    static func make(_ b0: Double, _ b1: Double, _ b2: Double, _ a0: Double, _ a1: Double, _ a2: Double) -> SoundBiquad {
        SoundBiquad(b0: b0 / a0, b1: b1 / a0, b2: b2 / a0, a1: a1 / a0, a2: a2 / a0)
    }

    static func highPass(rate: Double, f: Double, q: Double) -> SoundBiquad {
        let w = (2 * Double.pi * f) / rate, c = cos(w), al = sin(w) / (2 * q)
        return make((1 + c) / 2, -(1 + c), (1 + c) / 2, 1 + al, -2 * c, 1 - al)
    }

    static func peak(rate: Double, f: Double, q: Double, db: Double) -> SoundBiquad {
        let a = pow(10, db / 40), w = (2 * Double.pi * f) / rate, c = cos(w), al = sin(w) / (2 * q)
        return make(1 + al * a, -2 * c, 1 - al * a, 1 + al / a, -2 * c, 1 - al / a)
    }

    static func highShelf(rate: Double, f: Double, db: Double) -> SoundBiquad {
        let a = pow(10, db / 40)
        let w = (2 * Double.pi * min(f, rate * 0.45)) / rate
        let c = cos(w), al = (sin(w) / 2) * 2.0.squareRoot(), sa = 2 * a.squareRoot() * al
        return make(a * (a + 1 + (a - 1) * c + sa), -2 * a * (a - 1 + (a + 1) * c), a * (a + 1 + (a - 1) * c - sa),
                    a + 1 - (a - 1) * c + sa, 2 * (a - 1 - (a + 1) * c), a + 1 - (a - 1) * c - sa)
    }
}

/// "Enhance voice": rumble below the voice cut, the boxy low-mids eased, the presence that makes words clear
/// lifted, a little air on top.
final class SoundVoiceEnhancer {
    private let filters: [SoundBiquad]

    init(rate: Double) {
        filters = [SoundBiquad.highPass(rate: rate, f: 90, q: 0.707), SoundBiquad.peak(rate: rate, f: 300, q: 1, db: -2.5),
                   SoundBiquad.peak(rate: rate, f: 3200, q: 0.9, db: 3.5), SoundBiquad.highShelf(rate: rate, f: 9000, db: 2)]
    }

    func process(_ x: Double) -> Double {
        var y = x
        for f in filters { y = f.process(y) }
        return y
    }
}

/// Evens out the voice's level: 3:1 above -22 dBFS, with makeup gain.
final class SoundCompressor {
    private let attack: Double
    private let release: Double
    private var env = 0.0

    init(rate: Double) {
        attack = 1 - exp(-1 / (0.005 * rate))
        release = 1 - exp(-1 / (0.15 * rate))
    }

    func gainFor(_ peak: Double) -> Double {
        env += (peak - env) * (peak > env ? attack : release)
        let db = 20 * log10(max(env, 1e-6))
        let over = db + 22
        let reduce = over > 0 ? over * (1 - 1.0 / 3.0) : 0
        return pow(10, (4 - reduce) / 20)
    }
}

/// Peak limiter: fast attack, smooth release, a ceiling just under full scale.
final class SoundLimiter {
    private let attack: Double
    private let release: Double
    private let ceiling: Double
    private var g = 1.0

    init(rate: Double, ceiling: Double = 0.94) {
        self.ceiling = ceiling
        attack = 1 - exp(-1 / (0.0015 * rate))
        release = 1 - exp(-1 / (0.12 * rate))
    }

    func gainFor(_ peak: Double) -> Double {
        let want = peak > ceiling ? ceiling / peak : 1
        g += (want - g) * (want < g ? attack : release)
        return g
    }
}
