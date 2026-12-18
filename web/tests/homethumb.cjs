// The "thumb" home screen and the flat settings (UI redesign, phase 3): the main action is in thumb reach on a phone (360x640 and 390x844: the
// "Choose a video" button is whole in the lower part of the first screen, the quick tools and the privacy line beside it, nothing wider than
// the phone) and on a desktop (1440x900, the start column beside the projects); the empty state does not promise automatic face blur;
// recent projects show their status as an icon and a word (face detection unfinished: also an alert at the top), the newest one leading;
// the batch stays reachable; Settings is one flat page in sections with Models as its one sub-page (back returns, Escape closes one level).
// Calm home: one short title and line in the empty state, one row of six small quick tools that fit without scrolling at 320 and 360, a full-width pick button
// and a small "several videos" button; the privacy line is one small line under the projects.
// Run: node tests/homethumb.cjs <url> <out dir>
const { chromium } = require('playwright')
const fs = require('fs')
const [, , url, out] = process.argv

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const b = await chromium.launch()
  const fail = (m) => { throw new Error(m) }
  const errors = []
  const page = async (opts) => {
    const ctx = await b.newContext({ locale: 'he-IL', ...opts })
    const p = await ctx.newPage()
    p.on('pageerror', (e) => errors.push(e.message))
    return p
  }
  // Projects as the editor keeps them (the meta only; the list reads nothing else): the newest has subtitles, one has an unfinished face detection.
  const seed = (p) => p.evaluate(async () => {
    const d = await new Promise((res, rej) => { const r = indexedDB.open('onit-projects', 3); r.onupgradeneeded = () => { for (const s of ['meta', 'state', 'picture', 'video', 'fonts', 'sounds']) if (!r.result.objectStoreNames.contains(s)) r.result.createObjectStore(s) }; r.onsuccess = () => res(r.result); r.onerror = () => rej(r.error) })
    const now = Date.now()
    const base = { duration: 23, bytes: 4e6, detected: false, blurs: 0, cues: 0, bleeped: 0, voice: false, sounds: 0, background: false, cuts: 0, unfinished: false, thumb: null }
    const list = [
      { id: 'a', name: 'ראיון ברחוב', updated: now - 3600e3, ...base, cues: 42 },
      { id: 'b', name: 'טיול בגליל', updated: now - 86400e3, ...base, detected: true, blurs: 4 },
      { id: 'c', name: 'חתונה של נועה', updated: now - 2 * 86400e3, ...base, unfinished: true },
      { id: 'd', name: 'סיור בשוק', updated: now - 3 * 86400e3, ...base, cuts: 3 },
    ]
    await new Promise((res, rej) => { const t = d.transaction(['meta', 'video'], 'readwrite'); for (const m of list) { t.objectStore('meta').put({ ...m, created: m.updated }, m.id); t.objectStore('video').put(new File([new Uint8Array(10)], m.name + '.mp4'), m.id) } t.oncomplete = res; t.onerror = () => rej(t.error) })
    d.close()
  })
  // The element is whole inside the first screen.
  const inView = (p, sel) => p.evaluate((s) => { const e = document.querySelector(s); if (!e) return null; const r = e.getBoundingClientRect(); return { top: r.top, bottom: r.bottom, left: r.left, right: r.right, w: r.width, h: r.height, vw: innerWidth, vh: innerHeight, whole: r.top >= 0 && r.bottom <= innerHeight && r.left >= 0 && r.right <= innerWidth } }, sel)

  try {
    // ---- a phone, nothing saved yet: the empty state, the dock
    for (const [w, h] of [[360, 640], [390, 844]]) {
      const p = await page({ viewport: { width: w, height: h }, isMobile: true, hasTouch: true, deviceScaleFactor: 2 })
      await p.goto(url)
      await p.waitForSelector('.home-grid')
      await p.waitForSelector('.home-empty')
      const pick = await inView(p, '.hero .btn.primary')
      console.log(`${w}x${h} the pick button`, JSON.stringify(pick))
      if (!pick || !pick.whole) fail(`${w}x${h}: the pick button is not whole on the first screen`)
      if (pick.top < h * 0.55) fail(`${w}x${h}: the pick button is not in thumb reach (the lower part): top ${pick.top}`)
      if (pick.h < 48) fail('the pick button is under 48 px')
      // The empty state carries the privacy line itself (one short title and one line), and the dock has none of its own.
      const lead = await inView(p, '.home-empty-lead')
      if (!lead || !lead.whole || !lead.h) fail('the empty state line is not in view')
      if (!(await p.textContent('.home-empty-lead')).includes('הכל מעובד על המכשיר')) fail('the empty state line text')
      if (await p.$('.home-start .privacy-line')) fail('the dock still has a privacy line')
      // The header is one row: the logo, the name, the settings (nothing else; the beta note and the import are in Settings).
      const head = await p.$eval('header.top', (e) => ({ h: e.getBoundingClientRect().height, text: e.textContent.trim(), note: !!e.querySelector('.beta-note, .beta-tag') }))
      if (head.h > 80 || head.note || /בטא|ONIT\s*Beta/.test(head.text)) fail('the header is not calm: ' + JSON.stringify(head))
      // The quick tools: six, one row, all whole inside the phone, no sideways scroll, a short label (13 px, 12 px on the narrowest) that fits its own box.
      const tools = await p.$$eval('.tool', (e) => e.map((x) => { const r = x.getBoundingClientRect(), l = x.querySelector('.tool-short'), lr = l.getBoundingClientRect(); return { tool: x.dataset.tool, name: x.getAttribute('aria-label'), h: r.height, w: r.width, left: r.left, right: r.right, top: r.top, labelOver: l.scrollWidth - l.clientWidth, labelIn: lr.left >= r.left - 0.5 && lr.right <= r.right + 0.5, color: getComputedStyle(x.querySelector('.tool-icon')).color, bg: getComputedStyle(x).backgroundColor } }))
      console.log('tools', JSON.stringify(tools))
      if (tools.length !== 6 || tools.some((x) => x.h < 48 || !x.name)) fail('the quick tools: ' + JSON.stringify(tools))
      if (tools.some((x) => x.left < -0.5 || x.right > w + 0.5)) fail('a quick tool is cut at the edge: ' + JSON.stringify(tools))
      if (new Set(tools.map((x) => Math.round(x.top))).size !== 1) fail('the quick tools are not one row')
      if (tools.some((x) => x.labelOver > 0 || !x.labelIn)) fail('a quick tool label does not fit: ' + JSON.stringify(tools))
      if (new Set(tools.map((x) => x.color)).size < 4) fail('the quick tools are not colored by group')
      if (tools.some((x) => x.bg !== 'rgba(0, 0, 0, 0)')) fail('a quick tool has a filled background')
      if (await p.$eval('.tools', (e) => e.scrollWidth > e.clientWidth + 0.5)) fail('the tools row scrolls sideways')
      // "Several videos" is a small secondary button, not a big card.
      const batch = await inView(p, '.batch-entry .several')
      if (!batch || !batch.whole || batch.h < 44 || batch.h > 56) fail('the batch button: ' + JSON.stringify(batch))
      const empty = await p.textContent('.home-empty')
      if (!empty.includes('עורך וידאו פרטי') || /אוטומטית/.test(empty) || /אוטומטית/.test(await p.textContent('.hero'))) fail('the empty state: ' + empty)
      if (await p.$('.home-empty-art, .share-hint, .import-release')) fail('the empty state still has clutter')
      if (await p.evaluate(() => document.documentElement.scrollWidth > innerWidth)) fail('the home is wider than the phone')
      if (w === 360) await p.screenshot({ path: `${out}/1_phone_empty.png` })
      // The batch entry leads to the batch setup.
      await p.click('.batch-entry .several')
      await p.waitForSelector('.batch-setup', { timeout: 10000 })
      await p.context().close()
    }

    // ---- the first-launch model card: a small card in the empty state of a strong device (Hebrew subtitles need a model), never over the main
    // action; "Not now" hides it. A phone (a weak device) is not offered it here.
    {
      const ctx = await b.newContext({ locale: 'he-IL', viewport: { width: 1440, height: 900 } })
      await ctx.addInitScript(() => { Object.defineProperty(navigator, 'hardwareConcurrency', { get: () => 8 }); Object.defineProperty(navigator, 'deviceMemory', { get: () => 8 }) })
      const p = await ctx.newPage()
      p.on('pageerror', (e) => errors.push(e.message))
      await p.goto(url)
      await p.waitForSelector('.home-model', { timeout: 10000 })
      const card = await p.$eval('.home-model', (e) => ({ text: e.textContent, btns: [...e.querySelectorAll('button')].map((x) => x.textContent.trim()), inMain: !!e.closest('.home-main'), inStart: !!e.closest('.home-start') }))
      console.log('model card', JSON.stringify(card))
      if (!card.inMain || card.inStart || card.btns.join() !== 'הורד,לא עכשיו' || !/MB/.test(card.text)) fail('the model card: ' + JSON.stringify(card))
      await p.screenshot({ path: `${out}/0_desktop_first_launch.png` })
      await p.click('.home-model-later')
      await p.waitForSelector('.home-model', { state: 'detached' })
      await p.reload()
      await p.waitForSelector('.home-empty')
      await p.waitForTimeout(800)
      if (await p.$('.home-model')) fail('"Not now" did not keep the card away')
      await ctx.close()
      const ph = await page({ viewport: { width: 390, height: 844 }, isMobile: true, hasTouch: true })
      // A phone reports little memory (the test browser is a desktop one, so say it).
      await ph.context().addInitScript(() => { Object.defineProperty(navigator, 'deviceMemory', { get: () => 4 }) })
      await ph.goto(url)
      await ph.waitForSelector('.home-empty')
      await ph.waitForTimeout(800)
      if (await ph.$('.home-model')) fail('a phone is offered the big Hebrew model on the home screen')
      await ph.context().close()
    }

    // ---- a phone with projects: the newest leads, each shows its status as an icon and a word
    {
      const p = await page({ viewport: { width: 390, height: 844 }, isMobile: true, hasTouch: true, deviceScaleFactor: 2 })
      await p.goto(url)
      await seed(p)
      await p.goto(url)
      await p.waitForSelector('.project', { timeout: 10000 })
      const first = await p.$eval('.project', (e) => e.classList.contains('lead') && e.textContent.includes('ראיון ברחוב') && e.textContent.includes('המשך מאיפה שעצרת'))
      if (!first) fail('the newest project does not lead the list')
      const st = await p.$$eval('.project-open .ppill.st', (e) => e.map((x) => ({ kind: x.dataset.kind, text: x.textContent.trim(), icon: !!x.querySelector('svg'), h: x.getBoundingClientRect().height })))
      console.log('status on each project', JSON.stringify(st))
      if (st.length !== 4) fail('a status on every project: ' + JSON.stringify(st))
      for (const x of st) if (!x.icon || !x.text) fail('a status is icon + word: ' + JSON.stringify(x))
      const kinds = st.map((x) => x.kind).join()
      if (kinds !== 'subs,blurs,unfinished,cuts') fail('the statuses: ' + kinds)
      // Face detection that never finished is said at the top, as an alert, and is a button that opens the project.
      const alert = await p.$eval('.home-alert[role=alert]', (e) => ({ text: e.textContent, btn: !!e.querySelector('button.home-alert-open') })).catch(() => null)
      console.log('alert', JSON.stringify(alert))
      if (!alert || !alert.btn || !alert.text.includes('חתונה של נועה') || !alert.text.includes('לא הסתיים')) fail('the unfinished-detection alert: ' + JSON.stringify(alert))
      // The pick button stays in reach with the list long.
      const pick = await inView(p, '.hero .btn.primary')
      if (!pick || !pick.whole || pick.top < 844 * 0.55) fail('the pick button with projects: ' + JSON.stringify(pick))
      // Rename and delete are still on each project.
      if ((await p.$$('.project .project-rename')).length !== 4 || (await p.$$('.project .project-delete')).length !== 4) fail('rename and delete')
      await p.screenshot({ path: `${out}/2_phone_projects.png` })
      await p.context().close()
    }

    // ---- no status pill is ever clipped (the "face detection did not finish" one least of all): on small phones, in both languages, with several
    // projects in the grid, every pill's text fits its own box and the box is whole inside its card
    for (const lang of ['he', 'en']) for (const [w, h] of [[320, 640], [360, 640]]) {
      const p = await page({ viewport: { width: w, height: h }, isMobile: true, hasTouch: true, deviceScaleFactor: 2, locale: lang === 'he' ? 'he-IL' : 'en-US' })
      await p.addInitScript((l) => { try { localStorage.setItem('onit.lang', l) } catch {} }, lang)
      await p.goto(url)
      await seed(p)
      await p.goto(url)
      await p.waitForSelector('.project', { timeout: 10000 })
      await p.waitForTimeout(300)
      const r = await p.$$eval('.ppill', (els) => els.map((x) => {
        const b = x.getBoundingClientRect(), c = (x.closest('.project') || x.parentElement).getBoundingClientRect()
        return { kind: x.dataset.kind, st: x.classList.contains('st'), text: x.textContent.trim(), over: x.scrollWidth - x.clientWidth, overY: x.scrollHeight - x.clientHeight, inCard: b.left >= c.left - 0.5 && b.right <= c.right + 0.5 && b.top >= c.top - 0.5 && b.bottom <= c.bottom + 0.5, ov: getComputedStyle(x).overflow }
      }))
      console.log(`${w}x${h} ${lang} pills`, JSON.stringify(r.map((x) => [x.kind, x.text, x.over, x.inCard])))
      if (r.filter((x) => x.st).length !== 4 || !r.some((x) => x.kind === 'unfinished')) fail(`${w} ${lang}: the status pills: ` + JSON.stringify(r))
      for (const x of r) if (x.over > 0 || x.overY > 0 || !x.inCard) fail(`${w}x${h} ${lang}: a status pill is clipped or outside its card: ` + JSON.stringify(x))
      // The thumbnail's own box must not hide part of the pill either.
      const hidden = await p.$$eval('.ppill.st', (els) => els.filter((x) => { const b = x.getBoundingClientRect(), t = x.parentElement.getBoundingClientRect(); return b.left < t.left - 0.5 || b.right > t.right + 0.5 || b.top < t.top - 0.5 || b.bottom > t.bottom + 0.5 }).map((x) => x.textContent))
      if (hidden.length) fail(`${w}x${h} ${lang}: a pill leaves its thumbnail: ` + hidden.join('|'))
      // The six quick tools are whole and in one row without scrolling, at 320 and 360, in both languages.
      const tl = await p.$$eval('.tool', (e) => e.map((x) => { const r = x.getBoundingClientRect(), l = x.querySelector('.tool-short'), lr = l.getBoundingClientRect(); return { left: r.left, right: r.right, top: Math.round(r.top), over: l.scrollWidth - l.clientWidth, labelIn: lr.left >= r.left - 0.5 && lr.right <= r.right + 0.5 } }))
      if (tl.length !== 6 || tl.some((x) => x.left < -0.5 || x.right > w + 0.5 || x.over > 0 || !x.labelIn) || new Set(tl.map((x) => x.top)).size !== 1) fail(`${w} ${lang}: the quick tools are not all whole in one row: ` + JSON.stringify(tl))
      if (await p.$eval('.tools', (e) => e.scrollWidth > e.clientWidth + 0.5)) fail(`${w} ${lang}: the tools row scrolls sideways`)
      if (!(await p.textContent('.privacy-note')).trim()) fail(`${w} ${lang}: no small privacy line with projects`)
      if (!(await p.$('.home-alert[role=alert]'))) fail(`${w} ${lang}: the unfinished-detection alert is gone`)
      await p.screenshot({ path: `${out}/fix-${w}-${lang}.png` })
      await p.context().close()
    }

    // ---- a desktop: the start column beside the projects, the main action whole on the first screen
    {
      const p = await page({ viewport: { width: 1440, height: 900 } })
      await p.goto(url)
      await seed(p)
      await p.goto(url)
      await p.waitForSelector('.project', { timeout: 10000 })
      const pick = await inView(p, '.hero .btn.primary')
      const start = await inView(p, '.home-start')
      const main = await inView(p, '.home-main')
      console.log('desktop', JSON.stringify({ pick, start, main }))
      if (!pick || !pick.whole) fail('desktop: the pick button is not whole on the first screen')
      // Right to left: the start column is on the right, the projects to its left, side by side.
      if (!(start.left > main.left) || start.top > main.top + 40) fail('desktop: the columns')
      const tools = await inView(p, '.tools')
      if (!tools || !tools.whole) fail('desktop: the quick tools are not in view')
      if (!(await inView(p, '.batch-entry .several'))?.whole) fail('desktop: the batch button is not in view')
      if (!(await p.textContent('.hero')).includes('או גרור סרטון לכאן')) fail('desktop: the drop hint')
      if (!(await p.textContent('.privacy-note')).includes('הכל מעובד על המכשיר')) fail('desktop: the small privacy line with projects')
      if (await p.evaluate(() => document.documentElement.scrollWidth > innerWidth)) fail('desktop: wider than the window')
      await p.screenshot({ path: `${out}/3_desktop.png` })

      // ---- Settings: one flat page in sections; Models is its one sub-page
      await p.click('.settings-btn')
      await p.waitForSelector('.settings-sheet[role=dialog]')
      const heads = await p.$$eval('.settings-sheet .set-h', (e) => e.map((x) => x.textContent.trim()))
      console.log('settings sections', JSON.stringify(heads))
      if (JSON.stringify(heads) !== JSON.stringify(['כללי', 'עורך', 'נתונים ופרטיות', 'תבניות', 'אודות ONIT'])) fail('the settings sections: ' + heads)
      for (const sel of ['.lang-seg', '.theme-seg', '.palettes', '.sheet-switch', '.models-row', '.remembered-row', '.tpl-new', '.licences-row', '.about-link', '.about-version']) if (!(await p.$(`.settings-sheet ${sel}`))) fail('settings lacks ' + sel)
      if ((await p.$$('.settings-sheet .models-sheet')).length) fail('Models is a page of its own, not part of the settings')
      await p.screenshot({ path: `${out}/4_settings_desktop.png` })
      await p.click('.models-row')
      await p.waitForSelector('.models-sheet .model-item')
      if ((await p.textContent('.models-sheet .sheet-title')) !== 'מודלים') fail('the Models page title')
      await p.screenshot({ path: `${out}/5_models_desktop.png` })
      // Back returns to the settings; Escape closes one level at a time.
      await p.click('.models-close')
      await p.waitForSelector('.models-sheet', { state: 'detached' })
      if (!(await p.$('.settings-sheet'))) fail('back closed the settings too')
      await p.click('.models-row')
      await p.waitForSelector('.models-sheet .model-item')
      await p.keyboard.press('Escape')
      await p.waitForSelector('.models-sheet', { state: 'detached' })
      if (!(await p.$('.settings-sheet'))) fail('Escape closed both levels')
      await p.keyboard.press('Escape')
      await p.waitForSelector('.settings-sheet', { state: 'detached' })
      await p.context().close()
    }

    // ---- Settings on a phone: a full page, the sections one under the other, nothing wider than the phone
    {
      const p = await page({ viewport: { width: 360, height: 640 }, isMobile: true, hasTouch: true, deviceScaleFactor: 2 })
      await p.goto(url)
      await p.waitForSelector('.settings-btn')
      await p.tap('.settings-btn')
      await p.waitForSelector('.settings-sheet')
      await p.waitForTimeout(400)
      const r = await p.evaluate(() => { const e = document.querySelector('.settings-sheet').getBoundingClientRect(); const bar = document.querySelector('.settings-close').getBoundingClientRect(); return { w: e.width, h: e.height, vw: innerWidth, vh: innerHeight, back: [bar.width, bar.height], over: document.documentElement.scrollWidth - innerWidth, body: document.querySelector('.page-body').scrollWidth - document.querySelector('.page-body').clientWidth } })
      console.log('settings on a phone', JSON.stringify(r))
      if (r.w < r.vw - 1 || r.h < r.vh - 1) fail('the settings are not a full page on a phone')
      if (r.over > 0 || r.body > 0) fail('the settings are wider than the phone')
      if (r.back[0] < 44 || r.back[1] < 44) fail('the back button is small')
      await p.screenshot({ path: `${out}/6_settings_phone.png` })
      await p.tap('.settings-close')
      await p.waitForSelector('.settings-sheet', { state: 'detached' })
      await p.context().close()
    }
    if (errors.length) fail('page errors: ' + errors.join(' | '))
    console.log('PASS')
  } finally {
    await b.close()
  }
})().catch((e) => {
  console.error('FAIL', e.message)
  process.exit(1)
})
