// Russian subtitles' pure parts (the app's SubLanguagesTest has the same cases): the script, what is translated, how words are
// compared (ё and stress marks), fillers, templates; and Persian from an older version, which is kept but never translated. Pure (no browser). Run: node tests/russian.cjs
const assert = require('assert')
const path = require('path')
const fs = require('fs')
const ts = require('typescript')
const load = (f) => {
  const code = ts.transpileModule(fs.readFileSync(path.join(__dirname, '../src/lib/' + f), 'utf8'), { compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022 } }).outputText
  const mod = { exports: {} }
  new Function('module', 'exports', 'require', code)(mod, mod.exports, (name) => (name.startsWith('.') && name.endsWith('.ts') ? load(path.join(path.dirname(f), name)) : {}))
  return mod.exports
}
const { guessLang, translatableFrom, LANG_NAMES } = load('translate.ts')
const { normWord, maskCue } = load('subtitles.ts')
const { isFiller } = load('silence.ts')

assert.deepStrictEqual(LANG_NAMES.map((l) => l[0]), ['he', 'en', 'ar', 'ru'])
assert.strictEqual(guessLang('Привет, мир'), 'ru')
assert.strictEqual(guessLang('Это мой iPhone'), 'ru')
assert.strictEqual(guessLang('Hello world Привет'), 'en')
assert.strictEqual(guessLang('שלום עולם'), 'he')
assert.strictEqual(guessLang('سلام چطوری'), 'fa')
assert.ok(translatableFrom('ru') && !translatableFrom('fa'))
// Persian is told by a clear share of evidence over the whole text, never by one letter (the app's SubLanguagesTest has the same texts).
for (const ar of ['وصلت السيارة إلى الگراج', 'هذا الگراج كبير جدا', 'نحن نأكل پيتزا كل يوم', 'أین السیارة الجدیدة یا صدیقی', 'ذهبنا الی المدرسة فی الصباح', 'مرحبا بکم']) assert.strictEqual(guessLang(ar), 'ar', ar)
for (const fa of ['ما پروژه را در سال 2027 افتتاح می‌کنیم', 'سلام چطوری', 'امروز خانه جدید را به شما نشان می‌دهیم', 'این خیلی خوب است']) assert.strictEqual(guessLang(fa), 'fa', fa)
// Persian written without half spaces, and the words of it that Arabic also has.
const noHalf = ['سلام امروز هوا در تهران سرد بود', 'و مردم در خانه ماندند', 'فردا هم باران می بارد']
for (const fa of [noHalf.join(' '), noHalf[0], noHalf[2]]) assert.strictEqual(guessLang(fa), 'fa', fa)
for (const ar of ['هم هنا', 'اين رحت', 'هاي شنو', 'ها شلونك', 'اما بعد', 'به ناخذ', 'تا', 'هم ما يدرون', 'ذهب الولد إلى البيت وأخذ به', 'هم في المدرسة اما انا فلا']) assert.strictEqual(guessLang(ar), 'ar', ar)
// All the subtitles together: one short line of an Arabic video doesn't decide.
assert.strictEqual(guessLang(['وصلت السيارة إلى البيت', 'پيتزا', 'شكرا'].join(' ')), 'ar')

assert.strictEqual(normWord('«АЛЁНА»,'), 'алена')
assert.strictEqual(normWord('Але\u0301на'), 'алена')
assert.strictEqual(normWord('Але\u0308на'), 'алена')
assert.strictEqual(normWord('Ѝ'), 'и')
// Other scripts are compared as before.
assert.strictEqual(normWord('Café'), 'café')
assert.strictEqual(maskCue({ id: 1, start: 0, end: 1, text: 'Ёлка стоит', wi: [0, 1] }, [{ text: 'елка', start: 0, end: 0.5 }, { text: 'стоит', start: 0.5, end: 1 }], new Set([0]), []), '**** стоит')

for (const w of ['эм', 'Эээ,', 'ммм', 'хм…']) assert.ok(isFiller(w), w)
// "мм" after a number is millimetres.
for (const w of ['мм', 'это', 'а']) assert.ok(!isFiller(w), w)

// A template saved with Persian detects the language.
const { templateFromJson, languageName } = load('template.ts')
assert.strictEqual(templateFromJson({ id: 'a', subs: { language: 'fa' } }).subs.language, 'auto')
assert.strictEqual(templateFromJson({ id: 'a', subs: { language: 'ru' } }).subs.language, 'ru')
assert.strictEqual(languageName('ru'), 'russian')

console.log('russian ok')
