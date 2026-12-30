// Bleeped words never show in the subtitles. A subtitle holds its words by index (as the app: its text's words); the bleeped
// ones are masked by place while the text is the words said, by text (and place, when they still fit) once it was edited, and
// a subtitle that may still show one says so (maskWarning), which blocks the export until it is fixed or confirmed.
// Covers split, merge, retime, delete, text edits, translation and undo, in random sequences. Pure: no browser.
// Run: node tests/splitmask.cjs [rounds]
const path = require('path')
const fs = require('fs')
const ts = require('typescript')
// subtitles.ts and the generated constants it imports
const load = (file) => {
  const code = ts.transpileModule(fs.readFileSync(file, 'utf8'), { compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022 } }).outputText
  const m = { exports: {} }
  new Function('module', 'exports', 'require', code)(m, m.exports, (name) => name.startsWith('.') && name.endsWith('.ts') ? load(path.join(path.dirname(file), name)) : {})
  return m.exports
}
const mod = { exports: load(path.join(__dirname, '../src/lib/subtitles.ts')) }
const S = mod.exports
const { splitCue, splitCueAtTime, maskCue, maskWarning, mergeCues, retimeCue, cueRoom, wordsToCues, handWords, migrateCues, normWord, shownText, trVisible, typedTr, cueWi, orphansOf, unownedIn, alignCue } = S
const W = (list) => list.map(([text, start, end]) => ({ text: ' ' + text, start, end: end ?? start + 0.2 }))
const fail = (m) => { console.error('FAIL', m); process.exit(1) }
const eq = (name, got, want) => { if (JSON.stringify(got) !== JSON.stringify(want)) fail(`${name}: ${JSON.stringify(got)} (wanted ${JSON.stringify(want)})`) }
const toks = (s) => s.match(/\S+/g) ?? []

