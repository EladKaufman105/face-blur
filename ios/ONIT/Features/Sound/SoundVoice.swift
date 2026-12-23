// Voice change and bleeps: a port of web/src/lib/voice.ts (itself the Android app's VoiceDsp): a pitch change that
// keeps the timing (WSOLA time-stretch, then resampling), ring modulation for the robot and disguise voices, and words
// replaced by a 1 kHz beep (or silence) with short fades. The beep is as loud as the speech it replaces.
//
// NOT AVAudioUnitTimePitch: this is the web's own algorithm, ported line by line (fixtures from the web code in
// ONITTests/Fixtures/sound_cases.json). Storage is Float (the web's Float32Array), arithmetic Double.
//
// PRIVACY: inside a bleep (the word's span plus SoundVoice.bleepPad either side) the original samples are DISCARDED
// (gain 0 on the speech), never mixed under the tone; only the 8 ms fades outside it cross-fade.
import Foundation

/// Called now and then by the long loops; throws to cancel.
typealias SoundBeat = () throws -> Void

struct SoundVoicePreset: Equatable {
    let id: SoundVoiceFx
    /// Hebrew label (the key of the strings table).
    let label: String
    let pitch: Double
    let ringHz: Double
    let ringMix: Double
}

/// JavaScript's Math.round (halves go up), as Int.
@inline(__always) func soundJSRound(_ v: Double) -> Int {
    Int((v + 0.5).rounded(.down))
}

/// A Double to an Int index, kept inside a range (never traps on NaN / huge values).
@inline(__always) func soundClampIndex(_ v: Double, _ lo: Int, _ hi: Int) -> Int {
    if !(v == v) { return lo }
    if v <= Double(lo) { return lo }
    if v >= Double(hi) { return hi }
    return Int(v)
}

enum SoundVoice {
    // shared/audio/bleep.json (web/src/gen/bleep.ts)
    static let bleepWindow = 0.10
    static let bleepSpeechGain = 1.0
    static let bleepMinLevel = 0.02
    static let bleepMaxLevel = 0.32
    static let bleepPad = 0.04

    static let fade = 0.008
    static let beepHz = 1000.0

    static let presets: [SoundVoicePreset] = [
        SoundVoicePreset(id: .none, label: "רגיל", pitch: 1, ringHz: 0, ringMix: 0),
        SoundVoicePreset(id: .deep, label: "נמוך", pitch: 0.72, ringHz: 0, ringMix: 0),
        SoundVoicePreset(id: .high, label: "גבוה", pitch: 1.45, ringHz: 0, ringMix: 0),
        SoundVoicePreset(id: .robot, label: "רובוט", pitch: 0.94, ringHz: 55, ringMix: 1),
        // Lower and buzzing: the hardest to recognize.
        SoundVoicePreset(id: .disguise, label: "מוסווה", pitch: 0.8, ringHz: 32, ringMix: 0.75),
        SoundVoicePreset(id: .mute, label: "ללא קול", pitch: 1, ringHz: 0, ringMix: 0),
    ]

    static func preset(_ fx: SoundVoiceFx) -> SoundVoicePreset {
        presets.first { $0.id == fx } ?? presets[0]
    }

    /// The beep's peak for speech of RMS `rms`: bleepSpeechGain times it, kept in [bleepMinLevel, bleepMaxLevel].
    static func bleepLevel(_ rms: Double) -> Double {
        let v = rms * bleepSpeechGain
        return v.isFinite ? min(bleepMaxLevel, max(bleepMinLevel, v)) : bleepMinLevel
    }

    /// The RMS of `x` over the span and bleepWindow either side (0 for no samples).
    static func speechRms(_ x: [Float], rate: Double, start: Double, end: Double) -> Double {
        let i0 = soundClampIndex(((start - bleepWindow) * rate).rounded(.down), 0, x.count)
        let i1 = soundClampIndex(((end + bleepWindow) * rate).rounded(.up), 0, x.count)
        if i1 <= i0 { return 0 }
        var e = 0.0
        for i in i0..<i1 {
            let v = Double(x[i])
            e += v * v
        }
        return (e / Double(i1 - i0)).squareRoot()
    }

