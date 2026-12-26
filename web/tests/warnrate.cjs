// Warning rate of the mask check on realistic small edits of one subtitle (1-2 bleeped words): a subtitle that still hides the bleeped word must
// not be flagged (under 3% for a typo, an ASR fix, an added word and a deleted filler). Pure: no browser. Run: node tests/warnrate.cjs
let seed = 3
const path = require('path'), fs = require('fs'), ts = require('typescript')
const load = (f) => { const code = ts.transpileModule(fs.readFileSync(path.join(__dirname, '../src/lib/', f), 'utf8'), { compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022 } }).outputText; const m = { exports: {} }; new Function('module', 'exports', 'require', code)(m, m.exports, (name) => (name.startsWith('.') && name.endsWith('.ts') ? load(path.join(path.dirname(f), name)) : {})); return m.exports }
const S = load('subtitles.ts')
const rnd = () => { seed |= 0; seed = (seed + 0x6D2B79F5) | 0; let t = Math.imul(seed ^ (seed >>> 15), 1 | seed); t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t; return ((t ^ (t >>> 14)) >>> 0) / 4294967296 }
const pick = (a) => a[Math.floor(rnd() * a.length)]
const SENT = [
  'אז דני אמר לי שהוא יבוא מחר בבוקר', 'אני לא מאמין שיוסי עשה את זה שוב', 'תגיד לאבי שהמפקד מחכה לו בחדר', 'היא אמרה שהבית של משה נמצא ליד הים',
  'ואז הוא צעק עליי מול כל החבר׳ה', 'שמעתי שרונית עברה לגור בתל אביב עם המשפחה', 'בוא נלך לאכול אצל סבתא של נועה', 'זה לא בסדר מה שאמרת לי אתמול בערב',
  'so john told me he would come tomorrow', 'i cannot believe kate did that again', 'tell mike the boss is waiting for him', 'we went to the beach with sarah and her dog',
  'قال محمد إنه سيأتي غدا صباحا', 'يا أحمد تعال هنا بسرعة',
]
const FILL = ['אממ', 'כאילו', 'um', 'like', 'يعني']
const ADD = ['באמת', 'גם', 'really', 'also', 'جدا']
const typo = (w) => { if (w.length < 3) return w + w[0]; const i = 1 + Math.floor(rnd() * (w.length - 2)); return w.slice(0, i) + w[i + 1] + w[i] + w.slice(i + 2) }
const KINDS = {
  'typo fix (other word)': (tk, b) => { const c = tk.map((_, i) => i).filter((i) => !b.has(i)); const i = pick(c); tk[i] = typo(tk[i]) },
  'asr fix: other word replaced': (tk, b) => { const c = tk.map((_, i) => i).filter((i) => !b.has(i)); tk[pick(c)] = pick(['ספר', 'בית', 'house', 'كتاب', 'מחר', 'tomorrow']) },
  'punctuation added': (tk) => { const i = Math.floor(rnd() * tk.length); tk[i] += pick([',', '.', '?', '!']) },
  'punct after bleeped': (tk, b) => { const i = pick([...b]); tk[i] += pick([',', '.', '?', '!']) },
  'word added': (tk) => { tk.splice(Math.floor(rnd() * (tk.length + 1)), 0, pick(ADD)) },
  'word added next to bleeped': (tk, b) => { const i = pick([...b]); tk.splice(i + (rnd() < 0.5 ? 0 : 1), 0, pick(ADD)) },
  'filler deleted (other word)': (tk, b) => { const c = tk.map((_, i) => i).filter((i) => !b.has(i)); tk.splice(pick(c), 1) },
  'capitalize first': (tk) => { tk[0] = tk[0][0].toUpperCase() + tk[0].slice(1) },
  'quote marks around sentence': (tk) => { tk[0] = '"' + tk[0]; tk[tk.length - 1] += '"' },
  'bleeped respelled': (tk, b) => { const i = pick([...b]); tk[i] = typo(tk[i]) },
  'prefix+quote typed (bleeped)': (tk, b) => { const i = pick([...b]); const q = pick(['"', "'", "''", '(', '`']); tk[i] = 'ל' + q + tk[i] + (q === '(' ? ')' : q) },
  'prefix+quote typed (other word)': (tk, b) => { const c = tk.map((_, i) => i).filter((i) => !b.has(i)); const i = pick(c); const q = pick(['"', "'", "''", '(', '`']); tk[i] = 'ל' + q + tk[i] + (q === '(' ? ')' : q) },
  'bleeped deleted': (tk, b) => { tk.splice(pick([...b]), 1) },
  'two edits: typo + add': (tk, b) => { KINDS['typo fix (other word)'](tk, b); tk.push(pick(ADD)) },
}
const N = 3000
const LIMIT = ['typo fix (other word)', 'asr fix: other word replaced', 'word added', 'filler deleted (other word)', 'prefix+quote typed (other word)']
// The bleeped word typed with a prefix and a quote is always masked (no leak, whatever it warns).
const ALWAYS_MASKED = ['prefix+quote typed (bleeped)']
for (const [kind, f] of Object.entries(KINDS)) {
  seed = 3; let w = 0
  for (let it = 0; it < N; it++) {
    const s = pick(SENT).split(' ')
    const words = s.map((x, k) => ({ text: ' ' + x, start: k * 0.4, end: k * 0.4 + 0.3 }))
    const nb = rnd() < 0.7 ? 1 : 2
    const bleeped = new Set(); while (bleeped.size < Math.min(nb, s.length - 1)) bleeped.add(Math.floor(rnd() * s.length))
    const tk = s.slice(); f(tk, bleeped)
    const cue = { id: 1, start: 0, end: s.length * 0.4, text: tk.join(' '), wi: words.map((_, k) => k) }
    if (S.maskWarning(cue, words, bleeped, S.orphansOf([cue], bleeped))) w++
    if (ALWAYS_MASKED.includes(kind) && S.maskCue(cue, words, bleeped, S.orphansOf([cue], bleeped)).split('****').length - 1 !== bleeped.size) { console.error('FAIL a bleeped word shows (' + kind + '): ' + cue.text); process.exit(1) }
  }
  const rate = 100 * w / N
  console.log(kind.padEnd(30), rate.toFixed(1) + '%')
  if (LIMIT.includes(kind) && rate >= 3) { console.error('FAIL warning rate too high for ' + kind); process.exit(1) }
}