// ---- a translation never outlives the masked word it was made with
{
  const words = W([['hello', 1.0], ['damn', 1.4], ['world', 1.8]])
  const bleeped = new Set([1])
  const [c] = wordsToCues(words)
  // The word deleted from the text: an old translation that says it (no trm) may show only with nothing bleeped.
  const old = { ...c, text: 'hello world', tr: 'shalom arur olam' }
  eq('old translation, no bleep', trVisible(old, 'hello world', false), true)
  eq('old translation, word deleted', [trVisible(old, 'hello world', true), shownText(old, 'hello world', 'both', true, true)], [false, 'hello world'])
  eq('old translation, words as said', shownText(old, 'hello world', 'tr', false, true), 'shalom arur olam')
  // One the translator made says its source: hidden after the deletion, with or without the rule.
  eq('made translation, word deleted', trVisible({ ...old, trs: 'hello damn world' }, 'hello world', true), false)
  const next = { id: 99, start: 3, end: 4, text: 'bye', wi: [] }
  eq('old one merged', trVisible(mergeCues(old, next), 'hello world bye', true), false)
  eq('old one merged, no bleep', trVisible(mergeCues(old, next), 'hello world bye', false), true)
}
// ---- what was typed by hand never shows once the video has a bleep, whenever it was typed
{
  const type = (c, tr) => ({ ...c, ...typedTr(tr) })
  const words = W([['hello', 1.0], ['damn', 3.0], ['world', 3.4]])
  const b = new Set([1])
  const A = { id: 1, start: 1, end: 2, text: 'hello', wi: [0] }, B = { id: 2, start: 3, end: 4, text: 'damn world', wi: [1, 2] }
  const made = (c, tr, masked = c.text) => ({ ...c, tr, trs: masked })
  const shows = (c) => shownText(c, maskCue(c, words, b), 'both', true, true).includes('\n')
  // (a) the word moved by hand into the other subtitle's translation, then bleeped
  const a = type(made(A, 'shalom'), 'shalom arur')
  eq('(a) moved into a machine translation', [shows(a), shows(type(made(B, 'arur olam'), 'olam'))], [false, false])
  eq('(a) with no bleep it shows', shownText(a, 'hello', 'both', true, false), 'hello\nshalom arur')
  // (b) the **** of a translation replaced by hand
  const bm = made(B, '**** olam', '**** world')
  eq('(b) as translated', shows(bm), true)
  eq('(b) **** replaced', shows(type(bm, 'arur olam')), false)
  // (c) typed from nothing, before the bleep
  eq('(c) typed from nothing', shows(type(type({ ...A, tr: '' }, 's'), 'shalom arur')), false)
  // Merged while nothing was bleeped, then bleeped: an unknown or stale source is not made good.
  const all = W([['hello', 1.0], ['damn', 1.4], ['world', 1.8], ['bye', 3.0]])
  const bye = made({ id: 2, start: 3, end: 4, text: 'bye', wi: [3] }, 'lehit')
  const cut = { id: 1, start: 1, end: 2, text: 'hello world', wi: [0, 1, 2] }
  for (const [name, one] of [['typed', type({ ...cut, tr: '' }, 'shalom arur olam')], ['stale', made(cut, 'shalom arur olam', 'hello damn world')]]) {
    const m = mergeCues(one, bye)
    eq('merged ' + name + ', then bleeped', shownText(m, maskCue(m, all, new Set([1])), 'both', true, true), 'hello world bye')
  }
  // A project saved before [trs]: a hand edit kept the old source, so it is not believed once something is bleeped.
  const saved = { ...A, tr: 'shalom arur', trm: 'hello' }
  eq('saved before, hand edit over the source', [shows(saved), shownText(saved, 'hello', 'both', true, false)], [false, 'hello\nshalom arur'])
  // With no bleep in the video there is nothing to give away: the translation stays, also once the text was edited (as the app's).
  eq('saved before, text changed since', [trVisible(saved, 'hello you', false), trVisible(saved, 'hello you', true)], [true, false])
  const two = mergeCues(made(A, 'shalom'), made(B, '**** olam', '**** world'))
  eq('two of the translator merged', [two.trs, shows(two)], ['hello **** world', true])
}
// ---- the words of a subtitle are made with it
{
  const words = W([['you', 1.0], ['[music]', 1.2], ['bastard', 1.55, 1.6], ['ok.', 1.6], ['next', 1.6]])
  const cues = wordsToCues(words)
  eq('wordsToCues', cues.map((c) => [c.text, c.wi]), [['you bastard ok.', [0, 2, 3]], ['next', [4]]])
  // (Whisper gives "ok." and "next" the same start: the words are the subtitle's, not the time's.)
  const b = new Set([2])
  eq('bleep from the chips', maskCue(cues[0], words, b), 'you **** ok.')
  const p = splitCue(cues[0], cues[0].text.indexOf('ok.'), words, b)
  eq('rep2 split', p.map((h) => [h.text, h.wi, maskCue(h, words, b)]), [['you bastard', [0, 2], 'you ****'], ['ok.', [3], 'ok.']])
  const q = splitCueAtTime(cues[0], 1.45, words, b)
  eq('rep2 playhead split', q.map((h) => maskCue(h, words, b)), ['you', '**** ok.'])
}
// ---- sentence ends, as the app's (SubLanguages.endsSentence): . ? ! … and the Arabic question mark and full stop
{
  const words = W([['هل', 1.0], ['أنت؟', 1.2], ['نعم۔', 1.4], ['تمام.', 1.6], ['שלום!', 1.8], ['טוב…', 2.0], ['ok?', 2.2], ['x', 2.4]])
  eq('sentence ends', wordsToCues(words).map((c) => c.text), ['هل أنت؟', 'نعم۔', 'تمام.', 'שלום!', 'טוב…', 'ok?', 'x'])
}
// ---- saved projects: the words a subtitle had by time are kept once
{
  const words = W([['a', 1.0], ['b', 1.5], ['[x]', 1.7], ['c', 2.0]])
  const old = [{ id: 1, start: 2.4, end: 3, ws: 1, we: 3, text: 'a b c d' }, { id: 2, start: 4, end: 5, text: 'zz' }]
  const m = migrateCues(old, words)
  eq('migrate', m.map((c) => [c.wi, 'ws' in c]), [[[0, 1, 3], false], [[], false]])
  if (migrateCues(m, words) !== m) fail('migrating twice changed the list')
}
// ---- text edits (probe 1, 1b, 2): the word stays masked, or the subtitle says it may show it
{
  const w = W([['what', 0], ['the', 0.5], ['fork', 1]])
  eq('1 edited text', maskCue({ id: 1, start: 0, end: 2, text: 'what the fuck', wi: [0, 1, 2] }, w, new Set([2])), 'what the ****')
  const w2 = W([['כלב', 0], ['רע', 0.5]]), b = new Set([0])
  for (const t of ['הכלב רע', 'כלבים רע', 'כֶּלֶב רע', 'כלב׳ רע', 'כ​לב רע', 'כלב־־רע', 'ו״כלב רע', 'כלב/רע', 'ש־הכלב רע', 'וכשהכלב רע', 'כלב רע רע רע', 'רע']) {
    const c = { id: 1, start: 0, end: 2, text: t, wi: [0, 1] }
    const m = maskCue(c, w2, b)
    if (!m.includes('****') && !maskWarning(c, w2, b)) fail(`1b ${t}: shows the word and says nothing: ${m}`)
  }
  const cases = [['fuck,', 'Fuck,'], ['‏כלב', 'כלב'], ['כלב‏', '‏כלב‏'], ['🤬', '🤬'], ['fuck🤬', 'fuck🤬'], ['f*ck', 'f*ck'], ['ו-כלב', 'ו-כלב'], ['ו־כלב', 'ו־כלב'], ['é', 'é'], ['- fuck', '- fuck'], ['دڵ', 'دڵ'], ['والله', 'والله'], ['می‌خواهم', 'می‌خواهم'], ['İstanbul', 'İstanbul'], ['ß', 'SS']]
  for (const [word, tok] of cases) {
    const c = { id: 1, start: 0, end: 2, text: tok + ' x', wi: [0, 1] }
    const m = maskCue(c, W([[word, 0], ['x', 1]]), new Set([0]))
    if (!m.startsWith('****') && !/^[^\p{L}\p{N}]*\*\*\*\*/u.test(m)) fail(`2 ${JSON.stringify(word)} / ${JSON.stringify(tok)}: ${m}`)
    if (!m.endsWith(' x')) fail('2 over-masked: ' + m)
  }
  // niqqud and a zero-width space are the same word
  eq('normWord', [normWord('כֶּלֶב'), normWord('כ​לב'), normWord('"Damn,"')], ['כלב', 'כלב', 'damn'])
}
// ---- whole tokens (not "cl****ic"), duplicates by place, over-masking after an edit
{
  const words = W([['classic', 1.0], ['ass', 1.5]])
  eq('classic ass', maskCue({ id: 1, start: 1, end: 2, text: 'classic ass', wi: [0, 1] }, words, new Set([1])), 'classic ****')
  const w = W([['x', 0], ['a', 0.5], ['b', 1], ['x', 1.5]])
  const c = { id: 1, start: 0, end: 2, text: 'x a b x', wi: [0, 1, 2, 3] }
  eq('4 one of two equal words', maskCue(c, w, new Set([0])), '**** a b x')
  const rs = []
  for (let at = 1; at < c.text.length; at++) { const r = splitCue(c, at, w, new Set([0])); if (r) rs.push(r.map((h) => maskCue(h, w, new Set([0]))).join('|')) }
  if (rs.some((x) => !x.startsWith('****') || x.split('****').length !== 2)) fail('4 splits: ' + rs)
  if (rs.length < 3) fail('4 duplicate-word splits were refused: ' + rs.length)
  const ed = { ...c, text: 'x a b x c' }
  eq('4 edited: every equal token', maskCue(ed, w, new Set([0])), '**** a b **** c')
}
// ---- a bleeped word that is in no token: position when the count fits, else a warning
{
  const w = W([['a', 0], ['bad', 0.5], ['c', 1]])
  const fits = { id: 1, start: 0, end: 2, text: 'a worse c', wi: [0, 1, 2] }
  // (An unrelated word in a bleeped word's place is hidden in place; the word is displaced, so a subtitle that says it elsewhere is masked or warned, not this one.)
  eq('renamed word, same count', [maskCue(fits, w, new Set([1])), maskWarning(fits, w, new Set([1]))], ['a **** c', false])
  const near = { id: 1, start: 0, end: 2, text: 'a bade c', wi: [0, 1, 2] }
  eq('respelled word, same count', [maskCue(near, w, new Set([1])), maskWarning(near, w, new Set([1]))], ['a **** c', false])
  const lost = { id: 1, start: 0, end: 2, text: 'a worse c d', wi: [0, 1, 2] }
  eq('renamed word, other count', [maskCue(lost, w, new Set([1])), maskWarning(lost, w, new Set([1]))], ['a **** c d', true])  // (paired in place: hidden, and said)
  if (maskWarning({ ...lost, text: 'a bad c d' }, w, new Set([1]))) fail('a warning with the word in the text')
  if (maskWarning(lost, w, new Set())) fail('a warning with nothing bleeped')
}
// ---- merge keeps every word and never refuses; delete keeps the words (their bleeps stay)
{
  const words = W([['hello', 1.0], ['there', 1.3], ['the', 2.0], ['dog', 2.3], ['damn', 3.0], ['the', 3.3], ['cat', 3.6]])
  const A = { id: 1, start: 1, end: 1.8, text: 'hello there', wi: [0, 1] }, C = { id: 3, start: 3, end: 3.9, text: 'damn the cat', wi: [4, 5, 6] }
  const m = mergeCues(A, C)
  eq('merge', [m.text, m.wi, maskCue(m, words, new Set([4]))], ['hello there damn the cat', [0, 1, 4, 5, 6], 'hello there **** the cat'])
  const words2 = W([['hello', 1.0], ['-', 1.9], ['damn', 2.0], ['-', 2.2], ['ok', 2.4]])
  const m2 = mergeCues({ id: 1, start: 1, end: 1.8, text: 'hello', wi: [0] }, { id: 2, start: 2, end: 2.8, text: 'damn ok', wi: [2, 4] })
  eq('merge across noise', maskCue(m2, words2, new Set([2])), 'hello **** ok')
}
// ---- the translation never gives a word away
{
  const c = { id: 1, start: 0, end: 2, text: 'a bad c', wi: [0, 1, 2], tr: 'א רע ג' }
  const m = 'a **** c'
  eq('tr of the raw text, hidden', shownText(c, m, 'both', true, true), m)
  eq('tr of the masked text, shown', shownText({ ...c, tr: 'א **** ג', trs: m }, m, 'both', true, true), m + '\nא **** ג')
  eq('tr with no bleeps', shownText(c, 'a bad c', 'both', true, false), 'a bad c\nא רע ג')
  eq('tr after the text changed', trVisible({ ...c, tr: 'x', trs: m }, 'a ****  c', true), false)
  const j = mergeCues({ ...c, tr: 'א **** ג', trs: m }, { id: 2, start: 2, end: 3, text: 'd', wi: [3], tr: 'ד', trs: 'd' })
  eq('merge joins the translations with their sources', [j.tr, j.trs], ['א **** ג ד', 'a **** c d'])
  eq('masking off shows it', shownText(c, 'a bad c', 'tr', false, true), 'א רע ג')
}
// ---- a bleeped word respelled and moved: said so, not masked by a guess
{
  const w = W([['so', 1], ['Dani', 1.3], ['said', 1.6], ['yes', 1.9]])
  const c = wordsToCues(w)[0], b = new Set([1])
  eq('orig', [maskCue(c, w, b), maskWarning(c, w, b)], ['so **** said yes', false])
  eq('respelled in place', [maskCue({ ...c, text: 'so Danny said yes' }, w, b), maskWarning({ ...c, text: 'so Danny said yes' }, w, b)], ['so **** said yes', false])
  const moved = { ...c, text: 'Danny said yes, okay' }
  eq('respelled and moved', [maskCue(moved, w, b), maskWarning(moved, w, b)], ['**** said yes, okay', true])  // (Danny is aligned to Dani by text and hidden, and said)
  eq('moved, other text', maskWarning({ ...c, text: 'Today I met Danny' }, w, b), true)
  const w2 = W([['I', 1], ['can', 1.2], ['not', 1.4], ['tell', 1.6], ['Dani', 1.8]]), b2 = new Set([4])
  const c2 = wordsToCues(w2)[0]
  eq('cannot', maskWarning({ ...c2, text: 'I cannot tell Danny, ok' }, w2, b2), true)
}
// ---- a subtitle made by hand over a bleeped word whose subtitle was deleted
{
  const w = W([['hello.', 1], ['you', 3], ['are', 3.3], ['bad.', 3.6]])
  const cues = wordsToCues(w), b = new Set([3])
  const left = [cues[0]], orph = orphansOf(left, b, w)
  eq('orphan', orph, [3])
  const typed = { id: 999, start: 3, end: 4.2, text: 'you are bad.', wi: [] }
  eq('typed over the orphan', [maskCue(typed, w, b, orph), maskWarning(typed, w, b, orph)], ['you are ****.', false])
  eq('typed without the word', maskWarning({ ...typed, text: 'you are' }, w, b, orph), true)
  // A bleeped word no subtitle holds is hidden in a token typed outside its time too (one that goes with none of the subtitle's words).
  eq('typed far from it', maskCue({ ...typed, start: 10, end: 11 }, w, b, orph), 'you are ****.')
  eq('made by hand: the free words are its', unownedIn(left, w, 3, 4.2), [1, 2, 3])
  const owned = { ...typed, wi: unownedIn(left, w, 3, 4.2) }
  eq('hand-made with its words', [maskCue(owned, w, b, orphansOf([...left, owned], b, w)), maskWarning(owned, w, b)], ['you are ****.', false])
}
// ---- a bleeped name joined to another word, a name taken out of a first word, a word heard only where it is cut out
{
  const { CutMap } = (() => { const m = { exports: {} }; new Function('module', 'exports', 'require', ts.transpileModule(fs.readFileSync(path.join(__dirname, '../src/lib/cutmap.ts'), 'utf8'), { compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022 } }).outputText)(m, m.exports, () => ({})); return m.exports })()
  const w = W([['kote', 0], ['labe', 0.5], ['muver', 1], ['teran', 2], ['fevur', 2.5], ['lipe', 3]])
  const A = { id: 1, start: 0, end: 1.5, text: 'kote labe muver', wi: [0, 1, 2] }
  const b = new Set([1])
  for (const text of ['teran labe-fevur lipe', 'teran fevur-labe lipe', 'teran fevur־labe lipe']) {
    const B = { id: 2, start: 2, end: 3.5, text, wi: [3, 4, 5] }
    const o = orphansOf([A, B], b, w)
    eq('joined name hidden: ' + text, [maskCue(B, w, b, o).includes('****'), maskCue(B, w, b, o).includes('labe')], [true, false])
  }
  const J = { id: 2, start: 2, end: 3.5, text: 'teran fevur-labey lipe', wi: [3, 4, 5] }
  eq('joined respelling warns', maskWarning(J, w, b, orphansOf([A, J], b, w)), true)
  // The name taken out of the first word of a cue: the cue before it is innocent.
  const w2 = W([['teran', 0], ['fevur', 0.5], ['lipe', 1], ['labe', 1.5], ['kote', 2], ['muver', 2.5]])
  const P = { id: 1, start: 0, end: 1.5, text: 'teran fevur lipe', wi: [0, 1, 2] }
  const Q = { id: 2, start: 1.5, end: 3, text: 'he kote muver', wi: [3, 4, 5] }
  const b2 = new Set([3]), o2 = orphansOf([P, Q], b2, w2)
  eq('neighbour of a taken-out name', [maskWarning(P, w2, b2, o2), maskWarning(Q, w2, b2, o2)], [false, false])
  // "dani" said elsewhere but cut out of the video is not a word heard.
  const w3 = W([['kote', 0], ['danny', 0.5], ['muver', 1], ['teran', 2], ['dani', 2.5], ['lipe', 3]])
  const H = { id: 3, start: 5, end: 6, text: 'dani said', wi: [] }
  const b3 = new Set([1]), cues3 = [{ id: 1, start: 0, end: 1.5, text: 'kote danny muver', wi: [0, 1, 2] }, { id: 2, start: 2, end: 3.5, text: 'teran dani lipe', wi: [3, 4, 5] }, H]
  eq('dani is heard', maskWarning(H, w3, b3, orphansOf(cues3, b3, w3)), false)
  S.setWordCuts(w3, new CutMap([[2.45, 2.75]]))
  eq('dani is cut out: not heard', maskWarning(H, w3, b3, orphansOf(cues3, b3, w3)), true)
  S.setWordCuts(w3, new CutMap([]))
}
// ---- migration: a word goes to one subtitle only; an empty one has no warning
{
  const w = W([['done.', 2.0, 2.3], ['Next', 2.005], ['one', 2.3]])
  const cues = wordsToCues(w)
  const m = migrateCues(cues.map(({ wi, ...c }) => c), w)
  const all = m.flatMap((c) => c.wi)
  if (new Set(all).size !== all.length) fail('a word in two subtitles after migrating: ' + JSON.stringify(m.map((c) => c.wi)))
  const empty = { id: 5, start: 0, end: 1, text: '', wi: [0] }
  eq('empty cue', maskWarning(empty, w, new Set([0])), false)
}

