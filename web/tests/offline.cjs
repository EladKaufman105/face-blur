// The web app offline, and only when asked: the service worker (public/sw.js) keeps the build's files (the app shell) in a cache of
// that build ("onit-shell-<id>") only after "Keep the app for offline" is turned on, under the person's network rule.
//  - Not asked: nothing is cached and no fill traffic reaches the server.
//  - Asked on (simulated) mobile data: the question with the size; "Wait for Wi-Fi" holds it; "Download now" fills the core only
//    (not the optional models) and writes the marker.
//  - Kept: the server is stopped (and the browser set offline): the page reloads from the cache, still cross-origin isolated, finds faces
//    in a clip; a model in the browser needs no request; one that isn't says so.
//  - A deploy (a changed copy of the build is "the next build"): online, the page comes from the network and is the new build; the next
//    build's fill copies the files whose hash did not change; with its fill failing (a file's connection cut: nothing is marked complete)
//    and the network gone, the older complete cache serves the older build, whole; a page of the older build still open gets its own
//    chunks (a 404 on the server) from it; when the next build is complete the older cache goes.
// The server is this test's own (a static one over the built folder), so "offline" is real. Hugging Face is a local route.
// Run: node tests/offline.cjs <built folder> <video with faces> <video with speech> <out dir> [cache prefix: onit-shell- | onit-beta-shell-]
const { chromium } = require('playwright')
const F = require('./flow.cjs')
const fs = require('fs')
const http = require('http')
const path = require('path')
const [, , distArg, video, speech, out, prefix = 'onit-shell-'] = process.argv
const dist = path.resolve(distArg)
const fail = (m) => { throw new Error(m) }
const MIME = { '.html': 'text/html', '.js': 'text/javascript', '.mjs': 'text/javascript', '.css': 'text/css', '.wasm': 'application/wasm', '.json': 'application/json', '.webmanifest': 'application/manifest+json', '.ttf': 'font/ttf', '.png': 'image/png', '.svg': 'image/svg+xml', '.mp3': 'audio/mpeg', '.wav': 'audio/wav', '.ogg': 'audio/ogg' }

/** A static server over [state.root]; [state.cut] (a regex) cuts the connection of the paths it matches; every path asked is in [state.hits]. */
function makeServer(state) {
  const sockets = new Set()
  const server = http.createServer((req, res) => {
    const u = new URL(req.url, 'http://x')
    let p = decodeURIComponent(u.pathname)
    if (p.endsWith('/')) p += 'index.html'
    state.hits.push(p)
    if (state.cut && state.cut.test(p)) return req.socket.destroy()
    // [state.delay]: { re, ms }: the first byte of the paths it matches comes late (a slow link).
    const late = state.delay && state.delay.re.test(p) ? state.delay.ms : 0
    // (A request cut off by the browser while it waits is noted: nothing may complete after a pause.)
    res.on('close', () => { if (!res.writableFinished) state.aborted.push(p) })
    setTimeout(() => { if (res.destroyed) return; fs.readFile(path.join(p === '/sw.js' && state.swFrom ? state.swFrom : state.root, p), (e, b) => {
      if (e) { res.writeHead(404); return res.end('not found') }
      res.writeHead(200, { 'content-type': MIME[path.extname(p)] || 'application/octet-stream', 'content-length': b.length, 'cache-control': 'no-cache' })
      res.end(b)
    }) }, late)
  })
  server.on('connection', (s) => { sockets.add(s); s.on('close', () => sockets.delete(s)) })
  return {
    start: (port = 0) => new Promise((r) => server.listen(port, '127.0.0.1', () => r(server.address().port))),
    stop: () => new Promise((r) => { for (const s of sockets) s.destroy(); server.close(() => r()) }),
  }
}

