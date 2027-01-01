// The computer layout's privacy alerts: a bleeped word that may show, bleeped words lost, a failed sound step and the three
// detection notices at once stay in view at every window size, for tall, wide and square videos, with the panel open and closed,
// with and without a selected subtitle, face or sound. And the export sheet's "Bleep settings" link shows the settings when a
// subtitle is selected (tabs on a computer, and a tablet). A running task's line never covers the faces' warning, a chosen
// sound effect never widens the window, and an alert keeps the focus as its card turns into a row. The speech and audio
// workers are stubs.
// Run: node tests/deskalerts.cjs <url> <landscape video with faces> <portrait video> <out dir> [1|2|3]
const { chromium } = require('playwright')
const fs = require('fs')
const F = require('./flow.cjs')
const { execFileSync } = require('child_process')
// (Part 1: the window sizes. Part 2: alerts that arrive, "go to the subtitle", the export sheet's link. Part 3: with a
// running task, in other languages. None: all.)
const [, , url, wide, tall, out, part] = process.argv
const SIZES = [[1101, 540], [1280, 600], [1280, 720], [1366, 650], [1366, 768], [1920, 960]]
const CARDS = ['.mask-warn', '.lost-bleeps', '.sound-error']
const W1 = [{ text: 'שלום', start: 1, end: 1.5 }, { text: 'עולם', start: 1.6, end: 2.1 }]
const W2 = [{ text: 'עולם', start: 1.6, end: 2.1 }, { text: 'טוב', start: 3.4, end: 3.9 }]
const failures = []
const check = (ok, m) => { if (!ok) failures.push(m) }

/** Saves a template of the user's own that makes subtitles (read at the next load): applied while the speech worker is held, it is a running task and a notice. */
async function saveTemplate(p) {
  await p.evaluate(async () => {
    const style = JSON.stringify({ font: 'KARANTINA', size: 1.5, text: -1, accent: -1, outline: 0.1, outlineColor: -16777216, shadow: true, glow: false, box: false, boxColor: 0, effect: 'NONE', position: 0.5 })
    const row = { v: 1, id: 'udesk', name: 'T', group: 'USER', blur: { none: true }, subs: { create: true, burn: 'ORIGINAL', style } }
    const name = (await indexedDB.databases()).map((d) => d.name).find((n) => /templates/.test(n))
    const db = await new Promise((res, rej) => { const r = indexedDB.open(name); r.onsuccess = () => res(r.result); r.onerror = () => rej(r.error) })
    const t = db.transaction('user', 'readwrite')
    t.objectStore('user').put({ id: row.id, name: row.name, json: row, at: Date.now() }, ...(t.objectStore('user').keyPath ? [] : [row.id]))
    await new Promise((res, rej) => { t.oncomplete = res; t.onerror = () => rej(t.error) })
    db.close()
  })
}

/** Each status line and its buttons: what is at its middle is itself, inside the window. */
const strips = (p) => p.evaluate(() => [...document.querySelectorAll('.player > .status-strip')].map((e) => {
  const hit = (x) => { const r = x.getBoundingClientRect(); return r.height > 20 && r.bottom <= innerHeight && r.right <= innerWidth && r.left >= 0 && x.contains(document.elementFromPoint(r.left + r.width / 2, r.top + r.height / 2)) }
  return { state: e.dataset.state || 'task', line: hit(e), buttons: [...e.querySelectorAll('button')].map(hit) }
}))

/** What reaches past the window, sideways or down. */
const outside = (p) => p.evaluate(() => [...document.querySelectorAll('.editor > .player > *, .editor > .side, .export-bar .btn')].filter((e) => { const r = e.getBoundingClientRect(); return r.width && getComputedStyle(e).position !== 'fixed' && (r.right > innerWidth + 1 || r.left < -1 || r.bottom > innerHeight + 1) }).map((e) => e.className))

const TASK_SIZES = [[1101, 540], [1101, 720], [1366, 768], [1920, 960]]

