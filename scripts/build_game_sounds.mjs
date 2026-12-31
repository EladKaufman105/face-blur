// The app's copies of the hidden game's sounds, recorded from the web's synthesiser (web/src/ui/egg/sounds.ts) into
// app/src/main/assets/game/*.ogg, all at the synth's own loudness (no normalising: the brush stays quiet).
// Run from the repository root after `cd web && npm ci`: node scripts/build_game_sounds.mjs   (needs ffmpeg with libvorbis,
// and Playwright's Chromium, or CHROMIUM=/path/to/chrome)
import { execFileSync } from 'node:child_process'
import { mkdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { createRequire, stripTypeScriptTypes } from 'node:module'
import { tmpdir } from 'node:os'
import { join } from 'node:path'

const { chromium } = createRequire(new URL('../web/package.json', import.meta.url))('playwright')
const source = stripTypeScriptTypes(readFileSync(new URL('../web/src/ui/egg/sounds.ts', import.meta.url), 'utf8')).replace(/^export /gm, '')
const out = new URL('../app/src/main/assets/game/', import.meta.url).pathname
const RATE = 44100

/** name: [seconds, the call on the synth] */
const SOUNDS = {
  ...Object.fromEntries([0, 1, 2, 3, 4, 5, 6, 7].map((n) => [`note_${n}`, [0.37, `note(${n})`]])),
  ...Object.fromEntries([0, 1, 2, 3].map((n) => [`brush_${n}`, [0.21, 'brush()']])),
  ...Object.fromEntries([0, 1, 2, 3].map((n) => [`crumble_${n}`, [0.22, 'crumble()']])),
  ...Object.fromEntries([3, 4, 5, 6, 7, 8].map((n) => [`combo_${n}`, [0.9, `combo(${n})`]])),
  miss: [0.16, 'miss()'], dog: [0.3, 'dog()'], cat: [0.5, 'cat()'], magic: [0.72, 'magic()'], end: [0.9, 'end()'],
}

const browser = await chromium.launch(process.env.CHROMIUM ? { executablePath: process.env.CHROMIUM } : {})
const page = await browser.newPage()
mkdirSync(out, { recursive: true })
let seed = 1
for (const [name, [seconds, call]] of Object.entries(SOUNDS)) {
  const samples = await page.evaluate(async ([source, seconds, call, rate, seed]) => {
    const ac = new OfflineAudioContext(1, Math.ceil(seconds * rate), rate)
    let a = seed >>> 0
    const rand = () => {
      a = (a + 0x6d2b79f5) >>> 0
      let t = Math.imul(a ^ (a >>> 15), 1 | a)
      t ^= t + Math.imul(t ^ (t >>> 7), 61 | t)
      return ((t ^ (t >>> 14)) >>> 0) / 4294967296
    }
    new Function('ac', 'rand', `${source}\nvoice(ac, rand).${call}`)(ac, rand)
    return Array.from((await ac.startRendering()).getChannelData(0))
  }, [source, seconds, call, RATE, seed++])
  const raw = join(tmpdir(), `egg-${process.pid}.f32`)
  writeFileSync(raw, Buffer.from(Float32Array.from(samples).buffer))
  execFileSync('ffmpeg', ['-y', '-loglevel', 'error', '-f', 'f32le', '-ar', String(RATE), '-ac', '1', '-i', raw, '-c:a', 'libvorbis', '-q:a', '3', '-map_metadata', '-1', '-fflags', '+bitexact', '-flags:a', '+bitexact', `${out}${name}.ogg`])
  rmSync(raw)
  console.log(name, Math.max(...samples.map(Math.abs)).toFixed(3))
}
await browser.close()
