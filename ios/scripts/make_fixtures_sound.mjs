// Writes the Sound group's iOS test fixture from the web's TypeScript (the reference):
//   ios/ONITTests/Fixtures/sound_cases.json
//     voice.ts     processVoice for every preset (with bleeps, tone and silence), bleepLevel, speechRms, the constants
//     cleanup.ts   cleanup() with each noise level, enhance, loudness and all of them; measureLoudness; fft
//     sfx.ts       mixInto (the part that mixes effects into the sound)
// The inputs are integer samples (exact in JSON); the outputs are every 4th sample (the tests compare those and the
// energy) to keep the file small.
//
// (cleanup.ts uses TypeScript parameter properties, so the flag is transform-types, not strip-types.)
// Run from the repo root:  node --experimental-transform-types --no-warnings ios/scripts/make_fixtures_sound.mjs
// Rerun after changing web/src/lib/voice.ts, cleanup.ts, sfx.ts or web/src/gen/bleep.ts.
import { readFileSync, writeFileSync, mkdirSync, mkdtempSync } from 'node:fs'
import os from 'node:os'
import * as mod from 'node:module'
import { fileURLToPath, pathToFileURL } from 'node:url'
import path from 'node:path'

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../..')
const out = path.join(root, 'ios/ONITTests/Fixtures')
mkdirSync(out, { recursive: true })
if (mod.registerHooks) mod.registerHooks({ resolve(s, c, next) { try { return next(s, c) } catch (e) { if (s.startsWith('.') && !/\.[a-z]+$/.test(s)) return next(s + '.ts', c); throw e } } })
const lib = (f) => import(pathToFileURL(path.join(root, 'web/src/lib', f)).href)
const V = await lib('voice.ts')
const C = await lib('cleanup.ts')
const B = await import(pathToFileURL(path.join(root, 'web/src/gen/bleep.ts')).href)

// mixInto is in sfx.ts, which needs the browser (IndexedDB, AudioContext): take just that function.
const sfxSrc = readFileSync(path.join(root, 'web/src/lib/sfx.ts'), 'utf8')
const from = sfxSrc.indexOf('export function mixInto')
const to = sfxSrc.indexOf('/** Mono samples as something')
if (from < 0 || to < 0) throw new Error('mixInto not found in sfx.ts')
const tmp = mkdtempSync(path.join(os.tmpdir(), 'onit-sound-'))
const tmpFile = path.join(tmp, 'mix.ts')
writeFileSync(tmpFile, 'interface SfxSamples { at: number; gain: number; rate: number; data: Float32Array }\n' + sfxSrc.slice(from, to))
const M = await import(pathToFileURL(tmpFile).href)

const RATE = 8000
let seed = 12345
const rnd = () => { seed = (Math.imul(seed, 1103515245) + 12345) >>> 0; return seed / 4294967296 - 0.5 }
// A voice-like signal: three tones and a little noise, as 16-bit integers.
const ints = (n, amp) => Array.from({ length: n }, (_, i) => {
  const t = i / RATE
  const v = amp * (0.6 * Math.sin(2 * Math.PI * 220 * t) + 0.3 * Math.sin(2 * Math.PI * 531 * t + 1) + 0.15 * Math.sin(2 * Math.PI * 1370 * t)) + 1600 * rnd()
  return Math.round(v)
})
const toF32 = (a) => Float32Array.from(a, (v) => v / 32768)
const sub = (a) => Array.from(a).filter((_, i) => i % 4 === 0).map((v) => Math.round(v * 1e4) / 1e4)
const energy = (a) => { let e = 0; for (const v of a) e += v * v; return Math.round(e * 1e4) / 1e4 }

const x1i = ints(4000, 14000)
const x2i = ints(4800, 9000).map((v, i) => (i > 1500 && i < 2300 ? Math.round(v * 0.1) : v))
const x1 = toF32(x1i), x2 = toF32(x2i)

