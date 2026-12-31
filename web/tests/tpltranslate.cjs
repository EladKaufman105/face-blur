// A template's translation, as the app's: the template editor's "Add a translation" switch (and,
// with it, the four choices of what the video shows), the switch shown on the ready screen with
// the template, and the translation made in automatic processing - "save straight away" (a batch of
// one) and the editor the template opens - or a note when the browser has no translator.
// No model is downloaded: the speech worker is replaced by one that answers with fixed words, and
// the browser's translator (Chrome's Translator API, with no language packs in a test browser) by a
// stub - or taken away, as in a browser that has none.
// Run: node tests/tpltranslate.cjs <url> <video with speech> <out dir>
const { chromium } = require('playwright')
const fs = require('fs')
const F = require('./flow.cjs')
const [, , base, video, out] = process.argv

// Two sentences (a pause between them): two subtitles.
const WORDS = [
  { start: 0.4, end: 0.8, text: 'שלום' }, { start: 0.9, end: 1.3, text: 'לכולם' },
  { start: 2.6, end: 3.0, text: 'מה' }, { start: 3.1, end: 3.6, text: 'שלומכם' },
]
const FAKE_WORKER = `self.onmessage = () => {
  self.postMessage({ type: 'audio' })
  self.postMessage({ type: 'transcribe', progress: 0.5 })
  self.postMessage({ type: 'done', words: ${JSON.stringify(WORDS)}, device: 'fake', ms: { load: 1, recognize: 1, first: 0, decode: 0, after: 0, tokens: 0 } })
}`
// The browser's translator: each text marked with its target language; every call is recorded.
const STUB = () => {
  window.__tr = []
  globalThis.Translator = {
    availability: async () => 'available',
    create: async (o) => {
      window.__tr.push({ create: [o.sourceLanguage, o.targetLanguage] })
      return { translate: async (s) => { window.__tr.push({ text: s }); return `[${o.targetLanguage}] ${s}` }, destroy() {} }
    },
  }
}
const SEED = { v: 1, id: 'tptr', name: 'עם תרגום', group: 'USER', blur: { none: true }, subs: { create: true, language: 'he', translate: false, burn: 'ORIGINAL', saveSrt: false } }

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const b = await chromium.launch()
  const logs = []
  let cur = null
  const fail = (m) => { throw new Error(m) }
  const newPage = async (translator) => {
    const ctx = await b.newContext({ viewport: { width: 1280, height: 860 }, locale: 'he-IL', acceptDownloads: true })
    await ctx.route(/huggingface\.co|\.hf\.co/, (r) => r.abort())
    await ctx.route(/subs\.worker[^/]*\.js(\?.*)?$/, (r) => r.fulfill({ status: 200, contentType: 'text/javascript', body: FAKE_WORKER }))
    await ctx.addInitScript(translator ? STUB : () => { delete globalThis.Translator })
    const p = await ctx.newPage()
    p.on('console', (m) => logs.push(`[${m.type()}] ${m.text()}`))
    p.on('pageerror', (e) => logs.push(`[pageerror] ${e.message}`))
    return p
  }
  /** The template seeded in the browser's store (as the settings would keep it). */
  const seed = (p, row) => p.evaluate(async (row) => {
    await new Promise((r) => setTimeout(r, 300))
    const name = (await indexedDB.databases()).map((d) => d.name).find((n) => /templates/.test(n))
    const db = await new Promise((res, rej) => { const r = indexedDB.open(name); r.onsuccess = () => res(r.result); r.onerror = () => rej(r.error) })
    await new Promise((res) => { const t = db.transaction('user', 'readwrite'); t.objectStore('user').put({ json: row, at: Date.now() }, row.id); t.oncomplete = res })
    db.close()
  }, row)
  const stored = (p) => p.evaluate(async () => {
    const name = (await indexedDB.databases()).map((d) => d.name).find((n) => /templates/.test(n))
    const db = await new Promise((res, rej) => { const r = indexedDB.open(name); r.onsuccess = () => res(r.result); r.onerror = () => rej(r.error) })
    const v = await new Promise((res) => { const g = db.transaction('user').objectStore('user').get('tptr'); g.onsuccess = () => res(g.result) })
    db.close()
    return v?.json ?? null
  })
  /** The subtitles of every project kept in the browser. */
  const projectCues = (p) => p.evaluate(async () => {
    const name = (await indexedDB.databases()).map((d) => d.name).find((n) => /projects/.test(n))
    if (!name) return []
    const db = await new Promise((res, rej) => { const r = indexedDB.open(name); r.onsuccess = () => res(r.result); r.onerror = () => rej(r.error) })
    const all = await new Promise((res) => { const g = db.transaction('state').objectStore('state').getAll(); g.onsuccess = () => res(g.result) })
    db.close()
    return all.map((s) => (s?.cues ?? []).map((c) => ({ text: c.text, tr: c.tr, trs: c.trs })))
  })
  const sep = base.includes('?') ? '&' : '?'
  const url = `${base}${sep}subswatch=30`
  try {
    // ---- the template editor: "Add a translation" under "create subtitles", and what the video shows with it
    {
      const p = (cur = await newPage(true))
      await p.goto(url)
      await p.waitForTimeout(800)
      await seed(p, SEED)
      await p.reload()
      await p.waitForTimeout(800)
      await p.click('.settings-btn')
      await p.click('.templates-row')
      await p.waitForSelector('.tpl-item[data-tpl="tptr"]')
      await p.click('.tpl-item[data-tpl="tptr"] .tpl-edit')
      await p.waitForSelector('.tpl-sheet .tpl-translate')
      if ((await p.$$('.tpl-burn button')).length !== 2) fail('with no translation the video has two choices')
      await p.click('.tpl-translate')
      await p.waitForFunction(() => document.querySelectorAll('.tpl-burn button').length === 4)
      // No language is chosen for the person: nothing selected, the spoken language not offered, and no save until one is picked.
      if (await p.$('.tpl-translate-to button.on')) fail('a translation language was chosen for the person')
      const offered = await p.$$eval('.tpl-translate-to button', (bs) => bs.map((b) => b.textContent))
      if (offered.length !== 3 || offered.includes('עברית')) fail('the spoken language should not be offered: ' + offered)
      if (!(await p.$eval('.tpl-save', (e) => e.disabled))) fail('saved with a translation and no language')
      if ((await p.textContent('.tpl-save-why').catch(() => null)) !== 'בחר לאיזו שפה לתרגם.') fail('the disabled Save does not say why')
      // (A language other than English, which is what the old automatic would give: the template's own must be used.)
      await p.click('.tpl-translate-to button:has-text("רוסית")')
      if (await p.$('.tpl-save-why')) fail('the reason stays with a language chosen')
      await p.click('.tpl-burn button[data-burn="BOTH"]')
      await p.screenshot({ path: `${out}/1_editor.png` })
      // Off and on again: a choice that needs the translation goes back to the spoken text.
      await p.click('.tpl-translate')
      await p.waitForFunction(() => document.querySelectorAll('.tpl-burn button').length === 2)
      await p.click('.tpl-translate')
      if (!(await p.$('.tpl-burn button[data-burn="ORIGINAL"].on'))) fail('switched off, the video should show the spoken text')
      await p.click('.tpl-burn button[data-burn="BOTH"]')
      await p.click('.tpl-save')
      await p.waitForSelector('.tpl-sheet', { state: 'detached' })
      const j = await stored(p)
      console.log('stored:', JSON.stringify(j?.subs))
      if (j?.subs?.translate !== true || j?.subs?.translateTo !== 'ru' || j?.subs?.burn !== 'BOTH') fail('the translation was not saved: ' + JSON.stringify(j?.subs))

      // ---- the editor: the template applied there translates the subtitles it makes
      await p.goto(url)
      await p.waitForTimeout(800)
      await p.setInputFiles('.hero input[type=file]', video)
      await p.waitForSelector('.editor .tabs', { timeout: 60000 })
      await F.applyTemplate(p, 'tptr')
      if (await p.$('.speech-ask') || await p.waitForSelector('.speech-ask', { timeout: 60000 }).catch(() => null)) await p.click('.speech-go')
      await p.waitForFunction(() => window.__tr.some((x) => x.text), null, { timeout: 60000 })
      let ed = []
      for (let i = 0; i < 40 && ed.length < 1; i++) {
        await p.waitForTimeout(500)
        ed = (await projectCues(p)).filter((cs) => cs.length === 2 && cs.every((c) => c.tr))
      }
      ed = ed[0] ?? []
      const tr = await p.evaluate(() => window.__tr)
      console.log('editor cues:', JSON.stringify(ed), '· translator:', JSON.stringify(tr))
      if (!tr.some((x) => x.create && x.create[0] === 'he' && x.create[1] === 'ru')) fail('not translated from Hebrew to Russian, the template\'s language: ' + JSON.stringify(tr))
      if (ed.length !== 2 || ed.some((c) => c.tr !== `[ru] ${c.text}`)) fail('the editor did not translate the subtitles: ' + JSON.stringify(ed))
      if (await p.$('.tpl-note')) {
        const n = await p.textContent('.tpl-note')
        if (n.includes('תרגום')) fail('a translation note: ' + n)
      }
      await p.screenshot({ path: `${out}/4_editor.png` })
      await p.context().close()
    }

    // ---- a browser with no translator: said on the ready screen, and the video is saved with a note
    {
      const p = (cur = await newPage(false))
      await p.goto(url)
      await p.waitForTimeout(800)
      await seed(p, { ...SEED, subs: { ...SEED.subs, translate: true, burn: 'BOTH' } })
      await p.reload()
      await p.waitForTimeout(800)
      await p.setInputFiles('.hero input[type=file]', video)
      await p.waitForSelector('.editor .tabs', { timeout: 60000 })
      await F.applyTemplate(p, 'tptr')
      if (await p.$('.speech-ask') || await p.waitForSelector('.speech-ask', { timeout: 60000 }).catch(() => null)) await p.click('.speech-go')
      await p.waitForFunction(() => [...document.querySelectorAll('.tpl-note')].some((e) => e.textContent.includes('התרגום לא נוצר')), null, { timeout: 120000 })
      let cues = []
      for (let i = 0; i < 40 && cues.length < 2; i++) { await p.waitForTimeout(500); cues = (await projectCues(p)).flat() }
      if (cues.length !== 2 || cues.some((c) => c.tr)) fail('the subtitles should be kept, untranslated: ' + JSON.stringify(cues))
      await p.screenshot({ path: `${out}/5_no_translator.png` })
      await p.context().close()
    }
    // ---- a batch: into the template's language; with none picked (as the app can save it) nothing is translated, and it is said
    for (const [to, note] of [['ar', null], ['none', 'לא נבחרה שפת תרגום']]) {
      const p = (cur = await newPage(true))
      await p.goto(url)
      await p.waitForTimeout(800)
      await seed(p, { ...SEED, subs: { ...SEED.subs, translate: true, translateTo: to, burn: 'BOTH' } })
      await p.reload()
      await p.waitForTimeout(800)
      await p.click('.several')
      await p.waitForSelector('.batch-setup')
      await p.setInputFiles('.batch-input', [video])
      await p.click('.tpl-card[data-tpl="tptr"]')
      await p.click('.batch-start')
      if (await p.$('.speech-ask') || await p.waitForSelector('.speech-ask', { timeout: 15000 }).catch(() => null)) await p.click('.speech-go')
      await p.waitForSelector('.batch-home', { timeout: 300000 })
      const tr = await p.evaluate(() => window.__tr)
      const notes = await p.$$eval('.batch-item .batch-note, .batch-items .batch-note', (es) => es.map((e) => e.textContent))
      console.log('batch', to, '· translator:', JSON.stringify(tr.filter((x) => x.create)), '· notes:', JSON.stringify(notes))
      if (note ? tr.length > 0 || !notes.some((n) => n.includes(note)) : !tr.some((x) => x.create && x.create[1] === to)) fail(`batch into ${to}: ${JSON.stringify(tr)} ${JSON.stringify(notes)}`)
      await p.context().close()
    }
    console.log('PASS')
  } catch (e) {
    console.log('FAIL', e.message)
    if (cur) await cur.screenshot({ path: `${out}/fail.png` }).catch(() => {})
    console.log(logs.slice(-30).join('\n'))
    process.exitCode = 1
  } finally {
    await b.close()
  }
})()