/** "The next build" of a built folder: the main script and the licences' chunk renamed and changed (new hashes, new references), the file list written again. */
async function makeNext(from, to) {
  fs.rmSync(to, { recursive: true, force: true })
  fs.cpSync(from, to, { recursive: true })
  const files = fs.readdirSync(path.join(to, 'assets'))
  const rename = {}
  for (const re of [/^index-(.*)\.js$/, /^Licences-(.*)\.js$/]) {
    const f = files.find((x) => re.test(x))
    if (!f) fail('no ' + re + ' in the build')
    rename[f] = f.replace(re, (m, h) => m.replace(h, 'NEXT' + h))
  }
  for (const [a, b] of Object.entries(rename)) fs.renameSync(path.join(to, 'assets', a), path.join(to, 'assets', b))
  const walk = (d) => fs.readdirSync(d, { withFileTypes: true }).flatMap((e) => (e.isDirectory() ? walk(path.join(d, e.name)) : [path.join(d, e.name)]))
  for (const f of walk(to)) {
    if (!/\.(html|js|mjs|css)$/.test(f) || f.endsWith('sw.js')) continue
    let s = fs.readFileSync(f, 'utf8')
    let changed = false
    for (const [a, b] of Object.entries(rename)) if (s.includes(a)) { s = s.split(a).join(b); changed = true }
    if (changed || /assets[\\/]index-NEXT/.test(f)) fs.writeFileSync(f, s + (f.endsWith('.js') ? '\n/* next build */' : ''))
  }
  // An unhashed file that changed (the same address in both builds): a page of the older build must keep getting the older one.
  fs.appendFileSync(path.join(to, 'licences', 'MIT.txt'), '\n(next build)')
  const { writeShell } = await import(path.join(__dirname, '..', 'scripts', 'shell-list.mjs'))
  return writeShell(to, fs.readFileSync(path.join(__dirname, '..', 'public', 'sw.js'), 'utf8'))
}

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const next = path.join(out, 'next-build')
  const state = { root: dist, hits: [], cut: null, swFrom: null, delay: null, aborted: [] }
  const srv = makeServer(state)
  const port = await srv.start()
  const url = `http://localhost:${port}/?backend=wasm`
  const swText = (root) => fs.readFileSync(path.join(root, 'sw.js'), 'utf8')
  const listOf = (root) => JSON.parse(swText(root).match(/const SHELL = (\{.*\})\n/)[1])
  const list1 = listOf(dist)
  const bytes = (l, gs) => l.files.filter((f) => gs.includes(f.g)).reduce((n, f) => n + f.s, 0)
  const b = await chromium.launch()
  const ctx = await b.newContext({ viewport: { width: 1280, height: 860 }, locale: 'he-IL' })
  // The connection type is the test's to set (sessionStorage 'ctype'): a phone on mobile data.
  await ctx.addInitScript(() => {
    // window.__setConn('cellular' | 'wifi') changes it and says so (the browser's own 'change' event).
    const conn = new EventTarget()
    conn.saveData = false
    Object.defineProperty(conn, 'type', { get() { try { return sessionStorage.getItem('ctype') || 'wifi' } catch { return 'wifi' } } })
    Object.defineProperty(navigator, 'connection', { value: conn, configurable: true })
    window.__setConn = (t) => { try { sessionStorage.setItem('ctype', t) } catch {} conn.dispatchEvent(new Event('change')) }
  })
  const logs = []
  let hub = 0
  const CFG = JSON.stringify({ model_type: 'whisper', architectures: ['WhisperForConditionalGeneration'], d_model: 8, vocab_size: 10, num_mel_bins: 80, encoder_layers: 1, decoder_layers: 1, encoder_attention_heads: 1, decoder_attention_heads: 1 })
  const TOK = JSON.stringify({ version: '1.0', truncation: null, padding: null, added_tokens: [], normalizer: null, pre_tokenizer: null, post_processor: null, decoder: null, model: { type: 'BPE', vocab: { a: 0 }, merges: [] } })
  const PRE = JSON.stringify({ feature_extractor_type: 'WhisperFeatureExtractor', feature_size: 80, sampling_rate: 16000, hop_length: 160, n_fft: 400, chunk_length: 30, n_samples: 480000, nb_max_frames: 3000, padding_side: 'right', padding_value: 0, return_attention_mask: false, processor_class: 'WhisperProcessor' })
  await ctx.route(/huggingface\.co|\.hf\.co/, async (r) => {
    hub++
    try {
      const req = r.request()
      const cors = { 'access-control-allow-origin': '*', 'access-control-allow-headers': '*', 'access-control-expose-headers': '*' }
      if (req.method() === 'OPTIONS') return await r.fulfill({ status: 204, headers: cors })
      const file = new URL(req.url()).pathname.replace(/^\/[^/]+\/[^/]+\/resolve\/[^/]+\//, '')
      const body = file === 'config.json' ? Buffer.from(CFG) : file === 'tokenizer.json' ? Buffer.from(TOK) : file === 'preprocessor_config.json' ? Buffer.from(PRE) : file === 'tokenizer_config.json' ? Buffer.from('{}') : /^onnx\/.*\.onnx$/.test(file) ? Buffer.alloc(600000, 7) : null
      if (!body) return await r.fulfill({ status: 404, headers: cors })
      if (req.headers().range) return await r.fulfill({ status: 206, headers: { ...cors, 'content-range': `bytes 0-0/${body.length}`, 'content-length': '1' }, body: body.subarray(0, 1) })
      return await r.fulfill({ status: 200, headers: { ...cors, 'content-length': String(body.length), 'content-type': 'application/octet-stream' }, body })
    } catch (e) { /* the page went away or the route was cut: nothing to answer */ }
  })
  const p = await ctx.newPage()
  p.on('console', (m) => logs.push(`[${m.type()}] ${m.text()}`))
  p.on('pageerror', (e) => logs.push(`[pageerror] ${e.message}`))
  const shells = (pg = p) => pg.evaluate(async (prefix) => {
    const out = []
    for (const n of await caches.keys()) {
      if (!n.startsWith(prefix) || n === prefix + 'meta') continue
      const c = await caches.open(n)
      const m = await c.match(new URL('shell-complete', new URL('./', location.href)).href)
      out.push({ name: n, keys: (await c.keys()).map((r) => new URL(r.url).pathname), done: !!m, groups: m ? (await m.json()).groups : null })
    }
    return out
  }, prefix)
  const waitFor = async (fn, what, ms = 120000) => { const t0 = Date.now(); for (;;) { const v = await fn(); if (v) return v; if (Date.now() - t0 > ms) fail('timed out: ' + what); await p.waitForTimeout(400) } }
  const hero = () => p.waitForSelector('.hero input[type=file]', { state: 'attached', timeout: 60000 })
  const openModels = async () => { await p.click('.settings-btn'); await p.waitForSelector('.settings-sheet'); await p.click('.models-row'); await p.waitForSelector('.models-sheet .model-item') }
  const scriptName = () => p.evaluate(() => [...document.scripts].map((s) => s.src).find((s) => /\/assets\/index-/.test(s)) ?? '')
  try {
    // ---- 1. first visit, nothing asked: nothing is cached, no fill traffic
    await p.goto(url)
    await hero()
    const iso1 = await p.evaluate(() => window.crossOriginIsolated)
    console.log('first visit: crossOriginIsolated =', iso1)
    await p.waitForTimeout(9000)
    if ((await shells()).length) fail('a shell cache without being asked: ' + JSON.stringify((await shells()).map((c) => c.name)))
    const fillTraffic = () => state.hits.filter((h) => /\/models\/(speaker|people|blazeface|retinaface_fp16)/.test(h))
    if (fillTraffic().length) fail('fill traffic without being asked: ' + fillTraffic().join())
    console.log('not asked: no cache, no fill traffic (' + state.hits.length + ' requests so far)')

    // ---- 2. a model downloaded for offline (Settings > Models; the fake Hub)
    await openModels()
    await p.click('.model-item[data-repo="onnx-community/whisper-base_timestamped"] .model-download')
    await p.waitForSelector('.model-item[data-repo="onnx-community/whisper-base_timestamped"][data-state=ready]', { timeout: 60000 })
    if ((await shells()).length) fail('downloading a model filled the app shell')
    await p.keyboard.press('Escape')
    await p.keyboard.press('Escape')
    const hubBefore = hub

    // ---- 3. asked, on mobile data: the question with the size; wait for Wi-Fi; download now = the core only
    await p.evaluate(() => sessionStorage.setItem('ctype', 'cellular'))
    await p.reload()
    await hero()
    await openModels()
    await p.waitForSelector('.keep-app-switch')
    const coreSize = bytes(list1, ['core'])
    console.log('core:', (coreSize / 1e6).toFixed(1), 'MB; optional:', JSON.stringify(Object.fromEntries(['fp16', 'people', 'speakers', 'selfie'].map((g) => [g, +(bytes(list1, [g]) / 1e6).toFixed(1)]))))
    const hitsBefore = state.hits.length
    await p.click('.keep-app-switch')
    await p.waitForSelector('.model-question')
    const q = await p.textContent('.model-question')
    console.log('question:', q.replace(/\s+/g, ' '))
    if (!q.includes('להוריד בחבילת הגלישה') || !/\d+ MB/.test(q) || !q.includes('האפליקציה עצמה')) fail('the question: ' + q)
    await p.click('.model-wifi')
    await p.waitForSelector('.keep-now')
    await p.waitForTimeout(1500)
    const fetched = state.hits.slice(hitsBefore).filter((h) => /\/(models|fonts|sfx)\/|\.wasm$/.test(h))
    if (fetched.length || (await shells()).length) fail('the shell was fetched while waiting for Wi-Fi: ' + fetched.join())
    await p.click('.keep-now')
    await p.waitForSelector('.keep-done', { timeout: 120000 })
    const c1 = (await shells())
    if (c1.length !== 1 || !c1[0].done) fail('the shell cache: ' + JSON.stringify(c1.map((c) => [c.name, c.keys.length, c.done])))
    const want1 = list1.files.filter((f) => f.g === 'core').length
    const got1 = c1[0].keys.filter((k) => !/shell-(complete|manifest)$/.test(k)).length
    console.log('shell cache:', c1[0].name, got1, 'of', want1, 'core files; groups', JSON.stringify(c1[0].groups))
    if (got1 !== want1) fail(`cached ${got1} of ${want1} core files`)
    if (c1[0].keys.some((k) => /\/models\/(speaker|people|blazeface|retinaface_fp16)/.test(k))) fail('an optional model was kept without being asked')
    if (c1[0].keys.some((k) => /\/home\/|\.mp4|\/share/.test(k))) fail('something that is not the app in the shell cache')
    if (fillTraffic().length) fail('optional models were fetched: ' + fillTraffic().join())
    await p.keyboard.press('Escape')
    await p.keyboard.press('Escape')

    // ---- 3b. a slow link, with no cache holding the file: the answer is waited for, never "offline"
    // (the first byte of a model that was not kept, and of a page that is not kept, comes after the 8 s and 4 s waits)
    state.delay = { re: /\/models\/speaker\.onnx$|\/home\//, ms: 10000 }
    const slow = await p.evaluate(async () => { const r = await fetch(new URL('models/speaker.onnx', location.href)); return { status: r.status, bytes: (await r.arrayBuffer()).byteLength } })
    console.log('slow model (not kept):', JSON.stringify(slow))
    if (slow.status !== 200 || slow.bytes < 1e6) fail('a model not kept, slow to answer: ' + JSON.stringify(slow))
    const home = await p.goto(url.replace('/?', '/home/?'), { timeout: 60000 })
    if (!home || home.status() !== 200 || !(await p.content()).includes('<html')) fail('a page not kept, slow to answer, did not load')
    console.log('slow page (not kept) loaded:', p.url())
    state.delay = null
    await p.goto(url)
    await hero()

    // ---- 4. offline for real: the server is stopped (then the browser set offline too)
    await srv.stop()
    await p.reload()
    await hero()
    const stopped = await p.evaluate(() => ({ iso: window.crossOriginIsolated, controlled: !!navigator.serviceWorker.controller, online: navigator.onLine }))
    console.log('server stopped, browser still "online":', JSON.stringify(stopped))
    if (!stopped.controlled || stopped.iso !== iso1) fail('from the cache with the server stopped: ' + JSON.stringify(stopped))
    await ctx.setOffline(true)
    await p.reload()
    await hero()
    const state2 = await p.evaluate(() => ({ iso: window.crossOriginIsolated, controlled: !!navigator.serviceWorker.controller, online: navigator.onLine }))
    console.log('offline reload:', JSON.stringify(state2))
    if (state2.online || !state2.controlled || state2.iso !== iso1) fail('offline reload: ' + JSON.stringify(state2))
    // The page on screen is what the cache has: its script is the build's.
    if (!(await scriptName()).includes('/assets/index-')) fail('no main script on the offline page')
    await F.startBlur(p, video)
    await p.waitForSelector('.editor, .card.error', { timeout: 300000 })
    if (await p.$('.card.error')) fail('detection offline: ' + (await p.textContent('.card.error')))
    const faces = await p.$$eval('.face', (e) => e.length)
    console.log('faces found offline:', faces)
    if (faces < 1) fail('no faces found offline')
    await p.screenshot({ path: `${out}/offline_editor.png` })

    // The privacy policy is its own page, offline too: never the app in its place.
    const policy = await ctx.newPage()
    await policy.goto(new URL('privacy/', url).href)
    const headings = await policy.$$eval('h1', (els) => els.map((e) => e.textContent))
    if (headings.join('|') !== 'מדיניות פרטיות של ONIT|ONIT privacy policy|سياسة خصوصية ONIT|Политика конфиденциальности ONIT') fail('offline privacy page: ' + JSON.stringify(headings))
    if (await policy.$('#app')) fail('offline, the app was served instead of the privacy page')
    await policy.close()
    console.log('privacy page offline: ok')

    // Subtitles with a model that isn't downloaded: the message, now, no hang.
    await p.click('.tabs [data-g=subs]')
    await p.waitForSelector('.speech-offline', { timeout: 15000 })
    const OFFLINE = 'צריך מודל שלא הורד. התחברו לאינטרנט או הורידו אותו קודם בהגדרות › מודלים.'
    const msg = (await p.textContent('.speech-offline')).trim()
    if (msg !== OFFLINE) fail('the offline text: ' + msg)
    await p.click('.subs-create')
    await p.waitForSelector('.subs-error', { timeout: 15000 })
    const err1 = (await p.textContent('.subs-error')).trim()
    if (!err1.includes(OFFLINE)) fail('the error after the tap: ' + err1)
    // (The strip under the video follows the job one render later than the error text.)
    await p.waitForSelector('.speech-pointer, .status-strip[data-task="speech"]', { state: 'detached', timeout: 3000 }).catch(() => {})
    if (await p.$('.speech-pointer, .status-strip[data-task="speech"]')) fail('a progress is still there: the job hangs')
    if (hub !== hubBefore) fail(`the Hub was asked ${hub - hubBefore} times offline`)

    // The same with the model that IS downloaded (base, forced): not "not downloaded", and it asks nobody (it opens as no real model, so it ends with that error).
    await p.goto(url + '&subsmodel=base')
    await hero()
    await F.pickIn(p, speech, 'subs')
    await p.waitForSelector('.editor', { timeout: 60000 })
    await p.waitForSelector('text=צור כתוביות')
    await p.waitForSelector('.speech-note')
    if (await p.$('.speech-offline')) fail('the offline message shows for a model that is on the device')
    if (!(await p.textContent('.speech-note')).includes('המודל כבר במכשיר')) fail('the note does not say the model is here')
    await p.click('.subs-create')
    await p.waitForSelector('.subs-error', { timeout: 60000 })
    const err2 = (await p.textContent('.subs-error')).trim()
    console.log('cached model offline ends with:', err2.slice(0, 120))
    if (err2.includes(OFFLINE) || !/session|protobuf|model|Can't/i.test(err2)) fail('a downloaded model\'s job: ' + err2)
    if (hub !== hubBefore) fail(`a cached model asked the Hub ${hub - hubBefore} times offline`)

    // ---- 5. a deploy: the next build, the network back, one file that changed never arriving (its connection is cut)
    await ctx.setOffline(false)
    const list2 = await makeNext(dist, next)
    state.root = next
    state.swFrom = next // (the worker script is always the newest one, as on a site)
    state.cut = /\/assets\/Licences-NEXT/ // (a file that changed: the unchanged ones are copied from the older cache and never asked for)
    state.hits.length = 0
    await srv.start(port)
    await p.evaluate(() => sessionStorage.setItem('ctype', 'wifi'))
    await p.goto(url)
    await hero()
    const newScript = (await scriptName()).split('/').pop()
    console.log('after the deploy, online: the page is', newScript)
    if (!/NEXT/.test(newScript)) fail('online, the page was not the new build: ' + newScript)
    // The worker of the new build takes over; "Keep the app" is on, so this build's files are kept too (Wi-Fi): they all arrive but the cut one.
    await waitFor(async () => (await shells()).some((c) => c.name === prefix + list2.id && c.keys.length > 20), 'the new build\'s fill')
    await p.waitForTimeout(8000)
    let cs = await shells()
    console.log('caches during the failing fill:', JSON.stringify(cs.map((c) => [c.name.slice(-12), c.keys.length, c.done])))
    const cur2 = cs.find((c) => c.name === prefix + list2.id)
    if (!cur2) fail('no cache for the next build')
    if (cur2.done) fail('the next build was marked complete with a file cut: an aborted fetch must not complete a cache')
    if (!cs.find((c) => c.name === c1[0].name)?.done) fail('the older complete cache was changed or deleted while the new one is not complete')
    // Unchanged files were copied from the older cache, not fetched again.
    const refetched = state.hits.filter((h) => /\/models\/(retinaface_fp32|yunet)\.onnx$|ort-wasm.*\.wasm$/.test(h))
    if (refetched.length) fail('unchanged files were fetched again for the next build: ' + refetched.join())
    if (!cur2.keys.some((k) => /\/models\/retinaface_fp32\.onnx$/.test(k))) fail('an unchanged file was not copied into the next build\'s cache')
    // The page says the offline copy is from an older version while it updates.
    await openModels()
    await p.waitForSelector('.keep-older', { timeout: 20000 })
    console.log('status line:', (await p.textContent('.keep-older')).trim())
    if (await p.$('.models-ready')) fail('Ready offline shows while the new build is not complete')
    await p.keyboard.press('Escape')
    await p.keyboard.press('Escape')

    // A slow page online (its first byte after 4 s): the older complete cache answers with its own index.html; that page then gets the
    // older build's own unhashed files (licences/MIT.txt differs in the next build), never the new build's.
    state.delay = { re: /\/index\.html$/, ms: 6000 }
    await p.goto(url, { timeout: 60000 })
    await hero()
    state.delay = null
    const slowScript = (await scriptName()).split('/').pop()
    const mit = await p.evaluate(async () => (await fetch(new URL('licences/MIT.txt', location.href))).text())
    console.log('slow page online: the page is', slowScript, '; licences/MIT.txt has "(next build)":', mit.includes('(next build)'))
    if (/NEXT/.test(slowScript)) fail('the slow page was not served from the older complete cache')
    if (mit.includes('(next build)')) fail('builds mixed: the older page got the next build\'s licences/MIT.txt')


    // An old page's chunk: this page loaded the old build before the deploy? Here it is the new build; use a page of the old build instead:
    // go back to the old files for a moment, open a page on them, then put the next build back (the old chunk is then a 404 on the server).
    state.root = dist
    const old = await ctx.newPage()
    old.on('pageerror', (e) => logs.push(`[pageerror old] ${e.message}`))
    await old.goto(url + '&old=1')
    await old.waitForSelector('.hero input[type=file]', { state: 'attached', timeout: 60000 })
    state.root = next
    const oldIdx = (await old.evaluate(() => [...document.scripts].map((s) => s.src).find((s) => /\/assets\/index-/.test(s)) ?? '')).split('/').pop()
    // (The worker the next build has is in charge of this page too: it was claimed at activation, or loads it from its cache.)
    console.log('an old page open:', oldIdx)
    await old.click('.settings-btn')
    await old.click('.licences-row')
    await old.waitForSelector('.licences-sheet', { timeout: 30000 })
    console.log('the old page opened its licences chunk (a 404 on the server) from the older cache')
    await old.close()

    // ---- 6. offline before the next build completes: the older complete cache serves the older build, whole
    state.root = next
    await srv.stop()
    await ctx.setOffline(true)
    await p.reload()
    await hero()
    const offScript = (await scriptName()).split('/').pop()
    const offIso = await p.evaluate(() => window.crossOriginIsolated)
    console.log('offline, next build incomplete: the page is', offScript, 'isolated', offIso)
    if (/NEXT/.test(offScript)) fail('offline, the incomplete next build was used instead of the older complete one')
    if (offIso !== iso1) fail('isolation lost on the older copy')
    await p.click('.settings-btn')
    await p.click('.licences-row')
    await p.waitForSelector('.licences-sheet', { timeout: 30000 })
    await p.keyboard.press('Escape')
    await p.keyboard.press('Escape')

    // ---- 7. the network back and the cut removed: the next build completes; the older cache stays while a page of the older build is open, then goes
    await ctx.setOffline(false)
    state.cut = null
    await srv.start(port)
    state.root = dist // (a page of the older build is opened and stays open)
    const old2 = await ctx.newPage()
    await old2.goto(url + '&old2=1')
    await old2.waitForSelector('.hero input[type=file]', { state: 'attached', timeout: 60000 })
    await old2.waitForTimeout(1500)
    state.root = next
    await p.goto(url)
    await hero()
    await openModels()
    // The failed fill is not tried again by itself (it failed a moment ago): a tap does, by the rule.
    await p.waitForSelector('.keep-retry', { timeout: 20000 })
    await p.click('.keep-retry')
    await p.waitForSelector('.keep-done', { timeout: 120000 })
    await p.waitForTimeout(2500)
    cs = await shells()
    console.log('next build complete, an older page open:', JSON.stringify(cs.map((c) => [c.name.slice(-12), c.done])))
    if (!cs.some((c) => c.name === c1[0].name)) fail('the older cache was deleted while a page of that build is open')
    await old2.close()
    await p.reload() // (the page tells the worker it is there: the older cache can go now)
    await hero()
    const done2 = await waitFor(async () => { const c = await shells(); return c.length === 1 && c[0].done && c[0].name === prefix + list2.id ? c : null }, 'the older cache to go', 60000).catch(async (e) => {
      const map = await p.evaluate(async (prefix) => (await (await (await caches.open(prefix + 'meta')).match(new URL('shell-clients', new URL('./', location.href)).href))?.text()) ?? '(none)', prefix)
      console.log('page now:', await scriptName(), await p.evaluate(() => document.querySelector('meta[name=onit-shell]')?.content), 'pages open:', ctx.pages().length)
      console.log('clients map:', map, '; caches:', JSON.stringify((await shells()).map((c) => [c.name, c.done])), '; ids: old', c1[0].name, 'next', prefix + list2.id)
      throw e
    })
    console.log('next build complete:', done2[0].name, done2[0].keys.length - 2, 'files; the older cache is gone')

    // ---- 8. on and at once off: nothing is left (a stopped fill removes what it stored, and a fill about to start does not start)
    await openModels()
    await p.click('.keep-app-switch') // off
    await waitFor(async () => (await shells()).length === 0, 'the caches to go after "off"', 30000)
    state.hits.length = 0
    await p.click('.keep-app-switch') // on
    await p.click('.keep-app-switch') // off, at once
    await p.waitForTimeout(5000)
    cs = await shells()
    if (cs.length) fail('on then off at once left a cache: ' + JSON.stringify(cs.map((c) => [c.name, c.keys.length, c.done])))
    const optin = await p.evaluate(async (prefix) => !!(await (await caches.open(prefix + 'meta')).match(new URL('shell-optin', new URL('./', location.href)).href)), prefix)
    if (optin) fail('the choice is still on in the worker after "off"')

    // ---- 9. the connection changes under a running fill: it pauses (now mobile data, which asks every time), its files stay, and it goes on over Wi-Fi
    await p.click('.rule-mobile')
    await p.click('.rule-mb[data-mb="0"]') // (mobile data: asks every time; over Wi-Fi it just goes)
    state.delay = { re: /ort-wasm.*\.wasm$|\/models\/retinaface_fp32\.onnx$/, ms: 45000 } // (the two big files arrive very late: the fill is still running, both fetches on their way, when the connection changes)
    state.aborted.length = 0
    state.hits.length = 0
    await p.click('.keep-app-switch') // on, over Wi-Fi: it starts
    await waitFor(async () => (await shells()).some((c) => c.keys.length > 15), 'some files stored', 60000)
    await waitFor(() => state.hits.some((h) => /ort-wasm.*\.wasm$/.test(h)) && state.hits.some((h) => /retinaface_fp32\.onnx$/.test(h)), 'both big files asked for', 60000)
    await p.evaluate(() => window.__setConn('cellular'))
    await p.waitForSelector('.keep-now', { timeout: 15000 })
    console.log('connection to mobile data: the sheet says', (await p.textContent('.keep-state')).trim())
    await p.waitForTimeout(3000)
    const mark = state.hits.length
    await p.waitForTimeout(3000)
    // Both fetches that were on their way are cut off (nothing completes over mobile data), and it is a pause, not a failure.
    if (!state.aborted.some((h) => /ort-wasm.*\.wasm$/.test(h)) || !state.aborted.some((h) => /retinaface_fp32\.onnx$/.test(h))) fail('the fetches on their way were not cut off by the pause: ' + state.aborted.join())
    if (await p.$('.keep-error')) fail('a pause shows as a failure')
    cs = await shells()
    const paused = cs[0]
    console.log('paused:', JSON.stringify(cs.map((c) => [c.name.slice(-12), c.keys.length, c.done])))
    if (cs.length !== 1 || paused.done || paused.keys.length < 15) fail('the paused fill did not keep its files: ' + JSON.stringify(cs.map((c) => [c.keys.length, c.done])))
    if (state.hits.length !== mark) fail('the fill went on over mobile data (Wi-Fi only)')
    if (paused.keys.some((k) => /ort-wasm.*\.wasm$|retinaface_fp32\.onnx$/.test(k))) fail('a file that was on its way finished over mobile data')
    const storedBefore = new Set(paused.keys)
    // On mobile data with the rule "ask every time": a load never puts the question over the page; the Models sheet offers it, and "Later" is remembered.
    await p.evaluate(() => { sessionStorage.removeItem('onit.offline.later'); localStorage.removeItem('onit.offline.later') })
    await p.reload()
    await hero()
    await p.waitForTimeout(2500)
    if (await p.$('.model-question')) fail('the question was put over the page on load')
    await openModels()
    await p.waitForSelector('.keep-offer', { timeout: 20000 })
    console.log('offer in the sheet:', (await p.textContent('.keep-offer')).replace(/\s+/g, ' ').trim())
    await p.click('.keep-offer-later')
    if (await p.$('.keep-offer')) fail('the offer stayed after Later')
    await p.keyboard.press('Escape')
    await p.keyboard.press('Escape')
    await p.reload()
    await hero()
    await p.waitForTimeout(2000)
    await openModels()
    await p.waitForTimeout(800)
    if (await p.$('.keep-offer') || await p.$('.model-question')) fail('asked again after Later')
    await p.click('.rule-wifi')
    await p.keyboard.press('Escape')
    await p.keyboard.press('Escape')
    // A load on mobile data: no fill traffic, and the page says it waits for Wi-Fi.
    const m2 = state.hits.length
    await p.reload()
    await hero()
    await p.waitForTimeout(3000)
    const asked = state.hits.slice(m2).filter((h) => /\/models\//.test(h))
    if (asked.length) fail('a load on mobile data fetched models: ' + asked.join())
    await openModels()
    await p.waitForSelector('.keep-now', { timeout: 15000 })
    if (!(await p.textContent('.keep-state')).includes('ממתין ל-Wi-Fi')) fail('no "waiting for Wi-Fi" note: ' + (await p.textContent('.keep-state')))
    if ((await shells())[0].done) fail('complete on mobile data')
    // Wi-Fi again: it goes on by itself, and what was stored is not fetched again.
    state.delay = null
    const m3 = state.hits.length
    await p.evaluate(() => window.__setConn('wifi'))
    await p.waitForSelector('.keep-done', { timeout: 120000 })
    const again = state.hits.slice(m3).filter((h) => storedBefore.has(`http://localhost:${port}${h}`))
    if (again.length > 3) fail('stored files were fetched again after the pause: ' + again.slice(0, 5).join())
    await p.click('.rule-mobile')
    await p.click('.rule-mb[data-mb="50"]')

    // ---- 10. a failed fill is not tried again by itself, also after the worker was stopped; a tap tries again (by the rule)
    await p.click('.keep-app-switch') // off
    await waitFor(async () => (await shells()).length === 0, 'the caches to go', 30000)
    state.cut = /\/models\/yunet_full\.onnx$/
    await p.click('.keep-app-switch') // on
    await p.waitForSelector('.keep-error', { timeout: 60000 })
    console.log('failed fill:', (await p.textContent('.keep-error')).trim())
    state.cut = null
    // The worker is stopped (unregistered: a new one reads what the old one kept in Cache Storage).
    await p.evaluate(async () => { for (const r of await navigator.serviceWorker.getRegistrations()) await r.unregister() })
    const m4 = state.hits.length
    await p.reload()
    await hero()
    await waitFor(() => p.evaluate(() => !!navigator.serviceWorker.controller), 'a worker in charge again', 30000)
    await p.waitForTimeout(4000)
    await openModels()
    await p.waitForSelector('.keep-error', { timeout: 20000 })
    if (await p.$('.keep-paused')) fail('a failed fill shows as paused after a restart')
    const retried = state.hits.slice(m4).filter((h) => /\/models\//.test(h))
    if (retried.length) fail('a failed fill was tried again by itself after a restart: ' + retried.join())
    await p.click('.keep-retry')
    await p.waitForSelector('.keep-done', { timeout: 120000 })
    console.log('OK')
  } catch (e) {
    console.log(logs.slice(-25).join('\n'))
    console.error('FAIL', e.stack || e)
    process.exitCode = 1
  } finally {
    await b.close()
    await srv.stop().catch(() => {})
    fs.rmSync(next, { recursive: true, force: true })
  }
})()
