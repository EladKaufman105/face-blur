// Every background task shows in one place: the strip under the video (the one face detection has), as one line: an animated icon in its feature's color,
// the big percent (none when the task has none), what it does, Cancel; with several tasks the strip is a deck of cards to swipe through (one card's height and the next card's edge under it).
//  1. each kind of task (injected through ?taskdemo) shows with its own icon class and its feature's color, in one line at 360x640 and 390x844, in Hebrew and English;
//  2. the real tasks: loading the detection engine, face detection (Cancel works), speech recognition (the sheet only points to the strip; Cancel works), background removal;
//  3. several tasks at once: a deck (the leading task in front, 6 px of the next one under it, 4 more for a third), a swipe up or down or the up and down arrow keys go round it both ways (sideways does nothing), each card with its own Cancel, one height for all the cards; a tap elsewhere changes nothing; a warning (check, blocked) is never hidden by a task;
//  5. the deck under a finger (real touches): the two cards joined, one to one, never a bare pixel, in the drag (also far past a card), the settle, a drag that takes over and a task that ends meanwhile;
//  4. reduced motion: the icon stands still and only breathes.
// Run: node tests/tasks.cjs <url> <video with faces> <video with speech> <video with people> <out dir>
const { chromium } = require('playwright')
const F = require('./flow.cjs')
const { swipe } = require('./touch.cjs')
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
  const row = st.querySelector('.ts-card.cur') ?? st // a deck: the front card's line
  const kids = [...row.children].map((e) => e.getBoundingClientRect())
  const lab = row.querySelector('.ss-label')
  const hint = row.querySelector('.ss-hint')
  const ic = row.querySelector('.task-ic')
  const cutOf = (e) => !!e && (e.scrollWidth > e.clientWidth + 1 || e.getBoundingClientRect().bottom > row.getBoundingClientRect().bottom + 0.5 || e.getBoundingClientRect().top < row.getBoundingClientRect().top - 0.5)
  const probe = document.createElement('i'); probe.style.color = `var(${TOKEN[st.dataset.g]})`; document.body.appendChild(probe)
  const want = getComputedStyle(probe).color; probe.remove()
  return {
    task: st.dataset.task, g: st.dataset.g, h: r.height, rows: new Set(kids.map((k) => Math.round(k.top + k.height / 2))).size,
    right: r.right, left: r.left, vw: innerWidth, wider: document.documentElement.scrollWidth > innerWidth,
    cut: lab ? cutOf(lab) || cutOf(hint) : null, text: lab?.textContent ?? '', pct: row.querySelector('.ss-pct')?.textContent ?? null,
    icon: ic?.getAttribute('class') ?? null, iconColor: ic ? getComputedStyle(ic).color : null, want,
    cancel: !!row.querySelector('.status-cancel'), count: st.dataset.count ?? null,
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
      // Every word is whole: a hint that doesn't fit beside its label takes a second line inside the same 48 px; only words longer than that make the strip grow.
      const h2 = lang === 'he' ? 'קטע 48/48 · עוד כמה שניות' : 'Part 48/48 · about 128:50 min left'
      for (const [kind, label] of Object.entries(LABEL[lang])) {
        await p.evaluate(([kind, label, hint]) => window.onitTasks.setTask({ id: 'long', kind, label, hint, progress: 0.99, onCancel: () => {} }), [kind, label, h2])
        await p.waitForSelector(`.status-strip[data-task=${kind}]`)
        const lm = await measure(p)
        if (lm.cut || lm.wider || lm.rows !== 1 || lm.h > 48.5) fail(`${lang} ${w}x${h} ${kind} with a long hint: ${JSON.stringify(lm)}`)
        await p.evaluate(() => window.onitTasks.endTask('long'))
        await p.waitForSelector('.status-strip[data-task]', { state: 'detached' })
      }
      await p.evaluate(() => window.onitTasks.setTask({ id: 'long', kind: 'speech', label: 'מזהה דיבור ומכין את הקול לקריאה ארוכה מאוד מאוד, ארוכה יותר משורה אחת ואפילו יותר משתי שורות שלמות…', hint: '1234 / 5678 MB מתוך הרבה', progress: 0.5, onCancel: () => {} }))
      await p.waitForSelector('.status-strip[data-task=speech]')
      const lm = await measure(p)
      if (lm.cut || lm.wider || lm.h <= 48) fail(`${lang} ${w}x${h}: a very long label is cut: ${JSON.stringify(lm)}`)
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
      if (m.count !== '3') fail(`${tag}: the count is "${m.count}"`)
      if (m.rows !== 1 || m.cut || Math.abs(m.h - 58) > 1 || m.wider) fail(`${tag}: ${JSON.stringify(m)}`)
      const cur = () => p.evaluate(() => { const st = document.querySelector('.status-strip.stack'); return { i: Number(st.dataset.i), task: st.dataset.task, cardCancel: !!st.querySelector('.ts-card.cur .status-cancel') } })
      // The first card leads; its own Cancel reaches its own task.
      if ((await cur()).i !== 0) fail(`${tag}: the stack does not start on the leading task`)
      await p.click('.status-strip.stack .ts-card.cur .status-cancel')
      if (JSON.stringify(await p.evaluate(() => window.__c)) !== '["a"]') fail(`${tag}: the leading Cancel did not reach its task`)
      // (The cancelled one is still a card in this demo: it is not removed by the page.) Then the sound (no Cancel it cannot honour), then the download.
      await p.$eval('.status-strip.stack .ts-next', (b) => b.click()); await p.waitForTimeout(350)
      let c = await cur()
      if (c.i !== 1 || c.task !== 'sound' || c.cardCancel) fail(`${tag}: the second card is ${JSON.stringify(c)}`)
      await p.$eval('.status-strip.stack .ts-next', (b) => b.click()); await p.waitForTimeout(350)
      c = await cur()
      if (c.i !== 2 || c.task !== 'download' || !c.cardCancel) fail(`${tag}: the third card is ${JSON.stringify(c)}`)
      await p.click('.status-strip.stack .ts-card.cur .status-cancel')
      if (JSON.stringify(await p.evaluate(() => window.__c)) !== '["a","c"]') fail(`${tag}: the listed Cancel did not reach its task`)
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
    for (const lang of ['he', 'en']) for (const sheet of [1, 0]) for (const mode of (process.env.ONLY && process.env.ONLY !== 'b' ? [] : (process.env.MODES || 'one,wide,stack,kb').split(','))) {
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
      }, [LABEL[lang], mode === 'stack' || mode === 'kb'])
      await p.waitForSelector('.status-strip[data-task=speech]')
      if (mode === 'stack') { await p.waitForSelector('.status-strip.stack'); await swipe(p, '.status-strip.stack .ts-view', 0, -40); if ((await p.getAttribute('.status-strip.stack', 'data-i')) !== '1') fail(`${tag}: the swipe did not bring the next card`) }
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
          task: document.querySelector('.status-strip.task'), alert: document.querySelector('.editor > .alert-strip'),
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
      const names = Object.keys(r.got)
      for (const k of names) { const b = r.got[k]; if (b.top < -0.5 || b.bottom > r.vh + 0.5 || b.left < -0.5 || b.right > r.vw + 0.5) fail(`${tag}: ${k} is off the screen ${JSON.stringify(b)}`) }
      // What may not touch the warning, the task strip and the list: each other, the video, the transport, the timeline, the alert strip, the tab row, the tool sheet.
      const must = ['warn', 'task'].filter((k) => r.got[k])
      for (const a of must) for (const k of names) {
        if (k === a) continue
        const A = r.got[a], B = r.got[k]
        if (Math.min(A.bottom, B.bottom) - Math.max(A.top, B.top) > 1 && Math.min(A.right, B.right) - Math.max(A.left, B.left) > 1) fail(`${tag}: ${a} ${JSON.stringify(A)} overlaps ${k} ${JSON.stringify(B)} :: ${JSON.stringify(r.got)}`)
      }
      if (mode !== 'kb' && !r.priv.some((x) => /detect-/.test(x.cls))) fail(`${tag}: no detection caveat on the screen to check against`)
      // The task strip (and the warning) never touch a privacy line: the caveats, the badge, the alert cards.
      for (const a of ['task', 'warn']) if (r.got[a]) for (const q of r.priv) {
        const A = r.got[a]
        if (Math.min(A.bottom, q.bottom) - Math.max(A.top, q.top) > 1) fail(`${tag}: ${a} ${JSON.stringify(A)} covers the privacy line ${q.cls} ${JSON.stringify(q)}`)
      }
      if (r.scrolls) fail(`${tag}: the page scrolls`)
      if (mode === 'stack') {
        // A tap anywhere else (the video, the corner, the tabs) changes nothing: the stack stays on its card, and the strip keeps its place and its height.
        const before = r.got.task
        await p.mouse.click(5, 5)
        await p.touchscreen.tap(r.got.screen ? (r.got.screen.left + r.got.screen.right) / 2 : 180, r.got.screen ? (r.got.screen.top + r.got.screen.bottom) / 2 : 100)
        await p.waitForTimeout(400)
        if ((await p.getAttribute('.status-strip.stack', 'data-i')) !== '1') fail(`${tag}: a tap elsewhere moved the stack`)
        const after = await p.evaluate(() => { const b = document.querySelector('.status-strip.stack').getBoundingClientRect(); return { top: b.top, bottom: b.bottom } })
        if (Math.abs(after.top - before.top) > 1 || Math.abs(after.bottom - before.bottom) > 1) fail(`${tag}: the strip moved ${JSON.stringify({ before, after })}`)
      }
      await ctx.close()
      console.log(`ok   ${tag}`)
    }

    // ---- 3e. many tasks (9) stacked in one strip and a privacy alert: the strip keeps its one row (48 px), and whatever happens (the alert is already up when the tasks come, or comes up under the stack) the alert strip is whole
    // (nothing cut, its rows on the screen), the caveat stays on the screen, the video keeps its room.
    for (const sheet of (process.env.ONLY && process.env.ONLY !== 'e' ? [] : [1, 0])) for (const alertFirst of [true, false]) {
      const ctx = await context(360, 640, 'he')
      p = await open(ctx, faces, `${base}${sep}taskdemo=1&sheet=${sheet}`)
      await F.chooseDetect(p, { mode: 'fast' })
      await p.click('.detect-faces')
      await F.waitDetected(p, 600000)
      const tag = `he 360x640 sheet=${sheet} ${alertFirst ? 'alert then tasks' : 'tasks then alert'}`
      const nine = () => p.evaluate(() => { const K = ['speech', 'sound', 'download', 'translate', 'speakers', 'background', 'motion', 'template', 'engine']; K.forEach((kind, i) => window.onitTasks.setTask({ id: 'm' + i, kind, label: '…' + kind, progress: 0.2 + i / 20, onCancel: () => {} })) })
      const alertUp = async () => { await p.click('.panel .face >> nth=0'); await p.waitForFunction(() => ['check', 'blocked'].includes(document.querySelector('.status-strip:not(.task):not(.detecting)')?.dataset.state)) }
      if (alertFirst) await alertUp()
      await nine()
      await p.waitForSelector('.status-strip.stack')
      if (!alertFirst) await alertUp()
      await swipe(p, '.status-strip.stack .ts-view', 0, -40)
      await p.waitForTimeout(1200)
      const r = await p.evaluate(() => {
        const rc = (e) => { const b = e.getBoundingClientRect(); return { top: b.top, bottom: b.bottom, left: b.left, right: b.right, h: b.height } }
        const al = document.querySelector('.editor > .alert-strip')
        const st = document.querySelector('.status-strip.stack')
        return {
          stack: st ? { ...rc(st), n: Number(st.dataset.count), i: Number(st.dataset.i), edges: st.querySelectorAll('.ts-edge').length, buttons: [...st.querySelectorAll('.ts-next, .ts-prev')].map((b) => b.textContent) } : null,
          alert: al && al.getBoundingClientRect().height > 0 ? { ...rc(al), cut: al.scrollHeight > al.clientHeight + 1, rows: [...al.querySelectorAll('.alert-row')].map(rc) } : null,
          caveats: [...document.querySelectorAll('.player > .detect-reduced, .player > .detect-fast, .player > .detect-selfie')].filter((e) => e.getBoundingClientRect().height > 0).map(rc),
          warn: document.querySelector('.status-strip:not(.task):not(.detecting)') ? rc(document.querySelector('.status-strip:not(.task):not(.detecting)')) : null,
          screenH: document.querySelector('.player .screen')?.getBoundingClientRect().height ?? 0, vh: innerHeight, scrolls: document.documentElement.scrollHeight > innerHeight + 1,
        }
      })
      if (!r.stack || r.stack.n !== 9 || r.stack.i !== 1) fail(`${tag}: the stack is ${JSON.stringify(r.stack)}`)
      if (r.stack.h > 59) fail(`${tag}: nine tasks make the strip ${r.stack.h}px high, not one card and two edges`)
      if (r.stack.edges !== 2 || !r.stack.buttons[0]?.includes('2') || !r.stack.buttons[0]?.includes('9')) fail(`${tag}: nine tasks: ${r.stack.edges} edges, the buttons ${r.stack.buttons}`)
      if (r.alert) {
        if (r.alert.cut) fail(`${tag}: the alert strip is cut (${JSON.stringify(r.alert)})`)
        for (const row of r.alert.rows) if (row.h < 20 || row.top < r.alert.top - 1 || row.bottom > r.alert.bottom + 1 || row.bottom > r.vh + 0.5) fail(`${tag}: an alert row is out of view ${JSON.stringify({ row, alert: r.alert })}`)
      }
      for (const c of r.caveats) if (c.top < -0.5 || c.bottom > r.vh + 0.5) fail(`${tag}: a caveat is off the screen ${JSON.stringify(c)}`)
      if (r.warn && (r.warn.top < -0.5 || r.warn.bottom > r.vh + 0.5)) fail(`${tag}: the warning is off the screen ${JSON.stringify(r.warn)}`)
      if (r.screenH < 40) fail(`${tag}: the video has no room with the stack (${r.screenH}px)`)
      if (sheet === 1 && r.scrolls) fail(`${tag}: the page scrolls`)
      await ctx.close()
      console.log(`ok   ${tag}: the deck is one card high, alerts whole`)
    }

    if (!process.env.ONLY || process.env.ONLY === 'c') // ---- 3c. cancelling the camera-motion measurement from the strip puts the stabilize level back to none (as the card's Cancel did)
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

    // ---- 3d. the task stack: three tasks as cards one on top of the other, in the flow under the video, in both layouts (sheet=0 and sheet=1), both phones, both languages. A swipe up or down, a swipe sideways, a tap on the dots and the
    // arrow keys bring the next or the previous card; each card has its own icon, percent and Cancel; the strip's height and everything around it stay exactly where they were (no layout jump, the video does not shrink or grow); a tap
    // elsewhere changes nothing; nothing is covered or off the screen; roles and labels are those of a carousel.
    for (const lang of ['he', 'en']) for (const sheet of [1, 0]) for (const [w, h] of (process.env.ONLY && process.env.ONLY !== 'stack' ? [] : SIZES)) {
      const ctx = await context(w, h, lang)
      p = await open(ctx, faces, `${base}${sep}taskdemo=1&sheet=${sheet}`)
      const tag = `${lang} ${w}x${h} sheet=${sheet} stack`
      const geo = () => p.evaluate(() => {
        const rc = (e) => { const b = e.getBoundingClientRect(); return { top: b.top, bottom: b.bottom, left: b.left, right: b.right, h: b.height } }
        const strip = document.querySelector('.status-strip[data-task]')
        const others = ['.player .screen', '.player .transport', '.player .tl', '.editor > .side', '.editor .tabs', '.editor > .alert-strip'].map((s) => [s, document.querySelector(s)]).filter(([, e]) => e && e.getBoundingClientRect().height > 0).map(([s, e]) => [s, rc(e)])
        return { strip: rc(strip), others, vh: innerHeight, vw: innerWidth, scrolls: document.documentElement.scrollHeight > innerHeight + 1 || document.documentElement.scrollWidth > innerWidth + 1 }
      })
      await p.evaluate(() => window.onitTasks.setTask({ id: 'x', kind: 'speech', label: 'מזהה דיבור…', progress: 0.3, onCancel: () => {} }))
      await p.waitForSelector('.status-strip[data-task=speech]')
      await p.waitForTimeout(500)
      const g0 = await geo() // one task: the reference for every height
      await p.evaluate(([L]) => {
        window.__c = []
        for (const [id, kind] of [['y', 'sound'], ['z', 'download']]) window.onitTasks.setTask({ id, kind, label: L[kind], progress: kind === 'sound' ? null : 0.3, onCancel: kind === 'sound' ? undefined : () => window.__c.push(id) })
        window.onitTasks.setTask({ id: 'x', kind: 'speech', label: L.speech, progress: 0.3, onCancel: () => window.__c.push('x') })
      }, [LABEL[lang]])
      await p.waitForSelector('.status-strip.stack')
      await p.waitForTimeout(700)
      const same = (a, b, what) => {
        if (Math.abs(a.strip.h - b.strip.h) > 0.5 || Math.abs(a.strip.top - b.strip.top) > 0.5) fail(`${tag}: ${what}: the strip changed ${JSON.stringify([a.strip, b.strip])}`)
        for (const [n, o] of a.others) { const q = b.others.find(([m]) => m === n)?.[1]; if (!q || Math.abs(q.top - o.top) > 0.5 || Math.abs(q.bottom - o.bottom) > 0.5) fail(`${tag}: ${what}: ${n} moved ${JSON.stringify([o, q])}`) }
        if (a.others.length !== b.others.length) fail(`${tag}: ${what}: a part of the screen came or went`)
      }
      const g1 = await geo()
      // The deck is one card and the two edges under it: 10 px more than one task, taken from the room around it.
      if (Math.abs(g1.strip.h - g0.strip.h - 10) > 0.5) fail(`${tag}: three tasks make the strip ${g1.strip.h}px (one task ${g0.strip.h}px)`)
      if (g1.scrolls) fail(`${tag}: the page scrolls`)
      const info = () => p.evaluate(() => { const st = document.querySelector('.status-strip.stack'); return { i: Number(st.dataset.i), n: Number(st.dataset.count), task: st.dataset.task, role: st.getAttribute('role'), rd: st.getAttribute('aria-roledescription'), label: st.getAttribute('aria-label'), edges: st.querySelectorAll('.ts-edge').length, dots: st.querySelectorAll('.pg-dots, .ss-pager').length, next: st.querySelector('.ts-next')?.textContent, prev: st.querySelector('.ts-prev')?.textContent, cards: [...st.querySelectorAll('.ts-card')].map((c) => ({ cur: c.classList.contains('cur'), hidden: c.getAttribute('aria-hidden'), inert: c.inert, label: c.getAttribute('aria-label'), rd: c.getAttribute('aria-roledescription'), cancel: !!c.querySelector('.status-cancel'), pct: c.querySelector('.ss-pct')?.textContent ?? null, ic: !!c.querySelector('.task-ic') })) } })
      let n = await info()
      if (n.role !== 'group' || n.rd !== (lang === 'he' ? 'קרוסלה' : 'carousel') || !n.label) fail(`${tag}: not a carousel group ${JSON.stringify(n)}`)
      if (n.n !== 3 || n.edges !== 2 || n.dots !== 0 || n.i !== 0 || n.task !== 'speech') fail(`${tag}: start ${JSON.stringify(n)}`)
      if (n.cards.length !== 3 || n.cards.some((c, k) => c.cur !== (k === 0) || (k > 0 && (c.hidden !== 'true' || !c.inert)) || !c.label || !c.rd || !c.ic)) fail(`${tag}: cards ${JSON.stringify(n.cards)}`)
      if (n.cards[0].pct !== '30%' || !n.cards[0].cancel || n.cards[1].cancel || !n.cards[2].cancel || n.cards[1].pct !== null) fail(`${tag}: each card has its own percent and Cancel ${JSON.stringify(n.cards)}`)
      if (!/3/.test(n.next ?? '') || !/3/.test(n.prev ?? '')) fail(`${tag}: next and previous have no name for the count: ${n.next} / ${n.prev}`)
      // up: next, down: previous; sideways is not the deck's
      await swipe(p, '.status-strip.stack .ts-view', 0, -40); n = await info(); if (n.i !== 1 || n.task !== 'sound') fail(`${tag}: a swipe up gave ${JSON.stringify(n)}`)
      same(g1, await geo(), 'after a swipe up')
      await swipe(p, '.status-strip.stack .ts-view', 0, 40); n = await info(); if (n.i !== 0) fail(`${tag}: a swipe down gave ${n.i}`)
      await swipe(p, '.status-strip.stack .ts-view', 150, 0); n = await info(); if (n.i !== 0) fail(`${tag}: a swipe sideways (right) gave ${n.i}`)
      await swipe(p, '.status-strip.stack .ts-view', -150, 0); n = await info(); if (n.i !== 0) fail(`${tag}: a swipe sideways (left) gave ${n.i}`)
      await swipe(p, '.status-strip.stack .ts-view', 0, 40); n = await info(); if (n.i !== 2) fail(`${tag}: before the first card comes the last, got ${n.i}`)
      await swipe(p, '.status-strip.stack .ts-view', 0, -40); n = await info(); if (n.i !== 0) fail(`${tag}: after the last card comes the first, got ${n.i}`)
      await swipe(p, '.status-strip.stack .ts-view', 0, -8, { wait: 700 }); n = await info(); if (n.i !== 0) fail(`${tag}: a tiny move changed the card to ${n.i}`)
      // The next and previous actions (for a screen reader and switch access) go round; the arrow keys do as well.
      const act = async (sel) => { await p.$eval(`.status-strip.stack ${sel}`, (b) => b.click()); await p.waitForTimeout(350) }
      await act('.ts-next'); n = await info(); if (n.i !== 1) fail(`${tag}: next gave ${n.i}`)
      await act('.ts-prev'); await act('.ts-prev'); n = await info(); if (n.i !== 2) fail(`${tag}: previous does not go round (${n.i})`)
      await act('.ts-next'); n = await info(); if (n.i !== 0) fail(`${tag}: next does not go round (${n.i})`)
      await p.focus('.status-strip.stack')
      const press = async (k) => { await p.keyboard.press(k); await p.waitForTimeout(350) }
      await press('ArrowDown'); n = await info(); if (n.i !== 1) fail(`${tag}: ArrowDown gave ${n.i}`)
      await press('End'); n = await info(); if (n.i !== 2) fail(`${tag}: End gave ${JSON.stringify(n)}`)
      await press('ArrowRight'); await press('ArrowLeft'); n = await info(); if (n.i !== 2) fail(`${tag}: the sideways arrows moved the deck to ${n.i}`)
      await press('ArrowUp'); n = await info(); if (n.i !== 1) fail(`${tag}: ArrowUp gave ${n.i}`)
      await press('ArrowUp'); await press('ArrowUp'); n = await info(); if (n.i !== 2) fail(`${tag}: ArrowUp before the first gave ${n.i}`)
      await press('Home'); n = await info(); if (n.i !== 0) fail(`${tag}: Home gave ${n.i}`)
      // A tap on the page elsewhere changes nothing (it never closes or moves the stack).
      await act('.ts-next')
      const at = await geo()
      await p.mouse.click(4, 4)
      await p.touchscreen.tap(w / 2, g1.others.find(([nm]) => nm === '.player .screen')[1].top + 20)
      await p.touchscreen.tap(w / 2, g1.strip.top - 6)
      await p.waitForTimeout(400)
      n = await info(); if (n.i !== 1 || n.n !== 3) fail(`${tag}: a tap elsewhere changed the stack ${JSON.stringify(n)}`)
      same(g1, await geo(), 'after taps elsewhere')
      // A card's own Cancel (the download, third) reaches its own task and no other.
      await p.focus('.status-strip.stack')
      await press('End')
      await p.click('.status-strip.stack .ts-card.cur .status-cancel')
      if (JSON.stringify(await p.evaluate(() => window.__c)) !== '["z"]') fail(`${tag}: the Cancel of the third card reached ${JSON.stringify(await p.evaluate(() => window.__c))}`)
      // Cards in the strip: the percent, label and Cancel of the shown card fit the row.
      const m = await measure(p)
      if (m.rows !== 1 || Math.abs(m.h - 58) > 1 || m.cut || m.wider || m.left < -0.5 || m.right > m.vw + 0.5) fail(`${tag}: the deck is not one card in the screen ${JSON.stringify(m)}`)
      const gl = await geo()
      for (const [name, o] of gl.others) if (Math.min(gl.strip.bottom, o.bottom) - Math.max(gl.strip.top, o.top) > 1 && Math.min(gl.strip.right, o.right) - Math.max(gl.strip.left, o.left) > 1) fail(`${tag}: the strip overlaps ${name}`)
      await p.keyboard.press('Home')
      await p.waitForTimeout(400)
      await p.screenshot({ path: `${out}/stack_${lang}_${w}x${h}_sheet${sheet}.png` })
      // A screen reader hears the front task (a polite live region); the editor's shortcuts stay out of a focused stack (arrows do not step the video, Space does not play it).
      const said = await p.$eval('.status-strip.stack .sr-only', (e) => ({ live: e.getAttribute('aria-live'), role: e.getAttribute('role'), text: e.textContent }))
      if (said.live !== 'polite' || !said.text.includes(LABEL[lang].speech.replace('…', ''))) fail(`${tag}: the live region ${JSON.stringify(said)}`)
      await p.focus('.status-strip.stack')
      const vid = () => p.evaluate(() => { const v = document.querySelector('video'); return { t: v.currentTime, paused: v.paused } })
      await p.evaluate(() => document.querySelector('video').pause()) // (the taps above may have started it)
      await p.waitForTimeout(200)
      const v0 = await vid()
      await p.keyboard.press('ArrowRight'); await p.keyboard.press('ArrowLeft'); await p.keyboard.press('ArrowDown'); await p.keyboard.press('Space')
      await p.waitForTimeout(300)
      const v1 = await vid()
      if (Math.abs(v1.t - v0.t) > 0.05 || v1.paused !== v0.paused) fail(`${tag}: the keys of the stack reached the video ${JSON.stringify([v0, v1])}`)
      // The focus in a card's Cancel stays on the stack when the card changes (it does not fall to the page).
      await p.keyboard.press('Home')
      await p.focus('.status-strip.stack .ts-card.cur .status-cancel')
      await p.keyboard.press('ArrowDown')
      await p.waitForTimeout(500)
      const fo = await p.evaluate(() => ({ strip: document.activeElement === document.querySelector('.status-strip.stack'), tag: document.activeElement?.tagName }))
      if (!fo.strip) fail(`${tag}: the focus left the stack when the card changed (${fo.tag})`)
      // A lead change that does not block the export leaves the card the person looks at (here the last one); the engine, which does, comes in front.
      await p.keyboard.press('End')
      await p.evaluate(() => window.onitTasks.setTask({ id: 'tpl', kind: 'template', label: 'תבנית…', progress: null }))
      await p.waitForTimeout(300)
      const kept = await p.evaluate(() => document.querySelector('.status-strip.stack')?.dataset.task)
      if (kept !== 'download') fail(`${tag}: a task that does not block the export took the front (${kept})`)
      await p.evaluate(() => window.onitTasks.endTask('tpl'))
      // A task that blocks the export (the detection engine) comes in front, whichever card was shown.
      await p.keyboard.press('End')
      await p.evaluate(() => window.onitTasks.setTask({ id: 'eng', kind: 'engine', label: 'טוען…', progress: null, onCancel: () => {} }))
      await p.waitForFunction(() => document.querySelector('.status-strip.stack')?.dataset.task === 'engine' && document.querySelector('.status-strip.stack')?.dataset.i === '0', null, { timeout: 3000 }).catch(() => fail(`${tag}: a higher-priority task did not come to the front`))
      await p.evaluate(() => window.onitTasks.endTask('eng'))
      // Each task ends: the stack goes down to one card with no dots, then a plain strip.
      await p.evaluate(() => { window.onitTasks.endTask('y'); window.onitTasks.endTask('z') })
      await p.waitForSelector('.status-strip.stack', { state: 'detached', timeout: 3000 }).catch(() => fail(`${tag}: the stack stays with one task`))
      if ((await p.getAttribute('.status-strip[data-task]', 'data-task')) !== 'speech') fail(`${tag}: the last task is not the one left`)
      await ctx.close()
      console.log(`ok   ${tag}`)
    }

    // ---- 3f. reduced motion: the stack changes card at once (no slide)
    {
      const ctx = await context(390, 844, 'he', { reducedMotion: 'reduce' })
      p = await open(ctx, faces)
      await p.evaluate(() => { for (const [id, kind] of [['a', 'speech'], ['b', 'sound']]) window.onitTasks.setTask({ id, kind, label: '…', progress: 0.2 }) })
      await p.waitForSelector('.status-strip.stack')
      // At once: two frames after the key, the next card stands at rest.
      await p.focus('.status-strip.stack')
      await p.keyboard.press('ArrowDown')
      const r = await p.evaluate(() => new Promise((res) => requestAnimationFrame(() => requestAnimationFrame(() => res({ i: document.querySelector('.status-strip.stack').dataset.i, moved: document.querySelector('.ts-card[data-role=front]').style.transform })))))
      if (r.i !== '1' || r.moved) fail(`reduced motion: the card slides ${JSON.stringify(r)}`)
      // And it fades in over the one before it, which does not move.
      await p.keyboard.press('ArrowDown')
      const fade = await p.evaluate(() => new Promise((res) => requestAnimationFrame(() => requestAnimationFrame(() => requestAnimationFrame(() => { const o = document.querySelector('.ts-card[data-role=fading]'); res(o && { opacity: Number(o.style.opacity), moved: o.style.transform, front: document.querySelector('.ts-card[data-role=front]').style.transform }) })))))
      if (!fade || !(fade.opacity > 0 && fade.opacity < 1) || fade.moved || fade.front) fail(`reduced motion: no cross-fade ${JSON.stringify(fade)}`)
      await p.waitForTimeout(300)
      if (await p.$('.ts-card[data-role=fading]')) fail('reduced motion: the old card stays')
      await p.keyboard.press('ArrowUp')
      await p.waitForTimeout(300)
      // The finger is still followed, and the change on letting go is immediate.
      await swipe(p, '.status-strip.stack .ts-view', 0, -40, { wait: 50 })
      if ((await p.getAttribute('.status-strip.stack', 'data-i')) !== '0') fail('reduced motion: no card change by a swipe')
      await ctx.close()
      console.log('ok   reduced motion: the stack does not slide')
    }

    // ---- 5. the deck under a finger (real touch events): the front card moves one to one and the card under it is there already, at every moment
    for (const lang of (process.env.ONLY && process.env.ONLY !== 'deck' ? [] : ['he', 'en'])) for (const count of [2, 3]) {
      const ctx = await context(360, 640, lang)
      p = await open(ctx, faces, `${base}${sep}taskdemo=1&sheet=1`)
      const tag = `${lang} deck of ${count}`
      // (In the strip's own order: the face detection leads.)
      const all = [['b', 'faces', null, 0.92], ['a', 'speech', HINT[lang], 0.63], ['c', 'download', '12 / 90 MB', 0.3]].slice(0, count)
      const ids = all.map((x) => x[0])
      const put = (keep) => p.evaluate(([all, keep, L]) => {
        window.__c = window.__c || []
        for (const [id, kind, hint, progress] of all) {
          if (keep.includes(id)) window.onitTasks.setTask({ id, kind, hint: hint ?? undefined, progress, label: L[kind], onCancel: () => window.__c.push(id) })
          else window.onitTasks.endTask(id)
        }
      }, [all, keep, LABEL[lang]])
      await put(ids)
      await p.waitForSelector('.status-strip.stack')
      await p.waitForTimeout(400)
      const box = await p.locator('.status-strip.stack .ts-view').boundingBox()
      const H = box.height
      // A card's way: its height and the gap between it and the one that follows.
      const P = H + 5.5
      const cdp = await ctx.newCDPSession(p)
      const x0 = box.x + box.width / 2, y0 = box.y + box.height / 2
      const send = (type, x, y) => cdp.send('Input.dispatchTouchEvent', { type, touchPoints: x === undefined ? [] : [{ x, y }] })
      const touch = (type, dy = 0, dx = 0) => (type === 'touchStart' || type === 'touchMove' ? send(type, x0 + dx, y0 + dy) : send(type))
      const frame = () => p.evaluate(() => new Promise((res) => requestAnimationFrame(() => requestAnimationFrame(res))))
      const state = () => p.evaluate(() => {
        const rc = (e) => { if (!e) return null; const b = e.getBoundingClientRect(); return { x: b.x, y: b.y, w: b.width, h: b.height, task: e.dataset.task, text: e.querySelector('.ss-label').textContent, seen: getComputedStyle(e).visibility === 'visible' } }
        const b = document.querySelector('.ts-view').getBoundingClientRect()
        const edges = [...document.querySelectorAll('.ts-edge')].map((e) => { const r = e.getBoundingClientRect(); return [r.x, r.y, r.width, r.height].join() }).join(';')
        return { view: { x: b.x, y: b.y, w: b.width, h: b.height }, front: rc(document.querySelector('.ts-card[data-role=front]')), under: rc(document.querySelector('.ts-card[data-role=under]')), i: document.querySelector('.status-strip.stack').dataset.i, edges }
      })
      const mid = (r) => r.y + r.h / 2
      const off = (s) => mid(s.front) - mid(s.view)
      const at = () => p.getAttribute('.status-strip.stack', 'data-i')
      const home = async () => { await p.$eval('.status-strip.stack', (e) => e.focus()); await p.keyboard.press('Home'); await p.waitForTimeout(500) }
      const around = { x: box.x - 8, y: box.y - 4, width: box.width + 16, height: box.height + 20 }
      /**
       * The cards' area is cards, but for the room between two of them: in every column (clear of the corners and of what a card that shrank leaves at its sides) the page
       * behind shows in one stretch of 8 px at the most, and nowhere else. Returns the widest such gap.
       */
      const pixels = async (name, keep) => {
        // (Measured again: a task that ends changes the edges under the deck, and the room around it with them.)
        const clip = await p.locator('.status-strip.stack .ts-view').boundingBox()
        const png = (await p.screenshot({ clip, scale: 'css' })).toString('base64')
        if (keep) await p.screenshot({ path: `${out}/deck_${lang}_${count}_${name}.png`, clip: around })
        const r = await p.evaluate(async (png) => {
          const img = new Image(); img.src = 'data:image/png;base64,' + png; await img.decode()
          const c = document.createElement('canvas'); c.width = img.width; c.height = img.height
          const g = c.getContext('2d'); g.drawImage(img, 0, 0)
          const d = g.getImageData(0, 0, img.width, img.height).data
          const bg = getComputedStyle(document.documentElement).getPropertyValue('--bg').trim().slice(1)
          const want = [0, 2, 4].map((k) => parseInt(bg.slice(k, k + 2), 16))
          const aside = Math.ceil(parseFloat(getComputedStyle(document.querySelector('.ts-card')).borderRadius) + 0.03 * img.width)
          let words = 0, gap = 0
          const bad = []
          for (let x = aside; x < img.width - aside; x++) {
            let first = -1, last = -1, n = 0
            for (let y = 1; y < img.height - 1; y++) {
              const k = (y * img.width + x) * 4
              // (Behind the cards is the darkest there is, and darker still in a card's shadow.)
              if (d[k] <= want[0] + 2 && d[k + 1] <= want[1] + 2 && d[k + 2] <= want[2] + 3) { if (first < 0) first = y; last = y; n++ }
              else if (d[k] + d[k + 1] + d[k + 2] > 330) words++
            }
            if (n > 0 && (last - first + 1 !== n || n > 9)) bad.push([x, first, last, n])
            gap = Math.max(gap, n)
          }
          return { bad: bad.slice(0, 5), words, gap }
        }, png)
        if (r.bad.length || r.words < 80) fail(`${tag} ${name}: the cards' area shows more than one gap ${JSON.stringify(r)}`)
        return r.gap
      }
      const touchAction = await p.$$eval('.status-strip.stack, .status-strip.stack .ts-view', (es) => es.map((e) => getComputedStyle(e).touchAction))
      if (touchAction.some((a) => a !== 'pan-x')) fail(`${tag}: a vertical drag on the strip could scroll the page ${touchAction}`)
      // Where the drag is recognized (the slop, the way the finger set out; the first move is down): the card starts from there.
      const from = 6
      await touch('touchStart')
      await touch('touchMove', 3); await frame()
      let s = await state()
      if (Math.abs(off(s)) > 0.1) fail(`${tag}: moved within the slop ${off(s)}`)
      const edges = s.edges
      for (const part of [0.5, 0.25, 0.75, 1, 1.6, 0.5, 0.2, -0.25, -0.5, -0.75, -1, -2, -0.3, 0.6]) {
        await touch('touchMove', part * P + from)
        await frame()
        s = await state()
        const up = part < 0
        const want = LABEL[lang][all[up ? 1 : count - 1][1]]
        const offset = Math.max(-1, Math.min(1, part)) * P
        if (!s.under?.seen || s.under.text !== want) fail(`${tag} at ${part}: joined ${JSON.stringify(s.under)}, wanted ${want}`)
        if (Math.abs(off(s) - offset) > 1) fail(`${tag} at ${part}: not one to one ${JSON.stringify(s)}`)
        // (Past a whole way the front card is out of sight, and the one that arrived gives only a little.)
        if (Math.abs(part) < 1 ? Math.abs(mid(s.under) - mid(s.front) - (up ? P : -P)) > 0.6 : Math.abs(mid(s.under) - mid(s.view)) > 6) fail(`${tag} at ${part}: the cards are not a way apart ${JSON.stringify(s)}`)
        if (Math.abs(part) < 1) {
          // Two whole cards, a little smaller, apart by the gap.
          const between = up ? s.under.y - (s.front.y + s.front.h) : s.front.y - (s.under.y + s.under.h)
          if (between < 5 || between > 8.5) fail(`${tag} at ${part}: ${between} px between the cards`)
          for (const c of [s.front, s.under]) if (!(c.h < H - 0.2 && c.h > H * 0.94)) fail(`${tag} at ${part}: not shrunk ${JSON.stringify(c)}`)
        }
        if (s.edges !== edges) fail(`${tag} at ${part}: the edges moved`)
        const seen = await pixels(`drag${part}`, [0.25, 0.5, 0.75, -0.25, -0.5, -0.75].includes(part))
        if (Math.abs(part) >= 0.25 && Math.abs(part) <= 0.75 && seen < 5) fail(`${tag} at ${part}: no gap to see (${seen})`)
        // (The words are not cut in a hard line: the edges fade, while the cards are on their way. A hair inside where they are cut off, the page's own colour is left.)
        if (Math.abs(part) >= 0.25 && Math.abs(part) <= 0.75) {
          const v = await p.locator('.status-strip.stack .ts-view').boundingBox()
          const png = (await p.screenshot({ clip: { x: v.x + 24, y: Math.floor(v.y) - 4, width: v.width - 48, height: 1 }, scale: 'css' })).toString('base64')
          const off = await p.evaluate(async (png) => {
            const img = new Image(); img.src = 'data:image/png;base64,' + png; await img.decode()
            const c = document.createElement('canvas'); c.width = img.width; c.height = img.height
            const g = c.getContext('2d'); g.drawImage(img, 0, 0)
            const d = g.getImageData(0, 0, img.width, 1).data
            const bg = getComputedStyle(document.documentElement).getPropertyValue('--bg').trim().slice(1)
            const want = [0, 2, 4].map((k) => parseInt(bg.slice(k, k + 2), 16))
            let most = 0
            for (let i = 0; i < d.length; i += 4) for (let k = 0; k < 3; k++) most = Math.max(most, Math.abs(d[i + k] - want[k]))
            return most
          }, png)
          if (off > 18) fail(`${tag} at ${part}: the cards are cut in a hard line at the top (${off} from the page's colour)`)
        }
        const own = await p.$$eval('.ts-card[data-role=front], .ts-card[data-role=under]', (es) => es.map((e) => { const c = getComputedStyle(e); return [c.borderTopWidth, c.borderTopLeftRadius !== '0px', c.boxShadow !== 'none'].join() }))
        if (own.length !== 2 || own.some((c) => c !== '1px,true,true')) fail(`${tag} at ${part}: a card without its own outline, corners and shadow ${own}`)
      }
      await touch('touchCancel')
      await p.waitForTimeout(500)
      s = await state()
      if (s.under || s.i !== '0' || Math.abs(off(s)) > 0.5) fail(`${tag}: a touch taken away did not put the card back ${JSON.stringify(s)}`)
      // A long drag (150 px) held, both ways: the arriving card stays in its place, the strip stays full, and letting go goes one card.
      for (const [way, want] of [[-1, '1'], [1, '0']]) {
        await touch('touchStart')
        for (let k = 1; k <= 10; k++) await touch('touchMove', way * 15 * k)
        await p.waitForTimeout(150)
        await frame()
        s = await state()
        if (Math.abs(mid(s.under) - mid(s.view)) > 6 || Math.abs(off(s) - way * P) > 0.6) fail(`${tag}: a long drag ${way}: ${JSON.stringify(s)}`)
        await pixels(`held${way}`, true)
        await touch('touchEnd')
        await p.waitForTimeout(500)
        if ((await at()) !== want) fail(`${tag}: a long drag ${way} gave card ${await at()}`)
      }
      // Sideways is not the deck's, and no drag from the strip scrolls the page.
      await p.evaluate(() => { document.body.style.paddingBottom = '600px' })
      for (const way of [1, -1]) {
        await touch('touchStart')
        for (let k = 1; k <= 6; k++) await touch('touchMove', 2, way * k * 25)
        await frame()
        s = await state()
        if (s.under || Math.abs(off(s)) > 0.1 || Math.abs(s.front.x - s.view.x) > 0.1) fail(`${tag}: a sideways drag moved the deck ${JSON.stringify(s)}`)
        await touch('touchEnd')
        await p.waitForTimeout(300)
        if ((await at()) !== '0') fail(`${tag}: a sideways drag changed the card`)
      }
      const scrolled = () => p.evaluate(() => [scrollY, ...[...document.querySelectorAll('.editor, .editor .player')].map((e) => e.scrollTop)].join())
      const before = await scrolled()
      await swipe(p, '.status-strip.stack .ts-view', 0, -200)
      await swipe(p, '.status-strip.stack .ts-view', 0, 200)
      if ((await scrolled()) !== before) fail(`${tag}: a drag from the strip scrolled the page`)
      await p.evaluate(() => { document.body.style.paddingBottom = '' })
      await home()
      // Release. The events carry their own times, so a slow machine changes nothing.
      /** A drag that takes the card [part] of its height, held still before it lets go: no fling, the distance decides. */
      const pull = async (part, lift = true) => {
        const end = part * P + Math.sign(part) * from
        await touch('touchStart')
        for (let k = 1; k <= 3; k++) await touch('touchMove', (end * k) / 3)
        await p.waitForTimeout(150)
        await touch('touchMove', end, 1)
        if (lift) await touch('touchEnd')
      }
      for (const [part, want] of [[-0.36, 0], [0.36, 0], [-0.44, 1], [0.44, 0]]) {
        await pull(part); await p.waitForTimeout(500)
        if ((await at()) !== String(want)) fail(`${tag}: let go at ${part} gave card ${await at()}`)
      }
      // Every frame of a settle holds the two cards joined, never passes its place, and is over in about a third of a second.
      const record = () => p.evaluate(() => {
        window.__frames = []
        const t0 = performance.now()
        const tick = () => {
          const view = document.querySelector('.ts-view').getBoundingClientRect()
          const f = document.querySelector('.ts-card[data-role=front]'), u = document.querySelector('.ts-card[data-role=under]')
          const mid = (e) => { const b = e.getBoundingClientRect(); return b.y + b.height / 2 }
          const y = mid(f) - (view.y + view.height / 2)
          const ok = getComputedStyle(f).visibility === 'visible' && (Math.abs(y) < 0.01 || (!!u && getComputedStyle(u).visibility === 'visible' && Math.abs(Math.abs(mid(u) - mid(f)) - view.height - 5.5) < 0.6))
          window.__frames.push({ ok, y, t: performance.now() - t0 })
          if (performance.now() - t0 < 900) requestAnimationFrame(tick)
        }
        requestAnimationFrame(tick)
      })
      await pull(-0.8, false)
      await record()
      await touch('touchEnd')
      await p.waitForTimeout(1000)
      // (From the release on: the first frames may still show the held card, above its place.)
      const all2 = await p.evaluate(() => window.__frames)
      const frames = all2.slice(Math.max(0, all2.findIndex((f) => f.y >= 0)))
      const moving = frames.filter((f) => f.y > 0.5)
      if (frames.some((f) => !f.ok || f.y < -0.01) || moving.some((f, k) => k && f.y > moving[k - 1].y + 0.01) || moving.length < 3 || moving.at(-1).t > 450) fail(`${tag}: the settle ${JSON.stringify(frames.slice(0, 40))}`)
      // A new drag takes over where the cards are, with no jump.
      await home()
      await pull(-0.8, false)
      await touch('touchEnd')
      await touch('touchStart'); await frame()
      const caught = off(await state())
      await p.waitForTimeout(150)
      s = await state()
      if (!(caught > 0.5) || Math.abs(off(s) - caught) > 0.1) fail(`${tag}: a caught card did not hold ${caught} ${off(s)}`)
      await pixels('caught', false)
      await touch('touchMove', -(0.9 * P + from)); await frame()
      s = await state()
      if (Math.abs(off(s) - (caught - 0.9 * P)) > 1) fail(`${tag}: the caught card jumped ${caught} to ${off(s)}`)
      await pixels('taken-over', false)
      await p.waitForTimeout(150); await touch('touchMove', -(0.9 * P + from), 1); await touch('touchEnd')
      await p.waitForTimeout(500)
      if ((await at()) !== String(2 % count)) fail(`${tag}: two swipes gave card ${await at()}`)
      // A short fast flick sends the card; the same way slowly, it comes back.
      await home()
      const timed = async (ms, ys) => {
        let t = Date.now() / 1000
        const ev = (type, dy, wait) => cdp.send('Input.dispatchTouchEvent', { type, touchPoints: dy === undefined ? [] : [{ x: x0, y: y0 + dy }], timestamp: (t += wait / 1000) })
        await ev('touchStart', 0, 0)
        for (const [dy, w] of ys(ms)) await ev('touchMove', dy, w)
        await ev('touchEnd', undefined, Math.min(ms, 30))
        await p.waitForTimeout(500)
      }
      const short = (way) => (ms) => [1, 2, 3, 4].map((k) => [way * k * 5, ms])
      for (const way of [-1, 1]) {
        const before = await at()
        await timed(200, short(way))
        if ((await at()) !== before) fail(`${tag}: a slow short drag ${way} sent the card away`)
        await timed(8, short(way))
        const want = String((Number(before) - way + count) % count)
        if ((await at()) !== want) fail(`${tag}: a short fast flick ${way} gave card ${await at()}, wanted ${want}`)
      }
      // A card past the mark and flung back toward where it began stays.
      await timed(8, () => [[-(P + from), 200], ...[1, 2, 3, 4].map((k) => [-(P + from) + k * 5, 10])])
      if ((await at()) !== '0') fail(`${tag}: a fling back sent the card`)
      // A second finger does nothing while one holds the card.
      const two = (type, ...pts) => cdp.send('Input.dispatchTouchEvent', { type, touchPoints: pts.map(([y, id]) => ({ x: x0, y, id })) })
      const moved = async () => off(await state())
      await two('touchStart', [y0, 1]); await two('touchMove', [y0 + 26, 1]); await frame()
      await two('touchStart', [y0 + 26, 1], [y0 - 4, 2]); await two('touchMove', [y0 + 26, 1], [y0 - 100, 2]); await frame()
      if (Math.abs((await moved()) - 20) > 1) fail(`${tag}: a second finger moved the card to ${await moved()}`)
      await two('touchMove', [y0 + 36, 1], [y0 - 100, 2]); await frame()
      if (Math.abs((await moved()) - 30) > 1) fail(`${tag}: the first finger lost the card ${await moved()}`)
      await two('touchCancel'); await p.waitForTimeout(500)
      // Cancel: a drag that starts on it never stops a task, and only the drag's own click is swallowed.
      await home()
      const button = await p.locator('.ts-card.cur .status-cancel').boundingBox()
      const bx = button.x + button.width / 2, by = button.y + button.height / 2
      for (const dy of [30, -30, 10]) {
        await send('touchStart', bx, by)
        for (let k = 1; k <= 4; k++) await send('touchMove', bx, by + (dy * k) / 4)
        await send('touchEnd')
        await p.waitForTimeout(500)
        if ((await p.evaluate(() => window.__c)).length) fail(`${tag}: a drag of ${dy} from Cancel stopped a task`)
      }
      await home()
      await pull(-0.3); await p.waitForTimeout(350)
      await p.touchscreen.tap(bx, by); await p.waitForTimeout(100)
      if ((await p.evaluate(() => window.__c)).length !== 1) fail(`${tag}: a tap on Cancel after a drag was swallowed`)
      await p.evaluate(() => { window.__c = [] })
      // A task ends while its card is dragged: the one joined to it is there at rest.
      await home()
      await touch('touchStart'); await touch('touchMove', -0.8 * H); await frame()
      await put(ids.slice(1)); await frame()
      if (count === 3) {
        s = await state()
        if (s.under || s.front.task !== 'speech' || Math.abs(off(s)) > 0.5) fail(`${tag}: the dragged card ended ${JSON.stringify(s)}`)
        await pixels('front-ended', false)
      } else if ((await p.getAttribute('.status-strip[data-task]', 'data-task')) !== 'speech') fail(`${tag}: the dragged card ended and the other did not stay`)
      await touch('touchEnd')
      await put(ids); await p.waitForTimeout(500)
      // And while another one is joined to it.
      if (count === 3) {
        await home()
        await touch('touchStart'); await touch('touchMove', -0.8 * H); await frame()
        const gone = (await state()).under.task
        await put(all.filter((x) => x[1] !== gone).map((x) => x[0])); await frame()
        s = await state()
        if (!s.under?.seen || s.under.task === gone) fail(`${tag}: the joined card ended ${JSON.stringify(s)}`)
        await pixels('under-ended', false)
        await touch('touchCancel')
      }
      await ctx.close()
      console.log(`ok   ${tag}: never a blank`)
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
    for (const lang of (process.env.ONLY && process.env.ONLY !== 'real' ? [] : ['he', 'en'])) {
      // The engine loads: its file is held back, so blur is turned on before the detector is made.
      {
        const ctx = await context(390, 844, lang)
        await ctx.route(/\/models\/retinaface_fp32\.onnx$/, async (r) => { await new Promise((res) => setTimeout(res, 5000)); r.continue().catch(() => {}) })
        p = await open(ctx, faces)
        await F.turnOn(p)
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
        if ((await F.state(p)) !== 'blocked') fail(`${lang}: after Cancel nothing says the faces are not blurred: ${await F.blurState(p)} / ${await F.state(p)}`)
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
