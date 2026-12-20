// Every background task shows in one place: the strip under the video (the one face detection has), as one line: an animated icon in its feature's color,
// the big percent (none when the task has none), what it does, "+N" when others run too, and Cancel.
//  1. each kind of task (injected through ?taskdemo) shows with its own icon class and its feature's color, in one line at 360x640 and 390x844, in Hebrew and English;
//  2. the real tasks: loading the detection engine, face detection (Cancel works), speech recognition (the sheet only points to the strip; Cancel works), background removal;
//  3. several tasks at once: one strip with the leading task and "+N", the others listed under it, each with its own Cancel; a warning (check, blocked) is never hidden by a task;
//  4. reduced motion: the icon stands still and only breathes.
// Run: node tests/tasks.cjs <url> <video with faces> <video with speech> <video with people> <out dir>
const { chromium } = require('playwright')
const F = require('./flow.cjs')
require('./langpatch.cjs')
const fs = require('fs')
const [, , base, faces, speech, peopleVideo, out] = process.argv
const sep = base.includes('?') ? '&' : '?'
const fail = (m) => { throw new Error(m) }
const SIZES = [[360, 640], [390, 844]]
// Kind -> [the feature's color token, its group]. The colors are the editor's tab colors.
const COLOR = { engine: 'faces', faces: 'faces', follow: 'faces', speech: 'subs', translate: 'subs', speakers: 'subs', download: 'subs', sound: 'sound', background: 'picture', motion: 'picture', template: 'edit' }
const TOKEN = { faces: '--c-faces', subs: '--c-subs', sound: '--c-sound', picture: '--c-picture', edit: '--c-edit' }
const LABEL = {
  he: { engine: 'טוען את מנוע הזיהוי…', faces: 'מזהה פנים…', follow: 'עוקב אחרי הפנים…', speech: 'מזהה דיבור…', translate: 'מתרגם…', speakers: 'מזהה דוברים…', download: 'מוריד את המודל…', sound: 'מעבד את הקול…', background: 'מזהה אנשים…', motion: 'מודד את תנועת המצלמה…', template: 'מחיל את התבנית…' },
  en: { engine: 'Loading engine…', faces: 'Detecting faces…', follow: 'Following the face…', speech: 'Recognizing speech…', translate: 'Translating…', speakers: 'Finding speakers…', download: 'Downloading…', sound: 'Processing the voice…', background: 'Finding people…', motion: 'Measuring motion…', template: 'Applying template…' },
}
const HINT = { he: 'קטע 2/5', en: 'Part 2/5' }

