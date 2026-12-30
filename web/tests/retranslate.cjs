// The translations when the bleeps change (pure, no browser): one that showed is brought back, made again from the masked text, or
// checked, and until then it is hidden. The app's AutoTranslationTest and MaskGuardTest.
// Run: node tests/retranslate.cjs
const path = require('path')
const fs = require('fs')
const ts = require('typescript')
const cache = new Map()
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
const S = lib('subtitles.ts'), R = lib('retranslate.ts'), K = lib('knownwords.ts'), G = lib('maskguard.ts'), L = lib('linetranslate.ts')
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
eq('1: waits', [now[0].pend, now[1].pend, shows(now, [1], 0), shows(now, [1], 1)], ['translate', 'check', false, false])
let work = R.autoWork(now, x([1]))
eq('1: what goes to the translator', work.translate, [{ id: 1, source: 'שלום **** היקר', was: 'Hello dear Danny', byHand: false }])
eq('1: the check', work.check.map((c) => [c.id, c.translation]), [[2, 'See you tomorrow morning']])
let done = R.arrived(now, work.translate[0], 'Hello dear ****', x([1]))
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
eq('2: no approval comes back', [offOn[0].tr, offOn[0].ok, offOn[0].pend, shows(offOn, [1], 0)], ['my words', undefined, 'check', false])
// A correction typed (and approved) while bleeped is not replaced by what was kept from before, when another bleep stays.
let two = bleep(start, [], [1, 4])
two = two.map((c) => (c.id === 1 ? { ...c, ...S.typedTr('Hello my dear friend') } : c))
two = two.map((c) => (c.id === 1 ? { ...c, ok: S.approvalStamp(c, words, new Set([1, 4]), undefined, two) } : c))
const one = bleep(two, [1, 4], [4])
eq('2: the newer text stays', [one[0].tr, one[0].pend, shows(one, [4], 0)], ['Hello my dear friend', 'check', false])
eq('2: and stays with no bleep left', bleep(one, [4], [])[0].tr, 'Hello my dear friend')
// ---- 3: the typed one shows only after the check passes, and a new bleep runs it again
const check = R.autoWork(done, x([1])).check[0]
eq('3: fail keeps it hidden', [shows(R.checked(done, check, false, x([1])), [1], 1)], [false])
const passed = R.checked(done, check, true, x([1]))
eq('3: a pass is marked automatic', [passed[1].ok.startsWith(S.AUTO), shows(passed, [1], 1), passed[1].pend], [true, true, undefined])
const more = bleep(passed, [1], [1, 2])
eq('3: another bleep', [shows(more, [1, 2], 1), more[1].pend], [false, 'check'])
eq('3: a stale answer of the check is dropped', R.checked(more, check, true, x([1, 2])), null)
eq('3: nothing to approve with an unknown word', [S.approvalStamp(B, words.map((w, i) => (i === 1 ? { ...w, text: ' ' } : w)), new Set([1]), undefined, start)], [''])
eq('3: its note', L.hiddenKind(B, { cues: start, words: words.map((w, i) => (i === 1 ? { ...w, text: ' ' } : w)), bleeped: new Set([1]), maskOn: true }), 'unknown')
// ---- 4: an answer for a state that is gone is dropped (an undo puts the old cues back)
eq('4: after undo', R.arrived(start, work.translate[0], 'late', x([])), null)
eq('4: after a second word', R.arrived(bleep(now, [1], [1, 2]), work.translate[0], 'late', x([1, 2])), null)
eq('4: translating is the note', L.hiddenKind(now[0], { cues: now, words, bleeped: new Set([1]), maskOn: true }), 'translating')
// ---- a hand-corrected translation of the bleeped sentence is replaced, and said so
const hand = bleep([{ ...A, ...S.typedTr('Hi Daniel') }, B], [], [1])
eq('1: by hand', R.autoWork(hand, x([1])).translate[0].byHand, true)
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
eq('20: one batch', batch.translate.length, 20)
for (const item of batch.translate) all = R.arrived(all, item, 'Hello ****', x(odd, mw))
eq('20: all show', all.every((c) => c.tr === 'Hello ****' && R.showsTr(c, x(odd, mw), all)), true)
all = R.afterBleeps(all, x(odd, mw), x([], mw), true)
eq('20: all back', all.every((c) => c.tr === 'Hello Danny' && R.showsTr(c, x([], mw), all)), true)
// ---- known words
eq('lost', K.lostWords('Hello dear Danny', 'Hello dear ****'), ['Danny'])
for (const t of ["Danny's here", 'say hi to DANNY!', 'Dani is late']) eq('mentions ' + t, K.mentions(t, ['Danny']), true)
eq('stem', [K.mentions('The secrets are out', ['secret']), K.mentions('והסודות שלנו', ['סודות']), K.mentions('category', ['cat']), K.mentions('See you tomorrow', ['Danny', 'secret'])], [true, true, false, false])
// ---- the mask to the translator
eq('protect', [G.protectMask('שלום **** היקר'), G.restoreMask('**** x', 'to XXXX now'), G.restoreMask('**** x', 'to ***** now'), G.restoreMask('גודל', 'size XXXL')], ['שלום XXXX היקר', 'to **** now', 'to **** now', 'size XXXL'])
// Joining a sentence that waits keeps it waiting (nothing stays hidden with nothing queued).
const joined = S.mergeCues(now[0], now[1])
eq('a joined waiting sentence waits', [joined.pend, !!joined.tr], ['translate', true])

// ---- the check's words, with the vectors the app's KnownWordsTest reads too
const V = JSON.parse(fs.readFileSync(path.join(__dirname, '../../shared/vectors/knownwords/check.json'), 'utf8'))
const caught = ([a, t]) => K.mentions(t, K.knownOf([a]))
eq('vectors: mentioned', V.mentioned.filter((p) => !caught(p)), [])
eq('vectors: clear', V.clear.filter(caught), [])
const spoken = (w) => [{ text: ' ' + w, start: 0, end: 1 }]
eq('vectors: says', V.says.filter(([w, t]) => !S.saysBleeped(t, spoken(w), new Set([0]))), [])
eq('vectors: says not', V.saysNot.filter(([w, t]) => S.saysBleeped(t, spoken(w), new Set([0]))), [])
eq('vectors: usable answers', V.answers.usable.filter(([a, w, to]) => !K.usableAnswer(a, w, to)), [])
eq('vectors: unusable answers', V.answers.unusable.filter(([a, w, to]) => K.usableAnswer(a, w, to)), [])

console.log('retranslate ok')
