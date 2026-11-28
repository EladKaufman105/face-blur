// The phone editor's tool sheet DEMO (a flag, off by default: ?sheet=1; lib/sheet.ts): the stage (top bar, video, transport, timeline) is
// pinned and the sheet under it has three snaps. At 390x844, 360x740 and 360x640, in Hebrew and English:
//  - the flag is off by default (the editor is as before);
//  - peek, half and full: the sheet's height is the snap's, the timeline's bottom is above the sheet's top, the video keeps max(140, 20% of H),
//    the page does not scroll, nothing is cut at the sides; the half is the one the table says, and a short screen (under 600) has none;
//  - a drag (after 8 px) and the Bigger / Smaller buttons move between the snaps; a tap on a group at peek opens half, the open group again goes back to
//    peek, Done is peek; the groups follow the reading direction and the timeline stays left to right;
//  - a subtitle's text field with the focus (the keyboard up): the sheet full, the groups and the transport gone, the timeline mini, the video keeps 72;
//  - an alert (a failed voice change) takes its own row between the timeline and the sheet, and the video still keeps its minimum.
// No faces anywhere: a clip with none (the demo flag puts blurs on it).
// Run: node tests/sheetdemo.cjs <url> <video> <out dir>
const { chromium } = require('playwright')
require('./langpatch.cjs')
const fs = require('fs')
const [, , pageUrl, video, out] = process.argv
const q = (extra) => pageUrl + (pageUrl.includes('?') ? '&' : '?') + 'detect=yunet:0,side:320,rate:2' + extra
const fail = (m) => { throw new Error(m) }
const SRT = '1\n00:00:00,500 --> 00:00:02,500\nשלום לכולם ברוכים הבאים\n\n2\n00:00:02,600 --> 00:00:05,000\nזה סרטון לדוגמה\n\n3\n00:00:05,100 --> 00:00:08,000\nעם כתוביות בעברית\n'
const E = 2.5

async function open(b, vp, locale, extra, audioFail = false) {
  const ctx = await b.newContext({ viewport: vp, locale, hasTouch: true, isMobile: true, deviceScaleFactor: 2 })
  await ctx.route(/huggingface\.co|\.hf\.co/, (r) => r.abort())
  if (audioFail) await ctx.route(/audio\.worker[^/]*\.js/, (r) => r.fulfill({ contentType: 'text/javascript', body: "self.onmessage = (e) => self.postMessage({ type: 'error', id: e.data.id, code: 'failed', message: 'forced failure' })" }))
  const p = await ctx.newPage()
  await p.goto(q(extra))
  await p.waitForTimeout(800)
  await p.setInputFiles('.hero input[type=file]', video)
  await p.waitForSelector('.ready')
  await p.click('.blur-faces')
  await p.waitForSelector('.editor .tabs, .mark-by-hand', { timeout: 120000 })
  if (await p.$('.mark-by-hand')) await p.click('.mark-by-hand')
  await p.waitForSelector('.editor .tabs', { timeout: 30000 })
  await p.waitForTimeout(800)
  return p
}
const measure = (p) => p.evaluate(() => {
  const r = (s) => { const e = document.querySelector(s); if (!e) return null; const b = e.getBoundingClientRect(); return { top: b.top, bottom: b.bottom, h: b.height, left: b.left, right: b.right } }
  const ed = document.querySelector('.editor')
  return { vh: innerHeight, vw: innerWidth, editorH: ed.clientHeight, cls: ed.className, video: r('.player > .screen'), transport: r('.player > .transport'), tl: r('.player > .tl'), alert: r('.alert-strip'), sheet: r('.editor > .side'), groups: r('.ts-groups .tabs'), handle: r('.ts-handle'), scrollW: document.documentElement.scrollWidth, scrollH: document.documentElement.scrollHeight, clientH: document.documentElement.clientHeight }
})
const settle = (p) => p.waitForTimeout(600)
const snapOf = (m) => (m.cls.match(/ts-(peek|half|full)/) || [])[1]

