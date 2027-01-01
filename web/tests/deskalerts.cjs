// The computer layout's privacy alerts: a bleeped word that may show, bleeped words lost, a failed sound step and the three
// detection notices at once stay in view at every window size, for tall, wide and square videos, with the panel open and closed,
// with and without a selected subtitle, face or sound. And the export sheet's "Bleep settings" link shows the settings when a
// subtitle is selected (tabs on a computer, and a tablet). The speech and audio workers are stubs.
// Run: node tests/deskalerts.cjs <url> <landscape video with faces> <portrait video> <out dir>
const { chromium } = require('playwright')
const fs = require('fs')
const F = require('./flow.cjs')
const { execFileSync } = require('child_process')
const [, , url, wide, tall, out] = process.argv
const SIZES = [[1101, 540], [1280, 600], [1280, 720], [1366, 650], [1366, 768], [1920, 960]]
const CARDS = ['.mask-warn', '.lost-bleeps', '.sound-error']
const W1 = [{ text: 'שלום', start: 1, end: 1.5 }, { text: 'עולם', start: 1.6, end: 2.1 }]
const W2 = [{ text: 'עולם', start: 1.6, end: 2.1 }, { text: 'טוב', start: 3.4, end: 3.9 }]
const failures = []
const check = (ok, m) => { if (!ok) failures.push(m) }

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
async function alerts(p, cards = CARDS) {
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
  await p.click('.panel-body .cue-list .line-row >> nth=0')
  await p.fill('.clip.open .line-input', 'ברכה אחרת')
  for (const c of cards) await p.waitForSelector(c)
}

// What of each card is on screen: with the side at its top, and with the side scrolled to the card.
const measure = (p) => p.evaluate((cards) => {
  const side = document.querySelector('.editor > .side')
  const seen = (e) => {
    const r = e.getBoundingClientRect()
    let top = Math.max(r.top, 0), bottom = Math.min(r.bottom, innerHeight)
    for (let a = e.parentElement; a; a = a.parentElement) if (/auto|hidden|scroll|clip/.test(getComputedStyle(a).overflowY)) { const q = a.getBoundingClientRect(); top = Math.max(top, q.top); bottom = Math.min(bottom, q.bottom) }
    return Math.max(0, Math.round(bottom - top))
  }
  side.scrollTop = 0
  const all = cards.map((c) => document.querySelector(c)).filter(Boolean)
  const first = all.sort((a, b) => a.getBoundingClientRect().top - b.getBoundingClientRect().top)[0]
  const res = {
    side: side.clientHeight,
    // Nothing of the side is above the first card.
    above: first ? [...side.querySelectorAll('.cue-side, :scope > .panel')].filter((e) => e.getClientRects().length && e.getBoundingClientRect().top < first.getBoundingClientRect().top - 1).length : 0,
    first: first ? [seen(first), Math.round(first.getBoundingClientRect().height)] : null,
    cards: {},
    // A card squeezed to scroll inside itself, its buttons out of sight.
    squeezed: all.filter((e) => e.scrollHeight > e.clientHeight + 1).map((e) => e.className),
    notices: [...document.querySelectorAll('.player > .detect-reduced, .player > .detect-fast, .player > .detect-selfie, .player > .dn-card')].filter((e) => e.getClientRects().length).map((e) => [seen(e), Math.round(e.getBoundingClientRect().height)]),
    scroll: document.documentElement.scrollHeight - innerHeight,
  }
  for (const c of cards) {
    const e = document.querySelector(c)
    if (!e) continue
    side.scrollTop = 0
    const now = seen(e)
    side.scrollTop = e.getBoundingClientRect().top - side.getBoundingClientRect().top
    res.cards[c.slice(1)] = [now, seen(e), Math.round(e.getBoundingClientRect().height)]
  }
  side.scrollTop = 0
  return res
}, CARDS)

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const square = `${out}/square.mp4`
  execFileSync('ffmpeg', ['-v', 'error', '-y', '-i', wide, '-t', '6', '-vf', 'crop=ih:ih', '-c:v', 'libx264', '-pix_fmt', 'yuv420p', '-c:a', 'aac', square])
  const b = await chromium.launch()
  try {
    for (const [shape, video] of [['portrait', tall], ['landscape', wide], ['square', square]]) {
      const { ctx, p } = await open(b, { width: 1366, height: 768 }, video)
      await lighter(p)
      // A sound effect at the playhead, to be selected like a face or a subtitle.
      await F.openTab(p, 'sound')
      await F.openTool(p, 'sfx')
      await p.click('.sound .name >> nth=0')
      await p.waitForSelector('.tl-sfx')
      await alerts(p)
      // (A square video has the wide video's layout: its smallest window and the usual one.)
      for (const [w, h] of shape === 'square' ? [SIZES[0], SIZES[3]] : SIZES) {
        await p.setViewportSize({ width: w, height: h })
        await p.waitForTimeout(400)
        for (const open of [true, false]) {
          for (const sel of ['nothing', 'subtitle', 'face', 'sound']) {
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
            if (sel === 'sound') await p.locator('.tl-sfx').first().click()
            await p.waitForTimeout(350)
            const m = await measure(p)
            const tag = `${shape} ${w}x${h} ${open ? 'open' : 'closed'} ${sel}`
            console.log(tag, JSON.stringify(m))
            check(Object.keys(m.cards).length === 3, tag + ': not all three alert cards are on the page')
            check(!m.squeezed.length, tag + ': an alert is cut inside itself: ' + m.squeezed)
            check(!m.above, tag + ': something of the side is above the alerts')
            check(m.side >= 60, tag + `: the side is ${m.side} px high`)
            check(m.first && m.first[0] >= Math.min(m.first[1], m.side) - 2, tag + `: the first alert shows ${m.first?.[0]} of ${m.first?.[1]} px`)
            for (const [c, [, reached, full]] of Object.entries(m.cards)) check(reached >= Math.min(full, m.side) - 2, tag + `: ${c} can be scrolled to show only ${reached} of ${full} px`)
            check(m.notices.length && m.notices.every(([v, f]) => v >= f - 1), tag + ': a detection notice is cut ' + JSON.stringify(m.notices))
            check(m.scroll <= 0, tag + ': the page scrolls')
            // The selected subtitle's properties are at the side (or its line is open in the text column), never under the bar.
            if (sel === 'subtitle') check(await p.evaluate(() => !document.querySelector('.player .cue-props') && !!document.querySelector('.side .cue-side, .side .clip.open')), tag + ': the subtitle is not opened at the side')
            if (!open && sel === 'subtitle' && w <= 1366) await p.screenshot({ path: `${out}/${shape}-${w}x${h}-closed-cue.png` })
          }
        }
      }
      check(!p.errors.length, shape + ': page errors: ' + p.errors.join(' | '))
      await ctx.close()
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
  } finally {
    await b.close()
  }
  if (failures.length) { console.error('FAIL\n' + failures.join('\n')); process.exit(1) }
  console.log('PASS')
})().catch((e) => {
  console.error('FAIL', e.message)
  process.exit(1)
})
