// The owner's phone feedback (Hebrew and English, 360x640 and 390x844, touch):
//  1. the home has no row of quick tools: the pick button is the one clear primary;
//  2. the editor's top bar is the usual mobile pattern: back at the start edge, undo and redo as a pair (undo nearer the start, the arrows mirrored
//     in right-to-left), a ⋮ menu for the quiet actions (guides, view, template, settings), Export a filled pill with its word at the end edge;
//     five buttons of 44 px, one row, nothing cut; a toggle that is on is a calm tint (no ring); the Export waiting for the detection is
//     aria-disabled with its reason, and never a ring either;
//  3. while the faces are searched for Play is on (no lock, no hint about it); the label "still finding faces here" over the covered picture is one line in a pill, centred over the video, and the transport row is on one centre line;
//  4. the guides' menu is one clean group of equal round buttons, whole inside the stage; closing it keeps the guides on; only the grid button
//     (in the ⋮ menu) turns them off;
//  5. the export progress card's time line and keep-open note are one line each (no word alone on a second line), in tabular figures;
//  6. no segmented control (Settings, the editor's panels, the export sheet) or chip group has an orphan row.
// (The caveat card closed with no chip, and still in the export sheet's footer, is in reduced.cjs.)
// Run: node tests/phonefeedback.cjs <url> <video> <9:16 video> <export clip> <out dir>
const { chromium } = require('playwright')
const F = require('./flow.cjs')
require('./langpatch.cjs')
const fs = require('fs')
const [, , url, video, portrait, clip, out] = process.argv
const SIZES = [[360, 640], [390, 844]]
const LANGS = ['he', 'en']
const fail = (m) => { throw new Error(m) }
// (SECTIONS=5,6 runs only those, for a quick look; CI runs all.)
const sec = (n) => !process.env.SECTIONS || process.env.SECTIONS.split(',').includes(String(n))

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const b = await chromium.launch()
  const errors = []
  const open = async (w, h, lang, extra = '') => {
    const ctx = await b.newContext({ viewport: { width: w, height: h }, deviceScaleFactor: 2, isMobile: true, hasTouch: true, locale: lang === 'he' ? 'he-IL' : 'en-US' })
    const p = await ctx.newPage()
    p.on('pageerror', (e) => errors.push(e.message))
    await p.addInitScript((l) => { try { localStorage.setItem('onit.lang', l); localStorage.setItem('onit-beta.lang', l) } catch {} }, lang)
    await p.goto(url + extra)
    await p.waitForTimeout(800)
    return p
  }
  const rect = (p, sel) => p.evaluate((s) => { const e = document.querySelector(s); if (!e) return null; const r = e.getBoundingClientRect(); return { l: r.left, r: r.right, t: r.top, b: r.bottom, w: r.width, h: r.height } }, sel)
  const overlay = (p) => p.evaluate(() => {
    const c = document.querySelectorAll('.view canvas')[2]
    const d = c.getContext('2d').getImageData(0, 0, c.width, c.height).data
    let n = 0
    for (let i = 3; i < d.length; i += 4 * 7) if (d[i] > 20) n++
    return n
  })
  const sideways = (p) => p.evaluate(() => document.documentElement.scrollWidth > innerWidth + 0.5)
  try {
    for (const lang of LANGS) for (const [w, h] of SIZES) {
      const tag = `${w}x${h} ${lang}`
      const rtl = lang === 'he'
      if (!sec(1)) continue

      // ---- 1. the home: no tools row, the pick button is the primary
      {
        const p = await open(w, h, lang)
        if (await p.$('.tool, .tools, .tools-sec')) fail(`${tag}: the quick tools row is on the home screen`)
        const m = await p.evaluate(() => {
          const r = document.querySelector('.hero .pick').getBoundingClientRect()
          return { l: r.left, r: r.right, t: r.top, b: r.bottom, vh: innerHeight, vw: innerWidth, primaries: document.querySelectorAll('.home-start .btn.primary').length, others: [...document.querySelectorAll('.home-start button')].filter((e) => !e.closest('.hero')).length }
        })
        if (m.l < 0 || m.r > m.vw || m.b > m.vh || m.r - m.l < m.vw * 0.7) fail(`${tag}: the pick button is not whole and wide: ` + JSON.stringify(m))
        if (m.primaries !== 1) fail(`${tag}: the home dock has ${m.primaries} primary buttons`)
        if (m.others > 1) fail(`${tag}: the home dock has more than the batch button besides the pick: ` + JSON.stringify(m))
        if (await sideways(p)) fail(`${tag}: the home scrolls sideways`)
        if (lang === 'he') await p.screenshot({ path: `${out}/home_${w}x${h}_he.png` })
        await p.context().close()
      }

      // ---- 2. the editor's top bar, with the tool sheet (the beta) and without it
      for (const sheet of [1, 0]) {
        const p = await open(w, h, lang, `&sheet=${sheet}`)
        await F.pickIn(p, video)
        await p.waitForTimeout(800)
        const bar = await p.evaluate(() => {
          const row = document.querySelector('.player > .top-row'), rr = row.getBoundingClientRect()
          const btn = (s) => { const e = document.querySelector(`.player > .top-row ${s}`); if (!e) return null; const r = e.getBoundingClientRect(); return { l: r.left, r: r.right, cx: (r.left + r.right) / 2, cy: (r.top + r.bottom) / 2, w: r.width, h: r.height } }
          const all = [...row.querySelectorAll('button')].map((e) => { const r = e.getBoundingClientRect(); return { cls: e.className, l: r.left, r: r.right, w: r.width, h: r.height, cy: (r.top + r.bottom) / 2 } })
          const ex = document.querySelector('.player > .top-row .export-bar .btn.primary')
          const exs = getComputedStyle(ex)
          const probe = document.createElement('i'); probe.style.background = 'var(--primary)'; document.body.appendChild(probe); const primary = getComputedStyle(probe).backgroundColor; probe.remove()
          const flip = (s) => { const f = document.querySelector(`.player > .top-row ${s} .flip`); return f ? getComputedStyle(f).transform : null }
          return {
            dir: getComputedStyle(document.documentElement).direction, row: { l: rr.left, r: rr.right, h: rr.height }, all,
            back: btn('.back-btn'), undo: btn('.undo-btn'), redo: btn('.redo-btn'), more: btn('.top-more'), exp: btn('.export-bar .btn.primary'),
            exportBg: exs.backgroundColor, primary, exportShadow: exs.boxShadow, exportText: ex.textContent.trim(), exportIcon: !!ex.querySelector('svg'), exportRadius: exs.borderTopLeftRadius,
            undoFlip: flip('.undo-btn'), redoFlip: flip('.redo-btn'), vw: innerWidth,
          }
        })
        const t2 = `${tag} sheet=${sheet}`
        if (bar.all.length !== 5) fail(`${t2}: the top bar has ${bar.all.length} buttons: ` + bar.all.map((x) => x.cls).join(' | '))
        for (const x of bar.all) {
          if (x.w < 40 || x.h < 40) fail(`${t2}: a top bar button is under 40 px (${x.cls}: ${x.w} x ${x.h})`)
          if (x.l < bar.row.l - 0.5 || x.r > bar.row.r + 0.5 || x.l < -0.5 || x.r > bar.vw + 0.5) fail(`${t2}: a top bar button is cut or outside (${x.cls}: ${x.l}..${x.r})`)
          if (Math.abs(x.cy - bar.all[0].cy) > 1) fail(`${t2}: the top bar wraps or is not on one line (${x.cls})`)
        }
        const order = rtl ? [bar.back, bar.undo, bar.redo, bar.more, bar.exp] : [bar.back, bar.undo, bar.redo, bar.more, bar.exp].reverse().reverse()
        // From the start edge: back, undo, redo, more, export (right to left in Hebrew, left to right in English).
        const xs = [bar.back, bar.undo, bar.redo, bar.more, bar.exp].map((x) => x.cx)
        for (let i = 1; i < xs.length; i++) if (rtl ? !(xs[i] < xs[i - 1]) : !(xs[i] > xs[i - 1])) fail(`${t2}: the bar's order from the start edge is not back, undo, redo, more, export: ` + JSON.stringify(xs))
        void order
        // Back at the start edge, Export at the end edge.
        if (rtl ? bar.back.r < bar.row.r - 8 : bar.back.l > bar.row.l + 8) fail(`${t2}: back is not at the start edge`)
        if (rtl ? bar.exp.l > bar.row.l + 8 : bar.exp.r < bar.row.r - 8) fail(`${t2}: Export is not at the end edge`)
        // Undo and redo are a pair (touching), the arrows mirrored in right-to-left only.
        if (Math.abs(bar.undo.r - bar.redo.l) > 1 && Math.abs(bar.redo.r - bar.undo.l) > 1) fail(`${t2}: undo and redo are not a pair`)
        const mirrored = (t) => t !== null && t !== 'none'
        if (mirrored(bar.undoFlip) !== rtl || mirrored(bar.redoFlip) !== rtl) fail(`${t2}: the undo / redo arrows' direction (flip ${bar.undoFlip} / ${bar.redoFlip}) is wrong for ${lang}`)
        // Export: a filled pill with its word and an icon.
        if (bar.exportBg !== bar.primary || bar.exportShadow !== 'none' || !bar.exportIcon || !/^(ייצוא|Export)$/.test(bar.exportText)) fail(`${t2}: Export is not a filled pill with its word and icon: ` + JSON.stringify([bar.exportBg, bar.primary, bar.exportShadow, bar.exportText, bar.exportIcon]))
        if (!(parseFloat(bar.exportRadius) >= bar.exp.h / 2 - 0.5)) fail(`${t2}: Export is not a full pill (radius ${bar.exportRadius})`)
        if (bar.exp.w <= bar.exp.h + 10) fail(`${t2}: Export has no room for its word (${bar.exp.w} x ${bar.exp.h})`)
        if (await sideways(p)) fail(`${t2}: the editor scrolls sideways`)
        if (sheet === 1 && lang === 'he') await p.screenshot({ path: `${out}/topbar_${w}x${h}_he.png` })

        // The menu: guides (when the video is 9:16: not here), view (with blurs: not here), template, settings. One tap away, all whole, no wrap.
        await p.click('.top-more')
        await p.waitForSelector('.top-menu')
        const menu = await p.evaluate(() => {
          const m = document.querySelector('.top-menu'), r = m.getBoundingClientRect()
          return { l: r.left, r: r.right, t: r.top, b: r.bottom, vw: innerWidth, vh: innerHeight, items: [...m.querySelectorAll('.menu-item')].map((e) => { const x = e.getBoundingClientRect(); const s = e.querySelector('span'); return { cls: e.className, h: x.height, w: x.width, textH: s.getBoundingClientRect().height, over: s.scrollWidth - s.clientWidth } }) }
        })
        if (menu.l < 0 || menu.r > menu.vw || menu.b > menu.vh) fail(`${t2}: the menu is off the screen: ` + JSON.stringify(menu))
        if (!menu.items.some((x) => x.cls.includes('template-btn')) || !menu.items.some((x) => x.cls.includes('settings-open'))) fail(`${t2}: the menu has no template / settings: ` + JSON.stringify(menu.items))
        for (const x of menu.items) if (x.h < 44 || x.textH > 24 || x.over > 0) fail(`${t2}: a menu item is small, wraps or is cut: ` + JSON.stringify(x))
        await p.keyboard.press('Escape')
        await p.waitForSelector('.top-menu', { state: 'detached', timeout: 3000 }).catch(() => fail(`${t2}: Escape did not close the menu`))
        await p.click('.top-more')
        await p.waitForSelector('.top-menu')
        await p.waitForTimeout(150)
        await p.mouse.click(w / 2, h - 30)
        await p.waitForTimeout(200)
        if (await p.$('.top-menu')) fail(`${t2}: a tap outside did not close the menu`)
        await p.context().close()
      }

      // ---- 3. Play is on while the faces are searched for, the covered picture's label, and the transport row
      {
        const p = await open(w, h, lang, '&sheet=1')
        await F.pickIn(p, video)
        await F.runDetect(p, { wait: false })
        await p.waitForSelector('.preview-searching', { timeout: 30000 })
        await p.waitForTimeout(400)
        const m = await p.evaluate(() => {
          const r = (s) => { const e = document.querySelector(s); if (!e) return null; const x = e.getBoundingClientRect(); return { l: x.left, r: x.right, t: x.top, b: x.bottom, w: x.width, h: x.height, cx: (x.left + x.right) / 2, cy: (x.top + x.bottom) / 2 } }
          const hint = document.querySelector('.preview-searching')
          const lh = parseFloat(getComputedStyle(hint).lineHeight)
          const round = document.querySelector('.transport .round')
          const row = ['.transport .frame-prev', '.transport .round', '.transport .frame-next', '.transport .time', '.transport .fs-open'].map(r)
          const ex = document.querySelector('.player > .top-row .export-bar .btn.primary')
          return {
            hint: r('.preview-searching'), lh, text: hint.textContent, screen: r('.player > .screen'), view: r('.player > .view, .screen .view'), round: r('.transport .round'),
            hintInButton: !!hint.closest('button'), roundText: round.textContent.trim(), roundDisabled: round.disabled, roundCls: round.className, roundDesc: round.getAttribute('aria-describedby'),
            row, exportDisabled: ex.getAttribute('aria-disabled'), exportWhy: ex.getAttribute('aria-describedby'), exportBg: getComputedStyle(ex).backgroundColor, exportShadow: getComputedStyle(ex).boxShadow,
            vw: innerWidth, white: getComputedStyle(hint).whiteSpace, radius: getComputedStyle(hint).borderTopLeftRadius,
          }
        })
        const t3 = tag
        if (m.hintInButton || m.roundText !== '') fail(`${t3}: the label is inside the play button: ` + JSON.stringify([m.hintInButton, m.roundText]))
        if (await p.$('.play-hint')) fail(`${t3}: the old play lock's hint is back`)
        if (m.hint.h > m.lh * 3 + 14) fail(`${t3}: the hint is over three lines (${m.hint.h} px, line ${m.lh}): ${m.text}`)
        if (m.hint.l < m.screen.l - 0.5 || m.hint.r > m.screen.r + 0.5 || m.hint.l < 0 || m.hint.r > m.vw) fail(`${t3}: the hint is cut or outside the video: ` + JSON.stringify([m.hint, m.screen]))
        if (Math.abs(m.hint.cx - m.screen.cx) > 1.5) fail(`${t3}: the label is not centred (${m.hint.cx} vs ${m.screen.cx})`)
        if (!(parseFloat(m.radius) >= Math.min(m.hint.h / 2, 16) - 0.5)) fail(`${t3}: the hint is not a rounded pill (radius ${m.radius}, height ${m.hint.h})`)
        if (m.roundDisabled || m.roundCls.includes('locked') || m.roundDesc) fail(`${t3}: the play button is locked while the faces are searched for: ` + JSON.stringify([m.roundDisabled, m.roundCls, m.roundDesc]))
        if (Math.abs(m.round.w - m.round.h) > 0.5 || m.round.w < 40) fail(`${t3}: the play button is not a round icon: ` + JSON.stringify(m.round))
        // One centre line for the step buttons, the play button, the time and the full-screen button.
        const cys = m.row.filter(Boolean).map((x) => x.cy)
        if (cys.length < 5 || Math.max(...cys) - Math.min(...cys) > 1) fail(`${t3}: the transport row is not on one centre line: ` + JSON.stringify(m.row))
        // The export waits: aria-disabled with its reason, a quiet tone (not the filled primary, no ring).
        if (m.exportDisabled !== 'true' || m.exportWhy !== 'export-why') fail(`${t3}: the export is not aria-disabled with its reason: ` + JSON.stringify([m.exportDisabled, m.exportWhy]))
        if (m.exportShadow !== 'none') fail(`${t3}: the waiting export has a ring: ` + m.exportShadow)
        if (await sideways(p)) fail(`${t3}: sideways scroll while detecting`)
        if (lang === 'he') await p.screenshot({ path: `${out}/detecting_${w}x${h}_he.png` })
        await p.click('.rerun-stop').catch(() => {})
        await p.context().close()
      }

      // ---- 4. the guides: the menu, closing it keeps them, the grid button turns them off
      {
        const p = await open(w, h, lang, '&sheet=1')
        await F.pickIn(p, portrait)
        await p.waitForTimeout(800)
        await p.click('.top-more')
        if ((await p.getAttribute('.top-menu .safe-toggle', 'aria-pressed')) !== 'false') fail(`${tag}: the guides are on from the start`)
        const off = await overlay(p)
        await p.click('.top-menu .safe-toggle')
        await p.waitForSelector('.safe-float.open .safe-wrap', { state: 'visible' })
        await p.waitForTimeout(500)
        if (!(await p.$('.top-more.dot'))) fail(`${tag}: no dot on the more button with the guides on`)
        const on = await overlay(p)
        if (!(on > off + 200)) fail(`${tag}: the guides are not drawn: ${off} -> ${on}`)
        // The menu: one group, equal round buttons, all whole inside the stage.
        const g = await p.evaluate(() => {
          const wrap = document.querySelector('.safe-wrap'), wr = wrap.getBoundingClientRect(), st = document.querySelector('.player > .screen').getBoundingClientRect(), vw = document.querySelector('.screen .view').getBoundingClientRect()
          const items = [...wrap.querySelectorAll('.safe-seg, .safe-mirror, .safe-close')].map((e) => { const r = e.getBoundingClientRect(); const mid = document.elementFromPoint((r.left + r.right) / 2, (r.top + r.bottom) / 2); return { cls: e.className, l: r.left, r: r.right, t: r.top, b: r.bottom, w: r.width, h: r.height, radius: getComputedStyle(e).borderTopLeftRadius, hit: mid === e || e.contains(mid) } })
          const on = wrap.querySelector('.safe-seg.on').getBoundingClientRect()
          return { wrap: { l: wr.left, r: wr.right, t: wr.top, b: wr.bottom, w: wr.width, h: wr.height, over: wrap.scrollWidth - wrap.clientWidth, radius: getComputedStyle(wrap).borderTopLeftRadius }, stage: { l: st.left, r: st.right, t: st.top, b: st.bottom }, view: { l: vw.left, r: vw.right }, items, on: { l: on.left, r: on.right, t: on.top, b: on.bottom }, platforms: wrap.querySelectorAll('.safe-seg').length, centre: (wr.left + wr.right) / 2 - (st.left + st.right) / 2 }
        })
        if (g.platforms !== 3 || g.items.length !== 5) fail(`${tag}: the guides menu has ${g.platforms} platforms and ${g.items.length} buttons`)
        if (g.wrap.l < g.stage.l + 2 || g.wrap.r > g.stage.r - 2 || g.wrap.t < g.stage.t || g.wrap.b > g.stage.b) fail(`${tag}: the guides menu is not inside the video stage: ` + JSON.stringify([g.wrap, g.stage]))
        if (Math.abs(g.centre) > 1.5) fail(`${tag}: the guides menu is not centred on the stage (${g.centre})`)
        if (g.wrap.over > 0) fail(`${tag}: the guides menu clips its content`)
        if (!(parseFloat(g.wrap.radius) >= g.wrap.h / 2 - 0.5)) fail(`${tag}: the guides menu is not one rounded pill`)
        const s0 = g.items[0]
        for (const x of g.items) {
          if (Math.abs(x.w - s0.w) > 0.5 || Math.abs(x.h - s0.h) > 0.5 || Math.abs(x.w - x.h) > 0.5 || x.w < 40) fail(`${tag}: the guides' buttons are not equal 40 px circles: ` + JSON.stringify(g.items))
          if (x.l < g.wrap.l + 3 || x.r > g.wrap.r - 3 || x.t < g.wrap.t + 3 || x.b > g.wrap.b - 3) fail(`${tag}: a guides button touches or leaves the group's edge: ` + JSON.stringify([x, g.wrap]))
          if (!x.hit) fail(`${tag}: something covers a guides button (${x.cls})`)
        }
        const sorted = [...g.items].sort((a, c) => a.l - c.l)
        for (let i = 1; i < sorted.length; i++) if (sorted[i].l < sorted[i - 1].r + 2) fail(`${tag}: guides buttons overlap or touch`)
        if (g.on.l < g.wrap.l + 3 || g.on.r > g.wrap.r - 3) fail(`${tag}: the chosen platform's circle is clipped by the group`)
        if (!(await p.$eval('.safe-seg.on', (e) => getComputedStyle(e).backgroundColor === 'rgb(255, 255, 255)'))) fail(`${tag}: the chosen platform is not a filled circle`)
        if (await sideways(p)) fail(`${tag}: sideways scroll with the guides menu`)
        if (lang === 'he') await p.screenshot({ path: `${out}/guides_menu_${w}x${h}_he.png` })

        // Close it: the guides stay on.
        await p.click('.safe-close')
        await p.waitForFunction(() => !document.querySelector('.safe-float')?.classList.contains('open'))
        await p.waitForTimeout(500)
        const kept = await overlay(p)
        if (!(kept > off + 200)) fail(`${tag}: closing the menu took the guides off the video: ${off} -> ${kept}`)
        await p.click('.top-more')
        if ((await p.getAttribute('.top-menu .safe-toggle', 'aria-pressed')) !== 'true') fail(`${tag}: the grid button's on state is lost when the menu is closed`)
        // Tapping the grid button again, with the guides on, turns them off.
        await p.click('.top-menu .safe-toggle')
        await p.waitForTimeout(700)
        const gone = await overlay(p)
        if (!(gone < on - 200)) fail(`${tag}: the grid button did not turn the guides off: ${on} -> ${gone}`)
        if (await p.$('.top-more.dot')) fail(`${tag}: the dot stays with the guides off`)
        await p.click('.top-more')
        if ((await p.getAttribute('.top-menu .safe-toggle', 'aria-pressed')) !== 'false') fail(`${tag}: the grid button still says on`)
        // On again, closed by a tap outside it: the guides stay.
        await p.click('.top-menu .safe-toggle')
        await p.waitForSelector('.safe-float.open .safe-wrap', { state: 'visible' })
        await p.waitForTimeout(400)
        const tr = await rect(p, '.transport .time')
        await p.mouse.click(tr.l + 4, tr.t + tr.h / 2)
        await p.waitForFunction(() => !document.querySelector('.safe-float')?.classList.contains('open'))
        await p.waitForTimeout(500)
        if (!((await overlay(p)) > off + 200)) fail(`${tag}: a tap outside the menu took the guides off`)
        await p.context().close()
      }
    }

    // ---- 5. the export progress card: one line each
    for (const lang of LANGS) for (const [w, h] of SIZES) {
      if (!sec(5)) continue
      const tag = `${w}x${h} ${lang} export card`
      const p = await open(w, h, lang, '&sheet=1')
      await F.pickIn(p, clip)
      await p.click('.export-bar .btn.primary')
      await p.click('.export-go')
      let seen = null
      const t0 = Date.now()
      while (Date.now() - t0 < 300000) {
        const m = await p.evaluate(() => {
          const time = document.querySelector('.export-time'), keep = document.querySelector('.export-keep')
          if (!time || !keep) return document.querySelector('.result video') ? { done: true } : null
          const one = (e) => { const cs = getComputedStyle(e), r = e.getBoundingClientRect(); return { h: r.height, lh: parseFloat(cs.lineHeight), over: e.scrollWidth - e.clientWidth, white: cs.whiteSpace, tab: cs.fontVariantNumeric, text: e.textContent, w: r.width, r: r.right, l: r.left } }
          const cancel = keep.parentElement.querySelector('button'), cr = cancel.getBoundingClientRect(), kr = keep.getBoundingClientRect()
          return { time: one(time), keep: one(keep), cancelSameRow: Math.abs((cr.top + cr.bottom) / 2 - (kr.top + kr.bottom) / 2) < 12, vw: innerWidth, sideways: document.documentElement.scrollWidth > innerWidth + 0.5 }
        })
        if (m && m.done) break
        if (m && /[·]/.test(m.time.text)) { seen = m; break }
        await p.waitForTimeout(100)
      }
      if (!seen) fail(`${tag}: the progress card never showed the time left`)
      for (const k of ['time', 'keep']) {
        const x = seen[k]
        if (x.h > x.lh * 1.5 || x.over > 0 || x.white !== 'nowrap') fail(`${tag}: the ${k} line is not one line: ` + JSON.stringify(x))
      }
      if (!/tabular-nums/.test(seen.time.tab)) fail(`${tag}: the times are not in tabular figures (${seen.time.tab})`)
      if (!seen.cancelSameRow) fail(`${tag}: the note and Cancel are not on one row`)
      if (seen.sideways) fail(`${tag}: sideways scroll on the export card`)
      if (lang === 'he') await p.screenshot({ path: `${out}/export_card_${w}x${h}_he.png` })
      console.log(tag, JSON.stringify([seen.time.text, seen.keep.text]))
      await p.context().close()
    }

    // ---- 6. segmented controls and chip groups: no orphan row (never 3 + 1)
    const checkSegs = (p, where, tag) => p.evaluate(({ where, tag }) => {
      const bad = []
      const vis = (e) => { const r = e.getBoundingClientRect(); return r.width > 0 && r.height > 0 && getComputedStyle(e).visibility !== 'hidden' }
      for (const seg of document.querySelectorAll('.seg')) {
        if (!vis(seg)) continue
        const kids = [...seg.children].filter(vis)
        if (kids.length < 2) continue
        const tops = new Set(kids.map((k) => Math.round(k.getBoundingClientRect().top)))
        const sr = seg.getBoundingClientRect()
        if (tops.size !== 1) bad.push(`${tag} ${where}: .seg ${seg.className} has ${tops.size} rows (${kids.map((k) => k.textContent.trim()).join('|')})`)
        for (const k of kids) {
          const r = k.getBoundingClientRect()
          if (k.scrollWidth > k.clientWidth + 1) bad.push(`${tag} ${where}: a segment is cut: ${k.textContent.trim()}`)
          if (r.height > 60) bad.push(`${tag} ${where}: a segment wraps: ${k.textContent.trim()} (${r.height})`)
          if (r.left < sr.left - 0.5 || r.right > sr.right + 0.5) bad.push(`${tag} ${where}: a segment leaves its pill: ${k.textContent.trim()}`)
        }
      }
      for (const box of document.querySelectorAll('.chips:not(.presets)')) {
        if (!vis(box)) continue
        const kids = [...box.children].filter(vis)
        const rows = new Map()
        for (const k of kids) { const t = Math.round(k.getBoundingClientRect().top); rows.set(t, (rows.get(t) || 0) + 1) }
        const counts = [...rows.entries()].sort((a, c) => a[0] - c[0]).map((x) => x[1])
        if (counts.length > 1 && counts[counts.length - 1] === 1 && counts[0] > 1) bad.push(`${tag} ${where}: chips ${box.className} end in an orphan row (${counts.join('+')})`)
      }
      return bad
    }, { where, tag })
    for (const lang of LANGS) for (const [w, h] of SIZES) {
      if (!sec(6)) continue
      const tag = `${w}x${h} ${lang}`
      const p = await open(w, h, lang, '&sheet=1')
      // Settings
      await p.click('.settings-btn')
      await p.waitForSelector('.settings-sheet')
      let bad = await checkSegs(p, 'settings', tag)
      if (bad.length) fail(bad.join('\n'))
      await p.keyboard.press('Escape')
      await p.waitForSelector('.settings-sheet', { state: 'detached' })
      // The editor: every group's panel (the folded parts open), at peek / half / full of the sheet.
      await F.pickIn(p, video)
      for (const g of ['faces', 'edit', 'picture', 'subs', 'sound']) {
        await F.openTab(p, g)
        await p.waitForTimeout(300)
        await p.evaluate(() => document.querySelectorAll('.panel details').forEach((d) => { d.open = true }))
        await p.waitForTimeout(200)
        bad = await checkSegs(p, `editor ${g}`, tag)
        if (bad.length) fail(bad.join('\n'))
        if (g === 'faces') {
          const mode = await p.evaluate(() => { const s = document.querySelector('.detect-mode'); if (!s) return null; const r = [...s.children].map((k) => k.getBoundingClientRect()); return { n: r.length, rows: new Set(r.map((x) => Math.round(x.top))).size } })
          if (!mode || mode.n !== 4 || mode.rows !== 1) fail(`${tag}: the detection control is not one row of 4: ` + JSON.stringify(mode))
          if (lang === 'en') await p.screenshot({ path: `${out}/detect_seg_${w}x${h}_en.png` })
        }
        await p.click('.panel-done').catch(() => {})
        await p.waitForTimeout(300)
      }
      // The export sheet
      await p.click('.export-bar .btn.primary')
      await p.waitForSelector('.export-sheet, .export-go')
      await p.evaluate(() => document.querySelectorAll('.export-sheet details').forEach((d) => { d.open = true }))
      bad = await checkSegs(p, 'export sheet', tag)
      if (bad.length) fail(bad.join('\n'))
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
