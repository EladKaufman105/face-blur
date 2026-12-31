// "Translate" for one subtitle and "I checked, show it" (pure, no browser): when a translation shows with and without a
// bleeped word, every way an approval becomes void, projects saved before it, what is sent to the translator (the masked
// text only), into which language, and when the answer is dropped.
// Run: node tests/linetranslate.cjs
const path = require('path')
const fs = require('fs')
const ts = require('typescript')
const load = (file) => {
  const code = ts.transpileModule(fs.readFileSync(file, 'utf8'), { compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022 } }).outputText
  const m = { exports: {} }
  new Function('module', 'exports', 'require', code)(m, m.exports, (name) => {
    const f = name.startsWith('.') ? path.join(path.dirname(file), name.replace(/\.ts$/, '') + '.ts') : ''
    return f && fs.existsSync(f) && !/i18n\.ts$/.test(f) ? load(f) : { t: (s) => s }
  })
  return m.exports
}
globalThis.Translator = {} // a browser that translates
globalThis.__CHANNEL__ = 'release' // (the storage keys of the picked language)
const S = load(path.join(__dirname, '../src/lib/subtitles.ts'))
const L = load(path.join(__dirname, '../src/lib/linetranslate.ts'))
const fail = (m) => { console.error('FAIL', m); process.exit(1) }
const eq = (name, got, want) => { if (JSON.stringify(got) !== JSON.stringify(want)) fail(`${name}: ${JSON.stringify(got)} (wanted ${JSON.stringify(want)})`) }
const W = (list) => list.map(([text, start]) => ({ text: ' ' + text, start, end: start + 0.2 }))

const words = W([['hello', 1], ['damn', 1.4], ['world', 1.8], ['bye', 3], ['now', 3.4]])
const bleeped = new Set([1])
const A = { id: 1, start: 1, end: 2, text: 'hello damn world', wi: [0, 1, 2] }
const B = { id: 2, start: 3, end: 4, text: 'bye now', wi: [3, 4], tr: 'להתראות עכשיו', trs: 'bye now' }
const ctx = (cues, b = bleeped, maskOn = true, w = words) => ({ cues, words: w, bleeped: b, maskOn, orphans: S.orphansOf(cues, b, w) })
const masked = 'hello **** world'
const typed = { ...A, ...S.typedTr('שלום עולם') }
const stamp = (c, x) => S.approvalStamp(c, x.words, x.bleeped, x.orphans, x.cues)
const holds = (c, b = bleeped, w = words, other = B) => S.approved(c, w, b, S.orphansOf([c, other], b, w), [c, other])
const shows = (c, x) => L.hiddenKind(c, x) === null

