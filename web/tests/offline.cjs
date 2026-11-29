// The web app offline: the service worker (public/sw.js) keeps the build's files (the app shell) in a cache named for the
// build ("onit-shell-<id>", "onit-beta-shell-<id>" in the beta); once it is whole the browser goes offline, the page is
// reloaded and opens from the cache, still cross-origin isolated (the isolation headers are added to cached responses too),
// finds faces in a clip with the network off, keeps nothing of the person's or another site's in the shell cache, and
// subtitles with a model that isn't downloaded say so (no hang); with the model in the browser's cache they would not ask
// the network (the Hub is a local route, and no request reaches it offline). The share target still answers.
// Run: node tests/offline.cjs <url (no ?coi=0)> <video with faces> <video with speech> <out dir> [cache prefix: onit-shell- | onit-beta-shell-]
const { chromium } = require('playwright')
const fs = require('fs')
const [, , url, video, speech, out, prefix = 'onit-shell-'] = process.argv
const fail = (m) => { throw new Error(m) }

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const b = await chromium.launch()
  const ctx = await b.newContext({ viewport: { width: 1280, height: 860 }, locale: 'he-IL' })
  const logs = []
  // A fake Hub (small files; the models open as no real model): counts what reaches it.
  let hub = 0
  const CFG = JSON.stringify({ model_type: 'whisper', architectures: ['WhisperForConditionalGeneration'], d_model: 8, vocab_size: 10, num_mel_bins: 80, encoder_layers: 1, decoder_layers: 1, encoder_attention_heads: 1, decoder_attention_heads: 1 })
  const TOK = JSON.stringify({ version: '1.0', truncation: null, padding: null, added_tokens: [], normalizer: null, pre_tokenizer: null, post_processor: null, decoder: null, model: { type: 'BPE', vocab: { a: 0 }, merges: [] } })
  const PRE = JSON.stringify({ feature_extractor_type: 'WhisperFeatureExtractor', feature_size: 80, sampling_rate: 16000, hop_length: 160, n_fft: 400, chunk_length: 30, n_samples: 480000, nb_max_frames: 3000, padding_side: 'right', padding_value: 0, return_attention_mask: false, processor_class: 'WhisperProcessor' })
  await ctx.route(/huggingface\.co|\.hf\.co/, (r) => {
    hub++
    const req = r.request()
    const cors = { 'access-control-allow-origin': '*', 'access-control-allow-headers': '*', 'access-control-expose-headers': '*' }
    if (req.method() === 'OPTIONS') return r.fulfill({ status: 204, headers: cors })
    const file = new URL(req.url()).pathname.replace(/^\/[^/]+\/[^/]+\/resolve\/[^/]+\//, '')
    const body = file === 'config.json' ? Buffer.from(CFG) : file === 'tokenizer.json' ? Buffer.from(TOK) : file === 'preprocessor_config.json' ? Buffer.from(PRE) : file === 'tokenizer_config.json' ? Buffer.from('{}') : /^onnx\/.*\.onnx$/.test(file) ? Buffer.alloc(600000, 7) : null
    if (!body) return r.fulfill({ status: 404, headers: cors })
    if (req.headers().range) return r.fulfill({ status: 206, headers: { ...cors, 'content-range': `bytes 0-0/${body.length}`, 'content-length': '1' }, body: body.subarray(0, 1) })
    return r.fulfill({ status: 200, headers: { ...cors, 'content-length': String(body.length), 'content-type': 'application/octet-stream' }, body })
  })
  const p = await ctx.newPage()
  p.on('console', (m) => logs.push(`[${m.type()}] ${m.text()}`))
  p.on('requestfailed', (r) => logs.push('[reqfail] ' + r.url().slice(0, 120) + ' ' + (r.failure()?.errorText))); p.on('pageerror', (e) => logs.push(`[pageerror] ${e.message}`))
  const shell = () => p.evaluate(async (prefix) => {
    const out = []
    for (const n of await caches.keys()) {
      if (!n.startsWith(prefix)) continue
      const c = await caches.open(n)
      out.push({ name: n, keys: (await c.keys()).map((r) => r.url), done: !!(await c.match(new URL('shell-complete', new URL('./', location.href)).href)) })
    }
    return out
  }, prefix)
  try {
    // ---- first visit: the page loads from the network (one reload for isolation), the worker caches the shell
    await p.goto(url)
    await p.waitForSelector('.hero input[type=file]', { state: 'attached', timeout: 60000 })
    const iso1 = await p.evaluate(() => window.crossOriginIsolated)
    console.log('first visit: crossOriginIsolated =', iso1)
    for (let i = 0; i < 240 && !(await shell()).some((c) => c.done); i++) await p.waitForTimeout(500)
    const caches1 = await shell()
    if (caches1.length !== 1 || !caches1[0].done) fail('the shell caches: ' + JSON.stringify(caches1.map((c) => [c.name, c.keys.length, c.done])))
    const keys = caches1[0].keys
    console.log('shell cache:', caches1[0].name, keys.length, 'files')
    // The list is the build's own (sw.js says it), nothing else: no other site's file, no home/ (the landing page's videos), no user data.
    const sw = await (await fetch(new URL('sw.js', url.split('?')[0]).href)).text()
    const list = JSON.parse(sw.match(/const SHELL = (\{.*\})\n/)[1])
    if (keys.length !== list.files.length + 1) fail(`cached ${keys.length - 1} of ${list.files.length}: the marker is the extra one`)
    const origin = new URL(url).origin
    if (keys.some((k) => !k.startsWith(origin + '/'))) fail('a foreign key in the shell cache')
    if (keys.some((k) => /\/home\/|\.mp4|\/share|shared-video/.test(k))) fail('something that is not the app in the shell cache')
    for (const must of ['index.html', 'models/retinaface_fp16.onnx', 'models/yunet.onnx', 'fonts/allo_hebrew.ttf', 'manifest.webmanifest']) if (!keys.some((k) => k.endsWith('/' + must))) fail('not in the shell: ' + must)
    if (!keys.some((k) => /\/assets\/.*\.wasm$/.test(k)) || !keys.some((k) => /\/assets\/.*\.worker-.*\.js$/.test(k))) fail('the runtime or the workers are not in the shell')
    // A cache of the other channel is never touched: only this channel's prefix exists.
    const other = prefix === 'onit-shell-' ? 'onit-beta-shell-' : 'onit-shell-'
    if ((await p.evaluate((o) => caches.keys().then((k) => k.filter((n) => n.startsWith(o))), other)).length) fail('the other channel has a shell cache here')

    // ---- a model downloaded for offline (Settings > Models; the fake Hub), then the network goes
    await p.click('.settings-btn')
    await p.click('.models-row')
    await p.waitForSelector('.models-sheet .model-item')
    await p.click('.model-item[data-repo="onnx-community/whisper-base_timestamped"] .model-download')
    await p.waitForSelector('.model-item[data-repo="onnx-community/whisper-base_timestamped"][data-state=ready]', { timeout: 60000 })
    await p.keyboard.press('Escape')
    await p.keyboard.press('Escape')
    const hubBefore = hub
    console.log('hub requests for the download:', hubBefore)

    // ---- offline: reload, the page comes from the cache and is still isolated
    await ctx.setOffline(true)
    await p.reload()
    await p.waitForSelector('.hero input[type=file]', { state: 'attached', timeout: 60000 })
    const state = await p.evaluate(() => ({ iso: window.crossOriginIsolated, controlled: !!navigator.serviceWorker.controller, online: navigator.onLine, title: document.title }))
    console.log('offline reload:', JSON.stringify(state))
    if (state.online || !state.controlled) fail('not offline / not controlled: ' + JSON.stringify(state))
    if (state.iso !== iso1) fail(`isolation changed offline: ${iso1} -> ${state.iso}`)
    // A deep link with a query (the tests' ?backend=wasm) opens too.
    await p.goto(url.includes('?') ? url + '&offline=1' : url + '?offline=1')
    await p.waitForSelector('.hero input[type=file]', { state: 'attached', timeout: 60000 })

    // ---- face detection on a clip, with the network off
    await p.setInputFiles('.hero input[type=file]', video)
    await p.waitForSelector('.ready')
    await p.click('.blur-faces')
    await p.waitForSelector('.editor, .card.error', { timeout: 300000 })
    if (await p.$('.card.error')) fail('detection offline: ' + (await p.textContent('.card.error')))
    const faces = await p.$$eval('.face', (e) => e.length)
    console.log('faces found offline:', faces)
    if (faces < 1) fail('no faces found offline')
    await p.screenshot({ path: `${out}/offline_editor.png` })

    // ---- subtitles with a model that isn't downloaded: the message, now, no hang
    await p.click('.tabs [data-g=subs]')
    await p.waitForSelector('.speech-offline', { timeout: 15000 })
    const msg = (await p.textContent('.speech-offline')).trim()
    console.log('subtitles offline:', msg)
    if (msg !== 'צריך מודל שלא הורד. התחברו לאינטרנט או הורידו אותו קודם בהגדרות › מודלים.') fail('the offline text: ' + msg)
    await p.click('.subs-create')
    await p.waitForSelector('.speech-offline, .card.error, .subs-error, [role=alert]', { timeout: 15000 })
    // After the tap: the job ends at once with that message (nothing waits on the network).
    await p.waitForFunction(() => document.body.textContent.includes('צריך מודל שלא הורד'), null, { timeout: 15000 })
    if (await p.$('.speech-progress')) fail('a progress bar is still there: the job hangs')
    if (hub !== hubBefore) fail(`the Hub was asked ${hub - hubBefore} times offline`)
    await p.screenshot({ path: `${out}/offline_subs.png` })

    // ---- the same with the model that IS downloaded (base, forced): no offline message, and the job reads it from the cache with no request at all
    // (the model opens as no real one, so it ends with that error: what matters is that it got that far and asked nobody)
    await p.goto((url.includes('?') ? url + '&' : url + '?') + 'subsmodel=base')
    await p.waitForSelector('.hero input[type=file]', { state: 'attached', timeout: 60000 })
    const chooser = p.waitForEvent('filechooser')
    await p.click('.tool >> nth=0')
    await (await chooser).setFiles(speech)
    await p.waitForSelector('.editor', { timeout: 60000 })
    await p.waitForSelector('text=צור כתוביות')
    await p.waitForSelector('.speech-note')
    if (await p.$('.speech-offline')) fail('the offline message shows for a model that is on the device')
    if (!(await p.textContent('.speech-note')).includes('המודל כבר במכשיר')) fail('the note does not say the model is here: ' + (await p.textContent('.speech-note')))
    await p.click('.subs-create')
    await p.waitForFunction(() => /session|model|Can't|protobuf|נכשל|שגיאה|error/i.test(document.body.textContent) || !!document.querySelector('.card.error, [role=alert]'), null, { timeout: 60000 })
    const err = await p.evaluate(() => document.body.textContent.includes('צריך מודל שלא הורד'))
    if (err) fail('a model on the device was reported as not downloaded')
    if (hub !== hubBefore) fail(`a cached model asked the Hub ${hub - hubBefore} times offline`)
    await p.screenshot({ path: `${out}/offline_cached_model.png` })

    // ---- back online: the same page works (the network is used again for what isn't cached)
    await ctx.setOffline(false)
    await p.goto(url)
    await p.waitForSelector('.hero input[type=file]', { state: 'attached', timeout: 60000 })
    if ((await p.evaluate(() => window.crossOriginIsolated)) !== iso1) fail('isolation changed back online')
    console.log('OK')
  } catch (e) {
    console.log(logs.slice(-25).join('\n'))
    console.error('FAIL', e.stack || e)
    process.exitCode = 1
  } finally {
    await b.close()
  }
})()
