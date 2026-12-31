// Settings > Models downloads, as the app's: every pack the web can use listed (Hebrew subtitles, the Whisper sizes) with its
// state; Download runs the pipeline a subtitles job opens, so the files land in Cache Storage "transformers-cache" under
// Transformers.js's own keys (https://huggingface.co/<repo>/resolve/<revision>/<file>) and a later run needs no network;
// progress (Downloading N%, the tab's title), then On device; Cancel; the network rule (mobile data asks first, Wait for
// Wi-Fi, Download now); "Download all for offline" asks the browser to keep the storage and says what it answered; with no
// connection the buttons are off and say so; Delete. Hugging Face is a local route serving small fake files (the
// real models are not downloaded here); the models open as no real model, which the download does not count as a failure.
// Run: node tests/modeldl.cjs <url> <out dir>
const { chromium } = require('playwright')
const fs = require('fs')
const [, , url, out] = process.argv

const CACHE = 'transformers-cache'
const BASE = 'https://huggingface.co/onnx-community/whisper-base_timestamped/resolve/main/'
const IVRIT = 'https://huggingface.co/instush/ivrit-whisper-large-v3-turbo-timestamped-onnx/resolve/c71eadaca74c0923a06632bdaeb7413ff9cff4cf/'
const SIZE = 600_000
const CONFIG = JSON.stringify({ model_type: 'whisper', architectures: ['WhisperForConditionalGeneration'], d_model: 8, vocab_size: 10, num_mel_bins: 80, encoder_layers: 1, decoder_layers: 1, encoder_attention_heads: 1, decoder_attention_heads: 1 })
const TOKENIZER = JSON.stringify({ version: '1.0', truncation: null, padding: null, added_tokens: [], normalizer: null, pre_tokenizer: null, post_processor: null, decoder: null, model: { type: 'BPE', vocab: { a: 0 }, merges: [] } })
const PREPROC = JSON.stringify({ feature_extractor_type: 'WhisperFeatureExtractor', feature_size: 80, sampling_rate: 16000, hop_length: 160, n_fft: 400, chunk_length: 30, n_samples: 480000, nb_max_frames: 3000, padding_side: 'right', padding_value: 0, return_attention_mask: false, processor_class: 'WhisperProcessor' })
const fail = (m) => { throw new Error(m) }

