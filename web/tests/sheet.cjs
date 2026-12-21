// The phone editor's tool sheet (lib/sheet.ts; docs/parity.md has the numbers): the pinned stage (top bar, video, transport, timeline,
// alert strip) and, under it, the sheet with its three snaps. At 390x844, 360x740, 360x640 and 412x915, in Hebrew and English:
//  - the flag: off with ?sheet=0 (the editor as before), on with ?sheet=1; Settings has the switch;
//  - for each group at each snap (peek, half, full): the sheet's height is the snap's, the timeline's bottom is above the sheet's top,
//    the video keeps max(140, 20% of H), the page does not scroll, nothing is cut at the sides; a short screen (under 600) has no half;
//  - the handle: its buttons are at least 44 px, it is a focusable button that names the size, Up / Down / Home / End change the snap;
//  - a drag (after 8 px) from the handle and from the groups row; Bigger / Smaller; a group tap at peek opens half and the open group
//    again goes back to peek; Done is peek; the body never drags; a tap on the mini timeline moves the sheet to half;
//  - the groups follow the reading direction; the timeline and the transport stay left to right; the chevrons are not mirrored;
//  - no animation with reduced motion;
//  - a subtitle's text field with the focus (the keyboard up): the sheet full, the groups, the size buttons and the transport gone, the timeline
//    mini, the video keeps clamp(72, 22% of H, 120), the field in view; the keyboard closing brings the snap back;
//  - the alert strip: one line per alert, between the timeline and the sheet, visible at every snap and with the keyboard up, a tap opens
//    one alert (its buttons), the snaps shrink to fit it and the video still keeps its minimum;
//  - the nested scrolls are gone: no sideways scroller in the sheet's body.
//  - the strip at its cap, at large text (26 and 40 px): no row squashed, the strip scrolls as a whole, its first row whole at scroll 0, privacy first;
//    an alert that comes in at a strip scrolled to its end is brought into view (first or second, whole), and one that only goes away does not move the strip (except to bring back a gate that an arrival pushed out of view);
//    a headline taller than the strip (320x568, 40 px) takes a smaller font so that it is whole.
// Run: node tests/sheet.cjs <url> <video with faces> <out dir> [snaps|alerts|alerts2|alerts3|cap|all]   (the parts are in three shards; `all` runs them in one)
const { chromium } = require('playwright')
const F = require('./flow.cjs')
require('./langpatch.cjs')
const fs = require('fs')
// The subtitles list shows compact rows: a text field is there once a line is open.
// (The row is tapped in the page, with no waiting for it to be clear of the keyboard and the alert strip, as the old text field was focused in the page: these screens leave the sheet a few pixels, and a wait for it would run into the sound watchdog (20 s) of the tests that hold a failure back.)
const openCue = async (p, i = 0) => { if (!(await p.$('.panel-body .clip.open'))) await p.locator(`.panel-body .cue-list .clip >> nth=${i} >> .line-row`).evaluate((e) => e.click()); await p.waitForSelector('.panel-body textarea.cue-text', { timeout: 5000 }) }
const [, , pageUrl, video, out, MODE = 'all'] = process.argv
const SNAPS = MODE === 'all' || MODE === 'snaps'
const ALERTS = MODE === 'all' || MODE === 'alerts'
const ALERTS2 = MODE === 'all' || MODE === 'alerts2'
const ALERTS3 = MODE === 'all' || MODE === 'alerts3'
const CAP = MODE === 'all' || MODE === 'cap'
const WORDS = [['שלום', 0.5, 1.2], ['לכולם', 1.3, 2.4], ['זה', 2.6, 3], ['סרטון', 3.1, 4], ['עם', 5.1, 5.5], ['כתוביות', 5.6, 8]].map(([text, start, end]) => ({ text: ' ' + text, start, end }))
const q = (extra, det = 'yunet:0,side:320,rate:2') => pageUrl + (pageUrl.includes('?') ? '&' : '?') + 'detect=' + det + extra
const fail = (m) => { throw new Error(m) }
const SRT = '1\n00:00:00,500 --> 00:00:02,500\nשלום לכולם ברוכים הבאים\n\n2\n00:00:02,600 --> 00:00:05,000\nזה סרטון לדוגמה\n\n3\n00:00:05,100 --> 00:00:08,000\nעם כתוביות בעברית\n'
const E = 2.5
const GROUPS = ['faces', 'edit', 'picture', 'subs', 'sound']

// The on-screen keyboard: the window shrinks as Android's resizes-content does, but the screen stays upright (a phone with its keyboard up is not "sideways", see src/lib/orient.ts).
async function keyboardUp(p, vp, kb) {
  const c = await p.context().newCDPSession(p)
  await c.send('Emulation.setDeviceMetricsOverride', { width: vp.width, height: vp.height - kb, deviceScaleFactor: 2, mobile: true, screenWidth: vp.width, screenHeight: vp.height, screenOrientation: { type: 'portraitPrimary', angle: 0 } })
}
async function open(b, vp, locale, extra, o = {}) {
  const ctx = await b.newContext({ viewport: vp, locale, hasTouch: true, isMobile: true, deviceScaleFactor: 2, reducedMotion: o.reduced ? 'reduce' : 'no-preference' })
  await ctx.route(/huggingface\.co|\.hf\.co/, (r) => r.abort())
  // (audioDelay: the failure comes that many ms after the step starts: an alert that arrives while others are showing.)
  // (audioGate: the failure comes when the test says so (p.__releaseSound()): an alert that arrives while others are showing.)
  let release
  const gate = new Promise((r) => { release = r })
  if (o.audioFail) {
    const failMsg = "self.postMessage({ type: 'error', id: e.data.id, code: 'failed', message: 'forced failure' })"
    await ctx.route(/audio\.worker[^/]*\.js/, (r) => r.fulfill({ contentType: 'text/javascript', body: 'self.onmessage = (e) => { ' + (o.audioGate ? "fetch('/__sound-fail').then(() => { " + failMsg + ' }, () => { ' + failMsg + ' })' : failMsg) + ' }' }))
    if (o.audioGate) await ctx.route(/__sound-fail/, async (r) => { await gate; await r.fulfill({ contentType: 'text/plain', body: 'go' }) })
  }
  const p = await ctx.newPage()
  p.__releaseSound = release
  await p.goto(q(extra, o.reducedDetect ? 'yunet:0,side:320,rate:2,reduced:1' : undefined))
  await p.waitForTimeout(800)
  await F.startBlur(p, video)
  await p.waitForSelector('.editor .tabs, .mark-by-hand', { timeout: 120000 })
  if (await p.$('.mark-by-hand')) await p.click('.mark-by-hand')
  await p.waitForSelector('.editor .tabs', { timeout: 30000 })
  await p.waitForTimeout(800)
  return p
}
const measure = (p) => p.evaluate(() => {
  const r = (s) => { const e = document.querySelector(s); if (!e) return null; const b = e.getBoundingClientRect(); return { top: b.top, bottom: b.bottom, h: b.height, left: b.left, right: b.right, w: b.width } }
  const ed = document.querySelector('.editor')
  return { vh: innerHeight, vw: innerWidth, editorH: ed.clientHeight, tlFull: Number(ed.dataset.tlFull) || 150, cls: ed.className, video: r('.player > .screen'), transport: r('.player > .transport'), tl: r('.player > .tl'), player: r('.player'), alert: r('.alert-strip'), sheet: r('.editor > .side'), groups: r('.ts-groups .tabs'), handle: r('.ts-handle'), grip: r('.ts-grip'), smaller: r('.ts-smaller'), bigger: r('.ts-bigger'), ctx: r('.player > .ctx-bar'), strip: r('.status-strip'), hint: r('.first-hint'), scrollW: document.documentElement.scrollWidth, scrollH: document.documentElement.scrollHeight, clientH: document.documentElement.clientHeight }
})
const settle = (p) => p.waitForTimeout(600)
const snapOf = (m) => (m.cls.match(/ts-(peek|half|full)/) || [])[1]
const densityOf = (m) => (m.cls.match(/tl-(full|compact|mini)/) || [])[1]

