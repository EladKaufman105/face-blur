// Mono resampling to the recognizer's rate with a proper low-pass: the literal port of web/src/lib/resample.ts, a
// Kaiser-windowed sinc as a polyphase filter (one precomputed kernel per output phase). The pass band ends at 0.875 of
// the new Nyquist (7 kHz of 8) and the stop band (about -60 dB) starts at 1.0. Streaming: the sound comes in chunks and
// nothing but the last few hundred samples is kept. The same filter as the web and Android, so the recognizer hears the
// same sound on every platform (AVAudioConverter's resampler would not be sample-identical).
import Foundation

final class SubsResampler {
    private static let atten = 60.0
    private static let beta: Double = atten > 50 ? 0.1102 * (atten - 8.7) : 0.5842 * pow(atten - 21, 0.4) + 0.07886 * (atten - 21)
    private static let trans = 1.0 / 16
    private static let maxPhases = 1024

    let inRate: Int
    let outRate: Int
    private let r: Double
    private let hw: Int
    private let taps: Int
    private let phases: Int
    private let exact: Bool
    private let step: Int
    private var table: [Float]
    private var carry: [Float]
    private var carryStart: Int
    private var k = 0
    private var total = 0

    /// Modified Bessel function of order 0.
    private static func besselI0(_ x: Double) -> Double {
        var sum = 1.0, term = 1.0
        for k in 1..<60 {
            let h = x / (2 * Double(k))
            term *= h * h
            sum += term
            if term < 1e-12 * sum { break }
        }
        return sum
    }

    private static func gcd(_ a: Int, _ b: Int) -> Int { b == 0 ? a : gcd(b, a % b) }

    init?(inRate: Int, outRate: Int) {
        if inRate <= 0 || outRate <= 0 { return nil }
        let rr = Double(inRate) / Double(outRate)
        let low = Double(min(inRate, outRate))
        let fc = (0.5 * low * (1 - SubsResampler.trans)) / Double(inRate)
        let delta = (SubsResampler.trans * low) / Double(inRate)
        let hwL = max(4, Int(((SubsResampler.atten - 7.95) / (14.36 * delta) / 2).rounded(.up)))
        let tapsL = 2 * hwL
        let g = SubsResampler.gcd(inRate, outRate)
        let exactL = outRate / g <= SubsResampler.maxPhases
        let phasesL = exactL ? outRate / g : SubsResampler.maxPhases
        var t = [Float](repeating: 0, count: phasesL * tapsL)
        let b0 = SubsResampler.besselI0(SubsResampler.beta)
        for ph in 0..<phasesL {
            let frac = Double(ph) / Double(phasesL)
            var sum = 0.0
            let row = ph * tapsL
            for j in 0..<tapsL {
                let tt = Double(j - hwL + 1) - frac
                let x = 2 * Double.pi * fc * tt
                let u = tt / Double(hwL)
                let w = abs(u) >= 1 ? 0 : SubsResampler.besselI0(SubsResampler.beta * (1 - u * u).squareRoot()) / b0
                let v = 2 * fc * (abs(x) < 1e-9 ? 1 : sin(x) / x) * w
                t[row + j] = Float(v)
                sum += v
            }
            if sum > 0 { for j in 0..<tapsL { t[row + j] = Float(Double(t[row + j]) / sum) } }
        }
        self.inRate = inRate
        self.outRate = outRate
        self.r = rr
        self.hw = hwL
        self.taps = tapsL
        self.exact = exactL
        self.phases = phasesL
        self.step = inRate / g
        self.table = t
        self.carry = [Float](repeating: 0, count: hwL)
        self.carryStart = -hwL
    }

    /// The outputs for what has come in so far plus `chunk`.
    func push(_ chunk: [Float]) -> [Float] {
        if inRate == outRate { return chunk }
        total += chunk.count
        return run(carry + chunk, last: false)
    }

    /// The tail (the sound's end padded with silence).
    func end() -> [Float] {
        if inRate == outRate { return [] }
        return run(carry + [Float](repeating: 0, count: hw + 1), last: true)
    }

    private func run(_ buf: [Float], last: Bool) -> [Float] {
        let first = carryStart
        let avail = first + buf.count
        var out: [Float] = []
        out.reserveCapacity(Int((Double(avail - first) / r).rounded(.up)) + 4)
        var kk = k
        buf.withUnsafeBufferPointer { b in
            table.withUnsafeBufferPointer { tb in
                while true {
                    var i0 = 0, ph = 0
                    if exact {
                        let num = kk * step
                        i0 = num / phases
                        ph = num - i0 * phases
                    } else {
                        let p = Double(kk) * r
                        i0 = Int(p.rounded(.down))
                        ph = Int(((p - Double(i0)) * Double(phases)).rounded())
                        if ph >= phases { ph = 0; i0 += 1 }
                    }
                    if last ? i0 > total - 1 : i0 + hw >= avail { break }
                    let base = ph * taps
                    let from = i0 - hw + 1 - first
                    var acc = 0.0
                    for j in 0..<taps { acc += Double(b[from + j]) * Double(tb[base + j]) }
                    out.append(Float(acc))
                    kk += 1
                }
            }
        }
        k = kk
        let pos = exact ? (kk * step) / phases : Int((Double(kk) * r).rounded(.down))
        let keepFrom = max(first, pos - hw + 1)
        carry = Array(buf[(keepFrom - first)...])
        carryStart = keepFrom
        return out
    }

    /// All of `x` at `inRate` as one array at `outRate` (for tests and short sounds).
    static func resample(_ x: [Float], inRate: Int, outRate: Int) -> [Float] {
        guard let rs = SubsResampler(inRate: inRate, outRate: outRate) else { return [] }
        return rs.push(x) + rs.end()
    }
}