async function tasks(b, wide, tall, square, out) {
  // A running task and the faces' warning together (it was under the task's card, its button out of reach).
  for (const [shape, video] of [['portrait', tall], ['landscape', wide], ['square', square]]) {
    const { ctx, p } = await open(b, { width: 1366, height: 768 }, video, {}, false)
    await ctx.route(/subs\.worker[^/]*\.js/, (r) => r.fulfill({ contentType: 'text/javascript', body: 'self.onmessage = () => {}' }))
    await F.openTab(p, 'subs')
    await p.click('.subs-create')
    await p.waitForSelector('.player > .status-strip.task')
    await F.openTab(p, 'faces')
    await p.waitForSelector('.faces .face')
    const n = await p.locator('.faces .face').count()
    for (const state of ['check', 'blocked']) {
      for (let i = state === 'check' ? 0 : 1; i < (state === 'check' ? 1 : n); i++) await p.click(`.faces .face >> nth=${i}`)
      await p.waitForSelector(`.player > .status-strip[data-state=${state}]`)
      for (const [w, h] of TASK_SIZES) {
        await p.setViewportSize({ width: w, height: h })
        await p.waitForTimeout(400)
        const tag = `${shape} ${w}x${h} task and ${state}`
        const s = await strips(p)
        console.log(tag, JSON.stringify(s))
        check(s.length === 2 && s.every((x) => x.line && x.buttons.length && x.buttons.every(Boolean)), tag + ': a status line or its button is covered ' + JSON.stringify(s))
        check(!(await outside(p)).length, tag + ': past the window: ' + (await outside(p)))
      }
      await p.setViewportSize({ width: 1366, height: 768 })
      await p.waitForTimeout(300)
    }
    // A chosen sound effect's controls: a row of their own, the window no wider.
    await F.openTab(p, 'sound')
    await F.openTool(p, 'sfx')
    await p.click('.sound .name >> nth=0')
    await p.waitForSelector('.tl-sound')
    if (!(await p.$('.sel-sfx'))) await p.locator('.tl-sound').first().click()
    await p.waitForSelector('.sel-sfx')
    for (const [w, h] of TASK_SIZES) {
      await p.setViewportSize({ width: w, height: h })
      await p.waitForTimeout(400)
      const tag = `${shape} ${w}x${h} chosen sound`
      const s = await strips(p), past = await outside(p)
      console.log(tag, JSON.stringify(s), JSON.stringify(past))
      check(!past.length, tag + ': past the window: ' + past)
      check(s.every((x) => x.line && x.buttons.every(Boolean)), tag + ': a status line or its button is covered ' + JSON.stringify(s))
    }
    check(!p.errors.length, shape + ' task: page errors: ' + p.errors.join(' | '))
    await ctx.close()
  }

  // Four alerts, three notices, a task and the warning at once, in longer languages: every title and action on screen.
  const all = ['.sound-error', ...CARDS.filter((c) => c !== '.sound-error'), '.tpl-run']
  for (const locale of ['ru-RU', 'en-US']) {
    const { ctx, p } = await open(b, { width: 1366, height: 768 }, tall, { locale }, false)
    let fail = false, hold = false
    await ctx.route(/\/__fail$/, (r) => r.fulfill({ contentType: 'text/plain', body: fail ? '1' : '0' }))
    await ctx.route(/\/__hold$/, (r) => r.fulfill({ contentType: 'text/plain', body: hold ? '1' : '0' }))
    await ctx.route(/audio\.worker[^/]*\.js/, (r) => r.fulfill({ contentType: 'text/javascript', body: "self.onmessage = async (e) => { while ((await (await fetch('/__fail')).text()) !== '1') await new Promise((r) => setTimeout(r, 200)); self.postMessage({ type: 'error', id: e.data.id, code: 'failed', message: 'forced failure' }) }" }))
    await ctx.route(/subs\.worker[^/]*\.js/, (r) => r.fulfill({ contentType: 'text/javascript', body: `const W = [${JSON.stringify(W1)}, ${JSON.stringify(W2)}]
self.onmessage = async () => { if ((await (await fetch('/__hold')).text()) === '1') return; const n = Number(await (await fetch('/__run')).text()); self.postMessage({ type: 'audio' }); setTimeout(() => self.postMessage({ type: 'done', device: 'wasm', words: W[n === 1 ? 0 : 1], ms: { load: 1, recognize: 1, first: 1, decode: 1, after: 1, tokens: 1 } }), 500) }` }))
    await saveTemplate(p)
    await lighter(p)
    await alerts(p, ['.lost-bleeps'], false)
    // One alert's card has the focus as a second alert turns it into a row.
    await p.focus('.editor > .side .lost-bleeps button')
    await F.openTool(p, 'list')
    await p.focus('.editor > .side .lost-bleeps button')
    fail = true
    await p.waitForSelector('.desk-alerts.low .sound-error')
    await p.waitForTimeout(300)
    const held = await p.evaluate(() => [!!document.activeElement?.closest('.lost-bleeps'), document.activeElement?.className ?? null])
    check(held[0] && /btn/.test(held[1]), locale + ': the focus is lost as the card turns into a row ' + JSON.stringify(held))
    if (!(await p.$('.clip.open .line-input'))) await p.click('.panel-body .cue-list .line-row >> nth=0')
    await p.fill('.clip.open .line-input', 'ברכה אחרת')
    await p.waitForSelector('.editor > .side .mask-warn')
    hold = true
    await p.click('.template-btn')
    await p.click('.tpl-opt[data-tpl=udesk]')
    await p.click('.tpl-apply')
    await p.waitForSelector('.editor > .side .tpl-run')
    await F.openTab(p, 'faces')
    await p.click('.faces .face >> nth=0')
    await p.waitForSelector('.player > .status-strip[data-state=check]')
    for (const [w, h] of [[1101, 640], [1101, 700], [1101, 720]]) {
      for (const sel of ['nothing', 'subtitle']) {
        await p.setViewportSize({ width: w, height: h })
        await p.click('.tabs [data-g=edit]')
        await p.click('.tabs [data-g=subs]')
        if (sel === 'subtitle') await p.locator('.tl-cue').first().click()
        await p.waitForTimeout(400)
        const tag = `${locale} ${w}x${h} all at once, ${sel}`
        const m = await measure(p, all)
        const s = await strips(p)
        console.log(tag, JSON.stringify(m), JSON.stringify(s))
        check(all.every((c) => m.cards[c.slice(1)]) && !m.cut.length, tag + ': an alert is cut or missing ' + m.cut.join(', '))
        for (const [c, [v, f]] of Object.entries(m.cards)) check(f >= 20 && v >= f - 1, tag + `: ${c} shows ${v} of ${f} px`)
        check(m.notices.length === 3 && m.notices.every(([v, f]) => v >= f - 1 && f <= 34), tag + ': the notices are not one whole line each ' + JSON.stringify(m.notices))
        check(s.length === 2 && s.every((x) => x.line && x.buttons.every(Boolean)), tag + ': a status line or its button is covered ' + JSON.stringify(s))
        check((m.main ?? 0) >= 44, tag + `: only ${m.main} px are left for the panel or the properties`)
        check(!(await outside(p)).length, tag + ': past the window: ' + (await outside(p)))
        if (sel !== 'nothing') continue
        // A row opened: its text gives up room (and scrolls), never another alert's row; the failed sound's second button is on screen.
        for (const c of ['.sound-error', '.mask-warn']) {
          await p.click(`.desk-alerts ${c} .dn-body`)
          await p.waitForTimeout(300)
          const o = await measure(p, all)
          for (const [k, [v, f]] of Object.entries(o.cards)) check(v >= f - 1, `${tag}, ${c} opened: ${k} shows ${v} of ${f} px`)
          if (c === '.sound-error') check(await p.evaluate(() => { const x = document.querySelector('.desk-alerts .sound-drop'), r = x.getBoundingClientRect(); return x.contains(document.elementFromPoint(r.left + r.width / 2, r.top + r.height / 2)) }), tag + ': "remove the voice change" is not on screen')
          if (w === 1101 && h === 640) await p.screenshot({ path: `${out}/${locale}-${w}x${h}-open${c}.png` })
          await p.click(`.desk-alerts ${c} .dn-body`)
        }
        await p.screenshot({ path: `${out}/${locale}-${w}x${h}-all.png` })
      }
    }
    // "More" shows only while an alert is out of view, and pressed from the keyboard it leaves the focus on an alert.
    await p.setViewportSize({ width: 1920, height: 960 })
    await p.waitForTimeout(400)
    check(!(await p.$('.desk-more')), locale + ': "More" shows where every alert fits')
    await p.setViewportSize({ width: 1101, height: 540 })
    await p.click('.tabs [data-g=edit]')
    await p.click('.tabs [data-g=subs]')
    // (The side is made shorter than any window makes it, so that some alerts are out of view.)
    await p.evaluate(() => { document.querySelector('.desk-alerts').style.maxHeight = '60px' })
    await p.waitForSelector('.desk-more')
    await p.focus('.desk-more')
    await p.keyboard.press('Enter')
    await p.waitForTimeout(400)
    check(await p.evaluate(() => !!document.activeElement?.closest('.desk-alerts > :not(.desk-more)')), locale + ': the focus is lost after "More"')
    await p.evaluate(() => { document.querySelector('.desk-alerts').style.maxHeight = '' })
    await p.waitForTimeout(400)
    check(!(await p.$('.desk-more')), locale + ': "More" stays though every alert fits again')
    check(!p.errors.length, locale + ' all: page errors: ' + p.errors.join(' | '))
    await ctx.close()
  }
}

