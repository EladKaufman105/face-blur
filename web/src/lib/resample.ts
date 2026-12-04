// Mono resampling to the recognizer's rate with a proper low-pass: a Kaiser-windowed sinc as a polyphase filter (one precomputed
// kernel per output phase), as the Android app's AudioDecoder.resample (windowed sinc), not the plain average of the samples in
// each step the web used before (a box filter: it lets everything between the new Nyquist and the old one fold back into the
// speech band as noise). The pass band ends at 0.875 of the new Nyquist (7 kHz of 8) and the stop band (about -60 dB) starts at 1.0
// (8 kHz). Streaming: the sound comes in chunks and nothing but the last few hundred samples is kept. Pure (no DOM), so
// tests/resample.cjs runs this file in Node as it is.

/** The stop band's depth, in dB (the Kaiser window's shape follows from it). */
const ATTEN = 60
/** The kaiser window's beta for [ATTEN] (Kaiser's formula for 21 to 50 dB, and for more). */
const BETA = ATTEN > 50 ? 0.1102 * (ATTEN - 8.7) : 0.5842 * Math.pow(ATTEN - 21, 0.4) + 0.07886 * (ATTEN - 21)
/** The transition band, as a fraction of the lower of the two rates: 1000 Hz at 16 kHz, from 7 to 8 kHz. */
const TRANS = 1 / 16
/** A rate pair with more phases than this (an odd pair like 44100 -> 16001) uses this many and the nearest. */
const MAX_PHASES = 1024

/** Modified Bessel function of order 0 (the series converges fast for the window's range). */
function i0(x: number): number {
  let sum = 1, term = 1
  for (let k = 1; k < 60; k++) { term *= (x / (2 * k)) * (x / (2 * k)); sum += term; if (term < 1e-12 * sum) break }
  return sum
}
const gcd = (a: number, b: number): number => (b ? gcd(b, a % b) : a)

export class Resampler {
  /** Input samples per output sample. */
  private readonly r: number
  /** Kernel half width in input samples, taps per output (2 * hw), phases, and the input step per output in phase units. */
  private readonly hw: number
  private readonly taps: number
  private readonly phases: number
  private readonly exact: boolean
  private readonly step: number
  /** The kernels, one row of [taps] a phase. */
  private readonly table: Float32Array
  /** Input samples not yet fully used (starting with hw zeros: the sound before its start), and the input index of the first of them. */
  private carry: Float32Array
  private carryStart: number
  /** The next output sample's index. */
  private k = 0
  private total = 0

  readonly inRate: number
  readonly outRate: number

  constructor(inRate: number, outRate: number) {
    // A rate that is NaN, infinite, zero or negative would make the kernel sizes NaN and the loops never end.
    if (!Number.isFinite(inRate) || !Number.isFinite(outRate) || inRate <= 0 || outRate <= 0) throw new RangeError(`bad sample rate: ${inRate} -> ${outRate}`)
    this.inRate = inRate
    this.outRate = outRate
    this.r = inRate / outRate
    const low = Math.min(inRate, outRate)
    // The cutoff, in cycles per input sample, and the kernel's half width for the transition band at this input rate (Kaiser's estimate of the length).
    const fc = (0.5 * low * (1 - TRANS)) / inRate
    const delta = (TRANS * low) / inRate
    this.hw = Math.max(4, Math.ceil((ATTEN - 7.95) / (14.36 * delta) / 2))
    this.taps = 2 * this.hw
    const g = gcd(inRate, outRate)
    this.exact = outRate / g <= MAX_PHASES
    this.phases = this.exact ? outRate / g : MAX_PHASES
    this.step = inRate / g
    this.table = new Float32Array(this.phases * this.taps)
    for (let ph = 0; ph < this.phases; ph++) {
      const frac = ph / this.phases
      let sum = 0
      const row = ph * this.taps
      for (let j = 0; j < this.taps; j++) {
        // Tap j is the input sample at i0 - hw + 1 + j; its distance from the output's position i0 + frac.
        const t = j - this.hw + 1 - frac
        const x = 2 * Math.PI * fc * t
        const u = t / this.hw
        const w = Math.abs(u) >= 1 ? 0 : i0(BETA * Math.sqrt(1 - u * u)) / i0(BETA)
        const v = 2 * fc * (Math.abs(x) < 1e-9 ? 1 : Math.sin(x) / x) * w
        this.table[row + j] = v
        sum += v
      }
      // Unit gain at DC for every phase.
      if (sum > 0) for (let j = 0; j < this.taps; j++) this.table[row + j] /= sum
    }
    this.carry = new Float32Array(this.hw)
    this.carryStart = -this.hw
  }

  /** The outputs for what has come in so far plus [chunk]. */
  push(chunk: Float32Array): Float32Array {
    if (this.inRate === this.outRate) return chunk
    this.total += chunk.length
    const buf = new Float32Array(this.carry.length + chunk.length)
    buf.set(this.carry); buf.set(chunk, this.carry.length)
    return this.run(buf, false)
  }

  /** The tail (the sound's end padded with silence). */
  end(): Float32Array {
    if (this.inRate === this.outRate) return new Float32Array(0)
    const buf = new Float32Array(this.carry.length + this.hw + 1)
    buf.set(this.carry)
    return this.run(buf, true)
  }

  private run(buf: Float32Array, last: boolean): Float32Array {
    const { r, hw, taps, table, phases, exact, step } = this
    const first = this.carryStart
    const avail = first + buf.length
    const est = Math.ceil((avail - first) / r) + 4
    let out = new Float32Array(est)
    let n = 0
    let k = this.k
    for (;;) {
      let i0 = 0, ph = 0
      if (exact) {
        const num = k * step
        i0 = Math.floor(num / phases)
        ph = num - i0 * phases
      } else {
        const p = k * r
        i0 = Math.floor(p)
        ph = Math.round((p - i0) * phases)
        if (ph >= phases) { ph = 0; i0++ }
      }
      // The outputs that exist: at the end up to the sound's last sample, else those whose whole kernel is here.
      if (last ? i0 > this.total - 1 : i0 + hw >= avail) break
      if (n >= out.length) { const bigger = new Float32Array(out.length * 2); bigger.set(out); out = bigger }
      const base = ph * taps
      const from = i0 - hw + 1 - first
      let acc = 0
      for (let j = 0; j < taps; j++) acc += buf[from + j] * table[base + j]
      out[n++] = acc
      k++
    }
    this.k = k
    // Keep the input the next output still needs.
    const keepFrom = Math.max(first, Math.floor((exact ? Math.floor((k * step) / phases) : Math.floor(k * r))) - hw + 1)
    this.carry = buf.slice(keepFrom - first)
    this.carryStart = keepFrom
    return out.slice(0, n)
  }
}

/** All of [x] at [inRate] as one array at [outRate] (for tests and short sounds). */
export function resample(x: Float32Array, inRate: number, outRate: number): Float32Array {
  const rs = new Resampler(inRate, outRate)
  const a = rs.push(x), b = rs.end()
  const out = new Float32Array(a.length + b.length)
  out.set(a); out.set(b, a.length)
  return out
}