// ---- too short; strictly inside; retime clamps
{
  const words = W([['a', 1.0, 1.1], ['b', 1.15, 1.25]])
  if (splitCue({ id: 1, start: 1, end: 1.3, text: 'a b', wi: [0, 1] }, 2, words) !== null) fail('a cue of 0.3 s was split')
  if (splitCueAtTime({ id: 1, start: 1, end: 1.39, text: 'a b', wi: [0, 1] }, 1.2, words) !== null) fail('a cue of 0.39 s was split')
  const r = splitCue({ id: 1, start: 1, end: 1.4, text: 'a b', wi: [0, 1] }, 2, words)
  if (!r || !(r[0].start < r[0].end && r[1].start < r[1].end)) fail('0.4 s cue: ' + JSON.stringify(r))
  const c = { id: 1, start: 2, end: 2.05, text: 'x', wi: [] }
  if (retimeCue(c, true, 0.5, 2.0, 3).start < 2.0) fail('retime start under lo')
  if (retimeCue(c, false, 9, 0, 2.06).end > 2.06) fail('retime end over hi')
  eq('retime keeps the words', retimeCue({ ...c, wi: [3, 4] }, true, 2.0, 0, 9).wi, [3, 4])
}

// ---- random sequences: split (caret, playhead), merge, retime, delete, bleep (from the chips), text edit, translate, undo.
// A leak: a bleeped word shown in a subtitle (its place's token while the text is as said, any token that says it once edited,
// its text in the translation) with no warning on that subtitle.
{
  const rounds = Number(process.argv[2] || 5000)
  let seed = Number(process.argv[3] || 20260101)
  const rnd = () => (seed = (seed * 1664525 + 1013904223) >>> 0) / 2 ** 32
  const pick = (a) => a[Math.floor(rnd() * a.length)]
  const vocab = ['bad', 'ass', 'a', 'the', 'cat', 'Damn', 'damn,', 'ok', 'כלב', 'והכלב', 'הכלב', 'שלום', 'לא', 'ולא', 'x', 'classic', '🤬']
  const ops = { hand: 0, respell: 0, split: 0, splitT: 0, merge: 0, retime: 0, bleep: 0, del: 0, edit: 0, tr: 0, typed: 0, trShown: 0, undo: 0, refused: 0, warned: 0 }
  let leaks = 0
  const edits = [
    (t) => t.replace(/\S+/, (w) => w + 's'), (t) => 'so ' + t, (t) => t + ' extra', (t) => t.replace(/\S+/, 'fine'),
    (t) => t.replace(/ /, '  '), (t) => t.replace(/\S+/, (w) => 'ה' + w), (t) => t.replace(/\S+/, (w) => w.split('').join('​')),
    (t) => t.replace(/\S+/, (w) => w + 'ְ'), (t) => t.split(' ').reverse().join(' '), (t) => t.toUpperCase(), (t) => t.split(' ').slice(1).join(' ') || 'zz',
  ]
  const check = (cues, words, b, log, round) => {
    for (const x of cues) {
      // the translation, whatever cue it is under: with a bleep anywhere, only the translator's words for what shows now
      if (b.size && x.tr) {
        const m = maskCue(x, words, b, orphansOf(cues, b, words))
        if (shownText(x, m, 'tr', true, true) !== m) {
          const of = toks(m)
          let at = 0
          const from = !x.tr.includes('«H»') && toks(x.tr.replace(/«T»/g, '')).every((t) => (at = of.indexOf(t, at) + 1) > 0)
          if (!from) { leaks++; if (leaks <= 3) console.log('LEAK translation', { round, cue: x, masked: m, b: [...b], log }) }
          else ops.trShown++
        }
      }
      const wi = cueWi(x)
      const mine = wi.filter((k) => b.has(k))
      const orph0 = orphansOf(cues, b, words).filter((k) => words[k].start >= x.start - 0.01 && words[k].start < x.end + 0.01)
      if (!mine.length && !orph0.length) continue
      const orph = orphansOf(cues, b, words)
      const m = maskCue(x, words, b, orph), warn = maskWarning(x, words, b, orph)
      const tk = toks(x.text), mt = toks(m)
      const exact = tk.length === wi.length && wi.every((k, p) => normWord(tk[p]) === normWord(words[k].text) || (normWord(tk[p]) === '' && tk[p] === words[k].text.trim()))
      const bad = []
      // a bleeped word with no subtitle that starts inside this one: its text must not show
      if (!warn && orph0.length) { const keys = new Set(orph0.map((k) => normWord(words[k].text)).filter(Boolean)); mt.forEach((t) => { if (keys.has(normWord(t))) bad.push('orphan ' + t) }) }
      // a word respelled and moved: the respelled token shows only with a warning
      if (!warn && x._re && b.has(x._rek) && cueWi(x).includes(x._rek) && mt.includes(x._re)) bad.push('respelled ' + x._re)
      if (exact) wi.forEach((k, p) => { if (b.has(k) && !mt[p].includes('****')) bad.push(`place ${p}`) })
      else if (!warn) {
        const keys = new Set(mine.map((k) => normWord(words[k].text)).filter(Boolean))
        if (mine.length) mt.forEach((t, p) => { if (keys.has(normWord(t))) bad.push(`token ${t}`) })
        // the token aligned to a bleeped word (by text, in order) is hidden
        const al = alignCue(tk, wi, words)
        wi.forEach((k, q) => { if (b.has(k) && al.word[q] >= 0 && !mt[al.word[q]].includes('****')) bad.push(`aligned ${q}`) })
      }
      if (bad.length) { leaks++; if (leaks <= 3) console.log('LEAK', bad, { round, cue: x, masked: m, warn, words: words.map((w) => w.text.trim()), b: [...b], log }) }
      if (warn) ops.warned++
    }
  }
  for (let round = 0; round < rounds && leaks < 5; round++) {
    const n = 3 + Math.floor(rnd() * 12)
    let t = 0.5
    const words = []
    for (let i = 0; i < n; i++) { t += rnd() < 0.2 ? 0 : rnd() < 0.5 ? 0.005 + rnd() * 0.02 : 0.05 + rnd() * 0.6; words.push({ text: ' ' + pick(vocab), start: +t.toFixed(3), end: +(t + 0.15).toFixed(3) }) }
    let cues = wordsToCues(words, rnd() < 0.5 ? 0 : 2 + Math.floor(rnd() * 3))
    let b = new Set()
    const stack = []
    const log = []
    const dur = t + 2
    const push = () => stack.push([cues, b])
    for (let step = 0; step < 14; step++) {
      const sorted = [...cues].sort((a, c) => a.start - c.start)
      if (!sorted.length) break
      const c = pick(sorted), ci = sorted.indexOf(c), r = rnd()
      if (r < 0.2) {
        const tk = [...c.text.matchAll(/\S+/g)]
        if (tk.length < 2) continue
        const at = rnd() < 0.7 ? tk[1 + Math.floor(rnd() * (tk.length - 1))].index : Math.floor(rnd() * c.text.length)
        const p = splitCue(c, at, words, b, orphansOf(cues, b, words))
        log.push(['split', c.id, at, !!p])
        if (!p) { ops.refused++; continue }
        push(); ops.split++; cues = cues.flatMap((x) => (x.id === c.id ? p : [x]))
      } else if (r < 0.32) {
        const tm = c.start + rnd() * (c.end - c.start)
        const p = splitCueAtTime(c, tm, words, b, orphansOf(cues, b, words))
        log.push(['splitT', c.id, tm, !!p])
        if (!p) { ops.refused++; continue }
        push(); ops.splitT++; cues = cues.flatMap((x) => (x.id === c.id ? p : [x]))
      } else if (r < 0.44) {
        const nx = sorted[ci + 1]
        if (!nx) continue
        log.push(['merge', c.id, nx.id])
        push(); ops.merge++; cues = cues.filter((x) => x.id !== nx.id).map((x) => (x.id === c.id ? mergeCues(c, nx) : x))
      } else if (r < 0.54) {
        const [lo, hi] = cueRoom(cues, c, dur), st = rnd() < 0.5, at = (st ? c.start : c.end) + (rnd() - 0.5) * 2
        log.push(['retime', c.id, st, at])
        push(); ops.retime++; cues = cues.map((x) => (x.id === c.id ? retimeCue(x, st, at, lo, hi) : x))
      } else if (r < 0.6) {
        log.push(['del', c.id]); push(); ops.del++; cues = cues.filter((x) => x.id !== c.id)
      } else if (r < 0.74) {
        const held = cueWi(c)
        if (!held.length) continue
        const k = pick(held)
        log.push(['bleep', c.id, k]); push(); ops.bleep++
        b = new Set(b); if (b.has(k)) b.delete(k); else b.add(k)
      } else if (r < 0.8) {
        // a subtitle made by hand over a bleeped word that has none, typed as said or not; sometimes it is given the free words
        const orph = orphansOf(cues, b, words)
        if (!orph.length) continue
        const k = pick(orph), start = words[k].start - 0.3, end = words[k].end + 0.5
        const free = handWords(cues, words, start, end)
        const text = free.length && rnd() < 0.7 ? free.map((j) => words[j].text.trim()).join(' ') : pick(edits)(words[k].text.trim() + ' ' + pick(vocab))
        log.push(['hand', k, text]); push(); ops.hand++
        cues = [...cues, { id: 90000 + round * 100 + step, start, end, text, wi: rnd() < 0.5 ? free : [] }]
      } else if (r < 0.86) {
        // a bleeped word respelled, in place or with the text moved along
        const bk = cueWi(c).filter((k) => b.has(k))
        const tk = toks(c.text)
        if (!bk.length || tk.length !== cueWi(c).length || tk.length < 2 || !cueWi(c).every((k, i) => normWord(tk[i]) === normWord(words[k].text) || (normWord(tk[i]) === '' && tk[i] === words[k].text.trim()))) continue
        const kk = pick(bk), p = cueWi(c).indexOf(kk), moved = rnd() < 0.6
        const re = tk[p].replace(/[^\p{L}\p{N}]+$/u, '') + 'y'
        const nt = tk.map((x, i) => (i === p ? re : x))
        const text = (moved ? [...nt.slice(1), 'okay'] : nt).join(' ')
        log.push(['respell', c.id, text, moved]); push(); ops.respell++
        cues = cues.map((x) => (x.id === c.id ? { ...x, text, _re: re, _rek: kk } : x))
      } else if (r < 0.9) {
        const text = pick(edits)(c.text)
        log.push(['edit', c.id, text]); push(); ops.edit++; cues = cues.map((x) => (x.id === c.id ? { ...x, text, _re: undefined } : x))
      } else if (r < 0.92) {
        // the translation typed by hand: over the translator's, a word moved in or **** filled, or from nothing
        const w = pick(words).text.trim()
        const tr = c.tr && rnd() < 0.7 ? (c.tr.includes('****') ? c.tr.replace('****', '«H»' + w) : c.tr + ' «H»' + w) : '«H»' + w
        log.push(['type', c.id, tr]); push(); ops.typed++; cues = cues.map((x) => (x.id === c.id ? { ...x, ...typedTr(tr) } : x))
      } else if (r < 0.95) {
        // translated from the masked text (as the tab does), or an old translation of the raw text
        const fromMasked = rnd() < 0.6, src = fromMasked ? maskCue(c, words, b, orphansOf(cues, b, words)) : c.text
        log.push(['tr', c.id, fromMasked]); push(); ops.tr++
        cues = cues.map((x) => (x.id === c.id ? (fromMasked ? { ...x, tr: '«T» ' + src, trs: src } : { ...x, tr: '«T» ' + src, trs: undefined }) : x))
      } else if (stack.length) {
        log.push(['undo']); ops.undo++; ;[cues, b] = stack.pop()
      }
      check(cues, words, b, log, round)
    }
  }
  console.log('sequences:', JSON.stringify(ops), 'leaks', leaks)
  if (leaks) fail(leaks + ' leaks')
  if (ops.split + ops.splitT < rounds || ops.merge < rounds / 4 || ops.edit < rounds / 4 || ops.hand < 100 || ops.respell < 100 || ops.warned < 10 || ops.typed < rounds / 10 || ops.trShown < rounds / 20) fail('the random test did too little: ' + JSON.stringify(ops))
}
// ---- a short bleeped last word in continuous speech, with the sound: a subtitle appears before the word before it is over. Nothing the old cue
// times (from the first word to the last, held to the next) masked in a line made by hand or edited over it may be readable.
{
  const load2 = load(path.join(__dirname, '../src/lib/silence.ts'))
  let seed = 11
  const rnd = () => { seed = (seed + 0x6d2b79f5) >>> 0; let t = seed; t = Math.imul(t ^ (t >>> 15), t | 1); t ^= t + Math.imul(t ^ (t >>> 7), t | 61); return ((t ^ (t >>> 14)) >>> 0) / 4294967296 }
  const pick = (a) => a[Math.floor(rnd() * a.length)]
  const vocab = ['Dan', 'Daniel', 'friend', 'met', 'our', 'Then', 'we', 'left', 'I', 'secret', 'דני', 'לדני', 'שרון', 'כן', 'Ron']
  const spell = (w) => pick([w, w, w.replace(/[.]/, ''), w.replace(/[.]/, '') + 'iel', w.slice(0, 3) + 'x', 'D-man', 'דניאל', 'Bob'])
  let checked = 0, lost = 0
  for (let round = 0; round < 6000; round++) {
    let t = 0.3 + rnd()
    const words = []
    for (let s = 0, ns = 2 + Math.floor(rnd() * 3); s < ns; s++) {
      for (let i = 0, n = 1 + Math.floor(rnd() * 5); i < n; i++) {
        const last = i === n - 1, len = last || rnd() < 0.3 ? 0.06 + rnd() * 0.14 : 0.2 + rnd() * 0.4
        words.push({ text: ' ' + pick(vocab) + (last ? '.' : ''), start: +t.toFixed(3), end: +(t + len).toFixed(3) })
        t += len + (rnd() < 0.7 ? 0 : rnd() * 0.3)
      }
    }
    const db = Float32Array.from({ length: Math.ceil((t + 2) * 50) }, (_, i) => (words.some((w) => i * 0.02 >= w.start && i * 0.02 < w.end) ? -20 : -60))
    const mw = pick([0, 0, 1, 2, 3])
    const made = wordsToCues(words, mw, 0, t + 2, rnd() < 0.8 ? { db, thr: load2.quietBelow(db) } : undefined)
    // the same subtitles with the old times
    const first = (c) => words[c.wi[0]].start, last = (c) => words[c.wi[c.wi.length - 1]].end
    const old = made.map((c, i) => ({ ...c, start: first(c), end: made[i + 1] ? (first(made[i + 1]) - last(c) < 1 ? first(made[i + 1]) : last(c) + 0.5) : last(c) + 0.5 }))
    const d = Math.floor(rnd() * made.length)
    const dw = made[d].wi[made[d].wi.length - 1]
    const b = new Set([dw])
    const typed = made[d].text.split(' ').map((x, p) => (made[d].wi[p] === dw ? spell(x) : x)).join(' ')
    const byHand = (cues, hand) => {
      const rest = cues.filter((_, i) => i !== d), at = cues[d].start, next = rest.find((c) => c.start > at), end = Math.min(at + 2, next ? next.start : at + 2)
      if (rest.some((c) => at >= c.start && at < c.end) || end - at < 0.3) return null
      const c = { id: 1e6, start: at, end, text: typed, wi: hand(rest, words, at, end) }
      return [c, ...rest]
    }
    const extra = spell(words[dw].text.trim())
    const edited = (cues, k) => cues.filter((_, i) => i !== d).map((c) => (c.id === made[k].id ? { ...c, text: c.text + ' ' + extra } : c))
    const both = []
    const o = byHand(old, unownedIn), n = byHand(made, handWords)
    // (only the tokens typed for the bleeped word)
    if (o && n) both.push([o[0], o, n[0], n, (p) => b.has(made[d].wi[p])])
    for (const k of [d - 1, d + 1]) {
      if (!made[k]) continue
      const oc = edited(old, k), nc = edited(made, k), at = made[k].wi.length
      both.push([oc.find((c) => c.id === made[k].id), oc, nc.find((c) => c.id === made[k].id), nc, (p) => p >= at])
    }
    for (const [oc, ocs, nc, ncs, ofTheWord] of both) {
      const was = maskCue(oc, words, b, orphansOf(ocs, b, words)).split(/\s+/), now = maskCue(nc, words, b, orphansOf(ncs, b, words)).split(/\s+/)
      was.forEach((tk, p) => {
        if (!tk.includes('****') || !ofTheWord(p)) return
        checked++
        if (!(now[p] ?? '').includes('****')) { lost++; if (lost <= 3) console.log('SHOWS', { words: words.map((w) => [w.text.trim(), w.start, w.end]), deleted: d, was, now }) }
      })
    }
  }
  console.log('short last words: masked before', checked, 'readable now', lost)
  if (lost) fail(lost + ' tokens readable that the old cue times masked')
  if (checked < 1000) fail('the random test did too little: ' + checked)
}
console.log('PASS')