/** The fake Hub: the config and tokenizer files, two 600 KB "ONNX" files; [gate] holds the decoder back (so a download is seen part way). */
function fakeHub(state) {
  return async (route) => {
    try { await handle(route) } catch (e) { /* the page went away or the request was cut: nothing to answer */ }
  }
  async function handle(route) {
    const req = route.request()
    const u = new URL(req.url())
    const cors = { 'access-control-allow-origin': '*', 'access-control-allow-headers': '*', 'access-control-expose-headers': '*' }
    if (req.method() === 'OPTIONS') return route.fulfill({ status: 204, headers: cors })
    const m = u.pathname.match(/^\/([^/]+\/[^/]+)\/resolve\/([^/]+)\/(.+)$/)
    state.seen.push(`${req.method()}${req.headers().range ? ' range' : ''} ${u.pathname}`)
    if (!m) return route.fulfill({ status: 404, headers: cors })
    const file = m[3]
    let body
    if (file === 'config.json') body = Buffer.from(CONFIG)
    else if (file === 'tokenizer.json') body = Buffer.from(TOKENIZER)
    else if (file === 'preprocessor_config.json') body = Buffer.from(PREPROC)
    else if (file === 'tokenizer_config.json') body = Buffer.from('{}')
    else if (/^onnx\/.*\.onnx$/.test(file)) body = Buffer.alloc(SIZE, 7)
    else return route.fulfill({ status: 404, headers: cors })
    if (state.gate && /decoder_model/.test(file) && !req.headers().range) await state.gate.promise
    const headers = { ...cors, 'content-type': 'application/octet-stream' }
    if (req.headers().range) return route.fulfill({ status: 206, headers: { ...headers, 'content-range': `bytes 0-0/${body.length}`, 'content-length': '1' }, body: body.subarray(0, 1) })
    return route.fulfill({ status: 200, headers: { ...headers, 'content-length': String(body.length) }, body })
  }
}
const gate = () => { let open; const promise = new Promise((r) => { open = r }); return { promise, open } }
const keys = (p) => p.evaluate(async (c) => ((await caches.has(c)) ? (await (await caches.open(c)).keys()).map((r) => r.url) : []), CACHE)
const row = (repo) => `.model-item[data-repo="${repo}"]`
const BASE_REPO = 'onnx-community/whisper-base_timestamped'
const IVRIT_REPO = 'instush/ivrit-whisper-large-v3-turbo-timestamped-onnx'

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const b = await chromium.launch()
  const logs = []
  try {
    // ---------------------------------------------------------------- download, progress, cancel (Hebrew, a desktop)
    {
      const ctx = await b.newContext({ viewport: { width: 1000, height: 900 }, locale: 'he-IL' })
      const state = { seen: [], gate: null }
      await ctx.route(/huggingface\.co/, fakeHub(state))
      const p = await ctx.newPage()
      p.on('console', (m) => logs.push(`[${m.type()}] ${m.text()}`))
      p.on('pageerror', (e) => logs.push(`[pageerror] ${e.message}`))
      await p.goto(url)
      await p.click('.settings-btn')
      await p.waitForSelector('.settings-sheet')
      await p.click('.models-row')
      await p.waitForSelector('.models-sheet .model-item')
      // Every pack the web can use, in the app's groups, each Not downloaded with its size.
      const rows = await p.$$eval('.model-item', (els) => els.map((e) => ({ repo: e.dataset.repo, state: e.dataset.state, size: e.querySelector('.model-size').textContent, chip: e.querySelector('.model-state')?.textContent ?? '', dl: !!e.querySelector('.model-download'), name: e.querySelector('.model-name').textContent })))
      console.log('rows:', JSON.stringify(rows))
      const repos = rows.map((r) => r.repo)
      for (const r of [IVRIT_REPO, BASE_REPO, 'onnx-community/whisper-small_timestamped', 'onnx-community/whisper-large-v3-turbo_timestamped']) if (!repos.includes(r)) fail('no row for ' + r)
      if (rows.some((r) => r.state !== 'missing' || r.chip !== '' || !r.dl || !/\d+(\.\d)? (MB|GB)/.test(r.size))) fail('not "not downloaded" with a size: ' + JSON.stringify(rows))
      const groups = await p.$$eval('.model-group', (els) => els.map((e) => [e.dataset.group, e.querySelector('.model-group-head strong').textContent, e.querySelectorAll('.model-item').length]))
      if (JSON.stringify(groups) !== JSON.stringify([['he', 'כתוביות בעברית', 1], ['any', 'כתוביות בכל שפה', 3]])) fail('groups: ' + JSON.stringify(groups))
      if (!(await p.textContent('.models-total')).includes('0')) fail('used line')
      await p.waitForTimeout(700)
      await p.screenshot({ path: `${out}/he_before.png` })

      // Download Whisper base: the Hub is asked for the pipeline's files; held at the decoder, the row shows Downloading N% and the tab's title too.
      state.gate = gate()
      await p.click(`${row(BASE_REPO)} .model-download`)
      await p.waitForSelector(`${row(BASE_REPO)}[data-state=downloading]`, { timeout: 20000 })
      await p.waitForFunction((sel) => /^מוריד \d+%$/.test(document.querySelector(sel + ' .model-state').textContent) && Number(document.querySelector(sel + ' .model-state').textContent.match(/\d+/)[0]) > 0, row(BASE_REPO), { timeout: 20000 })
      const part = await p.evaluate((sel) => ({ chip: document.querySelector(sel + ' .model-state').textContent, bar: document.querySelector(sel + ' .model-bar')?.getAttribute('aria-valuenow'), title: document.title, cancel: !!document.querySelector(sel + ' .model-cancel'), of: document.querySelector(sel + ' .model-progress')?.textContent }), row(BASE_REPO))
      console.log('part way:', JSON.stringify(part))
      if (!part.cancel || !/^\(\d+%\)/.test(part.title) || !part.bar || !part.of) fail('progress: ' + JSON.stringify(part))
      // The other packs are not asked for and cannot be deleted while this one runs; the sheet blocks a second copy of the same download.
      if (await p.$(`${row(BASE_REPO)} .model-delete`)) fail('a pack that downloads can be deleted')
      await p.screenshot({ path: `${out}/he_downloading.png` })
      state.gate.open()
      await p.waitForSelector(`${row(BASE_REPO)}[data-state=ready]`, { timeout: 30000 })
      const ks = await keys(p)
      console.log('cache keys:', JSON.stringify(ks.map((k) => k.replace('https://huggingface.co/', ''))))
      for (const f of ['onnx/encoder_model_quantized.onnx', 'onnx/decoder_model_merged_quantized.onnx', 'config.json', 'tokenizer.json']) if (!ks.includes(BASE + f)) fail('not in the cache: ' + BASE + f)
      // (Transformers.js also keeps the runtime's own files, the site's, in this cache: the same as a subtitles job does.)
      if (ks.some((k) => !k.startsWith('https://huggingface.co/onnx-community/whisper-base_timestamped/resolve/main/') && !/\/assets\/ort-wasm[^/]*\.(mjs|wasm)$/.test(k))) fail('a foreign key in the cache: ' + ks.join())
      await p.waitForSelector(`${row(BASE_REPO)} .model-delete`, { timeout: 10000 })
      const done = await p.evaluate((sel) => ({ chip: document.querySelector(sel + ' .model-state').textContent, del: !!document.querySelector(sel + ' .model-delete'), dl: !!document.querySelector(sel + ' .model-download'), title: document.title }), row(BASE_REPO))
      if (done.chip !== 'במכשיר' || !done.del || done.dl || /^\(/.test(done.title)) fail('after the download: ' + JSON.stringify(done))
      if (!(await p.textContent('.model-toast').catch(() => ''))?.includes('Whisper base')) fail('no "model ready" toast')
      // Cancel: another pack, held at its decoder; Cancel ends it and it is Not downloaded again, nothing of it kept as done.
      state.gate = gate()
      await p.click(`${row('onnx-community/whisper-small_timestamped')} .model-download`)
      await p.waitForSelector(`${row('onnx-community/whisper-small_timestamped')}[data-state=downloading]`, { timeout: 20000 })
      await p.click(`${row('onnx-community/whisper-small_timestamped')} .model-cancel`)
      await p.waitForSelector(`${row('onnx-community/whisper-small_timestamped')}[data-state=missing]`, { timeout: 10000 })
      if (!(await p.$(`${row('onnx-community/whisper-small_timestamped')} .model-download`))) fail('no Download after Cancel')
      await p.waitForTimeout(600)
      if ((await p.evaluate(() => document.title)).startsWith('(')) fail('the title still shows a percent after Cancel')
      const ks2 = await keys(p)
      if (ks2.some((k) => k.includes('whisper-small') && /decoder_model/.test(k))) fail('a cancelled file was kept as done')
      state.gate.open()

      // Delete (the existing flow) still works on a pack that is on the device.
      await p.click(`${row(BASE_REPO)} .model-delete`)
      await p.click('.model-confirm .model-confirm-yes')
      await p.waitForSelector(`${row(BASE_REPO)}[data-state=missing]`, { timeout: 10000 })
      if ((await keys(p)).some((k) => k.includes('whisper-base'))) fail('delete left files')

      // Download all for offline: asks the browser to keep the storage and says what it answered; queues Hebrew's pack and the device's Whisper.
      state.gate = null
      await p.click('.models-download-all')
      await p.waitForSelector('.models-persist', { timeout: 15000 })
      const persist = await p.textContent('.models-persist')
      console.log('persist line:', persist)
      if (!['האחסון נשמר', 'הדפדפן עלול למחוק את המודלים כשנגמר המקום.'].includes(persist.trim())) fail('persist line: ' + persist)
      await p.waitForSelector(`${row(IVRIT_REPO)}[data-state=ready]`, { timeout: 60000 })
      const iv = (await keys(p)).filter((k) => k.startsWith(IVRIT))
      if (!iv.includes(IVRIT + 'onnx/encoder_model_q4.onnx') || !iv.includes(IVRIT + 'onnx/decoder_model_merged_q4.onnx')) fail('the pinned commit\'s keys: ' + iv.join())
      await p.waitForSelector('.models-download-all:disabled', { timeout: 60000 })
      await p.screenshot({ path: `${out}/he_all.png` })

      // No connection: the buttons are off and it says so.
      await ctx.setOffline(true)
      await p.waitForSelector('.models-offline')
      if (!(await p.$(`${row(BASE_REPO)} .model-download:disabled`))) fail('Download is not disabled with no connection')
      if (!(await p.textContent('.models-offline')).includes('אין חיבור לאינטרנט')) fail('offline text')
      await ctx.setOffline(false)
      await ctx.close()
    }

    // ---------------------------------------------------------------- the network rule (a phone on mobile data), in English
    {
      const ctx = await b.newContext({ viewport: { width: 393, height: 851 }, locale: 'he-IL', isMobile: true, hasTouch: true })
      await ctx.addInitScript(() => {
        try { localStorage.setItem('onit.lang', 'en') } catch {}
        Object.defineProperty(navigator, 'connection', { value: { type: 'cellular', saveData: false, addEventListener() {}, removeEventListener() {} }, configurable: true })
      })
      const state = { seen: [], gate: gate() }
      await ctx.route(/huggingface\.co/, fakeHub(state))
      const p = await ctx.newPage()
      p.on('pageerror', (e) => logs.push(`[pageerror] ${e.message}`))
      await p.goto(url)
      await p.click('.settings-btn')
      await p.click('.models-row')
      await p.waitForSelector('.models-sheet .model-item')
      // Download all for offline: Hebrew's pack is a choice of its own, with its size.
      const ivritChoice = await p.textContent('.offline-ivrit + span')
      if (!/ivrit\.ai/.test(ivritChoice) || !/\d+ MB/.test(ivritChoice)) fail('the Hebrew choice: ' + ivritChoice)
      // Not downloaded: no state words, the button says it.
      if (await p.$(`${row(IVRIT_REPO)} .model-state`) || (await p.textContent(`${row(IVRIT_REPO)} .model-download`)) !== 'Download') fail('English: a pack that is not downloaded')
      // A big download on mobile data asks first; "Wait for Wi-Fi" holds it, "Download now" on the row starts it.
      await p.click(`${row(IVRIT_REPO)} .model-download`)
      await p.waitForSelector('.model-question')
      const q = await p.textContent('.model-question')
      console.log('question:', q.replace(/\s+/g, ' '))
      if (!q.includes('Download on mobile data?') || !/\d+ MB/.test(q)) fail('the question: ' + q)
      await p.screenshot({ path: `${out}/en_question.png` })
      await p.click('.model-wifi')
      await p.waitForSelector(`${row(IVRIT_REPO)}[data-state=waiting]`)
      if ((await p.textContent(`${row(IVRIT_REPO)} .model-state`)) !== 'Waiting for Wi-Fi') fail('waiting chip')
      if (state.seen.length) fail('the Hub was asked while waiting for Wi-Fi')
      await p.click(`${row(IVRIT_REPO)} .model-now`)
      await p.waitForSelector(`${row(IVRIT_REPO)}[data-state=downloading]`, { timeout: 20000 })
      await p.click(`${row(IVRIT_REPO)} .model-cancel`)
      await p.waitForSelector(`${row(IVRIT_REPO)}[data-state=missing]`)
      // "Wi-Fi only" waits without asking.
      await p.click('.rule-wifi')
      await p.click(`${row(BASE_REPO)} .model-download`)
      await p.waitForSelector(`${row(BASE_REPO)}[data-state=waiting]`)
      if (await p.$('.model-question')) fail('asked on Wi-Fi only')
      await p.click(`${row(BASE_REPO)} .model-cancel`)
      // The rule is kept.
      await p.reload()
      await p.click('.settings-btn')
      await p.click('.models-row')
      await p.waitForSelector('.rule-wifi.on')
      await p.waitForTimeout(700)
      await p.screenshot({ path: `${out}/en_phone.png` })
      state.gate.open()
      await ctx.close()
    }
    console.log('OK')
  } catch (e) {
    console.log(logs.slice(-25).join('\n'))
    console.error('FAIL', e.stack || e)
    process.exitCode = 1
  } finally {
    await b.close()
  }
})()
