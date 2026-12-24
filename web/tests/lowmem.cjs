// The low-memory profile in the browser (an iPhone's Safari simulated by its user agent, a touch screen and no deviceMemory; Chromium runs the detection on the
// CPU here): on an iPhone and an iPad that asks for the desktop site (a Mac user agent and touch points) face detection runs with one detector and no second set of
// workers, never more than one analysis worker alive (the prepared one is the one a run takes), the frames and bitmaps it makes are closed (counted in the worker:
// ?leakcount=1), and the blur is the same (the faces found are not fewer, or the video says it is reduced); a page the browser closed under a detection (the note it left,
// no pagehide) makes the next run step down (a smaller pass, said on the video as the reduced detection) and the flag goes after one that ends well; subtitles never run
// the Hebrew or the large model on an iPhone (no Hebrew chip, no offer, a note, the model asked of the Hub is the small one) while a 4 GB Android phone keeps its Hebrew choice.
// Run: node tests/lowmem.cjs <url with ?backend=wasm&coi=0> <video> <out dir> <a video with sound, for the subtitles>
const { chromium } = require('playwright')
// The task cards are stacked in one strip (ui/StatusStrip.tsx): the card with [text] is brought to the front with the next-task button, then it is the one to act on.
const frontCard = async (p, text) => {
  const c = await p.$(`.ts-card:has-text("${text}")`)
  if (!c) return null
  for (let k = 0; k < 8 && !(await c.evaluate((e) => e.classList.contains('cur'))); k++) { await p.$eval('.status-strip.stack .ts-next', (b) => b.click()); await p.waitForTimeout(350) }
  return c
}
const F = require('./flow.cjs')
const fs = require('fs')
const [, , url, video, out, speechVideo = video] = process.argv
const IPHONE = 'Mozilla/5.0 (iPhone; CPU iPhone OS 18_7 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.6.1 Mobile/15E148 Safari/604.1'
const IPAD_DESKTOP = 'Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Safari/605.1.15'
const ANDROID = 'Mozilla/5.0 (Linux; Android 14; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36'
let failed = false
const fail = (m) => { console.log('FAIL', m); failed = true }
const ok = (c, m) => { if (!c) fail(m); else console.log('ok', m) }
const sep = url.includes('?') ? '&' : '?'

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const b = await chromium.launch({ args: ['--autoplay-policy=no-user-gesture-required'] })
  // [kind]: 'iphone' | 'ipad' | 'android4' | 'desktop'. WebKit gives no deviceMemory; the workers the page makes are counted.
  const open = async (kind, init, query = '', locale = 'en-US', route = null) => {
    const ua = kind === 'iphone' ? IPHONE : kind === 'ipad' ? IPAD_DESKTOP : kind === 'android4' ? ANDROID : undefined
    const ctx = await b.newContext({ viewport: kind === 'ipad' ? { width: 1180, height: 820 } : { width: 393, height: 852 }, deviceScaleFactor: 2, isMobile: kind !== 'desktop' && kind !== 'ipad', hasTouch: kind !== 'desktop', locale, ...(ua ? { userAgent: ua } : {}) })
    await ctx.addInitScript((k) => {
      const nav = (name, v) => Object.defineProperty(navigator, name, { get: () => v, configurable: true })
      if (k === 'iphone' || k === 'ipad') { nav('deviceMemory', undefined); nav('maxTouchPoints', 5); nav('hardwareConcurrency', 6) }
      if (k === 'android4') { nav('deviceMemory', 4); nav('hardwareConcurrency', 8) }
      const W = window.Worker
      window.__workers = []
      window.Worker = class extends W {
        constructor(u, o) { super(u, o); const rec = { url: String(u), alive: true, a: performance.now(), z: 0 }; window.__workers.push(rec); const t = this.terminate.bind(this); this.terminate = () => { if (rec.alive) rec.z = performance.now(); rec.alive = false; t() } }
      }
      window.__maxAnalyze = 0
      setInterval(() => { window.__maxAnalyze = Math.max(window.__maxAnalyze, window.__workers.filter((w) => w.alive && /analyze\.worker/.test(w.url)).length) }, 50)
    }, kind)
    if (init) await ctx.addInitScript(init)
    if (route) await ctx.route(/huggingface\.co|\.hf\.co/, route)
    const p = await ctx.newPage()
    const logs = []
    p.on('console', (m) => logs.push(m.text()))
    p.on('pageerror', (e) => logs.push('[pageerror] ' + e.message))
    await p.goto(url + sep + 'leakcount=1' + query)
    return { ctx, p, logs }
  }
  const detect = async (p) => {
    await F.openEditor(p, video)
    await F.runDetect(p)
  }
  const result = (logs) => {
    const m = logs.map((l) => /result detections (\d+), faces (\d+), tracks (\d+)/.exec(l)).filter(Boolean).pop()
    return m ? { detections: +m[1], faces: +m[2], tracks: +m[3] } : null
  }
  const reducedText = (p) => p.evaluate(() => document.querySelector('.dn-card.detect-reduced .dn-text')?.textContent?.trim() ?? null)
  const ONLY = process.env.ONLY || ''
  try {
    // ---- a computer: no profile, as before (the control)
    let base
    if (!ONLY) {
      const { ctx, p, logs } = await open('desktop')
      await detect(p)
      ok(!logs.some((l) => /low-memory profile/.test(l)), 'a computer has no low-memory profile')
      base = result(logs)
      ok(base && base.tracks > 0, 'the control finds faces: ' + JSON.stringify(base))
      await ctx.close()
    }
    // ---- an iPhone and an iPad with the desktop site: one detector, no spare workers, frames closed, the same blur
    for (const kind of ONLY ? [] : ['iphone', 'ipad']) {
      const { ctx, p, logs } = await open(kind)
      // An iPad asking for the desktop site: the profile is chosen and the run starts with it (the frames' counts and the blur are checked on the iPhone's whole run).
      if (kind === 'ipad') {
        await F.openEditor(p, video)
        await F.runDetect(p, { wait: false })
        for (let i = 0; i < 300 && !logs.some((l) => /low-memory profile/.test(l)); i++) await p.waitForTimeout(200)
        ok(logs.some((l) => /low-memory profile: level 1, 1 detector\(s\), no spare workers true/.test(l)), 'ipad (the desktop site): level 1, one detector, no spare workers')
        ok(!logs.some((l) => /detector wasm fp32 x\d/.test(l)), 'ipad: no pool of detector workers')
        ok((await p.evaluate(() => window.__workers.filter((w) => /analyze\.worker/.test(w.url)).length)) === 1, 'ipad: one analysis worker')
        await ctx.close()
        continue
      }
      await detect(p)
      ok(logs.some((l) => /low-memory profile: level 1, 1 detector\(s\), no spare workers true, side cap none, tiles as asked/.test(l)), `${kind}: level 1, one detector, no spare workers, nothing lowered: ` + logs.filter((l) => /low-memory/.test(l)).join(' | '))
      ok(!logs.some((l) => /detector wasm fp32 x\d/.test(l)), `${kind}: no pool of detector workers`)
      ok(!logs.some((l) => /detection moved to the CPU workers/.test(l)), `${kind}: the GPU is never left for a second set of workers`)
      const maxA = await p.evaluate(() => window.__maxAnalyze)
      ok(maxA === 1, `${kind}: one analysis worker alive at a time (the prepared one is the one the run takes): ${maxA}`)
      const made = await p.evaluate(() => window.__workers.filter((w) => /analyze\.worker/.test(w.url)).length)
      ok(made === 1, `${kind}: one analysis worker made for the whole run (no second detector prepared beside it): ${made}`)
      // One WebAssembly runtime for the detection: YuNet runs in the analysis worker, not in a worker of its own; and the grouping still ran after the detector was given back.
      const yn = await p.evaluate(() => window.__workers.filter((w) => /yunet\.worker/.test(w.url)).length)
      ok(yn === 0, `${kind}: no YuNet worker (a second runtime): ${yn}`)
      ok(!logs.some((l) => /YuNet in a worker/.test(l)), `${kind}: the log does not say YuNet is in a worker`)
      ok(logs.some((l) => /reid \d+ tracks -> \d+ people/.test(l)), `${kind}: the same-person grouping still ran after the detector was released`)
      const leak = logs.map((l) => /leak: bitmaps open (\d+) \(peak (\d+), made (\d+)\), frames open (\d+) \(peak (\d+), made (\d+)\)/.exec(l)).filter(Boolean).pop()
      ok(!!leak, `${kind}: the frame counter reported`)
      if (leak) {
        const [bo, bp, bm, fo, fp, fm] = leak.slice(1).map(Number)
        console.log(`${kind}: bitmaps open ${bo} (peak ${bp}, made ${bm}), frames open ${fo} (peak ${fp}, made ${fm})`)
        ok(bm > 10, `${kind}: the counter saw the bitmaps (${bm} made)`)
        ok(bo <= 3, `${kind}: every ImageBitmap is closed or handed on at the end (${bo} open)`)
        ok(bp <= 6, `${kind}: never more than 6 bitmaps at once (${bp})`)
        ok(fo <= 6 && fp <= 12, `${kind}: video frames are closed as they are used (open ${fo}, peak ${fp}, made ${fm})`)
        ok(fm > 20, `${kind}: the counter saw the decoder's frames (${fm} made)`)
      }
      // The blur is the same: the faces found are not fewer, or the video says the detection was reduced (never silent).
      const r = result(logs)
      const reduced = await reducedText(p)
      ok(r && r.tracks >= 1 && (r.faces >= base.faces * 0.95 || reduced), `${kind}: the blur is as the computer's (${JSON.stringify(r)} against ${JSON.stringify(base)}, reduced note: ${reduced})`)
      await ctx.close()
    }
    // ---- the browser closed the page under a detection: the next run steps down, said on the video; a good run forgets it
    if (!ONLY) {
      const note = () => { if (!sessionStorage.getItem('lowmem.seen')) { sessionStorage.setItem('lowmem.seen', '1'); sessionStorage.setItem('onit.analysis.running', JSON.stringify({ at: Date.now() - 18000, mode: 'normal', mb: 65.9 })) } }
      const { ctx, p, logs } = await open('iphone', note)
      await p.waitForSelector('.card.error')
      ok(/הפעם הזיהוי יעבוד בהגדרה קלה יותר/.test(await p.textContent('.card.error')), 'the home screen says the next run is lighter')
      ok((await p.evaluate(() => localStorage.getItem('onit.lowmem.killed'))) === '3', 'the kill is remembered on the device (an iPhone: three good runs to forget it)')
      await detect(p)
      ok(logs.some((l) => /low-memory profile: level 2, 1 detector\(s\), no spare workers true, side cap 640, tiles off/.test(l)), 'after a kill: level 2, a 640 px pass, no tiles: ' + logs.filter((l) => /low-memory/.test(l)).join(' | '))
      ok(logs.some((l) => /detection reduced: low-memory profile after the browser closed the page/.test(l)), 'the lighter pass is marked reduced')
      ok(/זיכרון/.test((await reducedText(p)) ?? ''), 'the video shows the reduced-detection note, and it gives the memory as the reason (never silent)')
      // The reason is kept on the analysis, so the card and the export sheet's footer say the same thing (the memory, and the slowness too if the pace also lowered it).
      const card = (await reducedText(p)) ?? ''
      await p.click('.export-bar .btn.primary')
      await p.waitForSelector('.export-foot')
      const foot = (await p.$eval('.export-foot .export-detect-note', (e) => e.textContent).catch(() => null)) ?? ''
      ok(/זיכרון/.test(foot) && foot.includes(card.replace(/\s+/g, ' ').slice(0, 40)), 'the export sheet gives the same reason as the card: ' + foot.slice(0, 120))
      ok(/המכשיר גם איטי/.test(card) === /המכשיר גם איטי/.test(foot), 'card and footer agree on whether it was slow too')
      await F.closeSheet(p)
      ok((await p.evaluate(() => localStorage.getItem('onit.lowmem.killed'))) === '2', 'on an iPhone one detection that ended well takes one off the kill count (three are needed)')
      // A new visit: still the lighter level, until the good runs are three.
      const logs2 = []
      p.on('console', (m) => logs2.push(m.text()))
      await p.goto(url + sep + 'leakcount=1')
      await F.openEditor(p, video)
      await F.runDetect(p, { wait: false })
      for (let i = 0; i < 300 && !logs2.some((l) => /low-memory profile/.test(l)); i++) await p.waitForTimeout(200)
      ok(logs2.some((l) => /low-memory profile: level 2,/.test(l)), 'the next visit is still at level 2')
      await ctx.close()
    }
    // ---- subtitles: never the Hebrew or the large model on an iPhone
    if (!ONLY || ONLY === 'subs') {
      const hubSeen = []
      const prefs = () => { try { localStorage.setItem('onit.subs.hebrewModel', '1'); localStorage.setItem('onit.subs.quality', 'hebrew') } catch {} }
      for (const kind of ['iphone', 'android4']) {
        const { ctx, p, logs: slogs } = await open(kind, prefs, '', 'he-IL', (route) => { hubSeen.push(`${kind} ${new URL(route.request().url()).pathname}`); return route.fulfill({ status: 404, headers: { 'access-control-allow-origin': '*' } }) })
        await F.pickIn(p, speechVideo, 'subs')
        await p.waitForSelector('.subs-create')
        await p.waitForTimeout(1500)
        const s = await p.evaluate(() => ({ hebChip: !!document.querySelector('.speech-quality [data-q=hebrew]'), offer: !!document.querySelector('.hebrew-offer'), note: !!document.querySelector('.speech-lowmem'), on: document.querySelector('.speech-quality .chip.on')?.dataset.q ?? null }))
        if (kind === 'iphone') {
          ok(!s.hebChip && !s.offer && s.note, 'iPhone: no Hebrew chip, no offer, a note says why: ' + JSON.stringify(s))
          ok(s.on === 'fast', 'iPhone: a kept Hebrew choice is "faster" (Whisper base, the lightest): ' + s.on)
          await p.click('text=צור כתוביות')
          const t0 = Date.now()
          while (Date.now() - t0 < 40000 && !hubSeen.some((h) => h.startsWith('iphone '))) await p.waitForTimeout(200)
          ok(hubSeen.some((h) => h.startsWith('iphone ') && /whisper-base_timestamped/.test(h)), 'iPhone: the model asked of the Hub is Whisper base (a request really happens): ' + hubSeen.filter((h) => h.startsWith('iphone')).slice(0, 3).join(' ') + ' | ' + slogs.filter((l) => /subs|error/i.test(l)).slice(0, 4).join(' | '))
          ok(!hubSeen.some((h) => h.startsWith('iphone ') && /instush|ivrit|large/.test(h)), 'iPhone: the Hebrew and large models are never asked for')
        } else ok(s.hebChip && !s.note, 'a 4 GB Android phone keeps its Hebrew choice and has no iPhone note: ' + JSON.stringify(s))
        await ctx.close()
      }
    }
    // ---- the verify batch padded to one size (what a GPU session on the profile does) changes no result: the same boxes on every frame, with and without; the input shapes of the run are reported
    if (!ONLY || ONLY === 'pad') {
      const run = async (pad) => {
        const { ctx, p, logs } = await open('iphone', null, `&detect=padverify:${pad},dump:1`)
        await detect(p)
        const dump = logs.map((l) => /dump (\{.*\})$/.exec(l)).filter(Boolean).pop()
        const shapes = logs.map((l) => /input shapes (\d+): (.*)$/.exec(l)).filter(Boolean).pop()
        await ctx.close()
        return { dump: dump ? dump[1] : null, shapes: shapes ? shapes[2] : null, n: shapes ? +shapes[1] : -1 }
      }
      const a = await run(0), b = await run(1)
      console.log('input shapes, verify at its size:', a.n, a.shapes, '| padded:', b.n, b.shapes)
      ok(!!a.dump && a.dump === b.dump, 'the verify batch padded or not gives the same boxes on every frame')
      ok(a.n > 0 && b.n > 0 && b.n <= a.n, 'the shapes are reported, and padding never adds one')
      const vs = (x) => (x.shapes || '').split(', ').filter((k) => /^\d+x3x192x192/.test(k))
      ok(vs(b).length <= 1, 'padded: at most one verify shape: ' + vs(b).join(' '))
    }
    // ---- what the editor holds before any work (an iPhone): no sound worker until a voice change or a bleep asks for it, no detector prepared until a tap on the Faces group (and
    // none kept idle for more than ~30 s), the filmstrip made from key frames (still a full strip).
    if (!ONLY || ONLY === 'open') {
      const { ctx, p } = await open('iphone')
      await F.pickIn(p, video, 'sound')
      await p.waitForTimeout(4000)
      const names = () => p.evaluate(() => window.__workers.map((w) => ({ n: (/(audio|analyze|thumbs)\.worker/.exec(w.url) || [])[1], alive: w.alive })).filter((w) => w.n))
      let ws = await names()
      ok(!ws.some((w) => w.n === 'audio'), 'no sound worker at the editor\'s opening: ' + JSON.stringify(ws))
      ok(!ws.some((w) => w.n === 'analyze'), 'no detector prepared while the person has not touched the Faces group: ' + JSON.stringify(ws))
      const thumbs = await p.evaluate(() => document.querySelectorAll('.tl-thumb').length)
      ok(thumbs >= 2, 'the filmstrip is there (key frames): ' + thumbs)
      await F.openTab(p, 'faces')
      for (let i = 0; i < 100 && !(await names()).some((w) => w.n === 'analyze'); i++) await p.waitForTimeout(200)
      ok((await names()).some((w) => w.n === 'analyze'), 'a tap on the Faces group prepares the detector')
      for (let i = 0; i < 160 && (await names()).some((w) => w.n === 'analyze' && w.alive); i++) await p.waitForTimeout(500)
      ok(!(await names()).some((w) => w.n === 'analyze' && w.alive), 'an unused prepared detector is ended about 30 s after it is ready')
      await ctx.close()
    }
    // ---- faces and subtitles started together on an iPhone: strictly one after the other. The filmstrip's decoder, the prepared detector, the analysis worker and the
    // speech worker are never alive at the same time (the page is closed by the browser when they pile up).
    if (!ONLY || ONLY === 'seq') {
      // (The filmstrip's decode starts late here, so that a detection started at once meets it still running: the clips are short and it would end first.)
      const slowStrip = () => { const W = window.Worker; window.Worker = class extends W { constructor(u, o) { super(u, o); if (/thumbs\.worker/.test(String(u))) { const post = this.postMessage.bind(this); this.postMessage = (m, t) => { setTimeout(() => post(m, t), 6000) } } } } }
      const { ctx, p } = await open('iphone', slowStrip, '', 'en-US', (route) => route.fulfill({ status: 404, headers: { 'access-control-allow-origin': '*' } }))
      await F.pickIn(p, video, 'faces')
      await F.runDetect(p, { wait: false })
      await F.openTab(p, 'subs')
      await p.waitForSelector('.subs-create')
      await p.click('text=צור כתוביות')
      await F.waitDetected(p, 240000)
      for (let i = 0; i < 100 && !(await p.evaluate(() => window.__workers.some((w) => /subs\.worker/.test(w.url)))); i++) await p.waitForTimeout(200)
      await p.waitForTimeout(1500)
      const ws = await p.evaluate(() => window.__workers.map((w) => ({ n: (/(thumbs|analyze|subs|detect|yunet|placement)\.worker/.exec(w.url) || [])[1], a: w.a, z: w.z || performance.now() })).filter((w) => w.n))
      const over = []
      for (let i = 0; i < ws.length; i++) for (let j = i + 1; j < ws.length; j++) if (ws[i].n !== ws[j].n && ['thumbs', 'analyze', 'subs'].includes(ws[i].n) && ['thumbs', 'analyze', 'subs'].includes(ws[j].n) && ws[i].a < ws[j].z - 50 && ws[j].a < ws[i].z - 50) over.push(`${ws[i].n}+${ws[j].n}`)
      ok(ws.some((w) => w.n === 'analyze') && ws.some((w) => w.n === 'subs'), 'both jobs ran (a worker for each): ' + ws.map((w) => w.n).join(','))
      ok(over.length === 0, 'the filmstrip, the analysis and the speech workers never overlap: ' + over.join(' ') + ' | ' + ws.map((w) => `${w.n} ${Math.round(w.a)}..${Math.round(w.z)}`).join(' '))
      await ctx.close()
    }
    // ---- subtitles queued behind a face detection: the wait task's own Cancel brings the panel and the strip back to idle (never stuck "running")
    if (!ONLY || ONLY === 'wait') {
      const { ctx, p } = await open('iphone', null, '', 'en-US', (route) => route.fulfill({ status: 404, headers: { 'access-control-allow-origin': '*' } }))
      await F.pickIn(p, video, 'faces')
      await F.runDetect(p, { wait: false })
      await p.waitForSelector('.status-strip .ss-label', { timeout: 30000 })
      await F.openTab(p, 'subs')
      await p.waitForSelector('.subs-create')
      await p.click('text=צור כתוביות')
      const waitRow = () => frontCard(p, 'מחכה')
      let row = null
      for (let i = 0; i < 100 && !row; i++) { row = await waitRow(); if (!row) await p.waitForTimeout(200) }
      ok(!!row, 'the queued subtitles show a wait task in the strip')
      if (row) {
        await (await row.$('.status-cancel')).click()
        await p.waitForTimeout(800)
        ok(!(await p.evaluate(() => /מחכה/.test(document.querySelector('.status-strip')?.textContent ?? ''))), 'cancelling the wait clears the wait task from the strip')
        ok(!!(await p.$('.subs-create')) && !(await p.$('.subs-run, .speech-run, .subs-progress')), 'the subtitles panel is back to idle after the wait is cancelled')
        ok(await p.evaluate(() => !/יוצר כתוביות|מכין את הקול|מתחיל/.test(document.querySelector('.editor')?.textContent ?? '')), 'no subtitles step is left running')
      }
      await ctx.close()
    }
    // ---- the same in a template's run: its subtitles wait behind the detection, the wait's Cancel ends the template step (not "creating subtitles" for ever)
    if (!ONLY || ONLY === 'wait') {
      const { ctx, p } = await open('iphone', null, '', 'he-IL', (route) => route.fulfill({ status: 404, headers: { 'access-control-allow-origin': '*' } }))
      await p.goto(url)
      await p.waitForTimeout(800)
      await p.evaluate(async () => {
        const row = { v: 1, id: 'tpwait', name: 'כתוביות', group: 'USER', blur: { none: true }, subs: { create: true, language: 'en', translate: false, burn: 'ORIGINAL', saveSrt: false } }
        const name = (await indexedDB.databases()).map((d) => d.name).find((n) => /templates/.test(n))
        const db = await new Promise((res, rej) => { const r = indexedDB.open(name); r.onsuccess = () => res(r.result); r.onerror = () => rej(r.error) })
        await new Promise((res) => { const t = db.transaction('user', 'readwrite'); t.objectStore('user').put({ json: row, at: Date.now() }, row.id); t.oncomplete = res })
        db.close()
      })
      await p.reload()
      await p.waitForTimeout(800)
      await F.pickIn(p, video, 'faces')
      await F.runDetect(p, { wait: false })
      await p.waitForSelector('.status-strip .ss-label', { timeout: 30000 })
      await F.applyTemplate(p, 'tpwait')
      if (await p.waitForSelector('.speech-ask', { timeout: 20000 }).catch(() => null)) await p.click('.speech-go')
      let row = null
      for (let i = 0; i < 100 && !row; i++) {
        row = await frontCard(p, 'מחכה')
        if (!row) await p.waitForTimeout(200)
      }
      ok(!!row, 'the template\'s queued subtitles show a wait task in the strip')
      if (row) {
        await (await row.$('.status-cancel')).click()
        await p.waitForTimeout(800)
        ok(!(await p.evaluate(() => /יוצר כתוביות/.test(document.querySelector('.tpl-step')?.textContent ?? ''))), 'the template does not stay at "creating subtitles" after the wait is cancelled')
        ok(await p.evaluate(() => [...document.querySelectorAll('.tpl-note')].some((e) => /בוטלה/.test(e.textContent))), 'the template says it was cancelled')
      }
      await ctx.close()
    }
  } catch (e) {
    fail(String(e && e.stack || e))
  }
  await b.close()
  process.exit(failed ? 1 : 0)
})()