// ---- cue times apart from the words: nothing the old rule hid may show after lines are deleted, typed again by hand or edited
// The old rule, frozen here: a line is shown from its first word to its last (held to the next line when close, else half a second
// on), a line made by hand holds the unowned words that start in its own time, and a line is judged over its own time only. The same
// user actions, with the same typed text, are done on both and compared case by case. The sound is not the word times: the
// recognizer's times are off by up to 0.2 s either way, a word can start in silence and speech can run on for up to a second.
{
  const Si = load(path.join(__dirname, '../src/lib/silence.ts'))
  let seed = 1
  const rnd = () => { seed = (seed + 0x6d2b79f5) >>> 0; let t = seed; t = Math.imul(t ^ (t >>> 15), t | 1); t ^= t + Math.imul(t ^ (t >>> 7), t | 61); return ((t ^ (t >>> 14)) >>> 0) / 4294967296 }
  const ri = (a, b) => a + Math.floor(rnd() * (b - a + 1)), pick = (a) => a[ri(0, a.length - 1)]
  const vocab = 'Dan Daniel friend met our Then we left secret house river table window seven yellow דני לדני שרון בית שולחן כן חלון ירוק Ron office yesterday'.split(' ')
  const got = { judged: 0, lost: [], ownLine: [], untouchedLost: [], warnsNew: 0, warnsOld: 0 }
  for (let no = 0; no < 2500; no++) {
    let t = rnd() < 0.15 ? 0 : 0.3 + rnd()
    const ws = []
    for (let s = 0, ns = ri(2, 4); s < ns; s++) {
      for (let i = 0, n = ri(1, 9); i < n; i++) {
        const len = rnd() < 0.25 ? ri(60, 200) / 1000 : ri(200, 600) / 1000
        ws.push({ text: ' ' + pick(vocab) + (i === n - 1 ? '.' : ''), start: +t.toFixed(3), end: +(t + len).toFixed(3) })
        t += len + (rnd() < 0.8 ? 0 : rnd() * 0.3)
      }
      if (rnd() < 0.6) t += rnd() * 1.8
    }
    const tot = t + 2
    const speech = []
    for (const w of ws) { const p = speech[speech.length - 1]; if (p && w.start - p[1] < 0.05) p[1] = w.end; else speech.push([w.start, w.end]) }
    for (const s of speech) { s[0] += rnd() < 0.15 ? 0.2 + rnd() * 0.25 : (rnd() - 0.5) * 0.4; s[1] += (rnd() - 0.5) * 0.4 + (rnd() < 0.25 ? rnd() : 0) }
    const db = Float32Array.from({ length: Math.ceil(tot * 50) }, (_, i) => (speech.some(([a, b]) => i * 0.02 >= a && i * 0.02 < b) ? -20 : -60))
    const maxWords = pick([0, 0, 0, 1, 3, 5])
    const made = wordsToCues(ws, maxWords, 0, tot, rnd() < 0.85 ? { db, thr: Si.quietBelow(db) } : undefined)
    const first = (c) => ws[c.wi[0]].start, last = (c) => Math.max(...c.wi.map((k) => ws[k].end))
    const old = made.map((c, i) => {
      const next = made[i + 1] && first(made[i + 1])
      const e = Math.max(next !== undefined && next - last(c) < 1 ? next : last(c) + 0.5, first(c) + 0.8)
      return { ...c, start: first(c), end: next === undefined ? Math.min(e, Math.max(tot, first(c) + 0.2)) : Math.max(Math.min(e, next), first(c)) }
    })
    // what the user does, the same on both
    const d = ri(0, made.length - 1), gone = new Set([d])
    if (rnd() < 0.2 && d > 0) gone.add(d - 1)
    if (rnd() < 0.2 && d + 1 < made.length) gone.add(d + 1)
    const wiD = made[d].wi
    const bw = pick(rnd() < 0.6 ? [wiD[0], wiD[wiD.length - 1]] : wiD)
    const b = new Set([bw])
    const plain = ws[bw].text.trim().replace(/[.?!,]+$/, '')
    const typed = pick([plain, plain + 'iel', plain.slice(0, 3) + 'x', 'D-man', 'דניאל', 'Bob', 'the-boss'])
    const spoken = [...gone].sort((x, y) => x - y).flatMap((i) => made[i].wi)
    const mid = (k) => (ws[k].start + ws[k].end) / 2
    const text = (list) => list.map((k) => (k === bw ? typed : ws[k].text.trim())).join(' ')
    const where = ri(0, 2), off = rnd() * 1.1 - 0.6, frac = rnd(), lines = 1 + ri(0, 3), gap = rnd() * 1.6, atEnd = rnd() < 0.8
    const run = (L, own, judgeLine) => {
      const out = new Map()
      const rest = L.filter((_, i) => !gone.has(i))
      const judge = (kind, cues, line, pos) => {
        const orphans = orphansOf(cues, b, ws)
        const of = (c) => judgeLine(c, ws, b, orphans)
        const r = of(line)
        out.set(kind, { said: line.text, mask: r.masked.has(pos), warn: r.warn, any: cues.some((c) => of(c).warn) })
      }
      // untouched lines
      const orphans = orphansOf(rest, b, ws)
      const untouched = rest.map((c) => judgeLine(c, ws, b, orphans))
      // a neighbour edited to hold the word
      for (const [kind, c] of [['editPrev', [...L.slice(0, d)].reverse().find((x) => rest.includes(x))], ['editNext', L.slice(d + 1).find((x) => rest.includes(x))]]) {
        if (!c) continue
        const tk = c.text.split(' '), pos = (kind === 'editPrev') === atEnd ? tk.length : 0
        tk.splice(pos, 0, typed)
        const e = { ...c, text: tk.join(' ') }
        judge(kind, rest.map((x) => (x === c ? e : x)), e, pos)
      }
      let id = 100000
      const add = (cs, time, len) => {
        time = Math.max(0, time)
        if (cs.some((c) => time >= c.start && time < c.end)) return null
        const next = [...cs].sort((x, y) => x.start - y.start).find((c) => c.start > time)
        const end = Math.min(time + len, next ? next.start : time + len)
        return end - time < 0.3 ? null : { id: id++, start: time, end, text: '', wi: own(cs, ws, time, end) }
      }
      const at = [L[d].start, ws[wiD[0]].start + off, ws[wiD[0]].start + frac * (ws[wiD[wiD.length - 1]].end - ws[wiD[0]].start)][where]
      const put = (cs, c) => [...cs, c].sort((x, y) => x.start - y.start)
      // the deleted lines typed again: as one line, as several, as several short ones
      for (const [kind, n, len] of [['one', 1, 2], ['many', lines + 1, 2], ['short', 8, 0.6 + frac]]) {
        let cs = rest, time = at
        const said = new Set(), mine = []
        for (let i = 0; i < n; i++) {
          const c = add(cs, time, len)
          if (!c) break
          const list = spoken.filter((k) => !said.has(k) && mid(k) >= Math.max(0, time) && mid(k) < time + len)
          list.forEach((k) => said.add(k))
          time = c.end
          if (!list.length) continue
          c.text = text(list)
          cs = put(cs, c)
          mine.push([c, list])
        }
        for (const [c, list] of mine) if (list.includes(bw)) judge(kind, cs, c, list.indexOf(bw))
      }
      // the word typed into a new line before the deleted words, inside them, or after them
      for (const [kind, time] of [['before', ws[wiD[0]].start - 1.2 - gap], ['inside', ws[wiD[0]].start + frac * (ws[wiD[wiD.length - 1]].end - ws[wiD[0]].start)], ['after', ws[wiD[wiD.length - 1]].end + gap]]) {
        const c = add(rest, time, 2)
        if (!c) continue
        const list = spoken.filter((k) => mid(k) >= c.start && mid(k) < c.start + 2)
        if (!list.includes(bw)) list.push(bw)
        c.text = text(list)
        judge(kind, put(rest, c), c, list.indexOf(bw))
      }
      return { out, untouched }
    }
    const now = run(made, handWords, (c, w, bb, o) => { const masks = toks(maskCue(c, w, bb, o)); return { masked: new Set(masks.flatMap((x, p) => (x.includes('****') ? [p] : []))), warn: maskWarning(c, w, bb, o) } })
    const was = run(old, unownedIn, S.analyseOwnTime)
    for (const [kind, z] of was.out) {
      const a = now.out.get(kind)
      // (A line's words depend on its time: only the same typed text is the same action.)
      if (!a || a.said !== z.said) continue
      got.judged++
      if ((z.mask || z.warn) && !a.mask && !a.any) got.lost.push(`${no}:${kind}`)
      if ((z.mask || z.warn) && !a.mask && !a.warn) got.ownLine.push(`${no}:${kind}`)
    }
    now.untouched.forEach((r, i) => {
      if (r.warn) got.warnsNew++
      if (was.untouched[i].warn) got.warnsOld++
      for (const p of was.untouched[i].masked) if (!r.masked.has(p)) got.untouchedLost.push(`${no}:${i}.${p}`)
    })
  }
  console.log('against the old rule:', JSON.stringify({ judged: got.judged, readableNowhereWarned: got.lost, ownLine: got.ownLine, untouchedLost: got.untouchedLost, untouchedWarns: [got.warnsNew, got.warnsOld] }))
  if (got.judged < 8000) fail(`the comparison judged too little: ${got.judged}`)
  eq('the old rule hid it on that line, now readable with no warning anywhere', got.lost, [])
  eq('the old rule hid it on that line, now readable with no warning on it', got.ownLine, [])
  eq('untouched lines the old rule masked', got.untouchedLost, [])
  if (got.warnsNew > got.warnsOld) fail(`more warnings on untouched lines than the old rule: ${got.warnsNew} > ${got.warnsOld}`)
}

