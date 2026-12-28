// The face detector is prepared when the person shows they want face blur (a tap on the Faces group, or the Face blur tool), so that "Find faces" does not wait for it (a phone took about a minute):
//  0. with no such sign (a video picked, the Edit group: someone who only edits) no detector is made, nothing face-related loads;
//  1. the Faces group is tapped and nothing is detected, yet the detector's files (RetinaFace, YuNet) and the runtime's WebAssembly are fetched once, the detector is made
//     ("warm: ready"), and the strip stays off (no search was started, no blur is reported);
//  2. "Find faces" takes that detector ("prepared detector taken"): detection is ready within a moment of the click, and not one more request for the models or the runtime before it is ready (the grouping's own model comes at the end);
//  3. turned on at once, before the detector is made: the strip says it is loading the engine (not "detecting faces"), then detects, with each file still fetched once;
//  5. the prepared detector gives its memory back when something that needs it starts (an export, a selfie run which has its own detector): its worker is ended,
//     and a run turned on afterwards still works (makes its own);
//  4. never protecting without the whole model pack: with RetinaFace's file refused, the prepared detector fails, turning blur on is blocked ("not finished"), never "protected".
// Run: node tests/prewarm.cjs <url> <video with faces> <out dir>
const { chromium } = require('playwright')
const F = require('./flow.cjs')
const fs = require('fs')
const [, , url, video, out] = process.argv
const fail = (m) => { throw new Error(m) }
const strip = (p) => p.evaluate(() => { const s = document.querySelector('.status-strip'); return s ? { state: s.dataset.state, text: s.textContent } : null })
const MODEL = /\/models\/(retinaface_fp32|yunet)\.onnx$|\/ort-wasm[^/]*\.wasm$/

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const b = await chromium.launch(process.env.CHROME ? { executablePath: process.env.CHROME } : {})
  const open = async (setup) => {
    // A phone: its Faces group is a tab to tap (on a wide screen it is already the open one).
    const ctx = await b.newContext({ viewport: { width: 390, height: 844 }, isMobile: true, hasTouch: true, deviceScaleFactor: 2, locale: 'he-IL' })
    const p = await ctx.newPage()
    const logs = []
    const reqs = []
    p.on('console', (m) => logs.push(m.text()))
    p.on('pageerror', (e) => logs.push(`[pageerror] ${e.message}`))
    p.on('request', (q) => { if (MODEL.test(q.url())) reqs.push(q.url().split('/').pop()) })
    if (setup) await setup(p)
    await p.goto(url)
    await F.openEditor(p, video)
    await F.openFaces(p)
    return { ctx, p, logs, reqs }
  }
  const has = (logs, re) => logs.some((l) => re.test(l))
  const waitLog = async (logs, re, what, ms = 90000) => {
    for (let i = 0; i < ms / 100 && !has(logs, re); i++) await new Promise((r) => setTimeout(r, 100))
    if (!has(logs, re)) fail(`${what}: no "${re}" in the log:\n${logs.filter((l) => /ONIT/.test(l)).join('\n')}`)
  }
  const count = (reqs, name) => reqs.filter((r) => r.startsWith(name)).length
  try {
    // ---- 0. no sign of wanting face blur: nothing is prepared
    {
      const ctx = await b.newContext({ viewport: { width: 1366, height: 860 }, locale: 'he-IL' })
      const p = await ctx.newPage()
      const workers = []
      const reqs = []
      p.on('worker', (w) => workers.push(w.url()))
      p.on('request', (q) => { if (MODEL.test(q.url())) reqs.push(q.url()) })
      await p.goto(url)
      await F.openEditor(p, video)
      await p.waitForTimeout(4000)
      if (workers.some((u) => u.includes('analyze.worker'))) fail('a detector was made with no sign that face blur is wanted')
      if (reqs.length) fail('the face models or the runtime were fetched with no sign that face blur is wanted: ' + reqs.join())
      console.log('no sign of face blur: nothing prepared')
      await ctx.close()
    }
    // ---- 1 + 2. prepared after a tap on the Faces group, taken by "Find faces"
    {
      const { ctx, p, logs, reqs } = await open()
      await waitLog(logs, /warm: ready/, 'the detector prepared after the Faces tap')
      const s = await strip(p)
      const calm = await F.offAndSilent(p)
      if (calm) fail(`prepared detector, before anything was asked: ${calm}`)
      if (has(logs, /ONIT analyze: start/)) fail('a search started before "Find faces"')
      if (count(reqs, 'retinaface_fp32') !== 1 || count(reqs, 'yunet') !== 1) fail('the models were not fetched once each while preparing: ' + reqs.join())
      const before = reqs.length
      const t0 = Date.now()
      await p.click('.detect-faces')
      await waitLog(logs, /t\+\d+ ready$/, 'detection ready')
      const readyMs = Date.now() - t0
      if (reqs.length !== before) fail('requests for the models or the runtime between "Find faces" and ready: ' + reqs.slice(before).join())
      if (!has(logs, /prepared detector taken/)) fail('the run did not take the prepared detector')
      const lap = logs.map((l) => /t\+(\d+) ready$/.exec(l)).filter(Boolean).pop()
      if (+lap[1] > 3000) fail(`detection took ${lap[1]} ms from the click to be ready, with the detector already made`)
      await F.waitDetected(p)
      if (!has(logs, /ONIT analyze: result/)) fail('no result')
      console.log(`prepared: ready ${lap[1]} ms in the worker (${readyMs} ms by the page's clock), models and runtime fetched once, none between the click and ready`)
      await ctx.close()
    }
    // ---- 3. turned on before the detector is made: the strip says it is loading the engine
    {
      const { ctx, p, logs, reqs } = await open(async (pg) => {
        // RetinaFace's file arrives late (so the click comes while the detector is being made).
        await pg.route(/\/models\/retinaface_fp32\.onnx$/, async (r) => { await new Promise((res) => setTimeout(res, 4000)); r.continue().catch(() => {}) })
      })
      await p.click('.detect-faces')
      await p.waitForFunction(() => document.querySelector('.status-strip')?.dataset.state === 'detecting', null, { timeout: 30000 })
      const txt = (await strip(p)).text
      if (!/טוען את מנוע הזיהוי/.test(txt)) fail('the strip does not say it is loading the engine while the detector is made: ' + txt)
      await F.waitDetected(p)
      if (/טוען את מנוע הזיהוי/.test((await strip(p)).text)) fail('the loading line stayed after detection')
      if (count(reqs, 'retinaface_fp32') !== 1 || count(reqs, 'yunet') !== 1) fail('a model was fetched more than once: ' + reqs.join())
      console.log('turned on early: "loading the engine" shown while it is made, each model fetched once')
      await ctx.close()
    }
    // ---- 5. the prepared detector ends when an export or a selfie run starts (its memory is wanted), and blur still turns on afterwards
    for (const what of ['export', 'selfie']) {
      const { ctx, p, logs } = await open(async (pg) => {
        pg.__workers = []
        pg.on('worker', (w) => { const o = { url: w.url(), closed: false }; w.on('close', () => { o.closed = true }); pg.__workers.push(o) })
      })
      await waitLog(logs, /warm: ready/, `${what}: the detector prepared`)
      const analyze = () => p.__workers.filter((w) => w.url.includes('analyze.worker'))
      if (analyze().length !== 1 || analyze()[0].closed) fail(`${what}: expected one live prepared detector, got ${JSON.stringify(analyze())}`)
      if (what === 'export') {
        await p.click('.export-bar .btn.primary')
        await p.waitForSelector('.export-go', { timeout: 15000 })
        await p.click('.export-go')
      } else {
        await F.chooseDetect(p, { mode: 'selfie' })
        await p.click('.detect-faces')
      }
      for (let i = 0; i < 100 && !analyze()[0].closed; i++) await p.waitForTimeout(100)
      if (!analyze()[0].closed) fail(`${what}: the prepared detector was not ended when ${what === 'export' ? 'the export' : 'the selfie run'} started`)
      if (has(logs, /prepared detector taken/)) fail(`${what}: the run took the prepared detector`)
      if (what === 'selfie') {
        await F.waitDetected(p)
        const st = await F.blurState(p)
        if (st === 'detecting' || st === 'off') fail(`selfie: the run ended as "${st}"`)
      }
      console.log(`${what}: the prepared detector is ended when it starts`)
      await ctx.close()
    }
    // ---- 4. no model pack, no protection
    {
      const { ctx, p, logs } = await open(async (pg) => { await pg.route(/\/models\/retinaface_fp32\.onnx$/, (r) => r.abort()) })
      await p.waitForTimeout(3000)
      await p.click('.detect-faces')
      await p.waitForFunction(() => { const s = document.querySelector('.status-strip')?.dataset.state; return s === 'blocked' || s === 'ok' || s === 'check' }, null, { timeout: 60000 })
      const s = await strip(p)
      if (s.state !== 'blocked') fail(`RetinaFace's file refused, yet the strip is "${s.state}" (${s.text})`)
      console.log('no model pack: blocked, never protected')
      await ctx.close()
    }
    console.log('prewarm: ok')
  } finally {
    await b.close()
  }
})().catch((e) => { console.error('FAIL', e.message); process.exit(1) })
