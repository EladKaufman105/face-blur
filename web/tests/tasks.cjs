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