const bleeps = [{ start: 0.10, end: 0.16 }, { start: 0.30, end: 0.34 }]
const voice = []
for (const fx of ['none', 'deep', 'high', 'robot', 'disguise', 'mute']) {
  for (const tone of fx === 'none' ? [true, false] : [true]) {
    const y = V.processVoice(x1, RATE, fx, bleeps, tone)
    voice.push({ fx, tone, n: y.length, energy: energy(y), out: sub(y) })
  }
}
const levels = [0, 0.001, 0.05, 0.2, 0.5, 2, NaN].map((r) => ({ rms: Number.isNaN(r) ? null : r, level: V.bleepLevel(r) }))
const rms = bleeps.map((b) => ({ start: b.start, end: b.end, rms: V.speechRms(x1, RATE, b) }))

const cleanups = []
const cases = [
  { denoise: 1, enhance: false, loud: false }, { denoise: 2, enhance: false, loud: false }, { denoise: 3, enhance: false, loud: false },
  { denoise: 0, enhance: true, loud: false }, { denoise: 0, enhance: false, loud: true }, { denoise: 2, enhance: true, loud: true },
]
for (const c of cases) {
  const r = C.cleanup(x2, RATE, c)
  cleanups.push({ ...c, n: r.data.length, lufs: r.lufs, gainDb: r.gainDb, energy: energy(r.data), out: sub(r.data) })
}
const loud = Array.from({ length: 9600 }, (_, i) => 0.2 * Math.sin((2 * Math.PI * 300 * i) / RATE) * (i % 3200 < 2400 ? 1 : 0.2))
const loudness = { lufs: C.measureLoudness(Float32Array.from(loud), RATE, 1), lufs2: C.measureLoudness(Float32Array.from(loud), RATE, 2), shortIsNull: C.measureLoudness(new Float32Array(100), RATE, 1) === null }

const fre = Float32Array.from({ length: 16 }, () => rnd()), fim = Float32Array.from({ length: 16 }, () => rnd())
const re0 = Array.from(fre), im0 = Array.from(fim)
C.fft(fre, fim, false)
const fwd = { re: Array.from(fre), im: Array.from(fim) }
C.fft(fre, fim, true)
const fft = { re0, im0, fwd, back: { re: Array.from(fre), im: Array.from(fim) } }

const sfxA = Float32Array.from({ length: 1600 }, (_, i) => 0.9 * Math.sin((2 * Math.PI * 440 * i) / 4000))
const sfxB = Float32Array.from({ length: 2400 }, (_, i) => 0.7 * Math.sin((2 * Math.PI * 880 * i) / 8000))
const planes = [toF32(x1i.slice(0, 3200)), toF32(x1i.slice(0, 3200).map((v) => Math.round(v / 2)))]
const sounds = [{ at: 0.1, gain: 1.5, rate: 4000, data: sfxA }, { at: 0.25, gain: 0.7, rate: 8000, data: sfxB }]
M.mixInto(planes, RATE, 0, sounds)
const mix = {
  n: 3200,
  sounds: sounds.map((s) => ({ at: s.at, gain: s.gain, rate: s.rate, length: s.data.length })),
  sfxA: Array.from(sfxA, (v) => Math.round(v * 1e6) / 1e6), sfxB: Array.from(sfxB, (v) => Math.round(v * 1e6) / 1e6),
  planesIn: [x1i.slice(0, 3200), x1i.slice(0, 3200).map((v) => Math.round(v / 2))],
  out: planes.map((p) => sub(p)),
}

const consts = {
  window: B.BLEEP_WINDOW_S, gain: B.BLEEP_SPEECH_GAIN, min: B.BLEEP_MIN_LEVEL, max: B.BLEEP_MAX_LEVEL, pad: B.BLEEP_PAD_S,
  presets: V.VOICES.map((v) => ({ id: v.id, pitch: v.pitch, ringHz: v.ringHz, ringMix: v.ringMix })),
  target: C.TARGET_LUFS,
}

writeFileSync(path.join(out, 'sound_cases.json'), JSON.stringify({ rate: RATE, x1: x1i, x2: x2i, bleeps, voice, levels, rms, cleanups, loud: Array.from(loud, (v) => Math.round(v * 1e6) / 1e6), loudness, fft, mix, consts }))
console.log('sound_cases.json written')