// The numbers of docs/parity.md ("Editor: phone tool sheet"), as lib/sheet.ts: the strip and the video's minimum win; the sheet gives way first
// (down to its peek), then the timeline (the mini one shrinks, down to nothing).
function layoutOf(H, extra) {
  const fixed = 56 + 44 + 16 + extra
  // (The groups row, the peek, comes before the video's minimum.)
  const vmin = Math.min(Math.max(140, 0.2 * H), Math.max(0, H - fixed - 104))
  const room = Math.max(0, H - fixed - vmin)
  const wantFull = room - 48 - 6
  const full = wantFull >= 104 ? Math.round(wantFull) : Math.min(104, room)
  const miniH = wantFull >= 104 ? 48 : Math.max(0, Math.min(48, room - full - 6))
  const peek = Math.min(104, full)
  const half0 = H < 600 ? null : Math.round(Math.min(Math.min(380, Math.max(260, 0.42 * H)), room - 98))
  const half = half0 !== null && half0 > peek + 24 && half0 < full - 24 ? half0 : null
  return { fixed, vmin, peek, half, full, miniH }
}
function kbLayoutOf(H, extra) {
  // What gives way, last to first: the strip, the sheet's 56 (the field), the video's keyboard minimum, the top bar; then the sheet to 120, the mini timeline.
  let left = Math.max(0, H - extra - 12 - 56)
  const video = Math.min(Math.min(120, Math.max(72, 0.22 * H)), left); left -= video
  const top = left >= 56 ? 56 : 0; left -= top // (whole or not at all)
  const more = Math.max(Math.min(left, 64), left - 48); left -= more
  return { vmin: video, sheet: Math.round(56 + more), timeline: Math.min(48, left), top }
}
function check(label, m, snap, { alert = false } = {}) {
  const H = m.editorH
  // (The reduced-detection line is in the strip from the start now, so a strip is there whenever the page has one.)
  const extra = (m.alert ? m.alert.h + 4 : 0) + (m.ctx ? m.ctx.h + 4 : 0) + (m.strip ? m.strip.h + 4 : 0) + (m.hint ? m.hint.h + 4 : 0)
  const L = layoutOf(H, extra)
  // (A half the layout has not room for is the full one, as on a short screen.)
  const want0 = snap === 'half' && L.half === null ? 'full' : snap
  if (snapOf(m) !== want0) fail(`${label}: the sheet is ${snapOf(m)}, not ${snap}`)
  const vmin = L.vmin
  const want = want0 === 'peek' ? L.peek : want0 === 'half' ? L.half : L.full
  if (Math.abs(m.sheet.h - want) > E) fail(`${label}: the sheet is ${m.sheet.h} px, expected ${want.toFixed(1)} ` + JSON.stringify({ H, extra, strip: m.strip && m.strip.h, hint: m.hint && m.hint.h, alert: m.alert && m.alert.h, ctx: m.ctx && m.ctx.h, tl: m.tl.h, video: m.video.h, L }))
  // The timeline's density: the snap's, or the next one down when the video would be under its minimum.
  // (The full and the compact timelines are as tall as their rows need, at most the editor's data-tl-full (lib/sheet.ts timelineFull) and 98: the arithmetic counts the most.)
  const TL = { full: m.tlFull, compact: 98, mini: L.miniH }
  const order = want0 === 'peek' ? ['full', 'compact', 'mini'] : want0 === 'half' ? ['compact', 'mini'] : ['mini']
  const wantD = order.find((d) => H - L.fixed - m.sheet.h - TL[d] >= vmin - 1) || 'mini' // (a pixel of rounding: the half is made to leave the video exactly its minimum)
  if (densityOf(m) !== wantD) fail(`${label}: the timeline is ${densityOf(m)}, expected ${wantD} ` + JSON.stringify({ H, extra, strip: m.strip && m.strip.h, hint: m.hint && m.hint.h, alert: m.alert && m.alert.h, ctx: m.ctx && m.ctx.h, sheet: m.sheet.h, tl: m.tl.h, video: m.video.h, L }))
  if (wantD === 'mini' ? Math.abs(m.tl.h - TL[wantD]) > E : m.tl.h > TL[wantD] + E || m.tl.h < 60) fail(`${label}: the timeline is ${m.tl.h} px, expected ${wantD === 'mini' ? TL[wantD] : '60 to ' + TL[wantD]}`)
  if (m.tl.bottom > m.sheet.top + 0.5) fail(`${label}: the timeline reaches the sheet (${m.tl.bottom} > ${m.sheet.top})`)
  // The strip is whole, between the timeline and the sheet: nothing covers it.
  if (m.alert && (m.alert.top < Math.min(m.tl.bottom, m.player.bottom) - 0.5 || m.alert.bottom > m.sheet.top + 0.5)) fail(`${label}: the alert strip is not between the timeline and the sheet`)
  if (m.alert && m.player.bottom > m.alert.top + 0.5) fail(`${label}: the stage (${m.player.bottom}) runs over the alert strip (${m.alert.top})`)
  if (m.transport.bottom > m.tl.top + 0.5 || m.video.bottom > m.transport.top + 0.5) fail(`${label}: the stage overlaps itself`)
  if (m.video.h < vmin - 1) fail(`${label}: the video is ${m.video.h} px, under its minimum ${vmin}`)
  if (m.scrollW > m.vw || m.scrollH > m.clientH + 0.5) fail(`${label}: the page scrolls (${m.scrollW}x${m.scrollH} in ${m.vw}x${m.clientH})`)
  if (m.sheet.bottom > m.vh + 0.5) fail(`${label}: the sheet is off the screen`)
  if (m.sheet.left < -0.5 || m.sheet.right > m.vw + 0.5) fail(`${label}: the sheet is cut at the sides`)
  if (m.groups.h < 59 || m.groups.bottom > m.sheet.bottom + 0.5 || m.groups.top < m.sheet.top) fail(`${label}: the groups row is not in the sheet`)
  console.log(label, JSON.stringify({ sheet: Math.round(m.sheet.h), tl: Math.round(m.tl.h), video: Math.round(m.video.h), alert: alert ? Math.round(m.alert.h) : 0 }))
}

