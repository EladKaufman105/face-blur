// The translations when the bleeps change (pure, no browser): one that showed is brought back or made again from the masked text;
// any other not made from exactly the text shown waits for approval, hidden. The app's AutoTranslationTest and MaskGuardTest.
// Run: node tests/retranslate.cjs
const path = require('path')
const fs = require('fs')
const ts = require('typescript')
const cache = new Map()
globalThis.__CHANNEL__ = 'release' // (the storage keys of the picked language)
const load = (file) => {
  if (cache.has(file)) return cache.get(file)
  const code = ts.transpileModule(fs.readFileSync(file, 'utf8'), { compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022 } }).outputText
  const m = { exports: {} }
  cache.set(file, m.exports)
  new Function('module', 'exports', 'require', code)(m, m.exports, (name) => {
    const f = name.startsWith('.') ? path.join(path.dirname(file), name.replace(/\.ts$/, '') + '.ts') : ''
    return f && fs.existsSync(f) && !/i18n\.ts$/.test(f) ? load(f) : { t: (s) => s }
  })
  return m.exports
}
globalThis.Translator = {} // a browser that translates
const lib = (f) => load(path.join(__dirname, '../src/lib/' + f))
const S = lib('subtitles.ts'), R = lib('retranslate.ts'), G = lib('maskguard.ts'), L = lib('linetranslate.ts')
const fail = (m) => { console.error('FAIL', m); process.exit(1) }
const eq = (name, got, want) => { if (JSON.stringify(got) !== JSON.stringify(want)) fail(`${name}: ${JSON.stringify(got)} (wanted ${JSON.stringify(want)})`) }
const W = (list) => list.map(([text, start]) => ({ text: ' ' + text, start, end: start + 0.2 }))

const words = W([['שלום', 1], ['דני', 1.4], ['היקר', 1.8], ['נתראה', 3], ['מחר', 3.4], ['בבוקר', 3.8]])
const x = (bleeped, w = words) => ({ words: w, bleeped: new Set(bleeped) })
const A = { id: 1, start: 1, end: 2, text: 'שלום דני היקר', wi: [0, 1, 2], tr: 'Hello dear Danny', trs: 'שלום דני היקר' }
const B = { id: 2, start: 3, end: 4, text: 'נתראה מחר בבוקר', wi: [3, 4, 5], tr: 'See you tomorrow morning' } // typed by hand
const start = [A, B]
const shows = (cues, b, i) => R.showsTr(cues[i], x(b), cues)
const bleep = (cues, from, to) => R.afterBleeps(cues, x(from), x(to), true)

