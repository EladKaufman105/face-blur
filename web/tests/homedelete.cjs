// Projects on the home screen: deleting is a clear question (a bottom sheet, whole at 360x640 and 390x844, he and en, never under the bottom
// bar, no page overflow, focus kept inside, Escape and back close it), the card fades out, "Project deleted" with Undo shows above the bar for
// 6 s, the records are really deleted only then (or when the page is hidden, or when another one is deleted; a killed page finishes it on
// the next load), Undo brings the card back in place; the meta line is one tidy line by Intl (he "אתמול 18:29", en "Yesterday 6:29 PM";
// the duration isolated, no "12/17/2026"), the actions are 44 px; the list view (one project a row, long names cut, the same delete);
// and the privacy rule: a project whose face blur never finished shows a placeholder, and one that has blurs and a picture with no stamp (saved by an earlier build) shows a coarse stand-in made from the picture's pixels (12 px wide, never the frame that may show a face).
// Run: node tests/homedelete.cjs <url> <out dir>
const { chromium } = require('playwright')
const fs = require('fs')
const [, , url, out] = process.argv

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const b = await chromium.launch()
  const fail = (m) => { throw new Error(m) }
  const errors = []
  const page = async (opts) => {
    const ctx = await b.newContext({ timezoneId: 'Asia/Jerusalem', ...opts })
    const p = await ctx.newPage()
    p.on('pageerror', (e) => errors.push(e.message))
    return p
  }
  const setLang = (p, l) => p.addInitScript((x) => { try { if (!localStorage.getItem('onit.lang')) localStorage.setItem('onit.lang', x) } catch {} }, l)
  // Synthetic projects (the meta only; a plain picture, drawn here). `thumb: true` gives it a picture.
  const seed = (p, extra = []) => p.evaluate(async ({ extra }) => {
    // The days are worked out in the page (its time zone, Asia/Jerusalem), not in this process (CI runs in UTC).
    const at = (days, h, m) => { const d = new Date(); d.setDate(d.getDate() - days); d.setHours(h, m, 0, 0); return d.getTime() }
    const times = { y: at(1, 18, 29), old: at(9, 10, 5), lastYear: new Date(new Date().getFullYear() - 1, 11, 17, 9, 0).getTime() }
    const d = await new Promise((res, rej) => { const r = indexedDB.open('onit-projects', 3); r.onupgradeneeded = () => { for (const s of ['meta', 'state', 'picture', 'video', 'fonts', 'sounds']) if (!r.result.objectStoreNames.contains(s)) r.result.createObjectStore(s) }; r.onsuccess = () => res(r.result); r.onerror = () => rej(r.error) })
    const pic = (color) => { const c = document.createElement('canvas'); c.width = 160; c.height = 90; const g = c.getContext('2d'); g.fillStyle = color; g.fillRect(0, 0, 160, 90); g.fillStyle = '#fff'; g.beginPath(); g.arc(80, 45, 20, 0, 7); g.fill(); return c.toDataURL('image/jpeg', 0.7) }
    const base = { duration: 46, bytes: 297e6, detected: false, blurs: 0, cues: 0, bleeped: 0, voice: false, sounds: 0, background: false, cuts: 0, unfinished: false, thumb: null }
    const list = [
      { id: 'p1', name: 'ראיון ברחוב', updated: times.y, ...base, detected: true, blurs: 7, thumb: pic('#246'), thumbStamp: 1 },
      { id: 'p2', name: 'טיול בגליל עם שם ארוך מאוד מאוד שלא נכנס בשורה אחת של הכרטיס', updated: times.old, ...base, detected: true, blurs: 9, thumb: pic('#462') },
      { id: 'p3', name: 'חתונה של נועה', updated: times.lastYear, ...base, unfinished: true, thumb: pic('#a22') },
      { id: 'p4', name: 'סיור בשוק', updated: times.old - 1e6, ...base, thumb: pic('#555') },
      { id: 'p5', name: 'ים', updated: times.old - 2e6, ...base, cuts: 3 },
      { id: 'p6', name: 'הסרטון האחרון ברשימה', updated: times.old - 3e6, ...base, cues: 5 },
      ...extra,
    ]
    await new Promise((res, rej) => { const t = d.transaction(['meta', 'video'], 'readwrite'); for (const m of list) { t.objectStore('meta').put({ ...m, created: m.updated }, m.id); t.objectStore('video').put(new File([new Uint8Array(10)], m.name + '.mp4'), m.id) } t.oncomplete = res; t.onerror = () => rej(t.error) })
    d.close()
  }, { extra })
  const inDb = (p) => p.evaluate(async () => {
    const d = await new Promise((res, rej) => { const r = indexedDB.open('onit-projects', 3); r.onsuccess = () => res(r.result); r.onerror = () => rej(r.error) })
    const read = (s) => new Promise((res) => { const q = d.transaction(s).objectStore(s).getAllKeys(); q.onsuccess = () => res(q.result) })
    const r = { meta: await read('meta'), video: await read('video') }
    d.close()
    return r
  })
  const gone = async (p, id, ms = 3000) => { const end = Date.now() + ms; while (Date.now() < end) { const r = await inDb(p); if (!r.meta.includes(id) && !r.video.includes(id)) return true; await p.waitForTimeout(100) } return false }
  const open = async (p) => { await p.goto(url); await seed(p); await p.goto(url); await p.waitForSelector('.project', { timeout: 10000 }) }
  const showAll = async (p) => { const b = await p.$('.show-more'); if (b && /\d/.test(await b.textContent())) { await b.click(); await p.waitForSelector('#project-card-p6') } }
  const rect = (p, sel) => p.evaluate((s) => { const e = document.querySelector(s); if (!e) return null; const r = e.getBoundingClientRect(); return { top: r.top, bottom: r.bottom, left: r.left, right: r.right, w: r.width, h: r.height, vw: innerWidth, vh: innerHeight } }, sel)
  const overflow = (p) => p.evaluate(() => document.documentElement.scrollWidth - innerWidth)
  const ids = (p) => p.$$eval('.project[id^=project-card-]', (e) => e.map((x) => x.id.replace('project-card-', '')))
  const trash = async (p, id) => { await p.locator(`#project-delete-btn-${id}`).scrollIntoViewIfNeeded(); await p.click(`#project-delete-btn-${id}`); await p.waitForSelector('.delete-sheet'); await p.waitForTimeout(600) } // (a question takes no pointer for its first 500 ms)

  try {
    // ---- the question, the fade, the toast, Undo: both phones, both languages
    for (const lang of ['he', 'en']) for (const [w, h] of [[360, 640], [390, 844]]) {
      const tag = `${lang} ${w}x${h}`
      const p = await page({ viewport: { width: w, height: h }, isMobile: true, hasTouch: true, deviceScaleFactor: 2, locale: lang === 'he' ? 'he-IL' : 'en-US', colorScheme: 'dark' })
      await setLang(p, lang)
      await open(p)
      if (await overflow(p) > 0) fail(`${tag}: the home overflows sideways`)
      const startIds = await ids(p)
      // The last card, at the bottom of the list: the bar is over it.
      const last = startIds[startIds.length - 1]
      await trash(p, last)
      const sh = await rect(p, '.delete-sheet')
      console.log(tag, 'sheet', JSON.stringify(sh))
      if (sh.top < 0 || sh.bottom > h + 0.5 || sh.left < -0.5 || sh.right > w + 0.5) fail(`${tag}: the delete sheet is not whole on the screen: ${JSON.stringify(sh)}`)
      for (const sel of ['.delete-yes', '.delete-no']) {
        const r = await rect(p, sel)
        if (r.top < sh.top || r.bottom > sh.bottom + 0.5 || r.h < 44) fail(`${tag}: ${sel} not whole inside the sheet or under 44 px: ${JSON.stringify(r)}`)
        // Nothing is over it: the element at its centre is itself (the bottom bar is under the sheet).
        const top = await p.evaluate(({ x, y, s }) => document.elementFromPoint(x, y)?.closest(s) !== null, { x: (r.left + r.right) / 2, y: (r.top + r.bottom) / 2, s: sel })
        if (!top) fail(`${tag}: ${sel} is covered by something`)
      }
      if (await overflow(p) > 0) fail(`${tag}: the sheet makes the page overflow`)
      const txt = await p.textContent('.delete-sheet')
      if (!txt.includes('297 MB')) fail(`${tag}: the freed size is missing: ${txt}`)
      if (!txt.includes(await p.$eval(`#project-card-${last} .project-name`, (e) => e.textContent.trim()))) fail(`${tag}: the project's name is missing`)
      if (lang === 'he' ? !txt.includes('הסרטון המקורי לא יימחק') : !txt.includes("original video isn't deleted")) fail(`${tag}: the "original stays" line: ${txt}`)
      // Focus stays inside (Tab goes around), Escape closes it and gives the focus back to the trash button.
      for (let i = 0; i < 5; i++) { await p.keyboard.press('Tab'); if (!(await p.evaluate(() => !!document.activeElement?.closest('.delete-sheet')))) fail(`${tag}: focus left the sheet`) }
      await p.keyboard.press('Escape')
      await p.waitForSelector('.delete-sheet', { state: 'detached' })
      if (!(await p.evaluate((i) => document.activeElement?.id === `project-delete-btn-${i}`, last))) fail(`${tag}: focus is not back on the trash button`)
      if ((await ids(p)).length !== startIds.length) fail(`${tag}: Escape deleted something`)
      // Back closes it too (the browser's back button), and a tap outside.
      await trash(p, last)
      await p.goBack().catch(() => {})
      await p.waitForSelector('.delete-sheet', { state: 'detached', timeout: 3000 })
      await trash(p, last)
      await p.mouse.click(w / 2, 20)
      await p.waitForSelector('.delete-sheet', { state: 'detached' })
      if (!(await inDb(p)).meta.includes(last)) fail(`${tag}: a cancelled delete touched the storage`)
      // Delete: the card fades (a class while it goes), the toast shows above the bar, nothing is deleted yet.
      await trash(p, last)
      if (lang === 'he' && w === 390) await p.screenshot({ path: `${out}/1_confirm_sheet_he_dark.png` })
      await p.click('.delete-yes')
      await p.waitForSelector('.delete-sheet', { state: 'detached' })
      const leaving = await p.evaluate((i) => document.getElementById(`project-card-${i}`)?.classList.contains('leaving') ?? false, last)
      if (!leaving) fail(`${tag}: the card does not fade out`)
      await p.waitForSelector('.undo-toast')
      await p.waitForFunction((i) => !document.getElementById(`project-card-${i}`), last, { timeout: 2000 })
      const toast = await rect(p, '.undo-toast')
      const bar = await rect(p, '.home-start')
      console.log(tag, 'toast', JSON.stringify(toast), 'bar', JSON.stringify(bar))
      if (toast.bottom > bar.top + 1 || toast.top < 0 || toast.left < 0 || toast.right > w) fail(`${tag}: the toast is under the bottom bar or off screen`)
      const tt = await p.textContent('.undo-toast')
      if (!tt.includes(lang === 'he' ? 'הפרויקט נמחק' : 'Project deleted') || !tt.includes(lang === 'he' ? 'בטל פעולה' : 'Undo')) fail(`${tag}: toast text: ${tt}`)
      if ((await rect(p, '.undo-toast button')).h < 44) fail(`${tag}: Undo is under 44 px`)
      if (!(await inDb(p)).meta.includes(last)) fail(`${tag}: deleted before the undo time ran out`)
      if (lang === 'he' && w === 390) await p.screenshot({ path: `${out}/2_toast_after_delete_he_dark.png` })
      // Undo: the card is back where it was.
      await p.click('.undo-toast button')
      await p.waitForSelector('.undo-toast', { state: 'detached' })
      const back = await ids(p)
      if (back.join() !== startIds.join()) fail(`${tag}: Undo did not restore the list in place: ${back} vs ${startIds}`)
      if (!(await inDb(p)).meta.includes(last)) fail(`${tag}: the project is gone from the storage after Undo`)
      await p.waitForTimeout(6500)
      if (!(await inDb(p)).meta.includes(last)) fail(`${tag}: the undone project was deleted anyway`)
      // Delete and let the time run out: it is really gone, from the list and the storage (the video too).
      await trash(p, last)
      await p.click('.delete-yes')
      await p.waitForSelector('.undo-toast')
      if (!(await gone(p, last, 8500))) fail(`${tag}: not deleted from the storage after the time`)
      await p.waitForSelector('.undo-toast', { state: 'detached', timeout: 1000 }).catch(() => fail(`${tag}: the toast stays after the time`))
      await p.context().close()
    }

    // ---- pagehide commits; two deletes in a row; opening a project meanwhile; a killed page finishes it on the next load
    {
      const p = await page({ viewport: { width: 390, height: 844 }, isMobile: true, hasTouch: true, locale: 'he-IL' })
      await open(p)
      await trash(p, 'p5'); await p.click('.delete-yes')
      await p.waitForSelector('.undo-toast')
      if ((await inDb(p)).meta.includes('p5') === false) fail('deleted at once, with no wait')
      await p.evaluate(() => dispatchEvent(new Event('pagehide')))
      if (!(await gone(p, 'p5', 2500))) fail('pagehide did not finish the delete')
      // Two quick deletes: both end deleted; Undo brings back the second only.
      await trash(p, 'p4'); await p.click('.delete-yes')
      await p.waitForSelector('.undo-toast')
      await trash(p, 'p6'); await p.click('.delete-yes')
      if (!(await gone(p, 'p4', 2500))) fail('the first of two deletes was not finished by the second')
      if (!(await inDb(p)).meta.includes('p6')) fail('the second delete is not waiting for its undo')
      await p.click('.undo-toast button')
      await p.waitForTimeout(300)
      if (!(await ids(p)).includes('p6') || (await ids(p)).includes('p4')) fail('Undo after two deletes: ' + (await ids(p)))
      // Delete, open another project (the home goes), come back: still hidden, still undoable, and it is deleted when the time is up.
      await trash(p, 'p3'); await p.click('.delete-yes')
      await p.waitForSelector('.undo-toast')
      await p.evaluate(() => document.querySelector('#project-card-p1 .project-open').click())
      await p.waitForTimeout(500)
      if (!(await gone(p, 'p3', 8000))) fail('a delete is lost when a project is opened meanwhile')
      await p.context().close()
    }
    {
      // A page the browser killed (no pagehide) leaves the tombstone: the next load finishes it before it lists anything.
      const p = await page({ viewport: { width: 390, height: 844 }, isMobile: true, hasTouch: true, locale: 'he-IL' })
      await open(p)
      await p.evaluate(() => localStorage.setItem('onit.pending-delete', JSON.stringify(['p2'])))
      await p.goto(url)
      await p.waitForSelector('.project')
      if ((await ids(p)).includes('p2')) fail('a half-deleted project is listed on the next load')
      if (!(await gone(p, 'p2', 3000))) fail('the tombstone was not finished on the next load')
      if (await p.evaluate(() => localStorage.getItem('onit.pending-delete'))) fail('the tombstone stays')
      await p.context().close()
    }

    // ---- the meta line, by Intl, one tidy line; the actions are 44 px
    for (const lang of ['he', 'en']) {
      const p = await page({ viewport: { width: 390, height: 844 }, isMobile: true, hasTouch: true, locale: lang === 'he' ? 'he-IL' : 'en-US', colorScheme: 'dark' })
      await setLang(p, lang)
      await open(p)
      await showAll(p)
      const meta = await p.$$eval('.project', (e) => e.map((x) => ({ id: x.id, date: x.querySelector('.pw-date')?.textContent.trim(), dur: x.querySelector('.pw-dur')?.textContent.trim(), dir: x.querySelector('.pw-dur')?.getAttribute('dir'), h: x.querySelector('.project-when')?.getBoundingClientRect().height })))
      console.log(lang, 'meta', JSON.stringify(meta))
      const byId = Object.fromEntries(meta.map((m) => [m.id.replace('project-card-', ''), m]))
      const yest = lang === 'he' ? /^אתמול 18:29$/ : /^Yesterday 6:29 PM$/
      if (!yest.test(byId.p1.date)) fail(`${lang}: yesterday reads "${byId.p1.date}"`)
      for (const m of meta) {
        if (/\d\/\d/.test(m.date) || /AM|PM/.test(m.date) && lang === 'he') fail(`${lang}: a US date or a 12 h time in Hebrew: ${m.date}`)
        if (m.dur !== '0:46' || m.dir !== 'ltr') fail(`${lang}: the duration is not isolated LTR: ${JSON.stringify(m)}`)
        if (m.h > 40) fail(`${lang}: the meta takes ${m.h}px, more than two lines`)
      }
      const old = lang === 'he' ? /^\d{1,2} ב[^\d]+( \d{4})?$/ : /^[A-Z][a-z]{2} \d{1,2}(, \d{4})?$/
      if (!old.test(byId.p2.date)) fail(`${lang}: an older day reads "${byId.p2.date}"`)
      if (!/\d{4}/.test(byId.p3.date)) fail(`${lang}: a day of last year has no year: ${byId.p3.date}`)
      for (const sel of ['.project-rename', '.project-delete']) {
        const r = await p.$$eval(sel, (e) => e.map((x) => { const r = x.getBoundingClientRect(); return [r.width, r.height] }))
        for (const [rw, rh] of r) if (rw < 43.9 || rh < 43.9) fail(`${lang}: ${sel} is ${rw}x${rh}`)
      }
      // The two icons are side by side, at the card's outer edge, and the meta text does not wrap into them.
      const geo = await p.$eval('#project-card-p2', (c) => { const a = c.querySelector('.project-acts').getBoundingClientRect(); const w = c.querySelector('.project-when').getBoundingClientRect(); const cr = c.getBoundingClientRect(); return { a, w, cr, rtl: getComputedStyle(c).direction === 'rtl' } })
      if (geo.rtl ? geo.a.left < geo.cr.left - 12 : geo.a.right > geo.cr.right + 12) fail(`${lang}: the actions stick out of the card`)
      if (!(geo.a.right <= geo.w.left + 1 || geo.a.left >= geo.w.right - 1 || geo.a.top >= geo.w.bottom - 1 || geo.a.bottom <= geo.w.top + 1)) fail(`${lang}: the actions overlap the meta`)
      if (lang === 'he') await p.screenshot({ path: `${out}/3_grid_fixed_meta_he_dark.png` })
      await p.context().close()
    }

    // ---- the list view: one project a row, long names cut, remembered, the same delete
    for (const lang of ['he', 'en']) for (const [w, h] of [[360, 640], [390, 844]]) {
      const tag = `list ${lang} ${w}x${h}`
      const p = await page({ viewport: { width: w, height: h }, isMobile: true, hasTouch: true, deviceScaleFactor: 2, locale: lang === 'he' ? 'he-IL' : 'en-US', colorScheme: 'dark' })
      await setLang(p, lang)
      await open(p)
      for (const sel of ['.view-grid', '.view-list']) if ((await rect(p, sel)).h < 43.9 || (await rect(p, sel)).w < 43.9) fail(`${tag}: ${sel} under 44 px`)
      if ((await p.getAttribute('.view-grid', 'aria-pressed')) !== 'true') fail(`${tag}: grid is not the default`)
      await p.click('.view-list')
      await p.waitForSelector('.project-list.as-list')
      if (await overflow(p) > 0) fail(`${tag}: the list overflows sideways`)
      await p.reload()
      await p.waitForSelector('.project-list.as-list', { timeout: 10000 })
      await showAll(p)
      const rows = await p.$$eval('.project-list > .project:not(.lead)', (e) => e.map((x) => { const r = x.getBoundingClientRect(); const n = x.querySelector('.project-name'); const t = x.querySelector('.pthumb').getBoundingClientRect(); const a = x.querySelector('.project-acts').getBoundingClientRect(); const nn = n.getBoundingClientRect(); return { id: x.id, top: r.top, h: r.height, left: r.left, right: r.right, nameH: nn.height, cut: n.scrollWidth > n.clientWidth || n.querySelector('bdi').getBoundingClientRect().width > n.clientWidth + 1, thumbW: t.width, thumbL: t.left, thumbR: t.right, aL: a.left, aR: a.right, nameL: nn.left, nameR: nn.right } }))
      console.log(tag, JSON.stringify(rows.map((r) => [r.id, Math.round(r.h), Math.round(r.nameH), r.cut])))
      if (rows.length < 5) fail(`${tag}: rows ${rows.length}`)
      const rtl = lang === 'he'
      for (const r of rows) {
        if (r.nameH > 26) fail(`${tag}: a name takes ${r.nameH}px, not one line`)
        if (r.thumbW > 100) fail(`${tag}: the picture is ${r.thumbW}px, not small`)
        if (r.h > 130) fail(`${tag}: a row is ${r.h}px`)
        // Picture at the start, actions at the end, the name between.
        if (rtl ? !(r.thumbL > r.nameR - 1 && r.aR <= r.nameL + 1) : !(r.thumbR <= r.nameL + 1 && r.aL >= r.nameR - 1)) fail(`${tag}: the row's parts are not picture | name | actions: ${JSON.stringify(r)}`)
        if (r.left < 0 || r.right > w) fail(`${tag}: a row is outside the screen`)
      }
      if (!rows.find((r) => r.id === 'project-card-p2').cut) fail(`${tag}: the long name is not cut`)
      // Some rows share no height: they follow each other (one project a row).
      for (let i = 1; i < rows.length; i++) if (rows[i].top < rows[i - 1].top + rows[i - 1].h - 1) fail(`${tag}: rows overlap`)
      // The same delete: sheet, fade, toast, undo.
      await trash(p, 'p5')
      const sh = await rect(p, '.delete-sheet')
      if (sh.bottom > h + 0.5 || sh.top < 0) fail(`${tag}: sheet not whole`)
      if (lang === 'he' && w === 390) await p.screenshot({ path: `${out}/5_list_confirm_he_dark.png` })
      await p.click('.delete-yes')
      await p.waitForSelector('.undo-toast')
      await p.waitForFunction(() => !document.getElementById('project-card-p5'), null, { timeout: 2000 })
      if (lang === 'he' && w === 390) await p.screenshot({ path: `${out}/6_list_toast_he_dark.png` })
      await p.click('.undo-toast button')
      await p.waitForSelector('#project-card-p5')
      if (lang === 'he' && w === 390) { await p.evaluate(() => scrollTo(0, 0)); await p.screenshot({ path: `${out}/4_list_view_he_dark.png` }) }
      // Back to the grid.
      await p.click('.view-grid')
      await p.waitForSelector('.project-list:not(.as-list)')
      await p.context().close()
    }

    // ---- reduced motion: no fade, the toast still shows
    {
      const p = await page({ viewport: { width: 390, height: 844 }, isMobile: true, hasTouch: true, locale: 'he-IL', reducedMotion: 'reduce' })
      await open(p)
      await trash(p, 'p5'); await p.click('.delete-yes')
      await p.waitForSelector('.undo-toast')
      if (await p.$('.project.leaving')) fail('a card fades with reduced motion')
      if (await p.$('#project-card-p5')) fail('the card stays with reduced motion')
      await p.click('.undo-toast button')
      await p.context().close()
    }

    // ---- privacy: a project whose face blur never finished shows no picture of its own; a project with blurs, or with no edits, may
    {
      const p = await page({ viewport: { width: 390, height: 844 }, isMobile: true, hasTouch: true, locale: 'he-IL' })
      await open(p)
      await showAll(p)
      for (const view of ['grid', 'list']) {
        if (view === 'list') await p.click('.view-list')
        const th = await p.$$eval('.project[id^=project-card-]', (e) => Object.fromEntries(e.map((x) => [x.id.replace('project-card-', ''), !!x.querySelector('.pthumb img')])))
        console.log(view, 'pictures', JSON.stringify(th))
        if (th.p3) fail(`${view}: a project with unfinished face blur shows a picture (it may show a face)`)
        // p2 has blurs and an old picture with no stamp (saved by an earlier build, maybe before the detection ended): never the frame itself, but a coarse stand-in made from its pixels (not a black or empty tile).
        if (!th.p2) fail(`${view}: a project with blurs and an old picture shows nothing (the owner saw a black tile)`)
        const ob = await p.evaluate(async () => {
          const detail = async (src) => { const im = new Image(); im.src = src; await im.decode(); const c = document.createElement('canvas'); c.width = im.naturalWidth; c.height = im.naturalHeight; const g = c.getContext('2d'); g.drawImage(im, 0, 0); const d = g.getImageData(0, 0, c.width, c.height).data; let max = 0, lo = 255, hi = 0; for (let y = 0; y < c.height; y++) for (let x = 0; x < c.width - 1; x++) { const i = (y * c.width + x) * 4; const l = (k) => 0.3 * d[k] + 0.59 * d[k + 1] + 0.11 * d[k + 2]; max = Math.max(max, Math.abs(l(i) - l(i + 4))); lo = Math.min(lo, l(i)); hi = Math.max(hi, l(i)) } return { w: im.naturalWidth, max, range: hi - lo } }
          const img = document.querySelector('#project-card-p2 .pthumb img')
          const db = await new Promise((res, rej) => { const r = indexedDB.open('onit-projects', 3); r.onsuccess = () => res(r.result); r.onerror = () => rej(r.error) })
          const raw = await new Promise((res) => { const q = db.transaction('meta').objectStore('meta').get('p2'); q.onsuccess = () => res(q.result.thumb) })
          db.close()
          return { obscured: img.dataset.obscured === '1', same: img.src === raw, shown: await detail(img.src), original: await detail(raw) }
        })
        console.log(view, 'old picture', JSON.stringify(ob))
        if (!ob.obscured || ob.same) fail(`${view}: the old picture of a project with blurs is the raw frame, not an obscured one: ${JSON.stringify(ob)}`)
        if (ob.original.max < 80) fail(`${view}: the test's raw frame has no detail to compare (${ob.original.max})`)
        if (ob.shown.w > 128) fail(`${view}: the stand-in is ${ob.shown.w} px wide, fine enough to show a face`)
        if (ob.shown.max > ob.original.max / 3) fail(`${view}: the stand-in is not coarse (sharpest step ${ob.shown.max} against the frame's ${ob.original.max})`)
        if (ob.shown.range < 5) fail(`${view}: the stand-in is flat, an empty tile (range ${ob.shown.range})`)
        if (!th.p1 || !th.p4) fail(`${view}: a project with its stamped blurs, or with no edits, lost its picture: ${JSON.stringify(th)}`)
      }
      await p.context().close()
    }
    // ---- two windows on the same storage: another window's home must not delete what the first can still Undo; a dead window's delete is finished when due
    {
      const ctx = await b.newContext({ timezoneId: 'Asia/Jerusalem', viewport: { width: 390, height: 844 }, locale: 'he-IL' })
      const a = await ctx.newPage()
      a.on('pageerror', (e) => errors.push(e.message))
      await open(a)
      await trash(a, 'p5'); await a.click('.delete-yes')
      await a.waitForSelector('.undo-toast')
      const w2 = await ctx.newPage()
      w2.on('pageerror', (e) => errors.push(e.message))
      await w2.goto(url)
      await w2.waitForSelector('.project')
      await w2.waitForTimeout(800)
      if (!(await inDb(w2)).meta.includes('p5')) fail('another window deleted a project that still waits for its Undo')
      if ((await ids(w2)).includes('p5')) fail('the second window lists a project the first has deleted (waiting for Undo)')
      await a.click('.undo-toast button')
      await w2.waitForFunction(() => !!document.getElementById('project-card-p5'), null, { timeout: 4000 }).catch(() => fail('the undone project does not show again in the second window'))
      await a.waitForTimeout(12500)
      if (!(await inDb(a)).meta.includes('p5')) fail('an undone project was deleted by the other window')
      // The window that deleted is gone (no pagehide): its entry is finished by another window once due.
      await a.close()
      await w2.evaluate(() => localStorage.setItem('onit.pending-delete', JSON.stringify([{ id: 'p4', at: Date.now() - 3000, owner: 'dead' }])))
      await w2.goto(url)
      await w2.waitForSelector('.project')
      if ((await ids(w2)).includes('p4')) fail('a project waiting to be deleted by a dead window is listed')
      if (!(await inDb(w2)).meta.includes('p4')) fail('a young entry of a dead window was finished before it was due')
      if (!(await gone(w2, 'p4', 12000))) fail('the dead window\'s delete was never finished')
      await ctx.close()
    }

    // ---- opening a project that waits for its delete cancels the delete (the editor saves into it)
    {
      const p = await page({ viewport: { width: 390, height: 844 }, isMobile: true, hasTouch: true, locale: 'he-IL' })
      await open(p)
      await trash(p, 'p5'); await p.click('.delete-yes')
      await p.waitForSelector('.undo-toast')
      await p.evaluate(() => window.__onitOpenProject('p5'))
      await p.waitForTimeout(500)
      if (await p.$('.undo-toast')) fail('the toast stays after the project was opened')
      await p.waitForTimeout(7000)
      if (!(await inDb(p)).meta.includes('p5')) fail('a project opened while its delete waited was deleted')
      if (await p.evaluate(() => localStorage.getItem('onit.pending-delete'))) fail('the entry stays after the project was opened')
      await p.context().close()
    }
    if (errors.length) fail('page errors: ' + errors.join(' | '))
    console.log('OK')
  } finally {
    await b.close()
  }
})().catch((e) => { console.error('FAIL', e.message); process.exit(1) })
