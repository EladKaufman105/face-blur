// The phone sheet's full timeline with real blur tracks (a classroom: several lanes of faces) and subtitles: it is only as tall as its rows
// need, never cuts a lane in half at rest, shows at least 2 lanes of faces whole, and the lanes there are scroll into view whole rows at a time.
//  - tl height = timelineFull(rows, subtitles) (lib/sheet.ts), at most 2 face lanes more than the default cap of 150 px;
//  - at rest (scrolled to the top) every lane of the timeline is whole inside its window or wholly out of it (below: scrolled to);
//  - at least 2 lanes of faces (all of them if fewer) are whole at peek, on the subtitles' lane too;
//  - the video keeps its real minimum (max(140, 20% of the stage), less what the strip and the sheet's peek leave); where the timeline gives way to the compact one (a short phone), its lane is whole too;
//  - a lane of sounds is checked as well, and 320x568 too: from 360x640 up the timeline is full with at least 2 whole lanes of faces; only 320x568 may give way to compact.
// Run: node tests/sheetrows.cjs <url> <classroom video> <out dir>
const { chromium } = require('playwright')
const F = require('./flow.cjs')
require('./langpatch.cjs')
const fs = require('fs')
const [, , pageUrl, video, out] = process.argv
const fail = (m) => { throw new Error(m) }
const SRT = '1\n00:00:00,500 --> 00:00:02,500\nשלום לכולם\n\n2\n00:00:02,600 --> 00:00:05,000\nזה סרטון\n'
const SIZES = [[320, 568], [360, 640], [390, 844], [412, 915]]
const url = pageUrl + (pageUrl.includes('?') ? '&' : '?') + 'detect=yunet:0,side:640,rate:3&sheet=1'

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  fs.writeFileSync(out + '/in.srt', SRT)
  const b = await chromium.launch()
  try {
    for (const [w, h] of SIZES) {
      const tag = `${w}x${h}`
      const ctx = await b.newContext({ viewport: { width: w, height: h }, locale: 'he-IL', hasTouch: true, isMobile: true })
      await ctx.route(/huggingface\.co|\.hf\.co/, (r) => r.abort())
      const p = await ctx.newPage()
      await p.goto(url); await p.waitForTimeout(800)
      await F.startBlur(p, video)
      await p.waitForSelector('.editor .tabs', { timeout: 30000 }); await p.waitForTimeout(1000)
      if (await p.$('.panel-done:visible')) { await p.click('.panel-done:visible'); await p.waitForTimeout(600) }
      const measure = () => p.evaluate(() => {
        const tl = document.querySelector('.player > .tl'), sc = tl.querySelector('.tl-scroll'), sr = sc.getBoundingClientRect()
        const lane = (l) => { const r = l.getBoundingClientRect(); return { cls: l.className, top: r.top, bottom: r.bottom, whole: r.top >= sr.top - 0.5 && r.bottom <= sr.bottom + 0.5, out: r.top >= sr.bottom - 0.5 || r.bottom <= sr.top + 0.5 } }
        const lanes = [...tl.querySelectorAll('.tl-lane')].map(lane)
        const v = document.querySelector('.player > .screen').getBoundingClientRect()
        const ed = document.querySelector('.editor'), al = document.querySelector('.alert-strip'), cx = document.querySelector('.player > .ctx-bar'), ss = document.querySelector('.status-strip'), hn = document.querySelector('.first-hint')
        return { edH: ed.clientHeight, extra: (al ? al.getBoundingClientRect().height + 4 : 0) + (cx ? cx.getBoundingClientRect().height + 4 : 0) + (ss ? ss.getBoundingClientRect().height + 4 : 0) + (hn ? hn.getBoundingClientRect().height + 4 : 0), cls: document.querySelector('.editor').className.match(/tl-\w+/)[0], tl: tl.getBoundingClientRect().height, sc: [sc.scrollHeight, sc.clientHeight, sc.scrollTop], lanes, video: v.height, vh: innerHeight }
      })
      const check = async (what, wantSubs, wantSfx) => {
        const m = await measure()
        const faces = m.lanes.filter((l) => l.cls.includes('tl-faces'))
        if (m.sc[2] !== 0) fail(`${tag} ${what}: not at rest (scrolled ${m.sc[2]})`)
        for (const l of m.lanes) if (!l.whole && !l.out && !(w < 360 && m.cls === 'tl-compact')) fail(`${tag} ${what}: a lane is cut in half: ${JSON.stringify(l)}`)
        // The video's real minimum (lib/sheet.ts sheetLayout): max(140, 20% of the stage), less what the strip and the sheet's peek (104) leave.
        const fixed = 56 + 44 + 16 + m.extra
        const vmin = Math.min(Math.max(140, 0.2 * m.edH), Math.max(0, m.edH - fixed - 104))
        if (m.video < vmin - 1) fail(`${tag} ${what}: the video is ${Math.round(m.video)}, under its minimum ${Math.round(vmin)}`)
        if (m.cls === 'tl-full') {
          if (faces.length < 2) fail(`${tag} ${what}: only ${faces.length} lanes of faces were found (the clip should have several)`)
          if (faces.filter((l) => l.whole).length < 2) fail(`${tag} ${what}: fewer than 2 lanes of faces are whole at peek: ${JSON.stringify(faces)}`)
          if (wantSubs && !m.lanes.some((l) => l.cls.includes('tl-subs') && l.whole)) fail(`${tag} ${what}: the subtitles' lane is not whole`)
          if (wantSfx && !m.lanes.some((l) => l.cls.includes('tl-sfx') && l.whole)) fail(`${tag} ${what}: the sounds' lane is not whole`)
          // Only as tall as its rows need: no empty room under the last whole lane.
          const last = Math.max(...m.lanes.filter((l) => l.whole).map((l) => l.bottom))
          const sr = await p.evaluate(() => document.querySelector('.player > .tl .tl-scroll').getBoundingClientRect().bottom)
          if (sr - last > 20) fail(`${tag} ${what}: ${Math.round(sr - last)} px of empty room under the last lane`)
        } else if (w >= 360 || m.cls !== 'tl-compact') fail(`${tag} ${what}: the timeline is ${m.cls} at peek (full is required from 360 px wide; compact only at 320x568)`)
        console.log(tag, what, JSON.stringify({ cls: m.cls, tl: Math.round(m.tl), lanes: m.lanes.length, faces: faces.length, wholeFaces: faces.filter((l) => l.whole).length, video: Math.round(m.video), vmin: Math.round(vmin) }))
      }
      await check('faces', false, false)
      await p.click('.tabs button[data-g=subs]'); await p.waitForTimeout(500)
      await p.setInputFiles('.srt-import input', out + '/in.srt'); await p.waitForTimeout(1500)
      if (await p.$('.panel-done:visible')) { await p.click('.panel-done:visible'); await p.waitForTimeout(700) }
      await check('faces + subtitles', true, false)
      // A sound effect at the playhead: a lane of sounds too.
      await p.click('.tabs button[data-g=sound]'); await p.waitForTimeout(500)
      await p.click('.panel-head [data-sub=sfx]'); await p.waitForTimeout(300)
      await p.click('.sound .name >> nth=0'); await p.waitForTimeout(600)
      if (await p.$('.panel-done:visible')) { await p.click('.panel-done:visible'); await p.waitForTimeout(700) }
      await p.waitForSelector('.tl-sfx', { timeout: 5000 })
      await check('faces + subtitles + sounds', true, true)
      await ctx.close()
    }
    console.log('sheetrows.cjs OK')
  } finally { await b.close() }
})().catch((e) => { console.error('FAIL ' + e.message); process.exit(1) })