async function open(b, viewport, video, extra = {}, soundFails = true) {
  const ctx = await b.newContext({ viewport, locale: 'he-IL', colorScheme: 'dark', ...extra })
  let runs = 0
  await ctx.route(/huggingface\.co|\.hf\.co/, (r) => r.abort())
  if (soundFails) await ctx.route(/audio\.worker[^/]*\.js/, (r) => r.fulfill({ contentType: 'text/javascript', body: "self.onmessage = (e) => self.postMessage({ type: 'error', id: e.data.id, code: 'failed', message: 'forced failure' })" }))
  await ctx.route(/\/__run$/, (r) => r.fulfill({ contentType: 'text/plain', body: String(++runs) }))
  await ctx.route(/subs\.worker[^/]*\.js/, (r) => r.fulfill({ contentType: 'text/javascript', body: `const W = [${JSON.stringify(W1)}, ${JSON.stringify(W2)}]
self.onmessage = async () => { const n = Number(await (await fetch('/__run')).text()); self.postMessage({ type: 'audio' }); setTimeout(() => self.postMessage({ type: 'done', device: 'wasm', words: W[n === 1 ? 0 : 1], ms: { load: 1, recognize: 1, first: 1, decode: 1, after: 1, tokens: 1 } }), 500) }` }))
  const p = await ctx.newPage()
  p.setDefaultTimeout(60000)
  p.errors = []
  p.on('pageerror', (e) => p.errors.push(e.message))
  await p.goto(url + (url.includes('?') ? '&' : '?') + 'subsmodel=base')
  await p.waitForTimeout(800)
  await F.startBlur(p, video)
  await F.waitDetected(p, 600000)
  return { ctx, p }
}