    /// `x` stretched to `factor` times its length without changing its pitch (WSOLA).
    static func stretch(_ x: [Float], rate: Double, factor: Double, beat: SoundBeat? = nil) throws -> [Float] {
        let N = soundJSRound(rate * 0.04) & ~1
        let Hs = N / 2
        let Ha = Double(Hs) / factor
        let tol = soundJSRound(rate * 0.01)
        let outLen = Int((Double(x.count) * factor).rounded(.up))
        var out = [Float](repeating: 0, count: outLen + N)
        var win = [Float](repeating: 0, count: N)
        for i in 0..<N { win[i] = Float(0.5 - 0.5 * cos((2 * Double.pi * Double(i)) / Double(N))) }
        let n = x.count
        var prev = 0
        var k = 0
        try x.withUnsafeBufferPointer { xp in
            @inline(__always) func at(_ i: Int) -> Double {
                (i >= 0 && i < n) ? Double(xp[i]) : 0
            }
            // The correlation of the segment at `s` with the one at `target`, every `step`th sample.
            func corr(_ s: Int, _ target: Int, _ step: Int) -> Double {
                var c = 0.0
                var i = 0
                while i < N {
                    c += at(s + i) * at(target + i)
                    i += step
                }
                return c
            }
            while k * Hs < outLen {
                if let beat = beat, (k & 255) == 0 { try beat() }
                let nominal = soundJSRound(Double(k) * Ha)
                var best = nominal
                if k > 0 {
                    // The segment that best continues the previous one, searched coarsely then finely.
                    let target = prev + Hs
                    var bestC = -Double.infinity
                    var d = -tol
                    while d <= tol {
                        let c = corr(nominal + d, target, 4)
                        if c > bestC { bestC = c; best = nominal + d }
                        d += 4
                    }
                    let coarse = best
                    bestC = -Double.infinity
                    for d2 in -3...3 {
                        let c = corr(coarse + d2, target, 2)
                        if c > bestC { bestC = c; best = coarse + d2 }
                    }
                }
                prev = best
                let o = k * Hs
                for i in 0..<N {
                    out[o + i] = Float(Double(out[o + i]) + at(best + i) * Double(win[i]))
                }
                k += 1
            }
        }
        return Array(out[0..<outLen])
    }

    /// Higher or lower by `pitch`, same length.
    static func pitchShift(_ x: [Float], rate: Double, pitch: Double, beat: SoundBeat? = nil) throws -> [Float] {
        if abs(pitch - 1) < 1e-3 { return x }
        let s = try stretch(x, rate: rate, factor: pitch, beat: beat)
        var y = [Float](repeating: 0, count: x.count)
        for i in 0..<y.count {
            if let beat = beat, (i & 0x3ffff) == 0 { try beat() }
            let p = Double(i) * pitch
            let k = Int(p.rounded(.down))
            let a = k < s.count ? Double(s[k]) : 0
            let b = k + 1 < s.count ? Double(s[k + 1]) : 0
            y[i] = Float(a + (b - a) * (p - Double(k)))
        }
        return y
    }

    /// The voice change and the bleeps on mono audio `x` (a new array). `bleeps` are SOURCE-time spans.
    static func process(_ x: [Float], rate: Double, fx: SoundVoiceFx, bleeps: [TimeSpan], tone: Bool,
                        beat: SoundBeat? = nil) throws -> [Float] {
        let v = preset(fx)
        if fx == .mute { return [Float](repeating: 0, count: x.count) }
        var y: [Float]
        if v.pitch != 1 {
            y = try pitchShift(x, rate: rate, pitch: v.pitch, beat: beat)
        } else {
            y = x
        }
        if v.ringMix > 0 {
            let w = (2 * Double.pi * v.ringHz) / rate
            for i in 0..<y.count {
                y[i] = Float(Double(y[i]) * (1 - v.ringMix + v.ringMix * sin(w * Double(i))))
            }
        }
        let wb = (2 * Double.pi * beepHz) / rate
        let spans = bleeps.filter { $0.start.isFinite && $0.end.isFinite }
        // How loud each beep is: from the speech it replaces (the sound as it came, measured before any bleep is written).
        let levels: [Double] = tone ? spans.map { bleepLevel(speechRms(x, rate: rate, start: $0.start, end: $0.end)) } : []
        for k in 0..<spans.count {
            // The beep reaches bleepPad past the words (their times are rarely exact), never less than the word.
            let bs = spans[k].start - bleepPad
            let be = spans[k].end + bleepPad
            let i0 = soundClampIndex(((bs - fade) * rate).rounded(.down), 0, y.count)
            let i1 = soundClampIndex(((be + fade) * rate).rounded(.up), 0, y.count)
            if i1 <= i0 { continue }
            for i in i0..<i1 {
                let t = Double(i) / rate
                let d: Double = t < bs ? (bs - t) / fade : (t > be ? (t - be) / fade : 0)
                let g = min(1, max(0, d))
                let beep = tone ? (1 - g) * levels[k] * sin(wb * Double(i)) : 0
                y[i] = Float(Double(y[i]) * g + beep)
            }
        }
        return y
    }
}