// A subtitle made by hand (no words of its own) and a deleted subtitle's word typed back, on a recording of common words with a few names, two of them
// bleeped: how often the export asks first for a subtitle that holds no bleeped word. Words said unbleeped are "heard" and never warn. Seeded, pure.
const COMMON = {
  en: 'the be to of and a in that have I it for not on with he as you do at this but his by from they we say her she or an will my one all would there their what so up out if about who get which go me when make can like time no just him know take people into year your good some could them see other than then now look only come its over think also back after use two how our work first well way even new want because any these give day most us'.split(' '),
  he: 'אני את הוא היא זה לא כן מה של על עם גם אז יש אין כל אבל רק עוד היה אמר לי לו שלו שלי טוב בית יום עכשיו פה שם איך למה כי אם הם אנחנו אתה מאוד ממש בוא תגיד ראיתי הלך'.split(' '),
}
const NAMES = {
  en: ['Dani', 'Ronen', 'Yossi', 'Kfir', 'Gaza', 'Shira', 'Avi', 'Maya', 'Tal', 'Noa', 'Omer', 'Golani'],
  he: ['דני', 'יוסי', 'אבי', 'שירה', 'מאיה', 'טל', 'נועה', 'עומר', 'רונן', 'כפיר', 'דן', 'גל'],
}
// [hand-made cue, far orphan] limits in percent, by language and length of the recording (measured: en 10.2/2.3, 2.6/1.1; he 11.0/3.5, 0.8/0.4; a short recording has few heard words).
const BUDGET = { en: { 40: [12, 4], 200: [3.5, 2] }, he: { 40: [12, 5], 200: [1.5, 1] } }
const M = 4000
for (const lang of ['en', 'he']) for (const n of [40, 200]) {
  const common = COMMON[lang], names = NAMES[lang]
  const zipf = () => common[Math.min(common.length - 1, Math.floor(common.length * Math.pow(rnd(), 2.2)))]
  seed = 5
  let hm = 0, fo = 0, cnt = 0
  for (let it = 0; it < M; it++) {
    const words = []; let t = 0
    for (let k = 0; k < n; k++) { words.push({ text: ' ' + (rnd() < 0.08 ? pick(names) : zipf()), start: +t.toFixed(3), end: +(t + 0.3).toFixed(3) }); t += 0.35 }
    const bleeped = new Set()
    while (bleeped.size < 2) { const k = Math.floor(rnd() * n); words[k].text = ' ' + pick(names); bleeped.add(k) }
    if (S.withCovered(words, bleeped).size !== bleeped.size) continue
    const cues = []
    for (let c = 0; c < Math.floor(n / 5); c++) { const wi = [0, 1, 2, 3, 4].map((x) => c * 5 + x); cues.push({ id: c + 1, start: words[wi[0]].start, end: words[wi[4]].end, text: wi.map((k) => words[k].text.trim()).join(' '), wi }) }
    cnt++
    const hand = { id: 99, start: t + 1, end: t + 3, text: [zipf(), zipf(), zipf(), zipf()].join(' '), wi: [] }
    if (S.maskWarning(hand, words, bleeped, S.orphansOf([...cues, hand], bleeped, words))) hm++
    // the subtitle that held a bleeped word was deleted; another one gets a common word added
    const holder = cues.find((c) => c.wi.some((k) => bleeped.has(k)))
    const left = cues.filter((c) => c !== holder)
    if (!holder) continue
    const orph = S.orphansOf(left, bleeped, words)
    const c3 = left[Math.floor(rnd() * left.length)]; const tk = c3.text.split(' '); tk.splice(Math.floor(rnd() * (tk.length + 1)), 0, zipf())
    if (S.maskWarning({ ...c3, text: tk.join(' ') }, words, bleeped, orph)) fo++
  }
  const [a, b] = [100 * hm / cnt, 100 * fo / cnt]
  console.log(`${lang} ${String(n).padStart(3)} words: hand-made cue ${a.toFixed(1)}%, far orphan + 1 word ${b.toFixed(1)}%`)
  if (a >= BUDGET[lang][n][0] || b >= BUDGET[lang][n][1]) { console.error('FAIL warning rate too high for ' + lang + ' ' + n + ' words'); process.exit(1) }
}
console.log('warnrate ok')
