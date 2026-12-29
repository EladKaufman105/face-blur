// iPhone and iPad safe mode in the browser (an iPhone's Safari simulated by its user agent, a touch screen, and a WebGPU that exists but must not be used):
// the page asks for the plain CPU path (wasm) with no ?backend in its address, the GPU is never asked for an adapter, the detection is not lowered (no side cap, not
// marked reduced by itself) and finds what a computer's CPU run finds, and no analysis worker is left when it ends; a breadcrumb is kept while it runs (backend, level,
// phase, frame; no file name) and is gone at the end; a page the browser closed (the tab's note, or only a breadcrumb nobody touches) tells the crash report where it was,
// remembers the kill, and the next run says "last time the browser closed the page, we will use a lighter mode" before it starts, at level 2, marked partial; the
// subtitles keep a breadcrumb too, and a page closed under them is reported as the subtitles (the face detection's level stays).
// Run: node tests/iossafe.cjs <url> <video> <out dir> <a video with sound>
const { chromium } = require('playwright')
const F = require('./flow.cjs')
const fs = require('fs')
const [, , url0, video, out, speechVideo = video] = process.argv
const IPHONE = 'Mozilla/5.0 (iPhone; CPU iPhone OS 18_7 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.6.1 Mobile/15E148 Safari/604.1'
const u = new URL(url0)
u.searchParams.delete('backend')   // no backend in the address: the page decides
const url = u.toString()
const sep = url.includes('?') ? '&' : '?'
let failed = false
const fail = (m) => { console.log('FAIL', m); failed = true }
const ok = (c, m) => { if (!c) fail(m); else console.log('ok', m) }
const NOTE = 'בפעם הקודמת הדפדפן סגר את הדף. נשתמש במצב קל יותר.'

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const b = await chromium.launch({ args: ['--autoplay-policy=no-user-gesture-required'] })
  const open = async (kind, init, query = '', route = null) => {
    const ctx = await b.newContext({ viewport: { width: 393, height: 852 }, deviceScaleFactor: 2, isMobile: kind === 'iphone', hasTouch: kind === 'iphone', locale: 'he-IL', ...(kind === 'iphone' ? { userAgent: IPHONE } : {}) })
    await ctx.addInitScript((k) => {
      const nav = (name, v) => Object.defineProperty(navigator, name, { get: () => v, configurable: true })
      if (k === 'iphone') {
        nav('deviceMemory', undefined); nav('maxTouchPoints', 5); nav('hardwareConcurrency', 6)
        // iOS 26's Safari has WebGPU: here it exists, and asking it for an adapter is what must never happen.
        window.__gpuAsked = 0
        Object.defineProperty(navigator, 'gpu', { configurable: true, value: { requestAdapter: async () => { window.__gpuAsked++; return null }, getPreferredCanvasFormat: () => 'bgra8unorm' } })
      }
      // The backend each analysis request asks for.
      window.__asked = []
      const pm = Worker.prototype.postMessage
      Worker.prototype.postMessage = function (m, ...r) { try { if (m && typeof m === 'object' && 'sensitive' in m && 'base' in m) window.__asked.push(m.backend ?? null) } catch {} return pm.call(this, m, ...r) }
      const W = window.Worker
      window.__workers = []
      window.Worker = class extends W {
        constructor(x, o) { super(x, o); const rec = { url: String(x), alive: true }; window.__workers.push(rec); const t = this.terminate.bind(this); this.terminate = () => { rec.alive = false; t() } }
      }
      // Every breadcrumb the page keeps, as it changes.
      window.__crumbs = []
      setInterval(() => { try { const v = localStorage.getItem('onit.crumb'); if (v && window.__crumbs[window.__crumbs.length - 1] !== v) window.__crumbs.push(v) } catch {} }, 50)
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
  const result = (logs) => {
    const m = logs.map((l) => /result detections (\d+), faces (\d+), tracks (\d+)/.exec(l)).filter(Boolean).pop()
    return m ? { detections: +m[1], faces: +m[2], tracks: +m[3] } : null
  }
  const reducedText = (p) => p.evaluate(() => document.querySelector('.dn-card.detect-reduced .dn-text')?.textContent?.trim() ?? null)
  try {
    // ---- the control: a computer's CPU path
    const cu = new URL(url0); cu.searchParams.set('backend', 'wasm')
    let base
    {
      const ctx = await b.newContext({ locale: 'he-IL', viewport: { width: 393, height: 852 } })
      const p = await ctx.newPage()
      const logs = []
      p.on('console', (m) => logs.push(m.text()))
      await p.goto(cu.toString() + '&leakcount=1')
      await F.openEditor(p, video)
      await F.runDetect(p)
      base = result(logs)
      ok(base && base.tracks > 0, 'the control (a computer, CPU) finds faces: ' + JSON.stringify(base))
      await ctx.close()
    }
    // ---- an iPhone with a WebGPU: the CPU path, with a breadcrumb all along
    let midCrumb = null, midNote = null
    {
      const { ctx, p, logs } = await open('iphone')
      await F.openEditor(p, video)
      await F.runDetect(p, { wait: false })
      for (let i = 0; i < 600 && !midCrumb; i++) {
        await p.waitForTimeout(100)
        const c1 = await p.evaluate(() => localStorage.getItem('onit.crumb'))
        try { const o = JSON.parse(c1 ?? 'null'); if (o && o.phase === 'detect loop' && o.frame > 15) { midCrumb = c1; midNote = await p.evaluate(() => sessionStorage.getItem('onit.analysis.running')) } } catch {}
      }
      ok(!!midCrumb, 'a breadcrumb from the detect loop was kept while it ran')
      await F.waitDetected(p)
      const asked = await p.evaluate(() => window.__asked)
      ok(asked.length >= 1 && asked.every((x) => x === 'wasm'), 'the iPhone asks for the CPU path with no ?backend in its address: ' + JSON.stringify(asked))
      ok((await p.evaluate(() => window.__gpuAsked)) === 0, 'the GPU is never asked for an adapter on an iPhone')
      ok(logs.some((l) => /detector wasm fp32/.test(l)) && !logs.some((l) => /detector webgpu/.test(l)), 'detection ran on wasm: ' + logs.filter((l) => /ONIT analyze: detector /.test(l)).join(' | '))
      ok(logs.some((l) => /low-memory profile: level 1, 1 detector\(s\), no spare workers true, side cap none, tiles as asked/.test(l)), 'level 1: nothing lowered (no side cap, tiles as asked)')
      ok(!logs.some((l) => /detection reduced: low-memory/.test(l)), 'nothing is reduced by the profile itself')
      ok(!logs.some((l) => /detection moved to the CPU workers/.test(l)), 'no second set of workers')
      await p.waitForTimeout(800)
      const alive = await p.evaluate(() => window.__workers.filter((w) => w.alive && /analyze\.worker|yunet\.worker|detector/.test(w.url)).length)
      ok(alive === 0, 'no analysis or detector worker is left alive when the detection ends (nothing of it is held when the subtitles start): ' + alive)
      const crumbs = (await p.evaluate(() => window.__crumbs)).map((x) => JSON.parse(x))
      const phases = [...new Set(crumbs.map((x) => x.phase))]
      console.log('breadcrumb phases:', phases.join(' > '))
      ok(crumbs.length >= 3, 'the breadcrumb changed as the run went: ' + crumbs.length)
      ok(crumbs.every((x) => x.backend !== 'webgpu') && crumbs.some((x) => x.backend === 'wasm' && x.level === 1), 'the breadcrumb says wasm, level 1')
      ok(crumbs.some((x) => x.phase === 'detect loop' && x.frame > 0 && x.t >= 0 && x.side === 960 && x.workers >= 1), 'the detect loop crumb has frame, time, fine side 960 and the workers alive')
      ok(phases.some((x) => /boot|session|model|bytes|adapter|created/.test(x)), 'a boot phase was recorded')
      ok(!crumbs.some((x) => /walk|\.mp4/i.test(JSON.stringify(x))), 'no file name in a breadcrumb')
      ok((await p.evaluate(() => localStorage.getItem('onit.crumb'))) === null, 'the breadcrumb is gone when the detection ended well')
      const r = result(logs)
      const reduced = await reducedText(p)
      ok(r && r.tracks >= 1 && (r.faces >= base.faces * 0.95 || reduced), `the blur is as the computer's CPU run (${JSON.stringify(r)} against ${JSON.stringify(base)}, reduced note: ${reduced})`)
      await ctx.close()
    }
    // ---- the browser closed the page: the report says where, the kill is remembered, the next run says so and steps down
    if (midCrumb && midNote) {
      const o = await b.newContext({ viewport: { width: 393, height: 852 }, isMobile: true, hasTouch: true, userAgent: IPHONE, locale: 'he-IL' })
      await o.addInitScript((a) => {
        const nav = (name, v) => Object.defineProperty(navigator, name, { get: () => v, configurable: true })
        nav('deviceMemory', undefined); nav('maxTouchPoints', 5); nav('hardwareConcurrency', 6)
        window.__gpuAsked = 0
        Object.defineProperty(navigator, 'gpu', { configurable: true, value: { requestAdapter: async () => { window.__gpuAsked++; return null } } })
        if (!sessionStorage.getItem('iossafe.seen')) { sessionStorage.setItem('iossafe.seen', '1'); sessionStorage.setItem('onit.analysis.running', a[1]); localStorage.setItem('onit.crumb', a[0]) }
      }, [midCrumb, midNote])
      const q = await o.newPage()
      const qlogs = []
      q.on('console', (m) => qlogs.push(m.text()))
      await q.goto(url + sep + 'leakcount=1')
      await q.waitForSelector('.card.error')
      await q.click('.error-details-toggle')
      const det = await q.textContent('.error-details-text')
      ok(/page closed by the browser/.test(det) && /last breadcrumb: backend wasm, level 1, phase "detect loop", frame \d+/.test(det), 'the crash report says where the page died: ' + det.split('\n').filter((l) => /breadcrumb/.test(l)).join(' '))
      ok(/fine side \d+/.test(det) && /workers \d/.test(det) && /s after the start/.test(det), 'the report has the side, the workers and the time')
      ok(!/walk|\.mp4/i.test(det.split('\n').slice(1).join('\n')), 'the report has no file name')
      ok((await q.evaluate(() => localStorage.getItem('onit.crumb'))) === null, 'the breadcrumb is taken out once reported')
      ok((await q.evaluate(() => localStorage.getItem('onit.lowmem.killed'))) === '3', 'the kill is remembered in localStorage (it survives the tab), three good runs to forget it')
      await F.openEditor(q, video)
      await F.runDetect(q, { wait: false })
      let seen = false
      for (let i = 0; i < 80 && !seen; i++) { seen = await q.evaluate((t) => document.body.innerText.includes(t), NOTE); if (!seen) await q.waitForTimeout(100) }
      ok(seen, 'the next run says "last time the browser closed the page, we will use a lighter mode" before it starts')
      await F.waitDetected(q)
      ok(qlogs.some((l) => /low-memory profile: level 2, 1 detector\(s\), no spare workers true, side cap 640, tiles off/.test(l)), 'the next run is level 2 (kill flag): ' + qlogs.filter((l) => /low-memory/.test(l)).join(' | '))
      ok(qlogs.some((l) => /detection reduced: low-memory profile after the browser closed the page/.test(l)) && /זיכרון/.test((await reducedText(q)) ?? ''), 'the lighter pass is marked partial (the reduced note names the memory)')
      ok((await q.evaluate(() => window.__gpuAsked)) === 0, 'level 2 on an iPhone also stays off the GPU')
      ok((await q.evaluate(() => localStorage.getItem('onit.lowmem.killed'))) === '2', 'one good run takes one off (not all): the next run is lighter too')
      await o.close()
    } else fail('no mid-run snapshot to simulate the kill with')
    // ---- only a breadcrumb is left (the tab's own storage was lost): an untouched record of a page that is gone is a kill; a fresh one (another tab) is not
    {
      const mk = (age) => JSON.stringify({ sid: 'deadpage', at: Date.now() - age - 5000, upd: Date.now() - age, mode: 'normal', mb: 40, backend: 'wasm', level: 1, phase: 'detect loop', frame: 120, t: 4, side: 960, rate: 15, workers: 1, chk: 0, ver: 3, til: 0, el: 12 })
      for (const [age, kill] of [[60000, true], [2000, false]]) {
        const ctx = await b.newContext({ locale: 'he-IL', viewport: { width: 393, height: 852 }, isMobile: true, hasTouch: true, userAgent: IPHONE })
        await ctx.addInitScript((c) => { if (!sessionStorage.getItem('iossafe.seen')) { sessionStorage.setItem('iossafe.seen', '1'); localStorage.setItem('onit.crumb', c) } }, mk(age))
        const p = await ctx.newPage()
        await p.goto(url + sep + 'leakcount=1')
        await p.waitForTimeout(1200)
        const err = !!(await p.$('.card.error')), flag = await p.evaluate(() => localStorage.getItem('onit.lowmem.killed'))
        ok(kill ? err && flag === '3' : !err && flag === null, kill ? 'a breadcrumb nobody touched for a minute is a closed page (no tab note needed)' : 'a breadcrumb touched 2 s ago is another tab still running, not a kill')
        await ctx.close()
      }
    }
    // ---- subtitles: a breadcrumb from the start of the job (the Hub is not reachable here, so the job ends early), nothing left behind; a closed page is reported as the subtitles
    {
      const { ctx, p } = await open('iphone', null, '', (route) => route.fulfill({ status: 404, headers: { 'access-control-allow-origin': '*' } }))
      await F.pickIn(p, speechVideo, 'subs')
      await p.waitForSelector('.subs-create')
      await p.click('text=צור כתוביות')
      await p.waitForTimeout(6000)
      const crumbs = (await p.evaluate(() => window.__crumbs)).map((x) => JSON.parse(x))
      const phases = [...new Set(crumbs.map((x) => x.phase))]
      console.log('speech breadcrumb phases:', phases.join(' > '))
      ok(phases.some((x) => /^speech /.test(x)) && crumbs.every((x) => !/walk|\.mp4|speech_en/i.test(JSON.stringify(x))), 'the subtitles keep a breadcrumb (speech phases, no file name)')
      await ctx.close()
      const c = JSON.stringify({ sid: 'dead', at: Date.now() - 20000, upd: Date.now() - 1000, mode: 'speech', mb: 2, backend: 'wasm', level: 1, phase: 'speech recognize', frame: 3, n: 7, p: 0.4, workers: 1, el: 19 })
      const n = JSON.stringify({ at: Date.now() - 20000, mode: 'speech', mb: 2 })
      const o = await b.newContext({ viewport: { width: 393, height: 852 }, isMobile: true, hasTouch: true, userAgent: IPHONE, locale: 'he-IL' })
      await o.addInitScript((a) => { Object.defineProperty(navigator, 'maxTouchPoints', { get: () => 5, configurable: true }); if (!sessionStorage.getItem('iossafe.seen')) { sessionStorage.setItem('iossafe.seen', '1'); sessionStorage.setItem('onit.analysis.speech', a[1]); localStorage.setItem('onit.crumb', a[0]) } }, [c, n])
      const q = await o.newPage()
      await q.goto(url + sep + 'leakcount=1')
      await q.waitForSelector('.card.error')
      ok(/subtitles/i.test(await q.textContent('.card.error')) || /כתוביות/.test(await q.textContent('.card.error')), 'a page closed under the subtitles says so')
      await q.click('.error-details-toggle')
      const det = await q.textContent('.error-details-text')
      ok(/subtitles interrupted/.test(det) && /phase "speech recognize", window 3 of 7/.test(det), 'the subtitles report says where: ' + det.split('\n').filter((l) => /interrupted|breadcrumb/.test(l)).join(' '))
      ok((await q.evaluate(() => localStorage.getItem('onit.lowmem.killed'))) === null, 'a kill under the subtitles does not step the face detection down')
      await o.close()
    }
    // ---- a computer (and any device that is not low-memory): a breadcrumb nobody touched is NOT a kill (a quit with no pagehide, or another tab's record), and it is left alone
    {
      const c = JSON.stringify({ sid: 'deadpage', at: Date.now() - 65000, upd: Date.now() - 60000, mode: 'normal', mb: 40, backend: 'webgpu', level: 0, phase: 'detect loop', frame: 120, el: 12 })
      const ctx = await b.newContext({ locale: 'he-IL', viewport: { width: 1280, height: 860 } })
      await ctx.addInitScript((x) => { if (!sessionStorage.getItem('iossafe.seen')) { sessionStorage.setItem('iossafe.seen', '1'); localStorage.setItem('onit.crumb', x) } }, c)
      const p = await ctx.newPage()
      await p.goto(url + sep + 'leakcount=1')
      await p.waitForTimeout(1200)
      ok(!(await p.$('.card.error')) && (await p.evaluate(() => localStorage.getItem('onit.lowmem.killed'))) === null && (await p.evaluate(() => localStorage.getItem('onit.crumb'))) !== null, 'a stale breadcrumb on a computer is no kill, shows nothing and is not deleted')
      await ctx.close()
    }
    // ---- subtitles hold the line, then a detection is asked for: the detection has no note while it waits (and the subtitles' note is not overwritten); each job has its own note
    {
      const { ctx, p } = await open('iphone', null, '', () => { /* the model never comes: the job stays in its loading phase */ })
      await F.pickIn(p, speechVideo, 'subs')
      await p.waitForSelector('.subs-create')
      await p.click('text=צור כתוביות')
      const keys = () => p.evaluate(() => ({ speech: sessionStorage.getItem('onit.analysis.speech'), faces: sessionStorage.getItem('onit.analysis.running') }))
      let k = await keys()
      for (let i = 0; i < 50 && !k.speech; i++) { await p.waitForTimeout(100); k = await keys() }
      ok(!!k.speech && JSON.parse(k.speech).mode === 'speech' && !k.faces, 'the subtitles running: their own note only')
      await F.runDetect(p, { wait: false })
      await p.waitForTimeout(2500)
      k = await keys()
      ok(!!k.speech && !k.faces, 'a detection waiting for the subtitles leaves no note (it is not running) and does not overwrite the subtitles\' note: ' + JSON.stringify(k))
      // The subtitles are cancelled: the detection gets the line, makes its own note, and the subtitles' end took nothing of it.
      await p.evaluate(() => document.querySelector('.ts-card[data-task=speech] .status-cancel, .status-strip[data-task=speech] .status-cancel')?.click())
      for (let i = 0; i < 100 && !k.faces; i++) { await p.waitForTimeout(100); k = await keys() }
      ok(!!k.faces && !k.speech && JSON.parse(k.faces).mode !== 'speech', 'after the subtitles end the detection runs with its own note (the subtitles\' end did not clear it): ' + JSON.stringify(k))
      await ctx.close()
    }
    // ---- subtitles running, then the page is left on purpose (a reload fires pagehide): no note stays, so no false "the browser closed the page" card
    {
      const { ctx, p } = await open('iphone', null, '', () => { /* the model never comes */ })
      await F.pickIn(p, speechVideo, 'subs')
      await p.waitForSelector('.subs-create')
      await p.click('text=צור כתוביות')
      for (let i = 0; i < 50 && !(await p.evaluate(() => sessionStorage.getItem('onit.analysis.speech'))); i++) await p.waitForTimeout(100)
      ok(!!(await p.evaluate(() => sessionStorage.getItem('onit.analysis.speech'))), 'the subtitles left their note')
      await p.reload()
      await p.waitForTimeout(1200)
      ok(!(await p.$('.card.error')) && (await p.evaluate(() => sessionStorage.getItem('onit.analysis.speech'))) === null && (await p.evaluate(() => localStorage.getItem('onit.crumb'))) === null, 'a reload on purpose under the subtitles leaves no note, no breadcrumb and no report')
      await ctx.close()
    }
    // ---- a detection replaced by another while the subtitles wait behind it: the replaced run's note goes with its place in the line, and while the subtitles run only theirs is there
    {
      const { ctx, p } = await open('iphone', null, '', () => { /* the model never comes */ })
      // A template with another detection mode (Fast), put in the template store before the editor opens.
      await p.evaluate(async () => {
        const row = { v: 1, id: 'tpiossafe', name: 'iossafe', group: 'USER', blur: { none: false, mode: 'BLUR', strength: 0.5, padding: 0.2, sensitive: false, fast: true, selfie: false, sensitivity: 0 } }
        const name = (await indexedDB.databases()).map((d) => d.name).find((n) => /templates/.test(n))
        const db = await new Promise((res, rej) => { const r = indexedDB.open(name); r.onsuccess = () => res(r.result); r.onerror = () => rej(r.error) })
        await new Promise((res) => { const t = db.transaction('user', 'readwrite'); t.objectStore('user').put({ json: row, at: Date.now() }, row.id); t.oncomplete = res })
        db.close()
      })
      await p.reload()
      await p.waitForTimeout(800)
      await F.pickIn(p, speechVideo, 'faces')
      const keys = () => p.evaluate(() => ({ speech: sessionStorage.getItem('onit.analysis.speech'), faces: sessionStorage.getItem('onit.analysis.running') }))
      await F.runDetect(p, { wait: false })
      let k = await keys()
      for (let i = 0; i < 100 && !k.faces; i++) { await p.waitForTimeout(100); k = await keys() }
      ok(!!k.faces && !k.speech && JSON.parse(k.faces).mode === 'normal', 'detection A (Normal) runs with its note')
      // The subtitles are asked for and queue behind A; then a template with another mode stops A and starts it again as Fast (queued behind the subtitles).
      await F.openTab(p, 'subs')
      await p.waitForSelector('.subs-create')
      await p.click('text=צור כתוביות')
      if (await p.waitForSelector('.speech-ask', { timeout: 3000 }).catch(() => null)) await p.click('.speech-go')
      await p.waitForTimeout(800)
      await F.applyTemplate(p, 'tpiossafe')
      for (let i = 0; i < 150; i++) { k = await keys(); if (k.speech && !k.faces) break; await p.waitForTimeout(100) }
      ok(!!k.speech && !k.faces && JSON.parse(k.speech).mode === 'speech', 'A was replaced: its note is gone and only the subtitles\' is there while they run: ' + JSON.stringify(k))
      await p.waitForTimeout(1500)
      k = await keys()
      ok(!!k.speech && !k.faces, 'and it stays so while the replacing detection waits behind the subtitles: ' + JSON.stringify(k))
      await ctx.close()
    }
  } finally {
    await b.close()
  }
  if (failed) process.exit(1)
  console.log('iossafe ok')
})().catch((e) => { console.log('FAIL', e); process.exit(1) })