/** The saved project is marked as detected in every lighter way (the three notices), and opened again. */
async function lighter(p) {
  await p.waitForTimeout(2500)
  await p.click('.editor .top-row button >> nth=0')
  await p.waitForSelector('.project')
  await p.evaluate(async () => {
    const name = (await indexedDB.databases()).map((d) => d.name).find((n) => /projects/.test(n))
    const db = await new Promise((res, rej) => { const r = indexedDB.open(name); r.onsuccess = () => res(r.result); r.onerror = () => rej(r.error) })
    await new Promise((res, rej) => {
      const t = db.transaction('state', 'readwrite')
      const c = t.objectStore('state').openCursor()
      c.onsuccess = () => { const cur = c.result; if (!cur) return; cur.update({ ...cur.value, analysis: { ...cur.value.analysis, reduced: true, fast: true, selfie: true } }); cur.continue() }
      t.oncomplete = res; t.onerror = () => rej(t.error)
    })
    db.close()
  })
  await p.reload()
  await p.waitForSelector('.project')
  await p.click('.project-open')
  await p.waitForSelector('.editor .tabs')
  await p.waitForTimeout(1200)
}

/** Subtitles are made, both of the first words bleeped, made again without the first, and the kept word edited out: all three alert cards. */
async function alerts(p, cards = CARDS, edit = true) {
  await F.openTab(p, 'subs')
  await p.click('.subs-create')
  await p.waitForSelector('.tl-cue')
  await F.openTool(p, 'list')
  await p.click('.panel-body .cue-list .line-row >> nth=0')
  for (const i of [0, 1]) {
    await p.click(`.clip.open .word >> nth=${i}`)
    await p.click('.act-beep')
    await p.waitForTimeout(300)
  }
  await F.openTool(p, 'make')
  await p.click('.panel-body .subs-delete')
  await p.click('.subs-create')
  await p.waitForSelector('.lost-bleeps')
  await F.openTool(p, 'list')
  if (!edit) return
  await p.click('.panel-body .cue-list .line-row >> nth=0')
  await p.fill('.clip.open .line-input', 'ברכה אחרת')
  for (const c of cards) await p.waitForSelector(c)
}

