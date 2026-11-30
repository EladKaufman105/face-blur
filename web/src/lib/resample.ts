// Mono resampling to the recognizer's rate with a proper low-pass: a Hann-windowed sinc, as the Android app's
// AudioDecoder.resample (windowed sinc), not the plain average of the samples in each step the web used before
// (a box filter: it lets everything between the new Nyquist and the old one fold back into the speech band as
// noise). Streaming: the sound comes in chunks and nothing but the last few dozen samples is kept. Pure (no DOM),
// so tests/resample.cjs runs this file in Node as it is.

/** Zero crossings of the kernel on each side, in output samples. 8 puts the stop band at about -60 dB, 16 times the cost of nothing at all next to the model. */
const ZEROS = 8
/** The kernel's table: this many steps per input sample (the nearest is used: a phase error of 1/1024 of a sample, far under the noise of 16-bit sound). */
const STEPS = 512
/** The pass band ends at this fraction of the new Nyquist (the transition band sits between it and Nyquist). */
const PASS = 0.94

export class Resampler {
  private readonly r: number
  /** Kernel half width in input samples. */
  private readonly hw: number
  private readonly table: Float32Array
  /** Input samples not yet fully used, and the input index of the first of them. */
  private carry = new Float32Array(0)
  private carryStart = 0
  /** The next output sample's index. */
  private k = 0
  private total = 0

  readonly inRate: number
  readonly outRate: number

  constructor(inRate: number, outRate: number) {
    this.inRate = inRate
    this.outRate = outRate
    this.r = inRate / outRate
    // The cutoff, in cycles per input sample: under the new Nyquist when going down, under the old one when going up.
    const fc = 0.5 * Math.min(1, 1 / this.r) * PASS
    this.hw = Math.ceil(ZEROS * Math.max(1, this.r))
    const n = this.hw * STEPS
    this.table = new Float32Array(2 * n + 1)
    let sum = 0
    for (let i = -n; i <= n; i++) {
      const t = i / STEPS
      const x = 2 * Math.PI * fc * t
      const sinc = t === 0 ? 1 : Math.sin(x) / x
      const hann = 0.5 + 0.5 * Math.cos((Math.PI * t) / this.hw)
      this.table[i + n] = 2 * fc * sinc * hann
    }
    // Unit gain at DC: the kernel's samples at any phase sum to one (checked at phase 0, the same for all).
    for (let i = -this.hw; i <= this.hw; i++) sum += this.table[i * STEPS + n]
    if (sum > 0) for (let i = 0; i < this.table.length; i++) this.table[i] /= sum
  }

  /** The outputs for what has come in so far plus [chunk]. */
  push(chunk: Float32Array): Float32Array {
    if (this.inRate === this.outRate) return chunk
    this.total += chunk.length
    const buf = new Float32Array(this.carry.length + chunk.length)
    buf.set(this.carry); buf.set(chunk, this.carry.length)
    const out = this.run(buf, false)
    return out
  }

  /** The tail (the sound's end padded with silence). */
  end(): Float32Array {
    if (this.inRate === this.outRate) return new Float32Array(0)
    const pad = new Float32Array(this.hw + 1)
    const buf = new Float32Array(this.carry.length + pad.length)
    buf.set(this.carry)
    return this.run(buf, true)
  }

  private run(buf: Float32Array, last: boolean): Float32Array {
    const { r, hw, table } = this
    const n = hw * STEPS
    const first = this.carryStart
    const avail = first + buf.length
    // The outputs that exist: at the end up to the sound's last sample, else those whose whole kernel is here.
    const outs: number[] = []
    let k = this.k
    for (;;) {
      const p = k * r
      const i0 = Math.floor(p)
      if (last ? p > this.total - 1 : i0 + hw >= avail) break
      // The kernel's centre is at p: tap j at input i0 + j - hw + 1 .. i0 + hw.
      let acc = 0
      for (let i = i0 - hw + 1; i <= i0 + hw; i++) {
        const j = i - first
        if (j < 0 || j >= buf.length) continue
        const t = i - p
        acc += buf[j] * table[Math.round(t * STEPS) + n]
      }
      outs.push(acc)
      k++
    }
    this.k = k
    // Keep the input the next output still needs.
    const keepFrom = Math.max(first, Math.floor(k * r) - hw + 1)
    this.carry = buf.slice(keepFrom - first)
    this.carryStart = keepFrom
    return Float32Array.from(outs)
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