// ---- 1: the bleeped sentence waits, hidden, and is translated from the masked text only
let now = bleep(start, [], [1])
eq('1: waits', [now[0].pend, now[1].pend, shows(now, [1], 0), shows(now, [1], 1)], ['translate', undefined, false, false])
let work = R.autoWork(now, x([1]))
eq('1: what goes to the translator', work, [{ id: 1, source: 'שלום **** היקר', was: 'Hello dear Danny', byHand: false }])
let done = R.arrived(now, work[0], 'Hello dear ****', x([1]))
eq('1: arrived shows with its stars', [done[0].tr, done[0].pend, shows(done, [1], 0)], ['Hello dear ****', undefined, true])
// ---- 2: un-bleeping brings back what there was, before and after the answer
let back = bleep(done, [1], [])
eq('2: after it came', [back[0].tr, back[0].trs, back[0].pend, shows(back, [], 0)], ['Hello dear Danny', 'שלום דני היקר', undefined, true])
back = bleep(now, [1], [])
eq('2: before it came', [back.map((c) => c.tr), back.map((c) => c.pend), shows(back, [], 0), shows(back, [], 1)], [[A.tr, B.tr], [undefined, undefined], true, true])
// (The text changed since: made again, and never shown with its stars.)
let edited = bleep(done.map((c) => (c.id === 1 ? { ...c, text: 'שלום דני הטוב' } : c)), [1], [])
eq('2: no stars stay', [edited[0].pend, shows(edited, [], 0)], ['translate', false])
// (An approval given by hand does not come back with a bleep put back on.)
const under = bleep(start, [], [1]).map((c) => (c.id === 1 ? { ...c, tr: 'my words', trs: undefined, pend: undefined } : c))
const approved = under.map((c) => (c.id === 1 ? { ...c, ok: S.approvalStamp(c, words, new Set([1]), undefined, under) } : c))
// (The editor forgets an approval that no longer matches: here, once the bleep is off.)
const off = bleep(approved, [1], []).map((c) => (c.ok && !S.approved(c, words, new Set(), undefined, approved) ? { ...c, ok: undefined } : c))
eq('2: forgotten while off', off[0].ok, undefined)
const offOn = bleep(off, [], [1])
eq('2: no approval comes back', [offOn[0].tr, offOn[0].ok, offOn[0].pend, shows(offOn, [1], 0)], ['my words', undefined, undefined, false])
// A correction typed (and approved) while bleeped is not replaced by what was kept from before, when another bleep stays.
let two = bleep(start, [], [1, 4])
two = two.map((c) => (c.id === 1 ? { ...c, ...S.typedTr('Hello my dear friend') } : c))
two = two.map((c) => (c.id === 1 ? { ...c, ok: S.approvalStamp(c, words, new Set([1, 4]), undefined, two) } : c))
const one = bleep(two, [1, 4], [4])
eq('2: the newer text stays', [one[0].tr, one[0].pend, shows(one, [4], 0)], ['Hello my dear friend', undefined, false])
eq('2: and stays with no bleep left', bleep(one, [4], [])[0].tr, 'Hello my dear friend')
// ---- 3: a translation typed on another line (French, Hebrew with English) waits for approval, and is never sent or changed
for (const tr of ['See you tomorrow morning', 'À demain matin, Dany', 'נתראה עם Danny']) {
  const two = [A, { ...B, tr }]
  const b = bleep(two, [], [1])
  eq('3: hidden ' + tr, [b[1].tr, b[1].pend, shows(b, [1], 1), R.autoWork(b, x([1])).map((w) => w.id)], [tr, undefined, false, [1]])
  const ok = b.map((c) => (c.id === 2 ? { ...c, ok: S.approvalStamp(c, words, new Set([1]), undefined, b) } : c))
  eq('3: approved ' + tr, [shows(ok, [1], 1), shows(bleep(ok, [1], [1, 2]), [1, 2], 1), shows(bleep(b, [1], []), [], 1)], [true, false, true])
}
// (A pass an earlier build recorded by itself is no approval, and its waiting mark no work: hidden.)
const oldBuild = bleep(start, [], [1]).map((c) => (c.id === 2 ? { ...c, ok: 'auto:' + S.approvalStamp(c, words, new Set([1]), undefined, start), pend: 'check' } : c))
eq('3: an unknown value fails closed', [shows(oldBuild, [1], 1), R.autoWork(oldBuild, x([1])).map((w) => w.id)], [false, [1]])
eq('3: nothing to approve with an unknown word', [S.approvalStamp(B, words.map((w, i) => (i === 1 ? { ...w, text: ' ' } : w)), new Set([1]), undefined, start)], [''])
eq('3: its note', L.hiddenKind(B, { cues: start, words: words.map((w, i) => (i === 1 ? { ...w, text: ' ' } : w)), bleeped: new Set([1]), maskOn: true }), 'unknown')
// ---- a Persian video: no line is sent to the translator, and typed translations stay (the reviewer's cases)
const pw = W([['من', 1], ['خیلی', 1.3], ['شما', 1.6], ['را', 1.9], ['فردا', 3], ['صبح', 3.3], ['می', 3.6], ['بینمت', 3.9]])
const persian = [{ id: 1, start: 1, end: 2.4, text: 'من خیلی شما را', wi: [0, 1, 2, 3], tr: 'אני מאוד אוהב אותך' }, { id: 2, start: 3, end: 4.5, text: 'فردا صبح می بینمت', wi: [4, 5, 6, 7], tr: 'אראה אותך מחר בבוקר' }]
for (const k of [5, 0]) {
  const b = R.afterBleeps(persian, x([], pw), x([k], pw), true)
  eq('persian ' + k, [b.map((c) => c.pend), b.map((c) => c.tr), R.autoWork(b, x([k], pw)), b.map((c) => R.showsTr(c, x([k], pw), b))], [[undefined, undefined], persian.map((c) => c.tr), [], [false, false]])
}
// ---- 4: an answer for a state that is gone is dropped (an undo puts the old cues back)
eq('4: after undo', R.arrived(start, work[0], 'late', x([])), null)
eq('4: after a second word', R.arrived(bleep(now, [1], [1, 2]), work[0], 'late', x([1, 2])), null)
eq('4: translating is the note', L.hiddenKind(now[0], { cues: now, words, bleeped: new Set([1]), maskOn: true }), 'translating')
// ---- a hand-corrected translation of the bleeped sentence is replaced, and said so
const hand = bleep([{ ...A, ...S.typedTr('Hi Daniel') }, B], [], [1])
eq('1: by hand', R.autoWork(hand, x([1]))[0].byHand, true)
// ---- 5: nothing to translate with: as before, hidden
const none = R.afterBleeps(start, x([]), x([1]), false)
eq('5: no engine', [none.map((c) => c.pend), shows(none, [1], 0)], [[undefined, undefined], false])
const stopped = R.stopWaiting(now, new Set([1, 2]))
eq('5: gave up', [stopped.map((c) => c.pend), shows(stopped, [1], 0), shows(stopped, [1], 1)], [[undefined, undefined], false, false])
// ---- 20 sentences at once, and a project closed and opened again while they wait
const many = Array.from({ length: 20 }, (_, i) => ({ id: i + 10, start: i * 3, end: i * 3 + 2, text: 'שלום דני', wi: [i * 2, i * 2 + 1], tr: 'Hello Danny', trs: 'שלום דני' }))
const mw = W(many.flatMap((c) => [['שלום', c.start], ['דני', c.start + 0.5]]))
const odd = many.map((c) => c.wi[1])
let all = R.afterBleeps(many, x([], mw), x(odd, mw), true)
all = JSON.parse(JSON.stringify(all))
const batch = R.autoWork(all, x(odd, mw))
eq('20: one batch', batch.length, 20)
for (const item of batch) all = R.arrived(all, item, 'Hello ****', x(odd, mw))
eq('20: all show', all.every((c) => c.tr === 'Hello ****' && R.showsTr(c, x(odd, mw), all)), true)
all = R.afterBleeps(all, x(odd, mw), x([], mw), true)
eq('20: all back', all.every((c) => c.tr === 'Hello Danny' && R.showsTr(c, x([], mw), all)), true)
// ---- the mask to the translator
eq('protect', [G.protectMask('שלום **** היקר'), G.restoreMask('**** x', 'to XXXX now'), G.restoreMask('**** x', 'to ***** now'), G.restoreMask('גודל', 'size XXXL')], ['שלום XXXX היקר', 'to **** now', 'to **** now', 'size XXXL'])
// Joining a sentence that waits keeps it waiting (nothing stays hidden with nothing queued).
const joined = S.mergeCues(now[0], now[1])
eq('a joined waiting sentence waits', [joined.pend, !!joined.tr], ['translate', true])