// What of each alert is on screen as things are (nothing is scrolled first): its title and its buttons, and what is left for the panel.
const measure = (p, which = CARDS) => p.evaluate((cards) => {
  const seen = (e) => {
    const r = e.getBoundingClientRect()
    let top = Math.max(r.top, 0), bottom = Math.min(r.bottom, innerHeight)
    for (let a = e.parentElement; a; a = a.parentElement) if (/auto|hidden|scroll|clip/.test(getComputedStyle(a).overflowY)) { const q = a.getBoundingClientRect(); top = Math.max(top, q.top); bottom = Math.min(bottom, q.bottom) }
    return Math.max(0, Math.round(bottom - top))
  }
  const side = document.querySelector('.editor > .side')
  const main = [...side.querySelectorAll(':scope > .panel, :scope > .cue-side')].find((e) => e.getClientRects().length)
  const res = { side: side.clientHeight, sideScroll: side.scrollTop, main: main ? Math.round(main.getBoundingClientRect().height) : null, cards: {}, cut: [], scroll: document.documentElement.scrollHeight - innerHeight }
  for (const c of cards) {
    const e = document.querySelector('.editor > .side ' + c)
    if (!e) continue
    const low = e.classList.contains('dn-card')
    // (The full card's words and buttons; a low row's title and buttons.)
    const parts = [...e.querySelectorAll(low ? '.dn-title, :scope > button.btn, :scope > .dn-close' : 'p, button')]
    for (const x of parts) {
      const h = Math.round(x.getBoundingClientRect().height)
      if (seen(x) < h - 1 || x.scrollWidth > x.clientWidth + 1 && getComputedStyle(x).overflowX !== 'visible') res.cut.push(`${c} "${x.textContent.slice(0, 20)}" ${seen(x)}/${h}`)
    }
    res.cards[c.slice(1)] = [seen(e), Math.round(e.getBoundingClientRect().height)]
  }
  res.low = !!document.querySelector('.desk-alerts.low')
  // Pinned at the top of the side: the alerts start where the side does, and the panel or the properties are under them.
  const box = side.querySelector(':scope > .desk-alerts')?.getBoundingClientRect()
  res.top = box ? Math.round(box.top - side.getBoundingClientRect().top) : null
  res.under = box && main ? Math.round(main.getBoundingClientRect().top - box.bottom) : null
  res.notices = [...document.querySelectorAll('.player > .dn-card')].map((e) => [seen(e), Math.round(e.getBoundingClientRect().height)])
  return res
}, which)

/** Whether the element is whole on screen, inside everything that clips it, and has the focus. */
const typedInView = (p) => p.evaluate(() => {
  const el = document.activeElement
  if (!el?.matches('textarea, input')) return { focus: el?.tagName ?? null }
  const r = el.getBoundingClientRect()
  let top = Math.max(r.top, 0), bottom = Math.min(r.bottom, innerHeight)
  for (let a = el.parentElement; a; a = a.parentElement) if (/auto|hidden|scroll|clip/.test(getComputedStyle(a).overflowY)) { const q = a.getBoundingClientRect(); top = Math.max(top, q.top); bottom = Math.min(bottom, q.bottom) }
  return { focus: el.className, seen: Math.round(bottom - top), full: Math.round(r.height) }
})

/** The mouse wheel over the panel and the side, to their ends: as a person would before the next alert comes. */
async function scrollAll(p) {
  await p.evaluate(() => { for (const e of document.querySelectorAll('.editor > .side, .editor > .side *')) if (e.scrollHeight > e.clientHeight + 1 && /auto|scroll/.test(getComputedStyle(e).overflowY)) e.scrollTop = e.scrollHeight })
  await p.waitForTimeout(150)
}