/** The strip's measures: one row, not wider than the screen, the label whole (not cut), the icon and its color. */
const measure = (p) => p.evaluate((TOKEN) => {
  const st = document.querySelector('.status-strip[data-task]')
  if (!st) return null
  const r = st.getBoundingClientRect()
  const kids = [...st.children].filter((e) => !e.classList.contains('task-list')).map((e) => e.getBoundingClientRect())
  const lab = st.querySelector('.ss-label')
  const ic = st.querySelector('.task-ic')
  const probe = document.createElement('i'); probe.style.color = `var(${TOKEN[st.dataset.g]})`; document.body.appendChild(probe)
  const want = getComputedStyle(probe).color; probe.remove()
  return {
    task: st.dataset.task, g: st.dataset.g, h: r.height, rows: new Set(kids.map((k) => Math.round(k.top + k.height / 2))).size,
    right: r.right, left: r.left, vw: innerWidth, wider: document.documentElement.scrollWidth > innerWidth,
    cut: lab ? lab.scrollWidth > lab.clientWidth + 1 : null, text: lab?.textContent ?? '', pct: st.querySelector('.ss-pct')?.textContent ?? null,
    icon: ic?.getAttribute('class') ?? null, iconColor: ic ? getComputedStyle(ic).color : null, want,
    cancel: !!st.querySelector('.status-cancel'), more: st.querySelector('.ss-more')?.textContent ?? null,
  }
}, TOKEN)

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const b = await chromium.launch({ args: ['--autoplay-policy=no-user-gesture-required'] })
  const logs = []
  let p
  const context = async (w, h, lang, extra = {}) => {
    const ctx = await b.newContext({ viewport: { width: w, height: h }, deviceScaleFactor: 2, isMobile: true, hasTouch: true, locale: lang === 'he' ? 'he-IL' : 'en-US', ...extra })
    return ctx
  }
  const open = async (ctx, video, url = `${base}${sep}taskdemo=1`, tab) => {
    const pg = await ctx.newPage()
    pg.on('console', (m) => logs.push(`[${m.type()}] ${m.text()}`))
    pg.on('pageerror', (e) => logs.push(`[pageerror] ${e.message}`))
    await pg.goto(url)
    if (tab) await F.pickIn(pg, video, tab)
    else await F.openEditor(pg, video)
    await pg.waitForTimeout(500)
    return pg
  }
  try {
    if (!process.env.ONLY) {
    // ---- 1. each kind, injected: icon, color, one line
    for (const lang of ['he', 'en']) for (const [w, h] of SIZES) {
      const ctx = await context(w, h, lang)
      p = await open(ctx, faces)
      for (const kind of Object.keys(COLOR)) {
        for (const withPct of [true, false]) {
          await p.evaluate(([kind, label, hint, withPct]) => {
            window.onitTasks.setTask({ id: 'demo', kind, label, hint, progress: withPct ? 0.42 : null, onCancel: () => { window.__cancelled = kind } })
          }, [kind, LABEL[lang][kind], HINT[lang], withPct])
          await p.waitForSelector(`.status-strip[data-task=${kind}]`)
          const m = await measure(p)
          const tag = `${lang} ${w}x${h} ${kind}${withPct ? '' : ' (no percent)'}`
          if (m.g !== COLOR[kind]) fail(`${tag}: group ${m.g}, wanted ${COLOR[kind]}`)
          if (!m.icon || !m.icon.split(' ').includes('ti-' + kind)) fail(`${tag}: the icon is "${m.icon}"`)
          if (m.iconColor !== m.want) fail(`${tag}: the icon is ${m.iconColor}, the feature's color is ${m.want}`)
          if (m.rows !== 1 || m.h > 52) fail(`${tag}: not one row: ${JSON.stringify(m)}`)
          if (m.wider || m.left < -0.5 || m.right > m.vw + 0.5) fail(`${tag}: out of the screen: ${JSON.stringify(m)}`)
          if (m.cut) fail(`${tag}: the label is cut: ${m.text}`)
          if (withPct && m.pct !== '42%') fail(`${tag}: the percent is ${m.pct}`)
          if (!withPct && m.pct !== null) fail(`${tag}: a percent without one`)
          if (!m.cancel) fail(`${tag}: no Cancel`)
        }
        // The animation runs (this context has motion).
        const anim = await p.evaluate(() => { const c = document.querySelector('.status-strip[data-task] .task-ic *:not(title)'); return [...document.querySelectorAll('.status-strip[data-task] .task-ic *')].some((e) => getComputedStyle(e).animationName !== 'none') })
        if (!anim) fail(`${lang} ${kind}: the icon does not move`)
        await p.click('.status-strip[data-task] .status-cancel')
        if ((await p.evaluate(() => window.__cancelled)) !== kind) fail(`${lang} ${kind}: Cancel did not reach the task`)
        await p.evaluate(() => { window.__cancelled = null; window.onitTasks.endTask('demo') })
        await p.waitForSelector('.status-strip[data-task]', { state: 'detached' })
      }
      // A long label with a hint is cut with an ellipsis, never wrapped.
      await p.evaluate(() => window.onitTasks.setTask({ id: 'long', kind: 'speech', label: 'מזהה דיבור ומכין את הקול לקריאה ארוכה מאוד מאוד…', hint: '1234 / 5678 MB מתוך הרבה', progress: 0.5, onCancel: () => {} }))
      await p.waitForSelector('.status-strip[data-task=speech]')
      const lm = await measure(p)
      if (lm.rows !== 1 || lm.h > 52 || lm.wider) fail(`${lang} ${w}x${h}: a long label wraps: ${JSON.stringify(lm)}`)
      await ctx.close()
      console.log(`ok   ${lang} ${w}x${h}: ${Object.keys(COLOR).length} kinds`)
    }

    // ---- 3. several tasks at once, and a warning next to a task
    for (const lang of ['he', 'en']) for (const [w, h] of SIZES) {
      const ctx = await context(w, h, lang)
      p = await open(ctx, faces)
      await p.evaluate(([L]) => {
        window.__c = []
        for (const [id, kind] of [['a', 'speech'], ['b', 'sound'], ['c', 'download']]) window.onitTasks.setTask({ id, kind, label: L[kind], progress: kind === 'sound' ? null : 0.3, onCancel: kind === 'sound' ? undefined : () => window.__c.push(id) })
      }, [LABEL[lang]])
      await p.waitForSelector('.status-strip[data-task]')
      const m = await measure(p)
      const tag = `${lang} ${w}x${h} several`
      if (m.task !== 'speech') fail(`${tag}: the leading task is ${m.task}, wanted speech`)
      if (m.more !== '+2') fail(`${tag}: the count is "${m.more}"`)
      if (m.rows !== 1 || m.h > 52 || m.wider) fail(`${tag}: ${JSON.stringify(m)}`)
      await p.click('.status-strip[data-task] .ss-more')
      await p.waitForSelector('.task-list .task-row')
      const rows = await p.evaluate(() => [...document.querySelectorAll('.task-list .task-row')].map((r) => { const b = r.getBoundingClientRect(); return { task: r.dataset.task, top: b.top, bottom: b.bottom, left: b.left, right: b.right, cancel: !!r.querySelector('.status-cancel'), rows: new Set([...r.children].map((e) => Math.round(e.getBoundingClientRect().top + e.getBoundingClientRect().height / 2))).size, vh: innerHeight, vw: innerWidth } }))
      if (rows.length !== 2) fail(`${tag}: ${rows.length} listed, wanted 2`)
      for (const r of rows) if (r.rows !== 1 || r.top < 0 || r.bottom > r.vh || r.left < -0.5 || r.right > r.vw + 0.5) fail(`${tag}: a listed row is off: ${JSON.stringify(r)}`)
      if (!rows.find((r) => r.task === 'download')?.cancel) fail(`${tag}: the listed download has no Cancel`)
      if (rows.find((r) => r.task === 'sound')?.cancel) fail(`${tag}: the sound has a Cancel it cannot honour`)
      await p.click('.task-list .task-row[data-task=download] .status-cancel')
      if (JSON.stringify(await p.evaluate(() => window.__c)) !== '["c"]') fail(`${tag}: the listed Cancel did not reach its task`)
      await p.click('.status-strip[data-task] .status-cancel')
      if (JSON.stringify(await p.evaluate(() => window.__c)) !== '["c","a"]') fail(`${tag}: the leading Cancel did not reach its task`)
      await ctx.close()
      console.log(`ok   ${lang} ${w}x${h}: several tasks`)
    }
    {
      // A task next to a warning: the warning stays (here: blur turned off in the Faces panel after a detection is not needed; "blocked" is the unfinished detection's).
      const ctx = await context(390, 844, 'he')
      p = await open(ctx, faces)
      await F.chooseDetect(p, { mode: 'fast' })
      await p.click('.detect-faces')
      await F.waitDetected(p, 600000)
      await p.click('.panel .face >> nth=0')
      await p.waitForFunction(() => ['check', 'blocked'].includes(document.querySelector('.status-strip:not(.task)')?.dataset.state))
      await p.evaluate(() => window.onitTasks.setTask({ id: 'x', kind: 'speech', label: 'מזהה דיבור…', progress: 0.1, onCancel: () => {} }))
      await p.waitForSelector('.status-strip[data-task=speech]')
      const both = await p.evaluate(() => [...document.querySelectorAll('.status-strip')].map((e) => e.dataset.state))
      if (!both.includes('task') || !both.some((s) => s === 'check' || s === 'blocked')) fail('a task hides the warning: ' + both)
      await ctx.close()
      console.log('ok   a task never hides a warning')
    }

    }
    // ---- 3b. tasks next to a privacy warning (check / blocked), in both layouts (sheet=0, sheet=1), with the keyboard up and the "+N" list open:
    // nothing covers the warning, the warning covers nothing, everything is on the screen and the page does not scroll.
    for (const lang of ['he', 'en']) for (const sheet of [1, 0]) for (const mode of (process.env.ONLY === 'c' ? [] : ['one', 'wide', 'list', 'kb'])) {
      if (mode === 'kb' && sheet === 0) continue
      const ctx = await context(360, 640, lang)
      p = await open(ctx, faces, `${base}${sep}taskdemo=1&sheet=${sheet}`)
      await F.chooseDetect(p, { mode: 'fast' })
      await p.click('.detect-faces')
      await F.waitDetected(p, 600000)
      await p.click('.panel .face >> nth=0')
      await p.waitForFunction(() => ['check', 'blocked'].includes(document.querySelector('.status-strip:not(.task)')?.dataset.state))
      // (wide: a wider font than the one here, as on a CI machine: the cards above grow)
      if (mode === 'wide') await p.addStyleTag({ content: '* { letter-spacing: 0.06em !important }' })
      await p.evaluate(([L, many]) => {
        window.onitTasks.setTask({ id: 'x', kind: 'speech', label: L.speech, progress: 0.1, onCancel: () => {} })
        if (many) { window.onitTasks.setTask({ id: 'y', kind: 'sound', label: L.sound, progress: null }); window.onitTasks.setTask({ id: 'z', kind: 'download', label: L.download, progress: 0.3, onCancel: () => {} }) }
      }, [LABEL[lang], mode === 'list' || mode === 'kb'])
      await p.waitForSelector('.status-strip[data-task=speech]')
      if (mode === 'list') { await p.click('.status-strip[data-task] .ss-more'); await p.waitForSelector('.task-list .task-row') }
      if (mode === 'kb') {
        // A text field in the sheet with the focus and the keyboard's room taken off the screen (as sheet.cjs does).
        await p.evaluate(() => { const t = document.createElement('textarea'); t.className = 'kb-probe'; document.querySelector('.side .panel').appendChild(t); t.focus() })
        const c = await p.context().newCDPSession(p)
        await c.send('Emulation.setDeviceMetricsOverride', { width: 360, height: 640 - 300, deviceScaleFactor: 2, mobile: true, screenWidth: 360, screenHeight: 640, screenOrientation: { type: 'portraitPrimary', angle: 0 } })
        await p.waitForTimeout(1200)
      }
      await p.waitForTimeout(500)
      const tag = `${lang} 360x640 sheet=${sheet} ${mode} warning`
      const r = await p.evaluate(() => {
        const rect = (el) => { const b = el.getBoundingClientRect(); return { top: b.top, bottom: b.bottom, left: b.left, right: b.right, h: b.height } }
        const vis = (el) => el && el.getClientRects().length > 0 && getComputedStyle(el).visibility !== 'hidden' && el.getBoundingClientRect().height > 0
        const all = {
          warn: document.querySelector('.status-strip:not(.task):not(.detecting)'),
          task: document.querySelector('.status-strip.task'), list: document.querySelector('.task-list'), alert: document.querySelector('.editor > .alert-strip'),
          screen: document.querySelector('.player .screen'), transport: document.querySelector('.player .transport'), tl: document.querySelector('.player .tl'),
          side: document.querySelector('.editor > .side'), tabs: document.querySelector('.editor .tabs'),
        }
        const got = {}
        for (const k of Object.keys(all)) if (vis(all[k])) got[k] = rect(all[k])
        const priv = [...document.querySelectorAll('.editor > .alert-strip, .alert-row, .player > .detect-reduced, .player > .detect-fast, .player > .detect-selfie, .player > .dn-card, .view .orig-badge, .view .preview-cover, .view .preview-stalled, .editor > .side > .sound-error, .editor > .side > .tpl-run, .editor > .side > .lost-bleeps, .editor > .side > .mask-warn')].filter(vis).map((x) => ({ cls: x.className, ...rect(x) }))
        return { priv, got, vh: innerHeight, vw: innerWidth, scrolls: document.documentElement.scrollHeight > innerHeight + 1 || document.documentElement.scrollWidth > innerWidth + 1, warnState: all.warn?.dataset.state ?? null }
      })
      if (!r.got.warn) fail(`${tag}: the warning is not on the screen (${r.warnState})`)
      if (mode === 'kb' && r.got.task) fail(`${tag}: the task strip takes the room the alerts need with the keyboard up`)
      else if (mode !== 'kb' && !r.got.task) fail(`${tag}: no task strip`)
      if (mode === 'list' && !r.got.list) fail(`${tag}: no list`)
      const names = Object.keys(r.got)
      for (const k of names) { const b = r.got[k]; if (b.top < -0.5 || b.bottom > r.vh + 0.5 || b.left < -0.5 || b.right > r.vw + 0.5) fail(`${tag}: ${k} is off the screen ${JSON.stringify(b)}`) }
      // What may not touch the warning, the task strip and the list: each other, the video, the transport, the timeline, the alert strip, the tab row, the tool sheet.
      const must = ['warn', 'task', 'list'].filter((k) => r.got[k])
      for (const a of must) for (const k of names) {
        if (k === a || (a === 'task' && k === 'list') || (a === 'list' && k === 'task') || (a === 'list' && ['screen', 'transport', 'side', 'tabs', 'tl'].includes(k))) continue
        const A = r.got[a], B = r.got[k]
        if (Math.min(A.bottom, B.bottom) - Math.max(A.top, B.top) > 1 && Math.min(A.right, B.right) - Math.max(A.left, B.left) > 1) fail(`${tag}: ${a} ${JSON.stringify(A)} overlaps ${k} ${JSON.stringify(B)} :: ${JSON.stringify(r.got)}`)
      }
      if (mode !== 'kb' && !r.priv.some((x) => /detect-/.test(x.cls))) fail(`${tag}: no detection caveat on the screen to check against`)
      // The list (and the task strip and the warning) never touch a privacy line: the caveats, the badge, the alert cards.
      for (const a of ['list', 'task', 'warn']) if (r.got[a]) for (const q of r.priv) {
        const A = r.got[a]
        if (Math.min(A.bottom, q.bottom) - Math.max(A.top, q.top) > 1) fail(`${tag}: ${a} ${JSON.stringify(A)} covers the privacy line ${q.cls} ${JSON.stringify(q)}`)
      }
      if (r.scrolls) fail(`${tag}: the page scrolls`)
      if (mode === 'list') {
        // Escape closes the list, and it stays closed when the tasks end and two come again.
        await p.waitForTimeout(200) // (the listeners are set after the paint)
        await p.keyboard.press('Escape')
        await p.waitForSelector('.task-list', { state: 'detached', timeout: 3000 }).catch(() => fail(`${tag}: Escape does not close the list`))
        await p.click('.status-strip[data-task] .ss-more'); await p.waitForSelector('.task-list'); await p.waitForTimeout(200)
        await p.evaluate(() => { window.__ev = []; for (const t of ['pointerdown', 'mousedown', 'touchstart', 'click']) window.addEventListener(t, (e) => window.__ev.push(t + ':' + e.target.tagName), true) })
        await p.mouse.click(5, 5) // a tap outside
        await p.waitForSelector('.task-list', { state: 'detached', timeout: 3000 }).catch(async () => fail(`${tag}: a tap outside does not close the list ${await p.evaluate(() => window.__ev.join())}`))
        await p.click('.status-strip[data-task] .ss-more'); await p.waitForSelector('.task-list')
        await p.evaluate(() => { for (const id of ['x', 'y', 'z']) window.onitTasks.endTask(id) })
        await p.evaluate(() => { for (const [id, kind] of [['a', 'speech'], ['b', 'sound']]) window.onitTasks.setTask({ id, kind, label: '…', progress: 0.2 }) })
        await p.waitForSelector('.status-strip[data-task]')
        if (await p.$('.task-list')) fail(`${tag}: the list opens by itself with the next tasks`)
      }
      await ctx.close()
      console.log(`ok   ${tag}`)
    }

    // ---- 3c. cancelling the camera-motion measurement from the strip puts the stabilize level back to none (as the card's Cancel did)
    {
      const ctx = await context(390, 844, 'he')
      p = await open(ctx, faces)
      await p.click('.tabs [data-g=edit]'); await p.waitForTimeout(400)
      if (await p.$('.panel-head [data-sub=steady]')) { await p.click('.panel-head [data-sub=steady]'); await p.waitForTimeout(300) }
      await p.click('.stabilize button >> nth=1')
      await p.waitForSelector('.status-strip[data-task=motion]', { timeout: 30000 })
      await p.click('.status-strip[data-task=motion] .status-cancel')
      await p.waitForSelector('.status-strip[data-task=motion]', { state: 'detached', timeout: 10000 })
      await p.waitForTimeout(300)
      const on = await p.$$eval('.stabilize button', (b) => b.map((x, i) => (x.classList.contains('on') ? i : -1)).filter((i) => i >= 0))
      if (on.length !== 1 || on[0] !== 0) fail('stabilize: the level is still on after Cancel in the strip: ' + on)
      await ctx.close()
      console.log('ok   stabilize: Cancel in the strip puts the level back')
    }

    // ---- 3d. the "+N" list never covers a privacy element, and does not open at all where no band of the screen is free of them (lib/freeband.ts):
    // (a) every band covered (a privacy element over the whole screen is put in): "+N" opens nothing; take it away and "+N" opens the list;
    // (b) a phone on its side (740x300) and a phone with the keyboard-high screen (360x320): "+N" either opens a list that covers no privacy element and is on the screen, or nothing.
    {
      const PRIV = '.player > .detect-reduced, .player > .detect-fast, .player > .detect-selfie, .player > .dn-card, .player > .status-strip:not(.task):not(.detecting), .editor > .alert-strip, .editor > .side > .sound-error, .editor > .side > .tpl-run, .editor > .side > .lost-bleeps, .editor > .side > .mask-warn, .view .orig-badge, .view .preview-cover, .view .preview-stalled'
      const setMany = (pg, lang) => pg.evaluate(([L]) => {
        for (const [id, kind] of [['x', 'speech'], ['y', 'sound'], ['z', 'download']]) window.onitTasks.setTask({ id, kind, label: L[kind], progress: kind === 'sound' ? null : 0.3, onCancel: kind === 'sound' ? undefined : () => {} })
      }, [LABEL[lang]])
      const listState = (pg) => pg.evaluate((PRIV) => {
        const list = document.querySelector('.task-list')
        const more = document.querySelector('.status-strip[data-task] .ss-more')
        const out = { list: !!list, expanded: more?.getAttribute('aria-expanded') ?? null, hidden: false, off: false, over: [] }
        if (!list) return out
        const r = list.getBoundingClientRect()
        out.hidden = getComputedStyle(list).visibility === 'hidden' || r.height === 0
        out.off = r.top < -0.5 || r.bottom > innerHeight + 0.5 || r.left < -0.5 || r.right > innerWidth + 0.5
        for (const e of document.querySelectorAll(PRIV)) { const b = e.getBoundingClientRect(); if (b.height > 0 && b.width > 0 && Math.min(r.bottom, b.bottom) - Math.max(r.top, b.top) > 1) out.over.push(e.className.toString().slice(0, 30)) }
        return out
      }, PRIV)
      for (const lang of ['he', 'en']) {
        // (a)
        {
          const ctx = await context(360, 640, lang)
          p = await open(ctx, faces)
          await setMany(p, lang)
          await p.waitForSelector('.status-strip[data-task=speech]')
          await p.evaluate(() => { const d = document.createElement('div'); d.className = 'alert-strip cover-all'; d.style.cssText = 'position:fixed;left:0;right:0;top:0;bottom:0;pointer-events:none;background:transparent'; document.querySelector('.editor').appendChild(d) })
          await p.click('.status-strip[data-task] .ss-more')
          await p.waitForTimeout(700)
          let st = await listState(p)
          if (st.list || st.expanded !== 'false') fail(`${lang} 3d (a): the list opened with no free band: ${JSON.stringify(st)}`)
          await p.evaluate(() => document.querySelector('.cover-all').remove())
          await p.click('.status-strip[data-task] .ss-more')
          await p.waitForSelector('.task-list .task-row', { timeout: 3000 }).catch(() => fail(`${lang} 3d (a): the list does not open once a band is free`))
          st = await listState(p)
          if (st.hidden || st.off || st.over.length) fail(`${lang} 3d (a): the list is ${JSON.stringify(st)}`)
          // The cover comes back while the list is open: the list goes.
          await p.evaluate(() => { const d = document.createElement('div'); d.className = 'alert-strip cover-all'; d.style.cssText = 'position:fixed;left:0;right:0;top:0;bottom:0;pointer-events:none;background:transparent'; document.querySelector('.editor').appendChild(d) })
          await p.waitForSelector('.task-list', { state: 'detached', timeout: 3000 }).catch(() => fail(`${lang} 3d (a): the list stays over a privacy element that came up`))
          await ctx.close()
        }
        // (b) a phone with the keyboard up: the screen stays upright, the window shrinks (as Android's resizes-content does; a phone on its side has the rotate gate instead).
        for (const [w, h, kb] of [[360, 640, 300], [360, 640, 380], [412, 915, 560]]) {
          const ctx = await context(w, h, lang)
          p = await open(ctx, faces)
          await setMany(p, lang)
          await p.waitForSelector('.status-strip[data-task=speech]')
          const cdp = await p.context().newCDPSession(p)
          await cdp.send('Emulation.setDeviceMetricsOverride', { width: w, height: h - kb, deviceScaleFactor: 2, mobile: true, screenWidth: w, screenHeight: h, screenOrientation: { type: 'portraitPrimary', angle: 0 } })
          await p.waitForTimeout(800)
          if (!(await p.$('.status-strip[data-task] .ss-more'))) { console.log(`ok   ${lang} ${w}x${h - kb}: no "+N" button at this height`); await ctx.close(); continue }
          await p.click('.status-strip[data-task] .ss-more')
          await p.waitForTimeout(700)
          const st = await listState(p)
          if (st.list && (st.hidden || st.off || st.over.length)) fail(`${lang} 3d (b) ${w}x${h - kb}: the list is open but wrong: ${JSON.stringify(st)}`)
          if (!st.list && st.expanded !== 'false') fail(`${lang} 3d (b) ${w}x${h - kb}: no list but the button says it is open: ${JSON.stringify(st)}`)
          console.log(`ok   ${lang} ${w}x${h - kb}: the "+N" list ${st.list ? 'opens clear of the privacy elements' : 'does not open (no free band)'}`)
          await ctx.close()
        }
      }
      console.log('ok   the "+N" list and the free band')
    }

    // ---- 4. reduced motion: the icon stands still and only breathes
    {
      const ctx = await context(390, 844, 'he', { reducedMotion: 'reduce' })
      p = await open(ctx, faces)
      await p.evaluate(() => window.onitTasks.setTask({ id: 'r', kind: 'speech', label: 'מזהה דיבור…', progress: null, onCancel: () => {} }))
      await p.waitForSelector('.status-strip[data-task=speech]')
      const r = await p.evaluate(() => ({ svg: getComputedStyle(document.querySelector('.status-strip .task-ic')).animationName, parts: [...document.querySelectorAll('.status-strip .task-ic *')].map((e) => getComputedStyle(e).animationName).filter((n) => n !== 'none') }))
      if (r.svg !== 'ti-breathe' || r.parts.length) fail('reduced motion: ' + JSON.stringify(r))
      await ctx.close()
      console.log('ok   reduced motion: a still icon that breathes')
    }

    // ---- 2. the real tasks, in Hebrew and English at 390x844
    for (const lang of ['he', 'en']) {
      // The engine loads: its file is held back, so "Turn on" comes before the detector is made.
      {
        const ctx = await context(390, 844, lang)
        await ctx.route(/\/models\/retinaface_fp32\.onnx$/, async (r) => { await new Promise((res) => setTimeout(res, 5000)); r.continue().catch(() => {}) })
        p = await open(ctx, faces)
        await p.click('.status-on')
        await p.waitForSelector('.status-strip[data-task=engine]', { timeout: 30000 })
        const m = await measure(p)
        if (m.g !== 'faces' || !m.icon.includes('ti-engine') || m.iconColor !== m.want || m.rows !== 1 || m.cut || !m.cancel) fail(`${lang} engine: ${JSON.stringify(m)}`)
        if (lang === 'he') await p.screenshot({ path: `${out}/engine_${lang}.png` })
        // Then the detection itself, Cancel in the strip.
        await p.waitForSelector('.status-strip[data-task=faces]', { timeout: 120000 })
        const d = await measure(p)
        if (!d.icon.includes('ti-faces') || d.iconColor !== d.want || d.rows !== 1 || d.cut || !/^\d+%$/.test(d.pct ?? '')) fail(`${lang} faces: ${JSON.stringify(d)}`)
        if (lang === 'he') await p.screenshot({ path: `${out}/faces_${lang}.png` })
        if ((await p.getAttribute('.status-strip[data-task=faces]', 'data-state')) !== 'detecting') fail(`${lang} faces: the strip is not the detecting state`)
        await p.click('.status-strip[data-task=faces] .status-cancel')
        await p.waitForFunction(() => document.querySelector('.status-strip')?.dataset.state !== 'detecting', null, { timeout: 30000 })
        if (await p.$('.status-strip[data-task=faces], .status-strip[data-task=engine]')) fail(`${lang}: Cancel left the detection strip`)
        await ctx.close()
        console.log(`ok   ${lang}: engine, faces and Cancel`)
      }
      // Speech: the model never arrives (the host is held), so the phase has no percent. The sheet points to the strip; Cancel in the strip ends it.
      {
        const ctx = await context(390, 844, lang)
        await ctx.route(/huggingface\.co|\.hf\.co/, () => {})
        p = await open(ctx, speech, `${base}${sep}taskdemo=1&subsmodel=base&subswatch=60`, 'subs')
        await p.waitForSelector('.subs-create')
        await p.click('.subs-create')
        await p.waitForSelector('.status-strip[data-task=speech]', { timeout: 30000 })
        const m = await measure(p)
        if (m.g !== 'subs' || !m.icon.includes('ti-speech') || m.iconColor !== m.want || m.rows !== 1 || m.cut || !m.cancel) fail(`${lang} speech: ${JSON.stringify(m)}`)
        if (!(await p.$('.speech-pointer')) || (await p.$('.subs-sheet .progress, .card .progress'))) fail(`${lang} speech: the sheet has its own bar or no pointer`)
        // (The text lines of the icon are all in view about 1.6 s into its loop.)
        await p.waitForTimeout(1600)
        if (lang === 'he') await p.screenshot({ path: `${out}/speech_${lang}.png` })
        await p.click('.status-strip[data-task=speech] .status-cancel')
        await p.waitForSelector('.status-strip[data-task=speech]', { state: 'detached', timeout: 10000 })
        await p.waitForSelector('.subs-create', { timeout: 10000 })
        if (await p.$('.status-strip[data-task=speech], .speech-pointer')) fail(`${lang} speech: Cancel left the task`)
        await ctx.close()
        console.log(`ok   ${lang}: speech and Cancel`)
      }
      // Background removal: the people are found over the whole video.
      {
        const ctx = await context(390, 844, lang)
        p = await open(ctx, peopleVideo, `${base}${sep}taskdemo=1`, 'picture')
        await p.click('.find-people')
        await p.waitForSelector('.status-strip[data-task=background]', { timeout: 30000 })
        const m = await measure(p)
        if (m.g !== 'picture' || !m.icon.includes('ti-background') || m.iconColor !== m.want || m.rows !== 1 || m.cut || !m.cancel) fail(`${lang} background: ${JSON.stringify(m)}`)
        if (!(await p.$('.picture-pointer'))) fail(`${lang} background: the card does not point to the strip`)
        if (lang === 'he') await p.screenshot({ path: `${out}/background_${lang}.png` })
        await p.click('.status-strip[data-task=background] .status-cancel')
        await p.waitForSelector('.status-strip[data-task=background]', { state: 'detached', timeout: 10000 })
        await ctx.close()
        console.log(`ok   ${lang}: background removal and Cancel`)
      }
    }
    console.log('PASS')
  } catch (e) {
    if (p) await p.screenshot({ path: `${out}/failure.png` }).catch(() => {})
    console.log(logs.filter((l) => !/adapters|GL Driver|onnxruntime/.test(l)).slice(-8).join('\n'))
    console.error('FAIL', e.message)
    process.exitCode = 1
  } finally {
    await b.close()
  }
})()
