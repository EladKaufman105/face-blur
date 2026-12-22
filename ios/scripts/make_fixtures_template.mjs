// Writes the Templates group's iOS test fixture from the web's TypeScript (the reference):
//   ios/ONITTests/Fixtures/template_cases.json
//     template.ts   templateToJson of every built-in and of a blank one; templateFromJson -> templateToJson of crafted
//                   inputs (old keys, out-of-range values, unknown names); applyTemplate over two named bases;
//                   templateOf (Save as template); colorToInt / intToColor.
// The "bases" are built the same way in ios/ONITTests/TemplateTests.swift (neutral, custom).
// Run from the repo root:  node --experimental-strip-types --no-warnings ios/scripts/make_fixtures_template.mjs
// Rerun after changing web/src/lib/template.ts, background.ts, watermark.ts or substyle.ts.
import { writeFileSync, mkdirSync } from 'node:fs'
import * as mod from 'node:module'
import { fileURLToPath, pathToFileURL } from 'node:url'
import path from 'node:path'

globalThis.__CHANNEL__ = 'release'
const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../..')
const out = path.join(root, 'ios/ONITTests/Fixtures')
mkdirSync(out, { recursive: true })
if (mod.registerHooks) mod.registerHooks({ resolve(s, c, next) { try { return next(s, c) } catch (e) { if (s.startsWith('.') && !/\.[a-z]+$/.test(s)) return next(s + '.ts', c); throw e } } })
const lib = (f) => import(pathToFileURL(path.join(root, 'web/src/lib', f)).href)
const T = await lib('template.ts')
const S = await lib('substyle.ts')
const W = await lib('watermark.ts')
const B = await lib('background.ts')

const ALL = T.CATEGORIES
const tj = (t) => T.templateToJson(t)

// ---- settings, in the shape of TemplateSettings.json() (Swift)
const settingsJson = (s) => {
  const t = tj(T.templateOf(s, 'x', 'x', new Set(ALL)))
  return {
    blurOff: s.blurOff, look: { mode: s.look.mode, strength: s.look.strength, padding: s.look.padding },
    sensitive: s.sensitive, fast: s.fast, selfie: s.selfie, sensitivity: s.sensitivity,
    createSubs: s.createSubs, language: s.language, translate: s.translate, subStyle: t.subs.style, show: s.subStyle.show ?? '',
    split: { words: s.split.words, chars: s.split.chars }, burn: s.burn, saveSrt: s.saveSrt,
    voice: s.voice, denoise: s.denoise, enhance: s.enhance, loud: s.loud,
    cutSilences: s.cutSilences, minPauseMs: s.minPauseMs, cutFillers: s.cutFillers,
    background: { fill: s.background.fill, key: s.background.key, color: s.background.color, tolerance: s.background.tolerance, image: s.background.image ?? null },
    stabilize: s.stabilize, aspect: s.aspect, shortSide: s.shortSide, fps: s.fps, quality: s.quality, codec: s.codec, watermark: t.export.watermark,
  }
}

const neutral = {
  blurOff: false, look: { mode: 'blur', strength: 0.6, padding: 1.6 }, sensitive: false, fast: false, selfie: false, sensitivity: 0,
  createSubs: false, language: 'hebrew', translate: false, subStyle: { ...S.DEFAULT_SUB_STYLE, show: 'src' }, split: { words: 0, chars: 0 },
  burn: 'ORIGINAL', saveSrt: true, voice: 'none', denoise: 0, enhance: false, loud: false,
  cutSilences: false, minPauseMs: 800, cutFillers: false, background: B.NO_BACKGROUND, stabilize: 0,
  aspect: 'original', shortSide: 0, fps: 0, quality: 'original', codec: 'same', watermark: W.NO_WATERMARK,
}
const custom = {
  ...neutral, blurOff: true, look: { mode: 'pixelate', strength: 0.9, padding: 2 }, fast: true, sensitivity: 0.4,
  createSubs: true, language: 'english', translate: true, split: { words: 4, chars: 20 }, burn: 'BOTH', saveSrt: false,
  voice: 'robot', denoise: 2, enhance: true, loud: true, cutSilences: true, minPauseMs: 1200, cutFillers: true,
  background: { key: 'person', fill: 'color', color: '#00b140', tolerance: 0.3, image: null }, stabilize: 2,
  aspect: '9:16', shortSide: 1080, fps: 30, quality: 'high', codec: 'hevc',
  watermark: { ...W.NO_WATERMARK, text: 'ONIT', position: 'tr', size: 1.5, opacity: 0.5, color: '#ff0000', look: 'box', font: 'heebo', weight: 700 },
}
const bases = { neutral, custom }