/** Every alert's title and buttons on screen, and room for the panel or the properties. */
function judge(tag, m, cards) {
  check(cards.every((c) => m.cards[c.slice(1)]), tag + ': not every alert is there ' + Object.keys(m.cards))
  check(!m.cut.length, tag + ': cut or off screen: ' + m.cut.join(', '))
  for (const [c, [v, f]] of Object.entries(m.cards)) check(f >= 20 && v >= f - 1, tag + `: ${c} shows ${v} of ${f} px`)
  check((m.main ?? (/ closed (nothing|face|sound)$/.test(tag) ? 100 : 0)) >= 98, tag + `: only ${m.main} px are left for the panel or the properties`)
  check(m.top !== null && Math.abs(m.top) <= 1, tag + `: the alerts start ${m.top} px from the top of the side`)
  check(m.under === null || m.under >= 0, tag + `: the panel or the properties are above the alerts (${m.under})`)
  check(m.scroll <= 0 && !m.sideScroll, tag + ': the page or the side scrolls')
}

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const square = `${out}/square.mp4`
  execFileSync('ffmpeg', ['-v', 'error', '-y', '-i', wide, '-t', '6', '-vf', 'crop=ih:ih', '-c:v', 'libx264', '-pix_fmt', 'yuv420p', '-c:a', 'aac', square])
  const b = await chromium.launch()
  try {
    for (const [shape, video] of part === '2' || part === '3' ? [] : [['portrait', tall], ['landscape', wide], ['square', square]]) {
      const { ctx, p } = await open(b, { width: 1366, height: 768 }, video)
      await lighter(p)
      // A sound effect at the playhead, to be selected like a face or a subtitle.
      await F.openTab(p, 'sound')
      await F.openTool(p, 'sfx')
      await p.click('.sound .name >> nth=0')
      await p.waitForSelector('.tl-sound')
      await alerts(p)
      // (A square video has the wide video's layout: its smallest window and the usual one.)
      for (const [w, h] of shape === 'square' ? [SIZES[0]] : SIZES) {
        await p.setViewportSize({ width: w, height: h })
        await p.waitForTimeout(400)
        for (const open of [true, false]) {
          // (A face or a sound selected takes the bar's room as a subtitle does: measured in the smallest window.)
          for (const sel of w === 1101 ? ['nothing', 'subtitle', 'face', 'sound'] : ['nothing', 'subtitle']) {
            await p.click('.tabs [data-g=edit]')
            await p.click('.tabs [data-g=subs]')
            await p.waitForTimeout(150)
            if (await p.$('.ctx-bar')) await p.keyboard.press('Escape')
            if (!open) await p.click('.panel-close')
            if (sel === 'subtitle') await p.locator('.tl-cue').first().click()
            if (sel === 'face') {
              const face = p.locator('.tl-face').first()
              if (!(await face.count())) continue
              await face.click()
            }
            if (sel === 'sound') await p.locator('.tl-sound').first().click()
            await p.waitForTimeout(350)
            await scrollAll(p)
            const m = await measure(p)
            const tag = `${shape} ${w}x${h} ${open ? 'open' : 'closed'} ${sel}`
            console.log(tag, JSON.stringify(m))
            judge(tag, m, CARDS)
            check(m.notices.length && m.notices.every(([v, f]) => v >= f - 1), tag + ': a detection notice is cut ' + JSON.stringify(m.notices))
            // "Go to the subtitle" leaves the line's text box in view.
            if (sel === 'nothing' && open) {
              await p.click('.editor > .side .mask-warn-go')
              await p.waitForTimeout(700)
              const box = await p.evaluate(() => {
                const el = document.querySelector('.side .clip.open .line-input, .side .cue-side .cue-prop-text')
                if (!el) return null
                el.focus({ preventScroll: true })
                return true
              })
              const t = box ? await typedInView(p) : null
              check(t && t.seen >= t.full - 1, tag + ': after "go to the subtitle" its text box shows ' + JSON.stringify(t))
              await p.evaluate(() => document.activeElement.blur())
              await p.keyboard.press('Escape')
            }
            // The selected subtitle's properties are at the side (or its line is open in the text column), never under the bar.
            if (sel === 'subtitle') check(await p.evaluate(() => !document.querySelector('.player .cue-props') && !!document.querySelector('.side .cue-side, .side .clip.open')), tag + ': the subtitle is not opened at the side')
            if (!open && sel === 'subtitle' && w <= 1366) await p.screenshot({ path: `${out}/${shape}-${w}x${h}-closed-cue.png` })
          }
        }
      }
      check(!p.errors.length, shape + ': page errors: ' + p.errors.join(' | '))
      await ctx.close()
    }

    if (part !== '1' && part !== '3') {
    // An alert that arrives while the panel is scrolled to its end (a wheel turned, a line being typed): it is on screen at once,
    // and so is the field being typed in, which keeps the focus.
    for (const [shape, video, w, h] of [['portrait', tall, 1101, 540], ['portrait', tall, 1366, 650], ['landscape', wide, 1366, 650]]) {
      const tag = `${shape} ${w}x${h} arriving`
      const { ctx, p } = await open(b, { width: 1366, height: 768 }, video, {}, false)
      // The sound step fails only once the test says so.
      let fail = false
      await ctx.route(/\/__fail$/, (r) => r.fulfill({ contentType: 'text/plain', body: fail ? '1' : '0' }))
      await ctx.route(/audio\.worker[^/]*\.js/, (r) => r.fulfill({ contentType: 'text/javascript', body: "self.onmessage = async (e) => { while ((await (await fetch('/__fail')).text()) !== '1') await new Promise((r) => setTimeout(r, 200)); self.postMessage({ type: 'error', id: e.data.id, code: 'failed', message: 'forced failure' }) }" }))
      await lighter(p)
      await alerts(p, ['.lost-bleeps'], false)
      await p.setViewportSize({ width: w, height: h })
      await p.waitForTimeout(500)
      const one = await measure(p)
      console.log(tag, 'one alert', JSON.stringify(one))
      judge(tag + ' one alert', one, ['.lost-bleeps'])
      // Step A: the line's text is changed, so the bleeped word may show.
      await F.openTool(p, 'list')
      if (!(await p.$('.clip.open .line-input'))) await p.click('.panel-body .cue-list .line-row >> nth=0')
      await scrollAll(p)
      await p.focus('.clip.open .line-input')
      await p.keyboard.press('Control+A')
      await p.keyboard.type('ברכה אחרת', { delay: 30 })
      await p.waitForSelector('.editor > .side .mask-warn')
      await p.waitForTimeout(600)
      const a = await measure(p), typed = await typedInView(p)
      console.log(tag, 'A', JSON.stringify(a), JSON.stringify(typed))
      judge(tag + ' A', a, ['.lost-bleeps', '.mask-warn'])
      check(typed.seen >= typed.full - 1, tag + ' A: the typed field: ' + JSON.stringify(typed))
      // Step B: another group open and scrolled, and the sound processing fails.
      await p.evaluate(() => document.activeElement.blur())
      await F.openTab(p, 'sound')
      await p.waitForTimeout(300)
      await scrollAll(p)
      fail = true
      await p.waitForSelector('.editor > .side .sound-error')
      await p.waitForTimeout(600)
      const m = await measure(p)
      console.log(tag, 'B', JSON.stringify(m))
      judge(tag + ' B', m, CARDS)
      check(await p.isDisabled('.export-bar .btn.primary'), tag + ' B: Export is not held')
      // A row pressed opens its whole text, and the titles stay.
      if (await p.$('.desk-alerts.low')) {
        await p.click('.desk-alerts .sound-error .dn-body')
        check(await p.isVisible('.desk-alerts .sound-error .sound-drop'), tag + ': a pressed row does not open')
        await p.screenshot({ path: `${out}/${shape}-${w}x${h}-open-row.png` })
      }
      check(!p.errors.length, tag + ': page errors: ' + p.errors.join(' | '))
      await ctx.close()
    }

    // "Go to the subtitle" with one alert and with two, also pressed twice: the line's text box is in view.
    for (const [shape, video] of [['portrait', tall], ['landscape', wide]]) {
      for (const lost of [false, true]) {
        const { ctx, p } = await open(b, { width: 1366, height: 768 }, video, {}, false)
        if (lost) await alerts(p, ['.mask-warn', '.lost-bleeps'])
        else {
          await F.openTab(p, 'subs')
          await p.click('.subs-create')
          await p.waitForSelector('.tl-cue')
          await F.openTool(p, 'list')
          await p.click('.panel-body .cue-list .line-row >> nth=0')
          await p.click('.clip.open .word >> nth=0')
          await p.click('.act-beep')
          await p.fill('.clip.open .line-input', 'ברכה אחרת')
          await p.waitForSelector('.editor > .side .mask-warn')
        }
        for (const [w, h] of [[1101, 540], [1366, 650]]) {
          const tag = `${shape} ${w}x${h} go with ${lost ? 2 : 1}`
          await p.setViewportSize({ width: w, height: h })
          for (const press of [1, 2]) {
            await F.openTab(p, 'edit')
            await p.click('.editor > .side .mask-warn-go')
            if (press === 2) await p.click('.editor > .side .mask-warn-go')
            await p.waitForTimeout(700)
            const m = await measure(p)
            judge(tag, m, lost ? ['.mask-warn', '.lost-bleeps'] : ['.mask-warn'])
            const box = await p.evaluate(() => { const el = document.querySelector('.side .clip.open .line-input, .side .cue-side .cue-prop-text'); el?.focus({ preventScroll: true }); return !!el })
            const t = box ? await typedInView(p) : null
            console.log(tag, 'press', press, JSON.stringify(m), JSON.stringify(t))
            check(t && t.seen >= t.full - 1, `${tag}, press ${press}: the line's text box shows ${JSON.stringify(t)}`)
            await p.evaluate(() => document.activeElement.blur())
          }
        }
        check(!p.errors.length, shape + ' go: page errors: ' + p.errors.join(' | '))
        await ctx.close()
      }
    }

    // The export sheet's "Bleep settings" with a subtitle selected, where the tools are in tabs.
    for (const [name, viewport, extra] of [['computer', { width: 1366, height: 768 }, {}], ['tablet', { width: 900, height: 700 }, { hasTouch: true }]]) {
      const { ctx, p } = await open(b, viewport, wide, extra, false)
      await alerts(p, ['.mask-warn', '.lost-bleeps'])
      for (const open of [true, false]) {
        await p.click('.tabs [data-g=edit]')
        await p.click('.tabs [data-g=subs]')
        if (!open) await p.click('.panel-close')
        await p.locator('.tl-cue').first().click()
        await p.waitForTimeout(400)
        await p.click('.export-bar .btn.primary')
        await p.click('.export-bleeps-open')
        await p.waitForTimeout(500)
        const shown = await p.evaluate(() => [...document.querySelectorAll('.side .panel')].some((e) => e.getClientRects().length) && !document.querySelector('.cue-side'))
        check(shown, `${name} ${open ? 'open' : 'closed'} panel: "Bleep settings" does not show the settings with a subtitle selected`)
      }
      // The text being typed with the panel closed keeps the focus over the computer layout's threshold and back.
      if (name === 'computer') {
        await p.keyboard.press('Escape')
        await p.click('.tabs [data-g=subs]')
        await p.click('.panel-close')
        await p.locator('.tl-cue').first().click()
        await p.focus('.cue-side .cue-prop-text')
        for (const [w, h] of [[1100, 700], [1366, 768]]) {
          await p.setViewportSize({ width: w, height: h })
          await p.waitForTimeout(600)
          check(await p.evaluate(() => document.activeElement?.classList.contains('cue-prop-text')), `closed panel: the subtitle's text loses the focus on a resize to ${w}x${h}`)
        }
      }
      check(!p.errors.length, name + ': page errors: ' + p.errors.join(' | '))
      await ctx.close()
    }
    }
    if (part !== '1' && part !== '2') await tasks(b, wide, tall, square, out)
  } catch (e) {
    // What was collected before the run broke is printed too.
    failures.push(e.message)
  } finally {
    await b.close()
  }
  if (failures.length) { console.error('FAIL\n' + failures.join('\n')); process.exit(1) }
  console.log('PASS')
})().catch((e) => {
  console.error('FAIL', e.message)
  process.exit(1)
})