const wideScrollers = (p) => p.evaluate(() => [...document.querySelectorAll('.editor > .side *')].filter((e) => { const s = getComputedStyle(e); return (s.overflowX === 'auto' || s.overflowX === 'scroll') && e.scrollWidth > e.clientWidth + 1 }).map((e) => e.className))

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  fs.writeFileSync(`${out}/in.srt`, SRT)
  const b = await chromium.launch()
  try {
    // The flag off: the editor as before (no sheet, no handle). On by the address, or by the Settings switch.
    if (SNAPS) {
      const p = await open(b, { width: 390, height: 844 }, 'he-IL', '&sheet=0')
      if (await p.$('.tsheet, .ts-handle')) fail('the sheet shows with the flag off')
      await p.context().close()
      const p2 = await open(b, { width: 390, height: 844 }, 'he-IL', '')
      // (The release build has it off, the beta on: this build's channel says which.)
      const beta = !!(await p2.$('.beta-mini'))
      if (!!(await p2.$('.tsheet')) !== beta) fail('the default is not the channel\'s (beta on, release off)')
      await F.tapMenu(p2, '.settings-open'); await p2.waitForSelector('.sheet-switch input', { state: 'attached' })
      const was = await p2.$eval('.sheet-switch input', (e) => e.checked)
      if (was !== beta) fail('the Settings switch does not show the default')
      await p2.click('.sheet-switch .switch'); await p2.waitForTimeout(200)
      if ((await p2.$eval('.sheet-switch input', (e) => e.checked)) === was) fail('the Settings switch does not change')
      await p2.context().close()
    }
    if (SNAPS) for (const vp of [{ width: 390, height: 844 }, { width: 360, height: 740 }, { width: 360, height: 640 }, { width: 412, height: 915 }]) for (const locale of ['he-IL', 'en-US']) {
      const he = locale === 'he-IL'
      const tag = `${vp.width}x${vp.height} ${he ? 'he' : 'en'}`
      const p = await open(b, vp, locale, '&sheet=1')
      if (!(await p.$('.tsheet'))) fail(tag + ': the flag does not turn the sheet on')
      // Peek by Done (the editor may open with a tool open).
      if (await p.$('.panel-done')) { await p.click('.panel-done'); await settle(p) }
      let m = await measure(p)
      const short = m.editorH < 600
      check(`${tag} peek`, m, 'peek')
      // The handle: 44 px targets, a button that names the size; the groups follow the reading direction, the timeline and the transport are left to right.
      for (const k of ['grip', 'smaller', 'bigger']) if (m[k].h < 44 - 0.5 || (k !== 'grip' && m[k].w < 44 - 0.5)) fail(`${tag}: the ${k} target is ${m[k].w}x${m[k].h}`)
      const label = await p.$eval('.ts-grip', (e) => e.getAttribute('aria-label'))
      if (!label || !/:/.test(label)) fail(tag + ': the handle does not name the size: ' + label)
      const xs = await p.$$eval('.ts-groups .tabs button', (e) => e.map((x) => x.getBoundingClientRect().left))
      if (he !== (xs[0] > xs[xs.length - 1])) fail(`${tag}: the groups do not follow the reading direction`)
      if ((await p.$eval('.player > .tl', (e) => e.getAttribute('dir'))) !== 'ltr') fail(tag + ': the timeline is not left to right')
      if ((await p.$eval('.player > .transport .step-group', (e) => e.getAttribute('dir'))) !== 'ltr') fail(tag + ': the transport is not left to right')
      const up = await p.$eval('.ts-bigger svg path', (e) => e.getAttribute('d'))
      console.log(tag, 'bigger icon', up.slice(0, 12))
      // Each group, at each snap: tapping it at peek opens the kept snap (half), the open group again goes back to peek; the boxes at each snap.
      for (const g of GROUPS) {
        await p.click(`.tabs button[data-g=${g}]`); await settle(p)
        m = await measure(p); check(`${tag} ${g} open`, m, short ? 'full' : 'half')
        if (await wideScrollers(p).then((l) => l.length)) fail(`${tag} ${g}: a sideways scroller in the sheet: ` + (await wideScrollers(p)).join())
        await p.click('.ts-bigger'); await settle(p)
        if (!short) { check(`${tag} ${g} full`, await measure(p), 'full'); await p.click('.ts-smaller'); await settle(p) }
        await p.click(`.tabs button[data-g=${g}]`); await settle(p)
        check(`${tag} ${g} again`, await measure(p), 'peek')
      }
      // A drag from the handle: up goes to full; the Smaller button comes back. A drag from the groups row works the same; a 6 px move does not drag.
      const dragFrom = async (sel, dx) => {
        const h = await p.$eval(sel, (e, dx) => { const r = e.getBoundingClientRect(); return [r.left + r.width / 2 + dx, r.top + r.height / 2] }, dx)
        await p.mouse.move(h[0], h[1]); await p.mouse.down()
        await p.mouse.move(h[0], h[1] - 6, { steps: 2 })
        const mm = await measure(p); if (mm.cls.includes('ts-drag')) fail(tag + ': a 6 px move already drags the sheet')
        for (let i = 1; i <= 16; i++) { await p.mouse.move(h[0], h[1] - 6 - i * 40); await p.waitForTimeout(20) }
        await p.mouse.up(); await settle(p)
      }
      await dragFrom('.ts-grip', 0)
      check(`${tag} dragged up`, await measure(p), 'full')
      await p.click('.ts-smaller'); await settle(p)
      check(`${tag} smaller`, await measure(p), short ? 'peek' : 'half')
      await p.click('.panel-done'); await settle(p)
      await dragFrom('.ts-groups .tabs', 0)
      check(`${tag} dragged from the groups`, await measure(p), 'full')
      // A tap on the mini timeline moves the sheet to half (it still scrubs: a press that moves is a scrub, not a tap).
      const tlc = await p.$eval('.player > .tl', (e) => { const r = e.getBoundingClientRect(); return [r.left + r.width / 2, r.top + r.height / 2] })
      await p.mouse.move(tlc[0], tlc[1]); await p.mouse.down(); await p.mouse.move(tlc[0] + 40, tlc[1], { steps: 4 }); await p.mouse.up(); await settle(p)
      check(`${tag} timeline scrub keeps the snap`, await measure(p), 'full')
      await p.mouse.click(tlc[0], tlc[1]); await settle(p)
      check(`${tag} mini tap`, await measure(p), short ? 'full' : 'half')
      // The keys on the handle: Down, Up, End, Home.
      await p.focus('.ts-grip')
      await p.keyboard.press('End'); await settle(p); check(`${tag} End`, await measure(p), 'full')
      await p.keyboard.press('Home'); await settle(p); check(`${tag} Home`, await measure(p), 'peek')
      await p.keyboard.press('ArrowUp'); await settle(p); check(`${tag} Up`, await measure(p), short ? 'full' : 'half')
      await p.keyboard.press('ArrowDown'); await settle(p); check(`${tag} Down`, await measure(p), 'peek')
      const label2 = await p.$eval('.ts-grip', (e) => e.getAttribute('aria-label'))
      if (label2 === label && !short) { /* (peek again: the same name) */ }
      // The keyboard: a subtitle's text field in the sheet (the viewport shrinks as Android's resizes-content does).
      await p.click('.tabs button[data-g=subs]'); await settle(p)
      await p.setInputFiles('.srt-import input', `${out}/in.srt`); await p.waitForTimeout(800)
      await p.click('.panel-head [data-sub=list]'); await p.waitForTimeout(300)
      await openCue(p)
      const ta = await p.$('.panel-body textarea.cue-text')
      if (!ta) fail(tag + ': no subtitle text field')
      const before = snapOf(await measure(p))
      await ta.focus()
      const kb = Math.round(vp.height * 0.36)
      await keyboardUp(p, vp, kb); await p.waitForTimeout(900)
      m = await measure(p)
      if (!m.cls.includes('ts-kb')) fail(tag + ': the keyboard mode is not on')
      if (m.groups && m.groups.h > 0) fail(tag + ': the groups show with the keyboard up')
      if (m.transport && m.transport.h > 0) fail(tag + ': the transport shows with the keyboard up')
      if (m.smaller && m.smaller.h > 0) fail(tag + ': the size buttons show with the keyboard up')
      const KL = kbLayoutOf(m.editorH, (m.alert ? m.alert.h + 4 : 0) + (m.ctx ? m.ctx.h + 4 : 0) + (m.strip ? m.strip.h + 4 : 0) + (m.hint ? m.hint.h + 4 : 0))
      if (Math.abs(m.tl.h - KL.timeline) > E) fail(`${tag}: the timeline is ${m.tl.h} with the keyboard up, expected ${KL.timeline}`)
      if (Math.abs(m.sheet.h - KL.sheet) > E) fail(`${tag}: the sheet is ${m.sheet.h} with the keyboard up, expected ${KL.sheet} ` + JSON.stringify({ H: m.editorH, ctx: m.ctx, alert: m.alert, video: m.video, tl: m.tl, vh: m.vh }))
      const kmin = KL.vmin
      if (m.video.h < kmin - 1) fail(`${tag}: the video is ${m.video.h} with the keyboard up (minimum ${kmin})`)
      if (m.tl.bottom > m.sheet.top + 0.5 || m.sheet.bottom > m.vh + 0.5) fail(tag + ': the keyboard layout overlaps')
      if (m.player.bottom > m.sheet.top + 0.5) fail(tag + ': the stage runs over the sheet with the keyboard up')
      const fb = await p.$eval('.panel-body textarea.cue-text', (e) => { const r = e.getBoundingClientRect(), s = e.closest('.panel-body').getBoundingClientRect(), h = e.closest('.side').getBoundingClientRect(); return [r.top - s.top, r.bottom - s.bottom, r.top - h.top, r.bottom - h.bottom] })
      if (fb[0] < -1 || fb[1] > 1 || fb[2] < -1 || fb[3] > 1) fail(tag + ': the focused field is not inside the sheet: ' + fb)
      console.log(tag + ' keyboard', JSON.stringify({ sheet: Math.round(m.sheet.h), video: Math.round(m.video.h), min: Math.round(kmin) }))
      await keyboardUp(p, vp, 0); await p.evaluate(() => document.activeElement && document.activeElement.blur()); await settle(p)
      m = await measure(p)
      if (m.cls.includes('ts-kb')) fail(tag + ': the keyboard mode stays on after the field loses the focus')
      if (snapOf(m) !== before) fail(`${tag}: the snap is not back after the keyboard (${snapOf(m)}, was ${before})`)
      await p.screenshot({ path: `${out}/${vp.width}x${vp.height}-${he ? 'he' : 'en'}-subs.png` })
      await p.context().close()
    }
    // Reduced motion: a snap takes no time.
    if (SNAPS) {
      const p = await open(b, { width: 390, height: 844 }, 'he-IL', '&sheet=1', { reduced: true })
      if (await p.$('.panel-done')) { await p.click('.panel-done'); await p.waitForTimeout(100) }
      await p.click('.ts-bigger')
      const h = await p.$eval('.editor > .side', (e) => e.getBoundingClientRect().height)
      await p.waitForTimeout(50)
      const h2 = await p.$eval('.editor > .side', (e) => e.getBoundingClientRect().height)
      if (Math.abs(h - h2) > 1.5) fail(`reduced motion: the sheet still moves (${h} then ${h2})`)
      await p.context().close()
    }
    // The alert strip: a failed voice change. One line, between the timeline and the sheet, at every snap and with the keyboard up; a tap opens it; the snaps shrink to fit it.
    const ALERT_CASES = [[{ width: 390, height: 844 }, false, 1], [{ width: 360, height: 640 }, false, 1], [{ width: 360, height: 640 }, true, 1], [{ width: 360, height: 560 }, false, 2], [{ width: 360, height: 560 }, true, 3]]
    if (ALERTS || ALERTS2 || ALERTS3) for (const [vp, reduced, part] of ALERT_CASES) for (const locale of ['he-IL', 'en-US']) {
      if (!(part === 1 ? ALERTS : part === 2 ? ALERTS2 : ALERTS3)) continue
      // (`reduced`: the reduced-detection notice joins the strip when the keyboard is up, so two alerts are in it.)
      const tag = `${vp.width}x${vp.height} ${locale.slice(0, 2)} alert${reduced ? '+reduced' : ''}`
      const p = await open(b, vp, locale, '&sheet=1', { audioFail: true, reducedDetect: reduced })
      if (await p.$('.panel-done')) { await p.click('.panel-done'); await settle(p) }
      await p.click('.tabs button[data-g=sound]'); await settle(p)
      await p.click('.panel-head [data-sub=voice]'); await p.waitForTimeout(300)
      await p.click('.panel-body .chip >> nth=1')
      await p.waitForSelector('.alert-strip .sound-error', { timeout: 20000 })
      await settle(p)
      let m = await measure(p)
      const short = m.editorH < 600
      if (await p.$('.editor > .side .sound-error')) fail(tag + ': the alert is in the sheet')
      check(tag + ' open', m, short ? 'full' : 'half', { alert: true })
      const nrows = await p.$$eval('.alert-row', (e) => e.length)
      if (m.alert.h > 44 * Math.max(1, nrows)) fail(tag + ': a closed alert is more than a line: ' + m.alert.h + ' ' + (await p.$$eval('.alert-row', (e) => e.map((x) => x.className + ':' + x.textContent.slice(0, 30)))).join(' | '))
      await p.click('.panel-done'); await settle(p)
      check(tag + ' peek', await measure(p), 'peek', { alert: true })
      // A tap opens it (its buttons); the sheet and the timeline shrink, the video keeps its minimum; a tap again closes it.
      await p.click('.sound-error .alert-line'); await settle(p)
      if (!(await p.isVisible('.sound-error .sound-retry'))) fail(tag + ': the alert does not open')
      check(tag + ' alert open at peek', await measure(p), 'peek', { alert: true })
      await p.click('.tabs button[data-g=sound]'); await settle(p)
      // (With the alert open the half may no longer leave the video its minimum: then there is none, as on a short screen.)
      m = await measure(p)
      check(tag + ' alert open, half', m, short || snapOf(m) === 'full' ? 'full' : 'half', { alert: true })
      await p.click('.sound-error .alert-line'); await settle(p)
      if (await p.isVisible('.sound-error .sound-retry')) fail(tag + ': the alert does not close')
      // The alert at every snap on this screen (the sheet gives way to the strip and the video): the open one included.
      await p.click('.sound-error .alert-line'); await settle(p)
      for (const g of GROUPS) {
        await p.click(`.tabs button[data-g=${g}]`); await settle(p)
        m = await measure(p); check(`${tag} ${g} alert open`, m, snapOf(m), { alert: true })
        if (snapOf(m) !== 'full') { await p.click('.ts-bigger'); await settle(p); m = await measure(p); check(`${tag} ${g} alert open, bigger`, m, snapOf(m), { alert: true }) }
        await p.click(`.tabs button[data-g=${g}]`).catch(() => {}); await settle(p)
        if (!(await p.$('.ts-peek'))) { await p.click('.panel-done').catch(() => {}); await settle(p) }
      }
      await p.click('.sound-error .alert-line'); await settle(p)
      // With the keyboard up (300 px on a phone this short; 36% on a tall one) the alert is still there, whole, above the sheet; the video keeps
      // its keyboard minimum; the sheet gives way (the 120 px floor holds only while there is room); the focused field is inside the sheet.
      await p.click('.panel-head [data-sub=sfx]').catch(() => {})
      await p.click('.tabs button[data-g=subs]'); await settle(p)
      await p.setInputFiles('.srt-import input', `${out}/in.srt`); await p.waitForTimeout(800)
      await p.click('.panel-head [data-sub=list]'); await p.waitForTimeout(300)
      await openCue(p)
      await (await p.$('.panel-body textarea.cue-text')).focus()
      const kbpx = vp.height >= 800 ? Math.round(vp.height * 0.36) : 300
      await keyboardUp(p, vp, kbpx); await p.waitForTimeout(1200)
      m = await measure(p)
      if (!m.alert || m.alert.h < 20) fail(tag + ': no alert strip with the keyboard up')
      if (reduced && (await p.$$('.alert-row')).length < 2) fail(tag + ': the reduced-detection notice is not in the strip with the keyboard up')
      if (m.alert.bottom > m.sheet.top + 0.5 || m.alert.top < Math.min(m.tl.bottom, m.player.bottom) - 0.5) fail(tag + ': the alert is not in view above the sheet with the keyboard up')
      if (m.player.bottom > m.alert.top + 0.5) fail(`${tag}: the stage (${m.player.bottom}) runs over the alert strip (${m.alert.top}) with the keyboard up`)
      const cut = await p.$$eval('.alert-text', (e) => e.filter((x) => x.scrollHeight > x.clientHeight + 1 || getComputedStyle(x).textOverflow === 'ellipsis').map((x) => x.textContent))
      if (cut.length) fail(tag + ': an alert headline is cut: ' + cut.join(' | '))
      const KL = kbLayoutOf(m.editorH, m.alert.h + 4 + (m.ctx ? m.ctx.h + 4 : 0) + (m.strip ? m.strip.h + 4 : 0) + (m.hint ? m.hint.h + 4 : 0))
      if (m.video.h < KL.vmin - 1) fail(`${tag}: the video is ${m.video.h} with the keyboard up and an alert (minimum ${KL.vmin})`)
      if (Math.abs(m.sheet.h - KL.sheet) > E) fail(`${tag}: the sheet is ${m.sheet.h} with the keyboard up and an alert, expected ${KL.sheet}`)
      if (m.sheet.bottom > m.vh + 0.5 || m.tl.bottom > m.sheet.top + 0.5) fail(tag + ': the keyboard layout overlaps')
      // The focused field is inside the sheet, where the sheet has the room for a field (a sheet the strip and the video leave under 56 px cannot).
      const fb = await p.$eval('.panel-body textarea.cue-text', (e) => { const r = e.getBoundingClientRect(), h = e.closest('.side').getBoundingClientRect(); return [r.top - h.top, r.bottom - h.bottom] })
      // The field is inside the sheet and on the screen (its first line at least, where the field is taller than the 56 px the sheet keeps).
      const fh = await p.$eval('.panel-body textarea.cue-text', (e) => e.getBoundingClientRect().height)
      if (m.sheet.h < 55) fail(tag + ': the sheet is ' + m.sheet.h + ' with the keyboard up (it keeps 56 for the field)')
      if (fb[0] < -1 || fb[0] >= m.sheet.h || m.sheet.bottom > m.vh + 0.5 || (fb[1] > 1 && fh <= m.sheet.h)) fail(tag + ': the focused field is not inside the sheet and on the screen: ' + fb + ' sheet ' + m.sheet.h)
      const topH = await p.$eval('.player > .top-row', (e) => e.getBoundingClientRect().height)
      if (Math.abs(topH - KL.top) > E) fail(`${tag}: the top bar is ${topH} with the keyboard up and an alert, expected ${KL.top}`)
      console.log(tag + ' keyboard', JSON.stringify({ alert: Math.round(m.alert.h), video: Math.round(m.video.h), sheet: Math.round(m.sheet.h), tl: Math.round(m.tl.h), field: fb.map(Math.round) }))
      await p.screenshot({ path: `${out}/${vp.width}x${vp.height}-${locale.slice(0, 2)}-alert-kb.png` })
      await p.context().close()
    }
    // The strip at its cap, at a large text size (26 px, then 40 px a line): a failed voice change, the people background's block and the reduced-detection
    // notice (the keyboard up), in the order privacy first. The strip scrolls as a whole: no row is squashed (scrollHeight <= clientHeight), the strip has a
    // scroll range, and the first row is whole at scroll 0.
    if (CAP) for (const [vp, locale] of [[{ width: 360, height: 560 }, 'he-IL'], [{ width: 360, height: 560 }, 'en-US'], [{ width: 360, height: 640 }, 'en-US'], [{ width: 320, height: 568 }, 'en-US']]) {
      const tag = `${vp.width}x${vp.height} ${locale.slice(0, 2)} cap`
      const p = await open(b, vp, locale, '&sheet=1', { audioFail: true, reducedDetect: true })
      if (await p.$('.panel-done')) { await p.click('.panel-done'); await settle(p) }
      await p.click('.tabs button[data-g=picture]'); await settle(p)
      await p.click('.bg-key button >> nth=0'); await p.click('.bg-fill button >> nth=1'); await settle(p)
      await p.click('.tabs button[data-g=sound]'); await settle(p)
      await p.click('.panel-head [data-sub=voice]'); await p.waitForTimeout(300)
      await p.click('.panel-body .chip >> nth=1')
      await p.waitForSelector('.alert-strip .sound-error', { timeout: 20000 })
      await p.click('.tabs button[data-g=subs]'); await settle(p)
      await p.setInputFiles('.srt-import input', `${out}/in.srt`); await p.waitForTimeout(800)
      await p.click('.panel-head [data-sub=list]'); await p.waitForTimeout(300)
      await openCue(p)
      await (await p.$('.panel-body textarea.cue-text')).focus()
      await keyboardUp(p, vp, 300); await p.waitForTimeout(1200)
      // Privacy first: the failed sound step, the people block, then the detection reminder.
      const ids = await p.$$eval('.alert-row', (e) => e.map((x) => x.className.split(' ')[1]))
      const order = ['sound-error', 'people-block', 'detect-reduced'].map((i) => ids.indexOf(i))
      if (order.some((i) => i < 0) || order[0] > order[1] || order[1] > order[2]) fail(`${tag}: the strip's order is ${ids.join()}`)
      for (const px of [26, 40]) {
        const st = await p.addStyleTag({ content: `.alert-line{font-size:${px}px !important;line-height:1.3 !important}` }); await p.waitForTimeout(900)
        await p.evaluate(() => { document.querySelector('.editor > .alert-strip').scrollTop = 0 })
        const r = await p.evaluate(() => {
          const s = document.querySelector('.editor > .alert-strip')
          const sr = s.getBoundingClientRect()
          const rows = [...s.querySelectorAll('.alert-row')].map((x) => { const b = x.getBoundingClientRect(); return { id: x.className.split(' ')[1], squashed: x.scrollHeight > x.clientHeight + 0.5, top: b.top, bottom: b.bottom } })
          // (A headline taller than the strip could never be seen whole, whatever the scroll: the strip then takes a smaller font for its headlines, data-tight.)
          return { scrollH: s.scrollHeight, clientH: s.clientHeight, top: sr.top, bottom: sr.bottom, rows, tight: s.hasAttribute('data-tight'), tallest: Math.max(...[...s.querySelectorAll('.alert-line')].map((l) => l.offsetHeight)) }
        })
        if (r.tallest > r.clientH + 0.5) fail(`${tag} ${px}px: a headline (${r.tallest} px) is taller than the strip (${r.clientH} px)`)
        const sq = r.rows.filter((x) => x.squashed).map((x) => x.id)
        if (sq.length) fail(`${tag} ${px}px: a row is squashed (its text is clipped): ${sq.join()}`)
        if (r.scrollH <= r.clientH + 1 && !r.tight) fail(`${tag} ${px}px: the strip has no scroll range (${r.clientH} of ${r.scrollH}): it is not at its cap`)
        if (r.rows[0].top < r.top - 0.5 || r.rows[0].bottom > r.bottom + 0.5) fail(`${tag} ${px}px: the first row is not whole at scroll 0`)
        const m = await measure(p)
        if (m.sheet.h < 55 || m.sheet.bottom > m.vh + 0.5) fail(`${tag} ${px}px: the sheet is ${m.sheet.h} px / off the screen`)
        console.log(tag, px, JSON.stringify({ strip: `${r.clientH}/${r.scrollH}`, tight: r.tight, rows: r.rows.length, sheet: Math.round(m.sheet.h) }))
        await st.evaluate((e) => e.remove())
      }
      await p.context().close()
    }
    // An alert that comes in is brought into view, at the strip's cap (he, 360x560, the keyboard up, 40 px): the people block and the reduced notice are showing and the
    // strip is scrolled to its end; a subtitle edited so that a bleeped word may show brings the mask warning in at the top (the strip rests at 0, the warning whole: scroll
    // anchoring must not keep the strip where it was); then the sound failure arrives SECOND, behind it (its headline is whole in view, not left below the fold); an alert
    // that only goes away does not send the strip back to its start.
    if (CAP) {
      const vp = { width: 360, height: 560 }
      const tag = '360x560 he cap-new-alert'
      const p = await open(b, vp, 'he-IL', '&sheet=1', { audioFail: true, audioGate: true, reducedDetect: true })
      if (await p.$('.panel-done:visible')) { await p.click('.panel-done:visible'); await settle(p) }
      await p.click('.tabs button[data-g=subs]'); await settle(p)
      await p.setInputFiles('.srt-import input', `${out}/in.srt`); await p.waitForTimeout(2500)
      // The saved project gets words and a bleeped one (the first), as in maskwarn.cjs; then it is opened again.
      await p.click('.back-btn'); await p.waitForSelector('.project', { timeout: 10000 })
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
      await p.reload(); await p.waitForSelector('.project')
      await p.click('.project-open'); await p.waitForSelector('.editor .tabs', { timeout: 30000 }); await p.waitForTimeout(1200)
      if (await p.$('.panel-done:visible')) { await p.click('.panel-done:visible'); await settle(p) }
      await p.click('.tabs button[data-g=picture]'); await settle(p)
      await p.click('.bg-key button >> nth=0'); await p.click('.bg-fill button >> nth=1'); await settle(p)
      await p.click('.tabs button[data-g=sound]'); await settle(p)
      await p.click('.panel-head [data-sub=voice]'); await p.waitForTimeout(300)
      await p.click('.panel-body .chip >> nth=1') // (the failure waits for the signal below)
      await p.click('.tabs button[data-g=subs]'); await settle(p)
      await p.click('.panel-head [data-sub=list]'); await p.waitForTimeout(300)
      await openCue(p)
      await (await p.$('.panel-body textarea.cue-text')).focus()
      await keyboardUp(p, vp, 300); await p.waitForTimeout(1200)
      await p.addStyleTag({ content: '.alert-line{font-size:40px !important;line-height:1.3 !important}' }); await p.waitForTimeout(900)
      const strip = () => p.evaluate(() => {
        const s = document.querySelector('.editor > .alert-strip'), sr = s.getBoundingClientRect()
        const rows = [...s.querySelectorAll('.alert-row')].map((x) => { const l = x.querySelector('.alert-line').getBoundingClientRect(); return { id: x.className.split(' ')[1], whole: l.top >= sr.top - 0.5 && l.bottom <= sr.bottom + 0.5 } })
        return { scrollTop: s.scrollTop, max: s.scrollHeight - s.clientHeight, rows }
      })
      let r = await strip()
      if (r.rows.some((x) => x.id === 'mask-warn' || x.id === 'sound-error')) fail(`${tag}: a mask warning or the sound failure before the edit: ${r.rows.map((x) => x.id)}`)
      if (r.max < 20) fail(`${tag}: the strip is not at its cap (${r.max})`)
      await p.evaluate(() => { const s = document.querySelector('.editor > .alert-strip'); s.scrollTop = s.scrollHeight })
      // The first subtitle is edited so that its bleeped word is gone: the mask warning comes in at the top.
      await openCue(p)
      await p.fill('.panel-body textarea.cue-text >> nth=0', 'ברכה לכולם ועוד')
      await p.waitForSelector('.alert-row.mask-warn', { timeout: 5000 })
      await p.waitForTimeout(600)
      r = await strip()
      if (r.rows[0].id !== 'mask-warn') fail(`${tag}: the first row is ${r.rows[0].id}, not the mask warning`)
      if (r.scrollTop !== 0 || !r.rows[0].whole) fail(`${tag}: the mask warning is not in view (scrollTop ${r.scrollTop})`)
      if (r.rows.some((x) => x.id === 'sound-error')) fail(`${tag}: the sound failure came before the signal`)
      // The mask warning (a privacy gate) took the people block (a gate too) out of view; when the warning goes away (the text is put back), the people block is brought back
      // into view, as the app does, not left where the strip was scrolled. Then the warning comes again, and the flow goes on.
      if (r.rows.find((x) => x.id === 'people-block')?.whole) fail(`${tag}: the people block is still whole in view: nothing pushed out (nothing to bring back): ${JSON.stringify(r)}`)
      await openCue(p)
      await p.fill('.panel-body textarea.cue-text >> nth=0', 'שלום לכולם ברוכים הבאים')
      await p.waitForFunction(() => !document.querySelector('.alert-row.mask-warn'), null, { timeout: 5000 })
      await p.waitForTimeout(700)
      r = await strip()
      if (!r.rows.find((x) => x.id === 'people-block')?.whole) fail(`${tag}: the gate that the mask warning pushed out of view is not back after the warning went away: ${JSON.stringify(r)}`)
      await p.evaluate(() => { const s = document.querySelector('.editor > .alert-strip'); s.scrollTop = s.scrollHeight })
      await openCue(p)
      await p.fill('.panel-body textarea.cue-text >> nth=0', 'ברכה לכולם ועוד')
      await p.waitForSelector('.alert-row.mask-warn', { timeout: 5000 })
      await p.waitForTimeout(600)
      r = await strip()
      if (r.rows[0].id !== 'mask-warn' || r.scrollTop !== 0 || !r.rows[0].whole) fail(`${tag}: the mask warning is not in view when it comes again (scrollTop ${r.scrollTop})`)
      // The sound failure arrives second.
      p.__releaseSound()
      await p.waitForSelector('.alert-strip .sound-error', { timeout: 30000 })
      await p.waitForTimeout(700)
      r = await strip()
      const ids = r.rows.map((x) => x.id)
      if (ids[0] !== 'mask-warn' || ids[1] !== 'sound-error') fail(`${tag}: the order is ${ids}`)
      if (!r.rows[1].whole) fail(`${tag}: the sound failure that arrived second is not whole in view (scrollTop ${r.scrollTop} of ${r.max})`)
      console.log(tag, JSON.stringify(r))
      // The mask warning goes away (the text is put back): the strip does not go back to its start.
      await p.evaluate(() => { const s = document.querySelector('.editor > .alert-strip'); s.scrollTop = s.scrollHeight })
      const t0 = (await strip()).scrollTop
      await openCue(p)
      await p.fill('.panel-body textarea.cue-text >> nth=0', 'שלום לכולם ברוכים הבאים')
      await p.waitForFunction(() => !document.querySelector('.alert-row.mask-warn'), null, { timeout: 5000 })
      await p.waitForTimeout(600)
      r = await strip()
      // (The strip does not go back to its start. It moves only to bring back a gate that an arrival had pushed out of view, as the app does: then a gate is the first row whole in view.)
      const firstWhole = r.rows.find((x) => x.whole)
      if (r.scrollTop <= 0 || (r.scrollTop < Math.min(t0 - 5, r.max) - 1 && !['sound-error', 'people-block'].includes(firstWhole?.id))) fail(`${tag}: the strip moved when an alert only went away (${t0} -> ${r.scrollTop} of ${r.max}, first row whole: ${firstWhole?.id})`)
      await p.context().close()
    }
    // The selected subtitle's bar (a tap on a subtitle of the timeline) takes room like the strip: it sits under the timeline, above the strip and the sheet, and the sheet keeps its peek.
    if (CAP) for (const vp of [{ width: 360, height: 560 }, { width: 360, height: 640 }]) {
      const tag = `${vp.width}x${vp.height} en cue-bar`
      const p = await open(b, vp, 'en-US', '&sheet=1', { reducedDetect: true })
      if (await p.$('.panel-done:visible')) { await p.click('.panel-done:visible'); await settle(p) }
      await p.click('.tabs button[data-g=subs]'); await settle(p)
      await p.setInputFiles('.srt-import input', `${out}/in.srt`); await p.waitForTimeout(1200)
      if (await p.$('.panel-done:visible')) { await p.click('.panel-done:visible'); await settle(p) }
      await p.waitForSelector('.tl-cue', { timeout: 10000 })
      await p.click('.tl-cue >> nth=0'); await p.waitForSelector('.player > .ctx-bar', { timeout: 5000 }); await p.waitForTimeout(900)
      const m = await measure(p)
      if (!m.ctx) fail(`${tag}: no bar for the selected subtitle`)
      if (m.ctx.top < m.tl.bottom - 0.5) fail(`${tag}: the subtitle's bar (${m.ctx.top}) is over the timeline (${m.tl.bottom})`)
      if (m.alert && m.ctx.top < m.alert.bottom - 0.5 && m.ctx.bottom > m.alert.top + 0.5) fail(`${tag}: the subtitle's bar overlaps the alert strip`)
      if (m.ctx.bottom > m.sheet.top + 0.5) fail(`${tag}: the subtitle's bar (${m.ctx.bottom}) runs under the sheet (${m.sheet.top})`)
      if (m.sheet.h < 55 || m.sheet.bottom > m.vh + 0.5) fail(`${tag}: the sheet is ${m.sheet.h} px / off the screen`)
      console.log(tag, JSON.stringify({ ctx: [Math.round(m.ctx.top), Math.round(m.ctx.bottom)], sheet: Math.round(m.sheet.top), tl: Math.round(m.tl.bottom) }))
      await p.context().close()
    }
    // The detection pills move into the strip when the keyboard comes up: that is no arrival. With a sound failure and the people block showing (360x560, 26 px) the gates stay first and whole.
    if (CAP) {
      const vp = { width: 360, height: 560 }
      const tag = '360x560 en pills-in-strip'
      const p = await open(b, vp, 'en-US', '&sheet=1', { audioFail: true, reducedDetect: true })
      if (await p.$('.panel-done:visible')) { await p.click('.panel-done:visible'); await settle(p) }
      await p.click('.tabs button[data-g=picture]'); await settle(p)
      await p.click('.bg-key button >> nth=0'); await p.click('.bg-fill button >> nth=1'); await settle(p)
      await p.click('.tabs button[data-g=sound]'); await settle(p)
      await p.click('.panel-head [data-sub=voice]'); await p.waitForTimeout(300)
      await p.click('.panel-body .chip >> nth=1')
      await p.waitForSelector('.alert-strip .sound-error', { timeout: 20000 })
      await p.click('.tabs button[data-g=subs]'); await settle(p)
      await p.setInputFiles('.srt-import input', `${out}/in.srt`); await p.waitForTimeout(800)
      await p.click('.panel-head [data-sub=list]'); await p.waitForTimeout(300)
      await p.addStyleTag({ content: '.alert-line{font-size:26px !important;line-height:1.3 !important}' }); await p.waitForTimeout(600)
      await openCue(p)
      await (await p.$('.panel-body textarea.cue-text')).focus()
      await keyboardUp(p, vp, 300); await p.waitForTimeout(1500)
      const r = await p.evaluate(() => {
        const s = document.querySelector('.editor > .alert-strip'), sr = s.getBoundingClientRect()
        const rows = [...s.querySelectorAll('.alert-row')].map((x) => { const l = x.querySelector('.alert-line').getBoundingClientRect(); return { id: x.className.split(' ')[1], whole: l.top >= sr.top - 0.5 && l.bottom <= sr.bottom + 0.5 } })
        return { scrollTop: s.scrollTop, max: s.scrollHeight - s.clientHeight, rows }
      })
      const ids = r.rows.map((x) => x.id)
      if (!ids.includes('detect-reduced')) fail(`${tag}: the reduced notice did not move into the strip (${ids})`)
      if (ids[0] !== 'sound-error' || ids[1] !== 'people-block') fail(`${tag}: the gates are not first: ${ids}`)
      if (r.scrollTop !== 0 || !r.rows[0].whole) fail(`${tag}: the pills moved the strip (scrollTop ${r.scrollTop}, ${JSON.stringify(r.rows)})`)
      console.log(tag, JSON.stringify(r))
      await p.context().close()
    }
    console.log('OK')
  } finally {
    await b.close()
  }
})().catch((e) => { console.error('FAIL', e.message); process.exit(1) })