// ---- no bleep: any translation stays, whoever wrote it and whatever was edited
for (const [name, c] of [['typed', typed], ['outdated', { ...A, tr: 'x', trs: 'something else' }], ['saved before trs', { ...A, tr: 'x', trm: 'old' }]]) {
  const edited = { ...c, text: 'hello there world' }
  eq(`no bleep, ${name}`, [shows(edited, ctx([edited, B], new Set())), S.shownText(edited, edited.text, 'both', true, false).includes('\n')], [true, true])
}
// ---- a bleep: only the translator's from exactly the masked text, or an approved one
eq('typed is hidden', [L.hiddenKind(typed, ctx([typed, B])), S.shownText(typed, masked, 'both', true, true)], ['ask', masked])
eq('made from the masked text shows', shows({ ...A, tr: 'שלום **** עולם', trs: masked }, ctx([A, B])), true)
eq('old project: nothing is approved', [holds(typed), holds({ ...typed, trm: masked })], [false, false])
const x = ctx([typed, B])
const ok = { ...typed, ok: stamp(typed, x) }
eq('approved shows', [holds(ok), shows(ok, ctx([ok, B]))], [true, true])
eq('approved is exported', S.shownText(ok, masked, 'both', true, true, true), masked + '\nשלום עולם')
eq('approval is its own field', [ok.trs, ok.trm], [undefined, undefined])
// ---- every change voids it
const voids = (name, c, b = bleeped, w = words) => eq('void: ' + name, [holds(c, b, w), shows(c, ctx([c, B], b, true, w))], [false, false])
voids('the text', { ...ok, text: 'hello damn word' })
voids('the translation', { ...ok, tr: 'שלום לעולם' })
voids('typing the translation', { ...ok, ...S.typedTr(ok.tr) })
voids('another word bleeped', ok, new Set([1, 2]))
voids('the bleep moved', ok, new Set([0]))
voids('a bleeped word said during it, from the neighbour', ok, new Set([1, 3]), W([['hello', 1], ['damn', 1.4], ['world', 1.8], ['bye', 1.9], ['now', 3.4]]))
voids('a new word bleeped on another sentence', ok, new Set([1, 4]))
// ---- the approval records every word bleeped in the video: it holds while nothing outside that record is bleeped
const two = stamp(typed, ctx([typed, B], new Set([1, 4])))
const ok2 = { ...typed, ok: two }
eq('a bleep elsewhere removed keeps it', [holds(ok2, new Set([1, 4])), holds(ok2, bleeped)], [true, true])
const twice = W([['hello', 1], ['damn', 1.4], ['world', 1.8], ['bye', 3], ['Damn!', 3.4]])
const B2 = { ...B, text: 'bye Damn!' }
const once = { ...typed, ok: S.approvalStamp(typed, twice, bleeped, S.orphansOf([typed, B2], bleeped, twice), [typed, B2]) }
eq('one more of the same word keeps it', holds(once, new Set([1, 4]), twice, B2), true)
// (The text of a bleeped word edited: what it says now is a word of its own.)
eq('a bleeped word edited elsewhere', holds(once, new Set([1, 4]), twice, { ...B2, text: 'bye darn' }), false)
const blank = words.map((w, i) => (i === 4 ? { ...w, text: ' ' } : w))
eq('a bleeped word nobody knows', [holds(ok, new Set([1, 4]), blank), stamp(typed, ctx([typed, B], new Set([1, 4]), true, blank))], [false, ''])
// (A stamp of the older form, without the record, and forged ones, approve nothing.)
const old = JSON.stringify(JSON.parse(ok.ok).slice(0, 4))
eq('old or forged', [old, 'x', '{}', JSON.stringify([...JSON.parse(old), 'damn']), JSON.stringify([...JSON.parse(old), []])].map((o) => holds({ ...typed, ok: o })), [false, false, false, false, false])
// (The same three the review found with: a later bleep on another line, one bleep swapped for another, and a covered word.)
{
  const w = W([['הוא', 1], ['הגיע', 1.4], ['לעזאזל', 1.8], ['דני', 5], ['צוחק', 5.4]])
  const a = { id: 1, start: 1, end: 2.3, text: 'הוא הגיע לעזאזל', wi: [0, 1, 2], tr: 'Danny came, whatever' }
  const c = { id: 2, start: 5, end: 6, text: 'דני צוחק', wi: [3, 4], tr: 'x', trs: 'zzz' }
  const given = (set) => ({ ...a, ok: S.approvalStamp(a, w, new Set(set), S.orphansOf([a, c], new Set(set), w), [a, c]) })
  eq('a later bleep on line 2', [holds(given([2]), new Set([2]), w, c), holds(given([2]), new Set([2, 3]), w, c)], [true, false])
  eq('swapped on line 2', [holds(given([4]), new Set([4]), w, c), holds(given([4]), new Set(), w, c), holds(given([4]), new Set([3]), w, c)], [true, true, false])
  const cw = [{ text: ' foo', start: 1, end: 1.5 }, { text: ' bar', start: 1.05, end: 1.45 }]
  eq('a covered word is a bleeped one', S.saysBleeped('bar x', cw, new Set([0])), true)
}
const parts = S.splitCue(ok, ok.text.indexOf('world'), words, bleeped)
eq('void: split', [parts.length, parts.some((c) => c.ok || c.tr)], [2, false])
const merged = S.mergeCues(ok, B)
eq('void: merge', [merged.ok, shows(merged, ctx([merged]))], [undefined, false])
const again = S.wordsToCues(words)
eq('void: new recognition', again.some((c) => c.ok), false)
// ---- a translation that says the bleeped word can't be approved, and a forged stamp doesn't help
const says = { ...A, ...S.typedTr('oh Damn!') }
eq('says it', [L.hiddenKind(says, ctx([says, B])), L.canApprove('says'), holds({ ...says, ok: stamp(says, ctx([says, B])) })], ['says', false, false])
// ---- "Translate": the masked text only, into the video's language, and only when there is something to do
eq('the masked text is sent', L.lineSource(typed, ctx([typed, B])), masked)
eq('masking off', L.lineSource(typed, ctx([typed, B], bleeped, false)), A.text)
eq('offered: typed', L.lineOffered(typed, ctx([typed, B])), true)
eq('offered: empty', L.lineOffered({ ...A, tr: '' }, ctx([B])), true)
eq('not offered: up to date', L.lineOffered(B, ctx([A, B])), false)
eq('offered: text edited', L.lineOffered({ ...B, text: 'bye bye' }, ctx([A, { ...B, text: 'bye bye' }])), true)
eq('not offered: no spoken text', L.lineOffered({ ...typed, text: ' ' }, ctx([typed, B])), false)
const fa = { ...A, text: 'این خیلی خوب است', wi: [], tr: 'x' }
eq('not offered: Persian', [L.lineOffered(fa, ctx([fa])), L.hiddenKind(fa, ctx([fa, B]))], [false, 'ask-persian'])
eq('the language of the other lines', L.lineTarget(typed, [typed, { ...B, tr: 'пока сейчас' }]), 'ru')
eq('never the line\'s own', L.lineTarget(typed, [typed, { ...B, tr: 'bye' }]), 'he')
eq('its own translation last', [L.lineTarget({ ...A, tr: 'привет' }, [A]), L.lineTarget(A, [A])], ['ru', null])
eq('with nothing to go by, the picked language (never the own one), else nothing', [L.lineTarget(A, [A], 'ru'), L.lineTarget(A, [A], 'en'), L.lineTarget(A, [A], null)], ['ru', null, null])
// ---- the answer
const now = ctx([typed, B])
const done = L.lineResult(1, masked, typed.tr, 'שלום **** עולם', now)
eq('put', [done[0].tr, done[0].trs, done[0].ok, done[1]], ['שלום **** עולם', masked, undefined, B])
eq('and it shows', shows(done[0], ctx(done)), true)
eq('dropped: text edited meanwhile', L.lineResult(1, masked, typed.tr, 'y', ctx([{ ...typed, text: 'hi damn world' }, B])), null)
eq('dropped: translation edited meanwhile', L.lineResult(1, masked, typed.tr, 'y', ctx([{ ...typed, tr: 'mine' }, B])), null)
eq('dropped: bleeped meanwhile', L.lineResult(1, masked, typed.tr, 'y', ctx([typed, B], new Set([1, 2]))), null)
eq('dropped: deleted meanwhile', L.lineResult(1, masked, typed.tr, 'y', ctx([B])), null)
console.log('linetranslate ok')
