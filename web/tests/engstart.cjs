// Face detection's start, where the person waits on it.
// 1. While the engine is made (its files held back), the strip counts the steps ("1/2", "2/2") and shows no percent that does not move.
// 2. A speech job that is downloading its model (Hugging Face never answers) does not hold the detection back on a device that is not low-memory
//    (lowmem=0): the engine is prepared (or kept) and taken, and the first frame comes within seconds.
// 3. On a low-memory device (lowmem=1: faces and speech take turns, lib/lowmem.ts, unchanged) the strip says it waits for the speech, never "loading the
//    engine" at 0%, and nothing is detected beside the speech download.
// Prints the times (click to the first detected frame). Run: node tests/engstart.cjs <url> <video with faces> <video with speech>
const { chromium } = require('playwright')
const F = require('./flow.cjs')
const [, , url, clip, speech] = process.argv
const fail = (m) => { throw new Error(m) }
const sep = url.includes('?') ? '&' : '?'
const NO = 'backend=wasm&coi=0'

;(async () => {
  const b = await chromium.launch({ executablePath: process.env.CHROME || undefined })
  try {
    // ---- 1. the strip counts the engine's steps
    {
      const ctx = await b.newContext({ viewport: { width: 390, height: 844 }, isMobile: true, hasTouch: true, locale: 'he-IL' })
      await ctx.route(/\/models\/retinaface_fp32\.onnx$/, async (r) => { await new Promise((res) => setTimeout(res, 2500)); r.continue().catch(() => {}) })
      const p = await ctx.newPage()
      await p.goto(`${url}${sep}${NO}&lowmem=0`)
      await F.openEditor(p, clip)
      await p.click('.status-on')
      const seen = []
      for (let i = 0; i < 600 && !(await p.$('.status-strip[data-task=faces]')); i++) {
        const s = await p.evaluate(() => { const e = document.querySelector('.status-strip[data-task=engine]'); return e ? e.textContent.replace(/\s+/g, ' ') : '' })
        if (s && seen[seen.length - 1] !== s) seen.push(s)
        await p.waitForTimeout(40)
      }
      console.log('the strip while the engine is made:', JSON.stringify(seen))
      if (!seen.some((s) => /טוען את מנוע הזיהוי… [12]\/2/.test(s))) fail('the strip never showed a step of the engine: ' + JSON.stringify(seen))
      if (seen.some((s) => /%/.test(s))) fail('the engine strip shows a percent that does not move: ' + JSON.stringify(seen))
      await ctx.close()
    }

    // ---- 2 + 3. a speech download in progress
    for (const low of [0, 1]) {
      const ctx = await b.newContext({ viewport: { width: 390, height: 844 }, isMobile: true, hasTouch: true, locale: 'he-IL' })
      // The speech model's host never answers: the job sits in its download, as on a slow line.
      await ctx.route(/huggingface\.co|\.hf\.co/, () => {})
      const p = await ctx.newPage()
      const logs = []
      p.on('console', (m) => { const x = m.text(); if (/ONIT analyze/.test(x)) logs.push(x) })
      await p.goto(`${url}${sep}${NO}&subsmodel=base&subswatch=600&lowmem=${low}`)
      await F.openEditor(p, speech)
      await F.openFaces(p)
      // The Faces group is open: the engine is prepared ahead (nothing is detected).
      if (low === 0) for (let i = 0; i < 600 && !logs.some((x) => /warm: ready/.test(x)); i++) await p.waitForTimeout(100)
      if (low === 0 && !logs.some((x) => /warm: ready/.test(x))) fail('the engine was not prepared ahead')
      await F.openTab(p, 'subs')
      await p.waitForSelector('text=צור כתוביות')
      await p.click('text=צור כתוביות')
      await p.waitForSelector('.status-strip[data-task=speech]', { timeout: 20000 })
      await p.waitForTimeout(1500)
      const warmsBefore = logs.filter((x) => /warm: adapter/.test(x)).length
      await F.openFaces(p)
      await p.waitForTimeout(1500)
      // A low-memory device makes no detector beside a running speech job (the Faces group opened again prepares nothing).
      if (low === 1 && logs.filter((x) => /warm: adapter/.test(x)).length !== warmsBefore) fail('a detector was prepared while the speech job ran (low-memory)')
      const t0 = Date.now()
      await p.click('.detect-faces')
      if (low === 0) {
        for (let i = 0; i < 400 && !logs.some((x) => /first frame detected/.test(x)); i++) await p.waitForTimeout(100)
        if (!logs.some((x) => /first frame detected/.test(x))) fail('detection did not start while a speech model was downloading (not low-memory)')
        if (!logs.some((x) => /prepared detector taken/.test(x))) fail('the engine prepared ahead was ended when the speech started (not low-memory)')
        console.log(`not low-memory: first detected frame ${Date.now() - t0} ms after the click, speech downloading, engine kept from before`)
      } else {
        await p.waitForTimeout(3000)
        const txt = await p.evaluate(() => document.querySelector('.status-strip')?.textContent.replace(/\s+/g, ' ') ?? '')
        console.log('low-memory, the detection behind the speech:', txt)
        // Visible cards only: the screen-reader line (.sr-only) repeats the front card's text on purpose.
        const n = await p.evaluate(() => [...document.querySelectorAll('.status-strip .ss-label, .task-list .ss-label')].filter((e) => !e.closest('.sr-only') && /מחכה לסיום זיהוי הדיבור/.test(e.textContent)).length)
        if (n > 1) fail('the wait is said twice: ' + n)
        if (/טוען את מנוע הזיהוי/.test(txt)) fail('the strip says "loading the engine" while the detection waits for the speech: ' + txt)
        if (!/מחכה לסיום זיהוי הדיבור/.test(txt)) fail('the strip does not say it waits for the speech: ' + txt)
        if (logs.some((x) => /first frame detected/.test(x))) fail('detection ran beside a speech download on a low-memory device (they take turns there)')
      }
      await ctx.close()
    }
    console.log('engstart: ok')
  } finally {
    await b.close()
  }
})().catch((e) => { console.error('FAIL', e.message); process.exit(1) })
