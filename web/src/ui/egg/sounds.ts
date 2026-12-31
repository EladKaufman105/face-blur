// The game's sounds, synthesised (no beeps: a brush stroke, pixels crumbling and a soft wooden note that climbs with the streak).
// The app plays recordings of these (scripts/build_game_sounds.mjs renders them from this file): after a change here, run it.

/** The wooden note's climb. */
export const STEP = [392, 440, 523.25, 587.33, 659.25, 783.99, 880, 1046.5]

export function voice(ac: BaseAudioContext, rand: () => number = Math.random) {
  const rnd = (a: number, b: number) => a + rand() * (b - a)
  const tone = (f: number, t: number, type: OscillatorType = 'sine', v = 0.16, to = f, at = 0) => {
    const n = ac.currentTime + at, o = ac.createOscillator(), a = ac.createGain()
    o.type = type
    o.frequency.setValueAtTime(f, n)
    o.frequency.exponentialRampToValueAtTime(to, n + t)
    a.gain.setValueAtTime(0, n)
    a.gain.linearRampToValueAtTime(v, n + 0.006)
    a.gain.setValueAtTime(v, n + t * 0.7)
    a.gain.linearRampToValueAtTime(0, n + t)
    o.connect(a).connect(ac.destination)
    o.start(n)
    o.stop(n + t + 0.02)
  }
  const noise = (t: number, v: number, at = 0, hp = 1800) => {
    const n = ac.currentTime + at, b = ac.createBuffer(1, ac.sampleRate * t, ac.sampleRate), d = b.getChannelData(0)
    for (let i = 0; i < d.length; i++) d[i] = (rand() * 2 - 1) * (1 - i / d.length) ** 2
    const s = ac.createBufferSource(), f = ac.createBiquadFilter(), a = ac.createGain()
    f.type = 'highpass'
    f.frequency.value = hp
    a.gain.value = v
    s.buffer = b
    s.connect(f).connect(a).connect(ac.destination)
    s.start(n)
  }
  const wood = (f: number, at = 0, v = 0.2) => {
    const n = ac.currentTime + at
    for (const [m, g0, d] of [[1, v, 0.34], [3.93, v * 0.32, 0.09], [9.2, v * 0.1, 0.035]]) {
      const o = ac.createOscillator(), a = ac.createGain()
      o.type = 'sine'
      o.frequency.value = f * m * rnd(0.997, 1.003)
      a.gain.setValueAtTime(0, n)
      a.gain.linearRampToValueAtTime(g0, n + 0.003)
      a.gain.exponentialRampToValueAtTime(0.0004, n + d)
      o.connect(a).connect(ac.destination)
      o.start(n)
      o.stop(n + d + 0.02)
    }
  }
  const hiss = (t: number, v: number, f0: number, f1: number, f2: number, q = 1.1, at = 0) => {
    const n = ac.currentTime + at, b = ac.createBuffer(1, Math.ceil(ac.sampleRate * t), ac.sampleRate), d = b.getChannelData(0)
    for (let i = 0; i < d.length; i++) d[i] = rand() * 2 - 1
    const s = ac.createBufferSource(), f = ac.createBiquadFilter(), a = ac.createGain()
    f.type = 'bandpass'
    f.Q.value = q
    f.frequency.setValueAtTime(f0, n)
    f.frequency.exponentialRampToValueAtTime(f1, n + t * 0.45)
    f.frequency.exponentialRampToValueAtTime(f2, n + t)
    a.gain.setValueAtTime(0, n)
    a.gain.linearRampToValueAtTime(v, n + t * 0.35)
    a.gain.linearRampToValueAtTime(0, n + t)
    s.buffer = b
    s.connect(f).connect(a).connect(ac.destination)
    s.start(n)
  }
  return {
    /** The finger's stroke: quiet on purpose. */
    brush() { const k = rnd(0.85, 1.2); hiss(0.2, 0.085, 480 * k, 2000 * k, 760 * k, 0.8) },
    /** The version row's taps: the note alone. */
    note(n: number) { wood(STEP[Math.min(n, 7)]) },
    /** A face blurred: a thump and pixels crumbling (the note is [note]). */
    crumble() {
      tone(170, 0.07, 'sine', 0.26, 70)
      for (let i = 0; i < 5; i++) hiss(0.03, 0.22 - i * 0.03, rnd(900, 2600), rnd(700, 1500), 500, 4, 0.02 + i * rnd(0.022, 0.034))
    },
    miss() { noise(0.05, 0.5); noise(0.09, 0.4, 0.09) },
    dog() { for (const at of [0, 0.17]) { hiss(0.1, 0.3, 500, 900, 300, 1.5, at); tone(at ? 300 : 340, 0.1, 'triangle', 0.24, 150, at) } },
    cat() { tone(520, 0.13, 'triangle', 0.14, 860); tone(860, 0.34, 'triangle', 0.14, 400, 0.13) },
    combo(n: number) { for (let i = 0; i < Math.min(n, 8); i++) wood(STEP[i] * 2, i * 0.065, 0.13); hiss(0.5, 0.1, 1500, 6000, 3000, 0.7) },
    magic() { hiss(0.6, 0.3, 300, 4500, 900, 0.8); for (let i = 0; i < 8; i++) wood(STEP[i], i * 0.045, 0.13) },
    end() { [587.33, 523.25, 440, 293.66].forEach((f, i) => wood(f, i * 0.17, 0.22)) },
  }
}