// ---- crafted inputs for templateFromJson
const crafted = [
  { v: 1, id: 'a', name: 'only blur', group: 'USER', blur: { none: false, mode: 'PIXELATE', strength: 0.7, padding: 1.8 } },
  { v: 1, id: 'b', name: 'none', group: 'USER', blur: { none: true } },
  { v: 1, id: 'c', name: 'sens', group: 'USER', blur: { sensitivity: 0.42, fast: true } },
  { v: 1, id: 'c2', name: 'sens exact', group: 'USER', blur: { sensitivity: 0.4, selfie: true } },
  { v: 1, id: 'c3', name: 'sens high', group: 'USER', blur: { sensitivity: 1.5, sensitive: true } },
  { v: 1, id: 'd', name: 'cover', group: 'USER', blur: { mode: 'COVER' } },
  { v: 1, id: 'e', name: 'unknown mode', group: 'USER', blur: { mode: 'WAVY' } },
  { v: 1, id: 'f', name: 'voice', group: 'USER', voice: { voice: 'ROBOT', tone: true, mask: true, denoiseLevel: 2, enhance: true, loud: true, gainDb: 0 } },
  { v: 1, id: 'g', name: 'voice high denoise', group: 'USER', voice: { voice: 'DEEP', denoiseLevel: 9 } },
  { v: 1, id: 'h', name: 'cuts', group: 'USER', cuts: { silences: true, minPauseMs: 1500, fillers: true } },
  { v: 1, id: 'i', name: 'stab', group: 'USER', stabilize: 5 },
  { v: 1, id: 'i2', name: 'stab neg', group: 'USER', stabilize: -2 },
  { v: 1, id: 'j', name: 'export', group: 'USER', export: { aspect: 'VERTICAL', shortSide: 1080, fps: 30, quality: 'SAVER', codec: 'HEVC' } },
  { v: 1, id: 'k', name: 'export bad', group: 'USER', export: { aspect: 'WIDE', quality: 'BEST', codec: 'VP9' } },
  { v: 1, id: 'l', name: 'bg', group: 'USER', background: { fill: 'COLOR', key: 'GREEN', color: -16711872, image: '', tolerance: 0.25 } },
  { v: 1, id: 'm', name: 'bg blur', group: 'USER', background: { fill: 'BLUR', key: 'PERSON', color: -16777216, image: '', tolerance: 0.5 } },
  { v: 1, id: 'n', name: 'subs', group: 'USER', subs: { create: true, language: 'he', translate: false, burn: 'BOTH', saveSrt: true, splitWords: 3, splitChars: 25,
    style: JSON.stringify({ font: 'RUBIK', size: 1.2, text: -1, accent: -7680, outline: 0.1, outlineColor: -16777216, shadow: false, glow: true, box: true, boxColor: -1308622848, effect: 'FADE', position: 0.7, weight: 600, round: 25 }) } },
  { v: 1, id: 'o', name: 'subs bad style', group: 'USER', subs: { create: false, language: 'xx', style: 'not json' } },
  { v: 1, id: 'p', name: 'watermark', group: 'USER', export: { watermark: JSON.stringify({ text: 'hi', image: false, corner: 'TOP_LEFT', size: 2, opacity: 0.4, stamp: 0, font: 'ASSISTANT', color: -65536, look: 'OUTLINE', weight: 500, round: 50 }) } },
  { v: 1, id: 'q', name: 'empty', group: 'USER' },
  { v: 1, id: 'r', name: 'long ' + 'x'.repeat(80), group: 'LOOK' },
  { v: 1, id: 's', name: 'speakers', group: 'USER', subs: { create: true, style: JSON.stringify({ font: 'HEEBO', speakers: [-65536, -16711936, -16776961] }) } },
  { v: 1, id: 't', name: 'old sensitive', group: 'USER', blur: { sensitive: true } },
  { v: 1, name: 'no id' },
  { v: 1, id: 'u' },
  [],
  'nope',
]
const fromJson = crafted.map((input) => {
  const t = T.templateFromJson(input)
  return { input, output: t ? tj(t) : null }
})

// ---- apply a template over a base
const applyCases = []
const templates = [...T.BUILT_IN, ...crafted.map((c) => T.templateFromJson(c)).filter((t) => t), T.blankTemplate('blank', 'blank')]
for (const t of templates) {
  for (const [bn, b] of Object.entries(bases)) {
    applyCases.push({ template: tj(t), base: bn, result: settingsJson(T.applyTemplate(t, b)) })
  }
}

// ---- Save as template
const keeps = [ALL, ['blur'], ['subs', 'voice'], ['background', 'stabilize', 'export'], []]
const templateOf = []
for (const [bn, b] of Object.entries(bases)) {
  for (const keep of keeps) templateOf.push({ base: bn, keep, template: tj(T.templateOf(b, 'id-' + bn, 'Name ' + bn, new Set(keep))) })
}

const colors = [
  '#000000', '#ffffff', '#ff0000', '#00b140', '#0f1115', '#000000b8', '#ffe135', '#12345678', '#abc', '',
].map((hex) => ({ hex, int: T.colorToInt(hex) }))
const ints = [0, -1, -16777216, -16711936, -65536, 16777215, -1308622848, 305419896, -7680].map((n) => ({ int: n, hex: T.intToColor(n) }))

const doc = {
  builtIns: T.BUILT_IN.map((t) => ({ id: t.id, json: tj(t) })),
  blank: tj(T.blankTemplate('blank', 'blank')),
  fromJson, apply: applyCases, templateOf, colors, ints,
  bases: { neutral: settingsJson(neutral), custom: settingsJson(custom) },
}
writeFileSync(path.join(out, 'template_cases.json'), JSON.stringify(doc))
console.log('template_cases.json', JSON.stringify(doc).length, 'bytes;', fromJson.length, 'fromJson,', applyCases.length, 'apply,', templateOf.length, 'templateOf')
