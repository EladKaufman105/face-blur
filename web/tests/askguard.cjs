// A question never takes the second tap of a double tap that opened it (ui/AskSheet.tsx): for its first moments its answers and the
// backdrop ignore the pointer, so a double tap on a control that asks saves and deletes nothing and leaves the question there to be
// read, however long the second finger stays. Real touch double taps on "the unmasked SRT", "Save subtitles (SRT)" with the masking
// off and Models' "Delete all", and taps whose finger goes down inside the guard and lifts after it (CDP touch events, gaps 150 to
// 450 ms, holds 40 to 250 ms), or went down before the question was there; then a normal answer works. The keyboard: an answer at once, but not from a key still held down; the focus on the answer that leaves; and
// the editor's shortcuts are not live under a question.
// Run: node tests/askguard.cjs <url> <video with speech> <out dir>
const { chromium } = require('playwright')
const F = require('./flow.cjs')
const fs = require('fs')
const [, , url, video, out] = process.argv
const A = `1\n00:00:01,000 --> 00:00:03,000\nשלום לכולם\n\n2\n00:00:04,000 --> 00:00:06,000\nהיום נדבר\n`
const WORDS = [['שלום', 1, 1.5], ['לכולם', 1.6, 2.5], ['היום', 4, 4.5], ['נדבר', 4.6, 5.5]].map(([text, start, end]) => ({ text: ' ' + text, start, end }))
const CACHE = 'transformers-cache'
const HUB = 'https://huggingface.co/onnx-community/whisper-base_timestamped/resolve/main/'
const FILES = [HUB + 'onnx/encoder_model_q4.onnx', HUB + 'onnx/decoder_model_merged_q4.onnx']
const GAPS = [90, 150, 220, 280]
// [ms from the first tap to the second finger going down, ms it stays down]
const HOLDS = [150, 250, 350, 450].flatMap((gap) => [40, 100, 250].map((hold) => [gap, hold]))

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  fs.writeFileSync(`${out}/a.srt`, A)
  const b = await chromium.launch()
  const ctx = await b.newContext({ viewport: { width: 360, height: 740 }, deviceScaleFactor: 2, isMobile: true, hasTouch: true, locale: 'he-IL', acceptDownloads: true })
  await ctx.route(/huggingface\.co|\.hf\.co/, (r) => r.abort())
  const p = await ctx.newPage()
  const logs = []
  p.on('console', (m) => logs.push(`[${m.type()}] ${m.text()}`))
  p.on('pageerror', (e) => logs.push(`[pageerror] ${e.message}`))
  let downloads = 0
  p.on('download', () => { downloads++ })
  const fail = (m) => { throw new Error(m) }
  const count = (sel) => p.locator(sel).count()
  // A spot of [sel] where a second tap would act on the question: a control at the foot of the screen (where the answers come), or,
  // where its panel ends higher than the answers, at the top of the panel, over the backdrop.
  const spot = async (sel) => {
    const loc = p.locator(sel).first()
    await loc.evaluate((e) => {
      e.scrollIntoView({ block: 'end' })
      const r = e.getBoundingClientRect()
      if (r.y + r.height / 2 < innerHeight - 66) e.scrollIntoView({ block: 'start' }) // (66px: the answers' top, from the screen's foot)
    })
    await p.waitForTimeout(300)
    const r = await loc.boundingBox()
    return { x: r.x + r.width * 0.25, y: r.y + r.height / 2 }
  }
  // Two taps of a finger on it, [gap] ms apart.
  const doubleTap = async (sel, gap) => {
    const { x, y } = await spot(sel)
    await p.touchscreen.tap(x, y)
    await p.waitForTimeout(gap)
    await p.touchscreen.tap(x, y)
    await p.waitForTimeout(900)
    return { x, y }
  }
  // The test means something only where the second tap lands on what would act: the answer that goes on, or the backdrop.
  const acts = async ({ x, y }, what) => {
    const at = await p.evaluate(([x, y]) => document.elementFromPoint(x, y)?.className ?? '', [x, y])
    if (!/\bask-go\b|\bask-back\b/.test(at)) fail(`${what}: the second tap would land on "${at}", which does nothing`)
  }
  const cdp = await ctx.newCDPSession(p)
  const finger = (type, x, y) => cdp.send('Input.dispatchTouchEvent', { type, touchPoints: type === 'touchEnd' ? [] : [{ x, y }] })
  // When the question came and when the last finger went down, on the page's clock: a press this run made too slowly to be
  // inside the guard (a loaded machine) is a real answer and proves nothing.
  const watch = () => p.evaluate(() => {
    window.__asked = window.__down = 0
    if (window.__watching) return
    window.__watching = true
    addEventListener('pointerdown', (e) => { window.__down = e.timeStamp }, true)
    new MutationObserver((list) => { if (list.some((m) => [...m.addedNodes].some((n) => n.classList?.contains('ask-back')))) window.__asked = performance.now() }).observe(document.body, { childList: true })
  })
  // A tap, then a second finger down [gap] ms later that stays [hold] ms. Returns where, and whether it went down inside the guard.
  const tapThenHold = async (sel, gap, hold) => {
    const { x, y } = await spot(sel)
    await watch()
    await finger('touchStart', x, y)
    await p.waitForTimeout(40)
    await finger('touchEnd')
    await p.waitForTimeout(gap)
    await finger('touchStart', x, y)
    await p.waitForTimeout(hold)
    await finger('touchEnd')
    await p.waitForTimeout(900)
    const early = await p.evaluate(() => window.__asked > 0 && window.__down - window.__asked < 470)
    return { x, y, early }
  }
  // A pointer's click (detail 1) with no pointer events before it.
  const click = (sel) => p.evaluate((sel) => { document.querySelector(sel).dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true, detail: 1 })) }, sel)
  const answer = async (sel) => { await p.click(sel); await p.waitForSelector('.ask-back', { state: 'detached' }) }
  try {
    await p.goto(url)
    await p.waitForTimeout(800)
    await F.pickIn(p, video, 'subs')
    await p.waitForSelector('.editor .tabs, .editor .ts-groups', { timeout: 30000 })
    await p.waitForTimeout(800)
    await p.setInputFiles('.srt-import input', `${out}/a.srt`)
    await p.waitForTimeout(3000)
    await p.reload()
    await p.waitForSelector('.project')
    await p.evaluate(async (words) => {
      const name = (await indexedDB.databases()).map((d) => d.name).find((n) => /projects/.test(n))
      const db = await new Promise((res, rej) => { const r = indexedDB.open(name); r.onsuccess = () => res(r.result); r.onerror = () => rej(r.error) })
      await new Promise((res, rej) => {
        const t = db.transaction('state', 'readwrite')
        const c = t.objectStore('state').openCursor()
        c.onsuccess = () => { const cur = c.result; if (!cur) return; cur.update({ ...cur.value, words, bleeped: [0] }); cur.continue() }
        t.oncomplete = res; t.onerror = () => rej(t.error)
      })
      db.close()
    }, WORDS)
    await p.reload()
    await p.waitForSelector('.project')
    await p.click('.project-open')
    await p.waitForSelector('.editor', { timeout: 30000 })
    await p.waitForTimeout(1800)
    await p.evaluate(() => document.querySelector('[data-g=subs]').click())
    await p.waitForTimeout(500)
    await p.evaluate(() => [...document.querySelectorAll('.panel button, .side button')].find((x) => x.textContent.trim() === 'יצירה')?.click()) // (the SRT files are in "Create")
    await p.waitForSelector('.srt-download')

    const asks = async (sel, what) => {
      for (const gap of GAPS) {
        const before = downloads
        const at = await doubleTap(sel, gap)
        if (downloads !== before) fail(`${what}: a double tap ${gap} ms apart saved the file unasked`)
        if ((await count('.srt-ask')) !== 1) fail(`${what}: the question is gone after a double tap ${gap} ms apart`)
        await acts(at, what)
        await answer('.srt-ask-no')
      }
      await p.click(sel)
      await p.waitForSelector('.srt-ask')
      const [d] = await Promise.all([p.waitForEvent('download'), p.click('.srt-ask-yes')])
      if (!fs.readFileSync(await d.path(), 'utf8').includes('שלום')) fail(`${what}: the confirmed file lacks the word`)
    }
    await asks('.srt-download', 'the unmasked SRT')
    let proved = 0
    for (const [gap, hold] of HOLDS) {
      const before = downloads
      const at = await tapThenHold('.srt-download', gap, hold)
      if (at.early) {
        if (downloads !== before) fail(`a finger down ${gap} ms after the tap, held ${hold} ms, saved the unmasked SRT`)
        if ((await count('.srt-ask')) !== 1) fail(`a finger down ${gap} ms after the tap, held ${hold} ms, closed the question`)
        await acts(at, 'the unmasked SRT, held')
        proved++
      }
      if (await count('.srt-ask')) await answer('.srt-ask-no')
    }
    if (proved < 9) fail(`only ${proved} of ${HOLDS.length} held presses went down in time to prove anything`)

    // One limit: a finger that goes down as soon as the question is old enough answers it (it does not close it as "Cancel").
    {
      let near = false, box
      for (let i = 0; i < 12 && !near; i++) {
        await watch()
        const before = downloads
        await p.evaluate(() => document.querySelector('.srt-download').click())
        await p.waitForSelector('.srt-ask')
        box ??= await p.locator('.srt-ask-yes').boundingBox()
        await p.waitForFunction(() => performance.now() - window.__asked >= 505, null, { polling: 1 })
        const x = box.x + box.width / 2, y = box.y + box.height / 2
        await finger('touchStart', x, y)
        await finger('touchEnd')
        await p.waitForTimeout(700)
        const after = await p.evaluate(() => window.__down - window.__asked)
        // (The first time the box is measured after the question came, so that one may be late.)
        if (after < 505) continue
        if (downloads !== before + 1 || (await count('.srt-ask'))) fail(`a finger down ${Math.round(after)} ms after the question did not answer it`)
        near = after < 530
      }
      if (!near) fail('no press went down 500 to 530 ms after the question')
    }

    // A click that had no pointerdown (some assistive tools): nothing in the first moments, an answer after them.
    {
      const before = downloads
      await p.evaluate(() => document.querySelector('.srt-download').click())
      await p.waitForSelector('.srt-ask')
      await click('.srt-ask-yes')
      await p.waitForTimeout(700)
      if (downloads !== before || (await count('.srt-ask')) !== 1) fail('a click with no pointerdown answered a question just asked')
      const [d] = await Promise.all([p.waitForEvent('download'), click('.srt-ask-yes')])
      if (!d) fail('no file')
      await p.waitForSelector('.srt-ask', { state: 'detached' })
    }

    // A finger that was down before the question was there, lifted long after: not an answer either.
    {
      const before = downloads
      const { x, y } = await spot('.srt-download')
      await finger('touchStart', x, y)
      // (The window losing the focus under that finger does not make it a new one.)
      await p.evaluate(() => dispatchEvent(new Event('blur')))
      await p.locator('.srt-download').focus()
      await p.keyboard.press('Enter')
      await p.waitForSelector('.srt-ask')
      await p.waitForTimeout(700)
      await click('.srt-ask-yes') // (no pointerdown of its own, and the question came under a finger)
      await finger('touchEnd')
      await p.waitForTimeout(600)
      if (downloads !== before || (await count('.srt-ask')) !== 1) fail('a finger down since before the question answered it')
      await answer('.srt-ask-no')
    }

    // The keyboard answers at once, but a key still held from opening the question does nothing; no shortcut reaches the editor.
    await p.locator('.srt-download').focus()
    await p.keyboard.down('Enter')
    await p.waitForSelector('.srt-ask')
    await p.keyboard.down('Enter') // (a repeat: the key is still down)
    await p.keyboard.up('Enter')
    if ((await count('.srt-ask')) !== 1) fail('a held Enter answered the question')
    if (!(await p.evaluate(() => document.activeElement.classList.contains('ask-leave')))) fail('the focus is not on the answer that leaves')
    await p.evaluate(() => { window.__keys = []; addEventListener('keydown', (e) => window.__keys.push(e.key)) })
    for (const k of ['1', 'Delete', 'Control+z', 'k']) await p.keyboard.press(k)
    await p.evaluate(() => document.activeElement.blur())
    for (const k of ['1', 'Delete', 'Control+z', 'k']) await p.keyboard.press(k)
    const reached = await p.evaluate(() => window.__keys)
    if (reached.length) fail('keys under a question reached the editor: ' + reached.join(' '))
    await p.locator('.srt-ask-no').focus()
    await p.keyboard.press('Space')
    await p.waitForSelector('.srt-ask', { state: 'detached' })
    if (await p.evaluate(() => [...document.querySelectorAll('video')].some((v) => !v.paused))) fail('Space on "Cancel" played the video')

    // With the masking off the main save shows the bleeped word: the same.
    // (The bleep settings are in "Text", the files in "Create".)
    const tool = (s) => p.evaluate((s) => document.querySelector(`.panel-head [data-sub=${s}]`).click(), s)
    await tool('list')
    await p.waitForSelector('.bleep-set')
    await p.evaluate(() => { const f = document.querySelector('.bleep-set'); if (f && !f.open) f.querySelector('summary').click() })
    await p.waitForTimeout(300)
    await p.evaluate(() => document.querySelector('.mask-subs input').click())
    await p.waitForTimeout(400)
    await tool('make')
    await asks('.srt-save', 'Save subtitles, the masking off')

    // Models > Delete all.
    await p.goto(url)
    await p.evaluate(async ({ CACHE, FILES }) => {
      const c = await caches.open(CACHE)
      for (const u of FILES) await c.put(u, new Response(new Uint8Array(1000), { headers: { 'content-length': '1000' } }))
    }, { CACHE, FILES })
    await p.reload()
    await p.click('.settings-btn')
    await p.click('.models-row')
    await p.waitForSelector('.models-delete-all')
    await p.waitForTimeout(500)
    const files = () => p.evaluate(async (CACHE) => (await (await caches.open(CACHE)).keys()).length, CACHE)
    for (const gap of GAPS) {
      const at = await doubleTap('.models-delete-all', gap)
      if ((await files()) !== FILES.length) fail(`Delete all: a double tap ${gap} ms apart deleted the models`)
      if ((await count('.model-confirm')) !== 1) fail(`Delete all: the question is gone after a double tap ${gap} ms apart`)
      await acts(at, 'Delete all')
      await answer('.model-confirm-no')
    }
    let held = 0
    for (const [gap, hold] of HOLDS) {
      const at = await tapThenHold('.models-delete-all', gap, hold)
      if (at.early) {
        if ((await files()) !== FILES.length) fail(`Delete all: a finger down ${gap} ms after the tap, held ${hold} ms, deleted the models`)
        if ((await count('.model-confirm')) !== 1) fail(`Delete all: a finger down ${gap} ms after the tap, held ${hold} ms, closed the question`)
        await acts(at, 'Delete all, held')
        held++
      }
      // (A press too slow for the guard is a real answer: stop rather than go on over deleted files.)
      if ((await files()) !== FILES.length) break
      if (await count('.model-confirm')) await answer('.model-confirm-no')
    }
    if (held < 9) fail(`Delete all: only ${held} of ${HOLDS.length} held presses went down in time to prove anything`)

    await p.click('.models-delete-all')
    await p.click('.model-confirm-yes')
    await p.waitForFunction(() => !document.querySelector('.models-delete-all'))
    if ((await files()) !== 0) fail('the confirmed Delete all left files')
    console.log('PASS')
  } catch (e) {
    await p.screenshot({ path: `${out}/failure.png` }).catch(() => {})
    console.log(logs.filter((l) => !/adapters|GL Driver/.test(l)).slice(-10).join('\n'))
    console.error('FAIL', e.message)
    process.exitCode = 1
  } finally {
    await b.close()
  }
})()
