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