// ---- a bleeped number is said however its digits are written apart (the same separators as the app's)
const says = (w, t) => S.saysBleeped(t, [{ text: ' ' + w, start: 0, end: 1 }], new Set([0]))
eq('numbers', ['call 050-1234567', '050 123 4567', '050\u2009123\u202f4567', '050\u200f1234567'].filter((t) => !says('0501234567', t)), [])
eq('not numbers', [says('0501234567', 'call 050-7654321'), says('12', 'I have 1 or 2')], [false, false])

// ---- a translation asked for forgets the earlier ones (they may be in another language)
let lang = bleep(start, [], [1])
lang = R.arrived(lang, R.autoWork(lang, x([1]))[0], 'Hello dear ****', x([1]))
lang = bleep(lang, [1], [])
lang = L.lineResult(1, A.text, lang[0].tr, 'Привет дорогой Дани', { cues: lang, words, bleeped: new Set(), maskOn: true })
lang = bleep(lang, [], [1])
eq('language: bleep again', [lang[0].tr, lang[0].pend, shows(lang, [1], 0)], ['Привет дорогой Дани', 'translate', false])
// ---- a showing translation of the translator's, whose words were corrected since: a bleep elsewhere makes it again
let fixed = [A, { ...B, trs: B.text }]
fixed = fixed.map((c) => (c.id === 2 ? { ...c, text: c.text + ' מאוד' } : c))
let after = bleep(fixed, [], [1])
eq('older text: queued', [after[1].pend, shows(after, [1], 1)], ['translate', false])
after = R.arrived(after, R.autoWork(after, x([1])).find((i) => i.id === 2), 'See you very soon', x([1]))
eq('older text: made again', shows(after, [1], 1), true)
eq('older text: typed is not queued', bleep(fixed.map((c) => (c.id === 2 ? { ...c, ...S.typedTr('mine') } : c)), [], [1])[1].pend, undefined)
eq('older text: Persian is not queued', bleep(fixed.map((c) => (c.id === 2 ? { ...c, text: 'پدر من خیلی خوب است' } : c)), [], [1])[1].pend, undefined)

// ---- a tap on a long video is quick (the work of each set of bleeps is done once: it was seconds)
const long = Array.from({ length: 1500 }, (_, i) => ({ id: i, start: i * 3, end: i * 3 + 2, text: 'שלום דני', wi: [i * 2, i * 2 + 1], tr: 'Hello Danny', trs: 'שלום דני' }))
const lw = W(long.flatMap((c) => [['שלום', c.start], ['דני' + c.id, c.start + 0.5]]))
const t0 = Date.now()
R.afterBleeps(long, x([1, 101, 201], lw), x([1, 101, 201, 301], lw), true)
if (Date.now() - t0 > 3000) fail('a tap on 1500 subtitles took ' + (Date.now() - t0) + ' ms')

console.log('retranslate ok')
