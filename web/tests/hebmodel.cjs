// The offer of the Hebrew model (ivrit.ai) in Subtitles > Create, on a phone (390 x 844, Hebrew): when the speech is Hebrew
// (chosen, or "Automatic" in the Hebrew app) and the phone's small model is what would run, a card above "Create subtitles" says
// the Hebrew model is much more accurate, its size (what the pack downloads), Wi-Fi, on the device and offline, with "Use the
// Hebrew model" and "Not now". "Not now" hides it and is remembered (14 days, or until Settings > Models is opened); the model
// is downloaded through the Settings > Models pack download (the Hub is a local route with small fake files: the real 763 MB
// are never fetched), with progress and Cancel, then chosen, and the default for Hebrew afterwards; a failed download says why
// and keeps the current model, with "Create subtitles" still there. The "Automatic" chip names the app's language, whatever
// language chip was tapped last. English: the same card in English, and no card for "Automatic".
// Run: node tests/hebmodel.cjs <url> <video> <out dir>
const { chromium } = require('playwright')
const F = require('./flow.cjs')
const fs = require('fs')
const [, , url, video, out] = process.argv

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
    // state.fail: the Hub does not give the Hebrew model's files (a 404, as when its repo is closed).
    if (state.fail && m[1].startsWith('instush/')) return route.fulfill({ status: 404, headers: cors })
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
/** The size on the "Use" button is on screen whole: its box is inside the button, the button inside the card, the card inside the page, and nothing scrolls sideways. */
const sizeVisible = (p) => p.evaluate(() => {
  const n = document.querySelector('.hebrew-offer-sum'), u = document.querySelector('.hebrew-offer-use'), c = document.querySelector('.hebrew-offer')
  if (!n || !u || !c) return 'missing: ' + [!!n, !!u, !!c]
  const a = n.getBoundingClientRect(), b = u.getBoundingClientRect(), d = c.getBoundingClientRect()
  const inside = (x, y) => x.left >= y.left - 0.5 && x.right <= y.right + 0.5
  if (!/\d+(\.\d+)? (MB|GB)/.test(n.textContent)) return 'no size: ' + n.textContent
  if (!(a.width > 10 && inside(a, b) && inside(b, d) && d.left >= 0 && d.right <= innerWidth)) return 'clipped: ' + JSON.stringify([a, b, d].map((r) => [Math.round(r.left), Math.round(r.right)]))
  const l = document.querySelector('.hebrew-offer-later')
  if (l && Math.abs((l.getBoundingClientRect().top + l.getBoundingClientRect().bottom) / 2 - (b.top + b.bottom) / 2) > 6) return 'the two buttons are not together'
  if (document.documentElement.scrollWidth > innerWidth || [...document.querySelectorAll('.panel-body, .subs-start')].some((e) => e.scrollWidth > e.clientWidth + 1)) return 'scrolls sideways'
  return null
})
const gate = () => { let open; const promise = new Promise((r) => { open = r }); return { promise, open } }
const IVRIT_MB = 763
const DAY = 86_400_000
// The phone sizes the first screen is held at (Create and the language chips stay whole with the card showing), and both editors.
const SIZES = [[320, 568], [360, 640], [390, 844]]

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const b = await chromium.launch()
  const logs = []
  const newCtx = async (en, size = [390, 844], metered = false, desktop = false) => {
    const ctx = await b.newContext({ viewport: { width: size[0], height: size[1] }, locale: en ? 'en-US' : 'he-IL', hasTouch: !desktop, isMobile: !desktop })
    // Mobile data: a download of this size asks first (Chrome on Android tells; the rule's default asks above a size).
    if (metered) await ctx.addInitScript(() => { Object.defineProperty(navigator, 'connection', { get: () => ({ type: 'cellular', saveData: false, addEventListener() {}, removeEventListener() {} }) }) })
    // A phone is a weak device whatever machine runs the test (2 cores, 4 GB): the quality chips and the plans are then the phone's.
    if (!desktop) await ctx.addInitScript(() => { Object.defineProperty(navigator, 'hardwareConcurrency', { get: () => 2 }); Object.defineProperty(navigator, 'deviceMemory', { get: () => 4 }) })
    const state = { seen: [], gate: null, fail: false }
    await ctx.route(/huggingface\.co|\.hf\.co/, fakeHub(state))
    if (en) await ctx.addInitScript(() => { try { if (!localStorage.getItem('onit.lang')) localStorage.setItem('onit.lang', 'en') } catch {} })
    return { ctx, state }
  }
  const open = async (ctx) => {
    const p = await ctx.newPage()
    p.on('console', (m) => logs.push(`[${m.type()}] ${m.text()}`))
    p.on('pageerror', (e) => logs.push(`[pageerror] ${e.message}`))
    await p.goto(url)
    await p.waitForTimeout(800)
    await edit(p)
    return p
  }
  const edit = async (p) => {
    await F.pickIn(p, video, 'subs')
    await p.waitForSelector('.editor .tabs', { timeout: 60000 })
    await p.waitForSelector('.subs-create')
  }
  const card = (p) => p.$('.hebrew-offer')
  const gone = async (p, ms = 1500) => { await p.waitForTimeout(ms); return !(await card(p)) }
  const chip = (p, label) => p.locator('.lang-chips .chip', { hasText: label }).first()
  const autoText = (p) => p.locator('.lang-chips .chip').first().textContent()
  const store = (p, suffix) => p.evaluate((s) => Object.entries(localStorage).find(([k]) => k.endsWith(s))?.[1] ?? null, suffix)
  try {
    // ---------------------------------------------------------------- Hebrew, a phone: the card, the language chips, the auto label
    {
      const { ctx } = await newCtx(false)
      const p = await open(ctx)
      await p.waitForSelector('.hebrew-offer', { timeout: 15000 })
      const info = await p.evaluate(() => {
        return { text: document.querySelector('.hebrew-offer').textContent, sideways: document.documentElement.scrollWidth > innerWidth || [...document.querySelectorAll('.panel-body, .subs-start')].some((e) => e.scrollWidth > e.clientWidth + 1), use: !!document.querySelector('.hebrew-offer-use'), later: !!document.querySelector('.hebrew-offer-later') }
      })
      console.log('card:', JSON.stringify(info))
      if (!info.use || !info.later) fail('the two buttons: ' + JSON.stringify(info))
      if (info.sideways) fail('the page scrolls sideways')
      if (!info.text.includes('מדויק הרבה יותר')) fail('no "much more accurate"')
      if (!info.text.includes(`${IVRIT_MB} MB`)) fail('the size is not the pack\'s ' + IVRIT_MB + ' MB: ' + info.text)
      if (!info.text.includes('Wi-Fi') || !info.text.includes('נשמר במכשיר') || !info.text.includes('בלי חיבור')) fail('Wi-Fi / on the device / offline: ' + info.text)
      await p.screenshot({ path: `${out}/1_card.png` })
      // The Automatic chip names the app's language (Hebrew here), whichever language was tapped last.
      if ((await autoText(p)).trim() !== 'אוטומטי (עברית)') fail('auto label: ' + (await autoText(p)))
      await chip(p, 'ערבית').click()
      if (!(await gone(p, 600))) fail('the card shows for Arabic')
      if ((await autoText(p)).trim() !== 'אוטומטי (עברית)') fail('auto label after Arabic: ' + (await autoText(p)))
      await chip(p, 'אנגלית').click()
      if ((await autoText(p)).trim() !== 'אוטומטי (עברית)') fail('auto label after English: ' + (await autoText(p)))
      if (!(await gone(p, 400))) fail('the card shows for English')
      await chip(p, 'עברית').click()
      await p.waitForSelector('.hebrew-offer', { timeout: 5000 })
      await chip(p, 'ערבית').click()
      await chip(p, 'אוטומטי').click()
      await p.waitForSelector('.hebrew-offer', { timeout: 5000 })
      console.log('auto in the Hebrew app shows the card')
      // Persian: no card, and the label is still the app's language.
      await chip(p, 'פרסית').click()
      if (!(await gone(p, 400))) fail('the card shows for Persian')
      if ((await autoText(p)).trim() !== 'אוטומטי (עברית)') fail('auto label after Persian')
      await chip(p, 'אוטומטי').click()
      await p.waitForSelector('.hebrew-offer')

      // "Not now": hidden, kept for 14 days; a reload and a new editor still hide it.
      const t0 = Date.now()
      await p.click('.hebrew-offer-later')
      if (!(await gone(p, 500))) fail('"Not now" did not hide the card')
      const until = Number(await store(p, '.subs.hebOfferUntil'))
      console.log('snoozed until', until - t0, 'ms from now')
      if (!(until > t0 + 14 * DAY - 60000 && until < Date.now() + 14 * DAY + 60000)) fail('the snooze is not 14 days: ' + until)
      await p.reload()
      await p.waitForTimeout(800)
      await edit(p)
      if (!(await gone(p, 1500))) fail('the card came back after a reload while snoozed')
      // Expired: the card is back.
      await p.evaluate(() => { for (const k of Object.keys(localStorage)) if (k.endsWith('.subs.hebOfferUntil')) localStorage.setItem(k, String(Date.now() - 1000)) })
      await p.reload()
      await p.waitForTimeout(800)
      await edit(p)
      await p.waitForSelector('.hebrew-offer', { timeout: 15000 })
      console.log('back after the snooze ended')
      // Settings > Models opened: the snooze ends at once.
      await p.click('.hebrew-offer-later')
      await p.reload()
      await p.waitForTimeout(800)
      await p.click('.settings-btn')
      await p.waitForSelector('.settings-sheet')
      await p.click('.models-row')
      await p.waitForSelector('.models-sheet .model-item')
      if (await store(p, '.subs.hebOfferUntil')) fail('opening Settings > Models did not end the snooze')
      console.log('Settings > Models ends the snooze')
      await ctx.close()
    }

    // ---------------------------------------------------------------- the download: progress, Cancel, then chosen and the default
    {
      const { ctx, state } = await newCtx(false)
      const p = await open(ctx)
      await p.waitForSelector('.hebrew-offer')
      // Cancel part way: the offer is back, the model is not chosen.
      state.gate = gate()
      await p.click('.hebrew-offer-use')
      await p.waitForSelector('.status-strip[data-task=download] .status-cancel', { timeout: 20000 })
      await p.waitForFunction(() => /\d+ MB \/ \d+ MB/.test(document.querySelector('.status-strip[data-task=download] .ss-hint')?.textContent ?? '') || /%/.test(document.querySelector('.status-strip[data-task=download]')?.textContent ?? ''), null, { timeout: 20000 }).catch(() => {})
      const part = await p.evaluate(() => ({ state: document.querySelector('.hebrew-offer-state')?.textContent, bar: !!document.querySelector('.status-strip[data-task=download] .task-ic') && !document.querySelector('.hebrew-offer .progress'), create: !document.querySelector('.subs-create')?.disabled, bytes: document.querySelector('.status-strip[data-task=download] .ss-hint')?.textContent ?? null }))
      console.log('downloading:', JSON.stringify(part))
      if (!part.bar || !part.create) fail('progress / create while downloading: ' + JSON.stringify(part))
      await p.screenshot({ path: `${out}/2_downloading.png` })
      await p.click('.status-strip[data-task=download] .status-cancel')
      await p.waitForSelector('.hebrew-offer-use', { timeout: 10000 })
      if (await store(p, '.subs.hebrewModel')) fail('chosen after Cancel')
      state.gate.open()
      state.gate = null
      // Again, to the end: the card goes, the Hebrew model is chosen.
      await p.click('.hebrew-offer-use')
      await p.waitForFunction(() => !document.querySelector('.hebrew-offer'), null, { timeout: 60000 })
      await p.waitForFunction(() => Object.entries(localStorage).some(([k, v]) => k.endsWith('.subs.hebrewModel') && v === '1'), null, { timeout: 10000 })
      // Fast / better quality are not touched: only Hebrew runs on the Hebrew model.
      if (await store(p, '.subs.quality')) fail('the quality choice was changed: ' + await store(p, '.subs.quality'))
      const ks = await p.evaluate(async () => (await (await caches.open('transformers-cache')).keys()).map((r) => r.url))
      if (!ks.some((k) => k.includes('instush/ivrit-whisper-large-v3-turbo-timestamped-onnx') && k.includes('encoder_model_q4.onnx'))) fail('the Settings > Models cache has no ivrit file: ' + ks.join())
      console.log('downloaded and chosen')
      await p.screenshot({ path: `${out}/3_chosen.png` })
      // Later: no card, and the Hebrew model is what runs for Hebrew (the note names it).
      await p.reload()
      await p.waitForTimeout(800)
      await edit(p)
      await p.waitForSelector('.speech-note', { state: 'attached' })
      if (!(await gone(p, 800))) fail('the card shows with the model on the device')
      if (!(await p.textContent('.speech-note')).includes('ivrit.ai')) fail('the note does not name the Hebrew model: ' + await p.textContent('.speech-note'))
      // Another language is not on the Hebrew model: the phone's small one, as before.
      await chip(p, 'ערבית').click()
      await p.waitForFunction(() => !document.querySelector('.speech-note')?.textContent.includes('ivrit.ai'), null, { timeout: 10000 })
      if (await store(p, '.subs.quality')) fail('choosing Arabic stored a quality')
      await chip(p, 'עברית').click()
      await p.waitForFunction(() => document.querySelector('.speech-note')?.textContent.includes('ivrit.ai'), null, { timeout: 10000 })
      // The quality chips show their own plans while the Hebrew model is chosen: real sizes, and "on the device" only for the Hebrew model's (the only one cached).
      await p.evaluate(() => document.querySelectorAll('details.subs-more, details.sub-fine').forEach((d) => { d.open = true }))
      await p.waitForTimeout(1000)
      const chips = await p.evaluate(() => [...document.querySelectorAll('.speech-quality .chip')].map((c) => [c.dataset.q, c.textContent.trim()]))
      console.log('chips with the flag on:', JSON.stringify(chips))
      for (const [q, text] of chips) {
        if (q === 'hebrew') { if (!text.includes('במכשיר')) fail('the Hebrew chip does not say it is on the device: ' + text) }
        else if (text.includes('במכשיר') || text.includes(`${IVRIT_MB} MB`) || !/\d+ MB/.test(text)) fail(`the ${q} chip shows the Hebrew model's plan: ` + text)
      }
      // The default without a stored choice: it is the Hebrew model once downloaded; the person can switch back in the quality choice.
      await p.evaluate(() => { for (const k of Object.keys(localStorage)) if (k.endsWith('.subs.quality') || k.endsWith('.subs.hebrewModel')) localStorage.removeItem(k) })
      await p.reload()
      await p.waitForTimeout(800)
      await edit(p)
      await p.waitForSelector('.speech-note', { state: 'attached' })
      await p.waitForFunction(() => document.querySelector('.speech-note')?.textContent.includes('ivrit.ai'), null, { timeout: 10000 })
      await p.evaluate(() => document.querySelectorAll('details.subs-more, details.sub-fine').forEach((d) => { d.open = true }))
      const fast = p.locator('.speech-quality .chip[data-q=fast]').first()
      if ((await fast.count()) !== 1) fail('no "fast" chip in the quality choice')
      await fast.click()
      await p.waitForFunction(() => !document.querySelector('.speech-note')?.textContent.includes('ivrit.ai'), null, { timeout: 10000 })
      console.log('switched back to the small model in the quality choice')
      await ctx.close()
    }

    // ---------------------------------------------------------------- Settings > Models: a cancel there ends the wish; a later download there does not switch the model
    {
      const { ctx, state } = await newCtx(false)
      const p = await open(ctx)
      await p.waitForSelector('.hebrew-offer')
      state.gate = gate()
      await p.click('.hebrew-offer-use')
      await p.waitForSelector('.status-strip[data-task=download] .status-cancel', { timeout: 20000 })
      await F.tapMenu(p, '.settings-open')
      await p.waitForSelector('.settings-sheet')
      await p.click('.models-row')
      const row = '.model-item[data-repo="instush/ivrit-whisper-large-v3-turbo-timestamped-onnx"]'
      await p.waitForSelector(`${row} .model-cancel`, { timeout: 20000 })
      await p.click(`${row} .model-cancel`)
      await p.waitForSelector(`${row}[data-state=missing]`, { timeout: 10000 })
      state.gate.open()
      state.gate = null
      await p.click(`${row} .model-download`)
      await p.waitForSelector(`${row}[data-state=ready]`, { timeout: 60000 })
      await p.waitForTimeout(500)
      if (await store(p, '.subs.hebrewModel')) fail('a download from Settings switched the model after the card\'s was cancelled there')
      console.log('a cancel in Settings ended the wish')
      await ctx.close()
    }

    // ---------------------------------------------------------------- mobile data: the question first; dismissed, nothing is chosen; answered "now", the model downloads and is chosen
    {
      const { ctx } = await newCtx(false, [390, 844], true)
      await ctx.addInitScript(() => { try { localStorage.setItem('onit.models.rule', JSON.stringify({ wifiOnly: false, askOverMb: 0 })) } catch {} })
      const p = await open(ctx)
      await p.waitForSelector('.hebrew-offer')
      await p.click('.hebrew-offer-use')
      await p.waitForSelector('.model-question', { timeout: 10000 })
      const q = await p.textContent('.model-question-text')
      console.log('question:', q)
      if (!q.includes(`${IVRIT_MB} MB`)) fail('the question has no size: ' + q)
      await p.keyboard.press('Escape')
      await p.waitForSelector('.model-question', { state: 'detached', timeout: 5000 })
      await p.waitForSelector('.hebrew-offer-use')
      if (await store(p, '.subs.hebrewModel')) fail('chosen with the question dismissed')
      await p.click('.hebrew-offer-use')
      await p.waitForSelector('.model-question')
      await p.click('.model-now')
      await p.waitForFunction(() => !document.querySelector('.hebrew-offer'), null, { timeout: 60000 })
      await p.waitForFunction(() => Object.entries(localStorage).some(([k, v]) => k.endsWith('.subs.hebrewModel') && v === '1'), null, { timeout: 10000 })
      console.log('mobile data: dismissed then allowed')
      await ctx.close()
    }

    // ---------------------------------------------------------------- a failed download: why, the current model stays, "Create subtitles" is there
    {
      const { ctx, state } = await newCtx(false)
      state.fail = true
      const p = await open(ctx)
      await p.waitForSelector('.hebrew-offer')
      await p.click('.hebrew-offer-use')
      await p.waitForSelector('.hebrew-offer-fail', { timeout: 30000 })
      const f = await p.evaluate(() => ({ text: document.querySelector('.hebrew-offer-fail').textContent, create: !document.querySelector('.subs-create').disabled }))
      console.log('failed:', JSON.stringify(f))
      if (!f.text.includes('ממשיכים עם המודל הנוכחי') || !f.create) fail('failure: ' + JSON.stringify(f))
      if (await store(p, '.subs.hebrewModel')) fail('chosen after a failure')
      await p.screenshot({ path: `${out}/4_failed.png` })
      await p.click('.hebrew-offer-later')
      if (!(await gone(p, 500))) fail('"Not now" after a failure left the card')
      await ctx.close()
    }

    // ---------------------------------------------------------------- mobile data, a failure, then Try again: the question again, and the Hebrew model is chosen when it is done
    {
      const { ctx, state } = await newCtx(false, [390, 844], true)
      await ctx.addInitScript(() => { try { localStorage.setItem('onit.models.rule', JSON.stringify({ wifiOnly: false, askOverMb: 0 })) } catch {} })
      state.fail = true
      const p = await open(ctx)
      await p.waitForSelector('.hebrew-offer')
      await p.click('.hebrew-offer-use')
      await p.waitForSelector('.model-question', { timeout: 10000 })
      await p.click('.model-now')
      await p.waitForSelector('.hebrew-offer-fail', { timeout: 30000 })
      state.fail = false
      await p.click('.hebrew-offer-retry')
      await p.waitForSelector('.model-question', { timeout: 5000 })
      await p.click('.model-now')
      await p.waitForFunction(() => !document.querySelector('.hebrew-offer'), null, { timeout: 60000 })
      await p.waitForFunction(() => Object.entries(localStorage).some(([k, v]) => k.endsWith('.subs.hebrewModel') && v === '1'), null, { timeout: 10000 })
      console.log('retry on mobile data: chosen')
      await ctx.close()
    }

    // ---------------------------------------------------------------- a computer (1280 x 800, 8 cores, 8 GB, no threads on this page): the card shows (the small model runs), one line, the size on Use, and nothing moves after it shows
    for (const en of [false, true]) {
      const { ctx } = await newCtx(en, [1280, 800], false, true)
      await ctx.addInitScript(() => { Object.defineProperty(navigator, 'gpu', { get: () => undefined }); Object.defineProperty(navigator, 'hardwareConcurrency', { get: () => 8 }); Object.defineProperty(navigator, 'deviceMemory', { get: () => 8 }) })
      const p = await open(ctx)
      if (en) await p.locator('.lang-chips .chip', { hasText: 'Hebrew' }).first().click()
      await p.waitForSelector('.hebrew-offer', { timeout: 10000 }).catch(() => fail('no card on a computer without threads (the small model runs there)'))
      const pos = () => p.evaluate(() => { const r = (s) => document.querySelector(s)?.getBoundingClientRect().top ?? null; return [r('.subs-create'), r('.speech-note'), r('.hebrew-offer')] })
      const a = await pos()
      await p.waitForTimeout(1500)
      const c = await pos()
      console.log('desktop positions', en ? 'en' : 'he', JSON.stringify(a), JSON.stringify(c))
      if (JSON.stringify(a) !== JSON.stringify(c)) fail('something moved after the card showed on a computer: ' + JSON.stringify([a, c]))
      { const m = await sizeVisible(p); if (m) fail('the size on Use on a computer: ' + m) }
      await p.screenshot({ path: `${out}/card_1280x800_${en ? 'en' : 'he'}.png` })
      await ctx.close()
    }

    // ---------------------------------------------------------------- the first screen with the card showing: "Create subtitles" and the language chips whole, at three phone sizes, in both phone editors
    for (const sheet of [0, 1]) {
      for (const size of SIZES) {
        const { ctx } = await newCtx(false, size)
        const p = await ctx.newPage()
        p.on('pageerror', (e) => logs.push(`[pageerror] ${e.message}`))
        await p.goto(url + `&sheet=${sheet}`)
        await p.waitForTimeout(800)
        await edit(p)
        await p.waitForSelector('.hebrew-offer', { timeout: 15000 })
        // The sheet settles at its first snap (it moves in, and the video is laid out) before it is measured.
        await p.waitForTimeout(1800)
        const measure = (pg = p) => pg.evaluate(() => {
          const rect = (s) => { const e = document.querySelector(s); return e ? e.getBoundingClientRect() : null }
          const bar = rect('.tabs')
          const tsheet = !!document.querySelector('.editor.tsheet')
          const limit = tsheet ? innerHeight : bar.top
          const c = rect('.subs-create'), l = rect('.lang-chips'), o = rect('.hebrew-offer')
          return { tsheet, limit, create: [c.top, c.bottom], chips: [l.top, l.bottom], card: o ? [o.top, o.bottom] : null, sideways: document.documentElement.scrollWidth > innerWidth, useHeight: o ? rect('.hebrew-offer-use').height : 0, useClass: o ? document.querySelector('.hebrew-offer-use').className : '' }
        })
        const r = await measure()
        // The title may wrap but the buttons stay inside the screen, and nothing moves after the card has shown.
        const one = await p.evaluate(() => { const e = document.querySelector('.hebrew-offer-title'); const b = document.querySelector('.hebrew-offer-btns').getBoundingClientRect(); const t = e.getBoundingClientRect(); return t.width > 0 && b.right <= innerWidth + 1 && b.left >= -1 })
        if (!one) fail(`the card's title or buttons do not fit at ${size} sheet=${sheet}`)
        await p.waitForTimeout(1200)
        const later = await measure()
        if (JSON.stringify([r.create, r.chips, r.card]) !== JSON.stringify([later.create, later.chips, later.card])) fail(`something moved after the card showed at ${size} sheet=${sheet}: ` + JSON.stringify([r, later]))
        console.log(`first screen ${size.join('x')} sheet=${sheet}:`, JSON.stringify(r))
        if (sheet === 1 || size[0] !== 360) await p.screenshot({ path: `${out}/size_${size.join('x')}_sheet${sheet}.png` })
        // The same screen with no card (English, "Automatic" is English there): Create and the chips are where they are with it, so the card pushes nothing off the first screen.
        const en = await newCtx(true, size)
        const pe = await en.ctx.newPage()
        await pe.goto(url + `&sheet=${sheet}`)
        await pe.waitForTimeout(800)
        await edit(pe)
        await pe.waitForTimeout(1800)
        if (await pe.$('.hebrew-offer')) fail('a card in the English app with Automatic')
        const base = await measure(pe)
        console.log('without the card:', JSON.stringify([base.create, base.chips]))
        const near = (x, y) => Math.abs(x[0] - y[0]) < 1.5 && Math.abs(x[1] - y[1]) < 1.5
        if (!near(r.create, base.create) || !near(r.chips, base.chips)) fail(`the card moved Create or the chips at ${size} sheet=${sheet}: ` + JSON.stringify([r, base]))
        // The size is on the button, whole, in Hebrew and (after choosing Hebrew) in English, collapsed.
        { const m = await sizeVisible(p); if (m) fail(`the size on Use (he) at ${size} sheet=${sheet}: ` + m) }
        await pe.locator('.lang-chips .chip', { hasText: 'Hebrew' }).first().click()
        await pe.waitForSelector('.hebrew-offer')
        { const m = await sizeVisible(pe); if (m) fail(`the size on Use (en) at ${size} sheet=${sheet}: ` + m) }
        await pe.locator('.lang-chips .chip').first().click()
        await en.ctx.close()
        if (r.create[0] < 0 || r.create[1] > r.limit) fail(`"Create subtitles" is not whole on the first screen at ${size} sheet=${sheet}: ` + JSON.stringify(r))
        // The chips are whole with the card wherever they are whole without it (the tool sheet on the smallest phone shows them past its first snap, card or not).
        if (base.chips[0] >= 0 && base.chips[1] <= base.limit && (r.chips[0] < 0 || r.chips[1] > r.limit)) fail(`the card pushed the language chips off the first screen at ${size} sheet=${sheet}: ` + JSON.stringify([r, base]))
        if (r.sideways) fail(`sideways scroll at ${size}`)
        if (/primary/.test(r.useClass)) fail('"Use" is a primary button')
        await ctx.close()
      }
    }

    // ---------------------------------------------------------------- English: the card in English, and "Automatic" (English) has none
    {
      const { ctx } = await newCtx(true)
      const p = await open(ctx)
      await p.waitForSelector('.lang-chips')
      if ((await autoText(p)).trim() !== 'Automatic (English)') fail('English auto label: ' + (await autoText(p)))
      if (!(await gone(p, 800))) fail('the card shows for "Automatic" in the English app')
      await chip(p, 'Hebrew').click()
      await p.waitForSelector('.hebrew-offer')
      const text = await p.textContent('.hebrew-offer')
      console.log('en card:', text)
      for (const s of ['Accurate Hebrew model', 'Use', 'Not now', 'much more accurate', `${IVRIT_MB} MB`, 'Wi-Fi', 'offline']) if (!text.includes(s)) fail('English card lacks ' + s)
      await chip(p, 'Arabic').click()
      if ((await autoText(p)).trim() !== 'Automatic (English)') fail('English auto label after Arabic: ' + (await autoText(p)))
      await ctx.close()
    }
    const errs = logs.filter((l) => l.startsWith('[pageerror]'))
    if (errs.length) fail('page errors: ' + errs.join(' | '))
    console.log('OK')
  } catch (e) {
    fs.writeFileSync(`${out}/log.txt`, logs.join('\n'))
    console.error('FAIL', e.stack || e)
    process.exitCode = 1
  } finally {
    await b.close()
  }
})()