function check(label, m, snap, { alert = false } = {}) {
  const H = m.editorH
  if (snapOf(m) !== snap) fail(`${label}: the sheet is ${snapOf(m)}, not ${snap}`)
  const vmin = Math.max(140, 0.2 * H)
  const alertH = alert ? m.alert.h : 0
  const items = alert ? 6 : 5
  const fixed = 56 + 44 + 4 * (items - 1) + alertH
  const half = Math.min(Math.min(380, Math.max(260, 0.42 * H)), H - fixed - vmin - 98)
  const full = H - fixed - vmin - 48 - 6
  const want = snap === 'peek' ? 82 : snap === 'half' ? half : full
  if (Math.abs(m.sheet.h - want) > E) fail(`${label}: the sheet is ${m.sheet.h} px, expected ${want.toFixed(1)}`)
  const wantTl = snap === 'peek' ? 190 : snap === 'half' ? 98 : 48
  if (Math.abs(m.tl.h - wantTl) > E) fail(`${label}: the timeline is ${m.tl.h} px, expected ${wantTl}`)
  if (m.tl.bottom > m.sheet.top + 0.5) fail(`${label}: the timeline reaches the sheet (${m.tl.bottom} > ${m.sheet.top})`)
  if (m.alert && (m.alert.top < m.tl.bottom - 0.5 || m.alert.bottom > m.sheet.top + 0.5)) fail(`${label}: the alert strip is not between the timeline and the sheet`)
  if (m.transport.bottom > m.tl.top + 0.5 || m.video.bottom > m.transport.top + 0.5) fail(`${label}: the stage overlaps itself`)
  if (m.video.h < vmin - 1) fail(`${label}: the video is ${m.video.h} px, under its minimum ${vmin}`)
  if (m.scrollW > m.vw || m.scrollH > m.clientH + 0.5) fail(`${label}: the page scrolls (${m.scrollW}x${m.scrollH} in ${m.vw}x${m.clientH})`)
  if (m.sheet.bottom > m.vh + 0.5) fail(`${label}: the sheet is off the screen`)
  console.log(label, JSON.stringify({ sheet: Math.round(m.sheet.h), tl: Math.round(m.tl.h), video: Math.round(m.video.h), alert: Math.round(alertH) }))
}

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  fs.writeFileSync(`${out}/in.srt`, SRT)
  const b = await chromium.launch()
  try {
    // Off by default: the same editor as before.
    {
      const p = await open(b, { width: 390, height: 844 }, 'he-IL', '&nosheet=1')
      if (await p.$('.tsheet, .ts-handle')) fail('the sheet shows without the flag')
      await p.context().close()
    }
    for (const vp of [{ width: 390, height: 844 }, { width: 360, height: 740 }, { width: 360, height: 640 }]) for (const locale of ['he-IL', 'en-US']) {
      const he = locale === 'he-IL'
      const tag = `${vp.width}x${vp.height} ${he ? 'he' : 'en'}`
      const p = await open(b, vp, locale, '&sheet=1&demo=1')
      if (!(await p.$('.tsheet'))) fail(tag + ': the flag does not turn the sheet on')
      // Peek by Done (the editor opened from "mark by hand" starts with a tool open).
      await p.click('.panel-done'); await settle(p)
      let m = await measure(p)
      const short = m.editorH < 600
      check(`${tag} peek`, m, 'peek')
      // The groups follow the reading direction (the first on the right in Hebrew), the timeline is left to right.
      const xs = await p.$$eval('.ts-groups .tabs button', (e) => e.map((x) => x.getBoundingClientRect().left))
      if (he !== (xs[0] > xs[xs.length - 1])) fail(`${tag}: the groups do not follow the reading direction`)
      if ((await p.$eval('.player > .tl', (e) => e.getAttribute('dir'))) !== 'ltr') fail(tag + ': the timeline is not left to right')
      // A tap on a group at peek: half (or full on a short screen); the open group again: peek.
      await p.click('.tabs button[data-g=faces]'); await settle(p)
      m = await measure(p); check(`${tag} faces`, m, short ? 'full' : 'half')
      await p.click('.tabs button[data-g=faces]'); await settle(p)
      check(`${tag} faces again`, await measure(p), 'peek')
      // A drag from the handle: up goes to full, and the Smaller button comes back.
      const h = await p.$eval('.ts-handle', (e) => { const r = e.getBoundingClientRect(); return [r.left + r.width / 2 - 60, r.top + 11] })
      await p.mouse.move(h[0], h[1]); await p.mouse.down()
      await p.mouse.move(h[0], h[1] - 6, { steps: 2 })
      m = await measure(p); if (m.cls.includes('ts-drag')) fail(tag + ': a 6 px move already drags the sheet')
      for (let i = 1; i <= 16; i++) { await p.mouse.move(h[0], h[1] - 6 - i * 40); await p.waitForTimeout(20) }
      await p.mouse.up(); await settle(p)
      check(`${tag} dragged up`, await measure(p), 'full')
      await p.click('.ts-smaller'); await settle(p)
      check(`${tag} smaller`, await measure(p), short ? 'peek' : 'half')
      await p.click('.ts-bigger'); await settle(p)
      check(`${tag} bigger`, await measure(p), 'full')
      // Up and down chevrons are not mirrored: the sheet gets bigger when the handle is dragged up in both languages (above) and the Bigger button's icon points up.
      await p.click('.panel-done'); await settle(p)
      check(`${tag} done`, await measure(p), 'peek')
      // The keyboard: a subtitle's text field in the sheet (the viewport shrinks as Android's resizes-content does).
      await p.click('.tabs button[data-g=subs]'); await settle(p)
      await p.setInputFiles('.srt-import input', `${out}/in.srt`); await p.waitForTimeout(800)
      const ta = await p.$('.panel-body textarea.cue-text')
      if (!ta) fail(tag + ': no subtitle text field')
      await ta.focus()
      const kb = Math.round(vp.height * 0.36)
      await p.setViewportSize({ width: vp.width, height: vp.height - kb }); await p.waitForTimeout(900)
      m = await measure(p)
      if (!m.cls.includes('ts-kb')) fail(tag + ': the keyboard mode is not on')
      if (m.groups && m.groups.h > 0) fail(tag + ': the groups show with the keyboard up')
      if (m.transport && m.transport.h > 0) fail(tag + ': the transport shows with the keyboard up')
      if (Math.abs(m.tl.h - 48) > E) fail(`${tag}: the timeline is ${m.tl.h} with the keyboard up`)
      if (m.video.h < 72 - 1) fail(`${tag}: the video is ${m.video.h} with the keyboard up`)
      if (m.tl.bottom > m.sheet.top + 0.5 || m.sheet.bottom > m.vh + 0.5) fail(tag + ': the keyboard layout overlaps')
      console.log(tag + ' keyboard', JSON.stringify({ sheet: Math.round(m.sheet.h), video: Math.round(m.video.h) }))
      await p.setViewportSize(vp); await p.evaluate(() => document.activeElement && document.activeElement.blur()); await settle(p)
      if ((await measure(p)).cls.includes('ts-kb')) fail(tag + ': the keyboard mode stays on after the field loses the focus')
      await p.context().close()
    }
    // An alert takes its own row between the timeline and the sheet; the snaps shrink to fit it.
    for (const vp of [{ width: 390, height: 844 }, { width: 360, height: 640 }]) {
      const tag = `${vp.width}x${vp.height} alert`
      const p = await open(b, vp, 'he-IL', '&sheet=1&demo=1', true)
      await p.click('.tabs button[data-g=sound]'); await settle(p)
      await p.click('.panel-head [data-sub=voice]'); await p.waitForTimeout(300)
      await p.click('.panel-body .chip >> nth=1')
      await p.waitForSelector('.alert-strip .sound-error', { timeout: 20000 })
      await settle(p)
      let m = await measure(p)
      const short = m.editorH < 600
      check(tag + ' open', m, short ? 'full' : 'half', { alert: true })
      await p.click('.panel-done'); await settle(p)
      check(tag + ' peek', await measure(p), 'peek', { alert: true })
      await p.context().close()
    }
    console.log('OK')
  } finally {
    await b.close()
  }
})().catch((e) => { console.error('FAIL', e.message); process.exit(1) })