// ---- the same, by hand-picked cases
{
  const Si = load(path.join(__dirname, '../src/lib/silence.ts'))
  const env = (tot, sp) => { const db = Float32Array.from({ length: tot * 50 }, (_, i) => (sp.some(([a, z]) => i * 0.02 >= a && i * 0.02 < z) ? -20 : -60)); return { db, thr: Si.quietBelow(db) } }
  const view = (cues, ws, b) => { const o = orphansOf(cues, b, ws); return cues.map((c) => ({ text: maskCue(c, ws, b, o), warn: maskWarning(c, ws, b, o) })) }
  const hand = (cs, ws, at, id, maxEnd) => { const next = cs.find((c) => c.start > at), end = Math.min(at + 2, next ? next.start : maxEnd); return { id, start: at, end, text: '', wi: handWords(cs, ws, at, end) } }
  // The recognizer starts the bleeped first word 0.4 s early, in the pause, so the line appears after it; typed again by hand there.
  {
    const ws = W([['Hello', 0.5, 0.9], ['there.', 0.9, 1.4], ['Danny', 2.6, 3.3], ['told', 3.3, 3.7], ['us.', 3.7, 4.2], ['Then', 5.2, 5.7], ['left.', 5.7, 6.2]])
    const cues = wordsToCues(ws, 0, 0, 8, env(8, [[0.5, 1.4], [3.0, 4.2], [5.2, 6.2]]))
    const rest = [cues[0], cues[2]], b = new Set([2])
    for (const name of ['Danny', 'Bob', 'דני']) {
      const c = hand(rest, ws, cues[1].start, 900, 8)
      c.text = `${name} told us.`
      const v = view([rest[0], c, rest[1]], ws, b)[1]
      if (!v.text.startsWith('****') && !v.warn) fail(`straddling first word, typed ${name}: ${v.text}`)
    }
  }
  // A 5 s line deleted and typed again as two: the bleeped word in the second.
  {
    const said = 'so yesterday we all went down to the office Danny said and he told us what to do next.'.split(' ')
    const ws = W([...said.map((x, i) => [x, +(1 + i * 0.3).toFixed(3), +(1.3 + i * 0.3).toFixed(3)]), ['Then', 7.7, 8.2], ['left.', 8.2, 8.7]])
    const cues = wordsToCues(ws, 0, 0, 10, env(10, [[1, 6.7], [7.7, 8.7]]))
    const b = new Set([9])
    for (const name of ['Danny', 'Dani', 'the-boss', 'Bob']) {
      let cs = cues.filter((c) => c.wi[0] >= said.length)
      const one = hand(cs, ws, cues[0].start, 901, 10)
      one.text = 'so yesterday we all went down to'
      cs = [one, ...cs]
      const two = hand(cs, ws, one.end, 902, 10)
      two.text = `the ${name} office and he told`
      const v = view([one, two, ...cs.slice(1)], ws, b)[1]
      if (v.text.includes(name) && !v.warn) fail(`typed as two lines, ${name}: ${v.text}`)
    }
  }
}
