// The computer layout's fit, as an invariant over window sizes and states: no two parts overlap, none leaves its cell or the window, every
// warning, notice and alert can be read and its buttons pressed (or, for an alert, is under the shown "More"), and every control of the
// chosen item's bar is whole. Tall, wide and square videos; nothing / a face / a hand-drawn blur / a subtitle / a sound / a cut chosen;
// with and without a running task; 0 to 3 detection notices; 0, 1, 3 and 4 alerts. The speech, audio and picture workers are stubs or held.
// Run: node tests/deskfit.cjs <url> <wide video with faces> <tall video> <out dir> [tall|wide|square: one shape]
// FIT=full: every size (heights 540 to 960 in steps of 20) and every number of alerts, about two hours (not for CI).
const { chromium } = require('playwright')
const fs = require('fs')
const F = require('./flow.cjs')
const { execFileSync } = require('child_process')
const [, , url, wide, tall, out, only] = process.argv
const FULL = process.env.FIT === 'full'
const WIDTHS = FULL ? [1101, 1280, 1366, 1440, 1920] : [1101, 1366, 1920]
const HEIGHTS = FULL ? Array.from({ length: 22 }, (_, i) => 540 + 20 * i) : [540, 560, 600, 625, 657, 720, 900]
const SELS = ['none', 'face', 'manual', 'subtitle', 'sound', 'cut']
const W1 = [{ text: 'שלום', start: 1, end: 1.5 }, { text: 'עולם', start: 1.6, end: 2.1 }]
const W2 = [{ text: 'עולם', start: 1.6, end: 2.1 }, { text: 'טוב', start: 3.4, end: 3.9 }]
const SRT = '1\n00:00:01,000 --> 00:00:02,000\nאחת שתיים\n\n2\n00:00:03,000 --> 00:00:04,000\nשלוש\n'
const failures = [], counts = { checks: 0, screen: Infinity, timeline: Infinity, more: 0 }

// In the page: what breaks the invariant at this size, with [n] of the three detection notices there.
const inspect = async (n) => {
  let style = document.getElementById('fit-style')
  if (!style) { style = document.createElement('style'); style.id = 'fit-style'; document.head.append(style) }
  // (Toasts are short-lived and float over everything: not part of the layout.)
  style.textContent = '[class*=toast] { display: none !important }' + ['selfie', 'fast', 'reduced'].slice(0, 3 - n).map((k) => `.player > .detect-${k} { display: none !important }`).join('')
  const frame = () => new Promise((r) => requestAnimationFrame(() => requestAnimationFrame(() => setTimeout(r, 0))))
  await frame()
  const bad = []
  const name = (e) => (typeof e.className === 'string' ? e.className : e.tagName).split(' ').filter((c) => c !== 'row').slice(0, 3).join('.')
  const box = (e) => e.getBoundingClientRect()
  const shown = (e) => e.getClientRects().length && getComputedStyle(e).visibility !== 'hidden' && box(e).width > 1 && box(e).height > 1
  const parts = (e) => [...e.children].filter((c) => shown(c) && !['fixed', 'absolute'].includes(getComputedStyle(c).position))
  const player = document.querySelector('.editor > .player'), side = document.querySelector('.editor > .side'), top = player.querySelector(':scope > .top-row')
  const cells = [...parts(document.querySelector('.editor')).filter((e) => e !== player && e !== side), ...parts(player), ...(shown(side) ? [side] : [])]
  const inner = [shown(side) ? parts(side) : [], parts(top)]
  for (const group of [cells, ...inner]) {
    for (let i = 0; i < group.length; i++) {
      for (let j = i + 1; j < group.length; j++) {
        const a = box(group[i]), b = box(group[j])
        const w = Math.min(a.right, b.right) - Math.max(a.left, b.left), h = Math.min(a.bottom, b.bottom) - Math.max(a.top, b.top)
        if (w > 1 && h > 1) bad.push(`overlap ${name(group[i])} × ${name(group[j])} ${Math.round(w)}x${Math.round(h)}`)
      }
    }
  }
  for (const [parent, group] of [[null, cells], [side, inner[0]], [top, inner[1]]]) {
    for (const e of group) {
      const r = box(e), p = parent ? box(parent) : { top: 0, left: 0, right: innerWidth, bottom: innerHeight }
      if (r.top < p.top - 1 || r.left < p.left - 1 || r.right > p.right + 1 || r.bottom > p.bottom + 1) bad.push(`outside ${name(e)} ${[r.left, r.top, r.right, r.bottom].map(Math.round)}`)
    }
  }
  // Nothing a part holds is painted outside it (what the part clips or scrolls does not count, nor what floats over it on purpose).
  const clips = (e) => /auto|hidden|scroll|clip/.test(getComputedStyle(e).overflowY)
  for (const cell of [...cells, ...inner[0]]) {
    if (clips(cell) || cell === top) continue
    const r = box(cell)
    const walk = (e) => {
      for (const c of e.children) {
        if (!shown(c) || ['fixed', 'absolute'].includes(getComputedStyle(c).position)) continue
        const q = box(c)
        if (q.top < r.top - 1.5 || q.bottom > r.bottom + 1.5 || q.left < r.left - 1.5 || q.right > r.right + 1.5) bad.push(`spills ${name(c)} out of ${name(cell)}`)
        else if (!clips(c)) walk(c)
      }
    }
    walk(cell)
  }
  const hit = (e) => {
    // (Text that wraps has a box for each of its lines: the middle of the first.)
    const r = e.getClientRects()[0] ?? box(e)
    if (r.top < -1 || r.left < -1 || r.bottom > innerHeight + 1 || r.right > innerWidth + 1) return false
    const at = document.elementFromPoint(r.left + r.width / 2, r.top + r.height / 2)
    return !!at && (e === at || e.contains(at))
  }
  const more = side.querySelector('.desk-more')
  for (const w of [...player.querySelectorAll(':scope > .dn-card, :scope > .status-strip'), ...side.querySelectorAll('.desk-alerts > :not(.desk-more)')]) {
    if (!shown(w)) continue
    const title = [...w.querySelectorAll('.dn-title, .dn-short, .ss-text, strong, p, .task-label')].find(shown) ?? w
    for (const e of [title, ...[...w.querySelectorAll('button')].filter((x) => shown(x) && !x.classList.contains('dn-body'))]) {
      if (hit(e)) continue
      // An alert under the shown "More" is reachable; the failure that holds the export is never under it.
      if (more && !w.classList.contains('sound-error') && w.parentElement.classList.contains('desk-alerts') && box(e).bottom > box(more).top - 1) { continue }
      bad.push(`unreachable ${name(w)}: ${name(e)} "${e.textContent.slice(0, 20)}"`)
    }
  }
  for (const bar of player.querySelectorAll(':scope > .ctx-bar, :scope > .sel-sfx')) {
    const r = box(bar)
    for (const e of bar.querySelectorAll('button, input')) {
      if (!e.getClientRects().length) continue
      const q = box(e)
      // (A disabled button takes no press: only its place is asked.)
      if (q.left < r.left - 1 || q.right > r.right + 1 || q.top < r.top - 1 || q.bottom > r.bottom + 1 || !(e.disabled || hit(e))) bad.push(`bar ${name(bar)}: ${name(e)} "${e.getAttribute('aria-label') || e.textContent}" is not whole`)
    }
  }
  const exp = document.querySelector('.export-bar .btn.primary')
  if (!hit(exp)) bad.push('Export is not reachable')
  if (document.documentElement.scrollHeight > innerHeight + 1 || document.documentElement.scrollWidth > innerWidth + 1) bad.push('the page scrolls')
  return { bad, screen: Math.round(box(player.querySelector(':scope > .screen')).height), timeline: Math.round(box(player.querySelector(':scope > .tl')).height), more: !!more }
}

async function sweep(p, tag) {
  let first = true
  for (const w of WIDTHS) {
    for (const h of HEIGHTS) {
      await p.setViewportSize({ width: w, height: h })
      for (const n of [3, 2, 1, 0]) {
        let r = await p.evaluate(inspect, n)
        // (A moment for what follows a size change, before it counts.)
        for (let again = 0; r.bad.length && again < 3; again++) { await p.waitForTimeout(250); r = await p.evaluate(inspect, n) }
        counts.checks++
        counts.screen = Math.min(counts.screen, r.screen)
        counts.timeline = Math.min(counts.timeline, r.timeline)
        if (r.more) counts.more++
        if (r.bad.length) {
          failures.push(`${tag} ${w}x${h} notices ${n}: ${r.bad.slice(0, 3).join('; ')}`)
          if (first) await p.screenshot({ path: `${out}/${tag.replace(/[^\w]+/g, '-')}-${w}x${h}-${n}.png` })
          first = false
        }
      }
    }
  }
  await p.evaluate(() => document.getElementById('fit-style').remove())
  await p.setViewportSize({ width: 1366, height: 768 })
  await p.waitForTimeout(300)
}

const seek = async (p, t) => { await p.evaluate((t) => { const v = document.querySelector('video'); v.pause(); v.currentTime = t }, t); await p.waitForTimeout(400) }

async function run(b, shape, video) {
  const ctx = await b.newContext({ viewport: { width: 1366, height: 768 }, locale: 'ru-RU', colorScheme: 'dark', reducedMotion: 'reduce' })
  let runs = 0, soundFails = false, speechFails = false
  await ctx.route(/huggingface\.co|\.hf\.co/, (r) => r.abort())
  await ctx.route(/\/__run$/, (r) => r.fulfill({ contentType: 'text/plain', body: speechFails ? 'fail' : String(++runs) }))
  await ctx.route(/subs\.worker[^/]*\.js/, (r) => r.fulfill({ contentType: 'text/javascript', body: `const W = [${JSON.stringify(W1)}, ${JSON.stringify(W2)}]
self.onmessage = async () => { const s = await (await fetch('/__run')).text(); if (s === 'fail') { self.postMessage({ type: 'error', code: 'failed', message: 'forced failure' }); return }
self.postMessage({ type: 'audio' }); setTimeout(() => self.postMessage({ type: 'done', device: 'wasm', words: W[s === '1' ? 0 : 1], ms: { load: 1, recognize: 1, first: 1, decode: 1, after: 1, tokens: 1 } }), 500) }` }))
  // The sound's worker answers at once (silence), or fails once the test says so: one worker serves the whole editor.
  await ctx.route(/\/__sound$/, (r) => r.fulfill({ contentType: 'text/plain', body: soundFails ? 'fail' : 'ok' }))
  await ctx.route(/audio\.worker[^/]*\.js/, (r) => r.fulfill({ contentType: 'text/javascript', body: `self.onmessage = async (e) => { const fail = (await (await fetch('/__sound')).text()) === 'fail'
self.postMessage(fail ? { type: 'error', id: e.data.id, code: 'failed', message: 'forced failure' } : { type: 'done', id: e.data.id, rate: 48000, data: new Float32Array(48000), lufs: null, gainDb: 0 }) }` }))
  // The picture's worker never answers: steadying the video is a task that runs until it is cancelled.
  await ctx.route(/picture\.worker[^/]*\.js/, (r) => r.fulfill({ contentType: 'text/javascript', body: 'self.onmessage = () => {}' }))
  const p = await ctx.newPage()
  p.setDefaultTimeout(60000)
  const errors = []
  p.on('pageerror', (e) => errors.push(e.message))
  await p.goto(url + (url.includes('?') ? '&' : '?') + 'subsmodel=base')
  await p.waitForTimeout(800)
  // A template of the user's own that makes subtitles (read at the next load): where speech fails, it leaves its notice.
  await p.evaluate(async () => {
    const style = JSON.stringify({ font: 'KARANTINA', size: 1.5, text: -1, accent: -1, outline: 0.1, outlineColor: -16777216, shadow: true, glow: false, box: false, boxColor: 0, effect: 'NONE', position: 0.5 })
    const row = { v: 1, id: 'ufit', name: 'T', group: 'USER', blur: { none: true }, subs: { create: true, burn: 'ORIGINAL', style } }
    const name = (await indexedDB.databases()).map((d) => d.name).find((n) => /templates/.test(n))
    const db = await new Promise((res, rej) => { const r = indexedDB.open(name); r.onsuccess = () => res(r.result); r.onerror = () => rej(r.error) })
    const t = db.transaction('user', 'readwrite')
    t.objectStore('user').put({ id: row.id, name: row.name, json: row, at: Date.now() }, ...(t.objectStore('user').keyPath ? [] : [row.id]))
    await new Promise((res, rej) => { t.oncomplete = res; t.onerror = () => rej(t.error) })
    db.close()
  })
  await F.startBlur(p, video)
  await F.waitDetected(p, 600000)
  // The saved project is marked as detected in every lighter way (the three notices), and opened again.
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

  // What can be chosen: a sound effect, subtitles, a cut, a blur drawn by hand (the faces are there already).
  await F.openTab(p, 'sound')
  await F.openTool(p, 'sfx')
  await p.click('.sound .name >> nth=0')
  await p.waitForSelector('.tl-sound')
  await F.openTab(p, 'subs')
  fs.writeFileSync(`${out}/fit.srt`, SRT)
  await p.setInputFiles('.srt-import input', `${out}/fit.srt`)
  await p.waitForSelector('.tl-cue')
  await F.openTab(p, 'edit')
  await seek(p, 4.2)
  await p.click('.cut-start')
  await seek(p, 5)
  await p.click('.cut-end')
  await p.waitForSelector('.tl-cut')
  await seek(p, 1.2)
  await F.openTab(p, 'faces')
  const faces = await p.locator('.tl-face').count()
  await p.click('.add-blur')
  const screen = await p.locator('.editor .player > .screen .view').boundingBox()
  await p.mouse.click(screen.x + screen.width * 0.5, screen.y + screen.height * 0.25)
  await p.waitForFunction((n) => document.querySelectorAll('.tl-face').length > n, faces)

  const choose = async (sel) => {
    await p.keyboard.press('Escape')
    await p.evaluate(() => { document.activeElement?.blur(); document.querySelector('.player > .tl').scrollTop = 0 })
    await seek(p, 1.2)
    if (sel === 'none') return
    const what = sel === 'face' ? p.locator('.tl-face').first() : sel === 'manual' ? p.locator('.tl-face').nth(faces) : p.locator({ subtitle: '.tl-cue', sound: '.tl-sound', cut: '.tl-cut' }[sel]).first()
    await what.click({ position: { x: 4, y: 4 } })
    await p.waitForSelector(sel === 'sound' ? '.sel-sfx' : sel === 'cut' ? '.cut-bar' : sel === 'subtitle' ? '.cue-bar' : '.player > .ctx-bar')
  }
  const stage = async (alerts) => {
    for (const task of [false, true]) {
      if (task) {
        await p.keyboard.press('Escape')
        await F.openTab(p, 'edit')
        await F.openTool(p, 'steady')
        await p.locator('[data-sec=steady] button:visible', { hasText: 'Слабо' }).click()
        await p.waitForSelector('.player > .status-strip.task')
      }
      for (const sel of SELS) {
        await choose(sel)
        const there = await p.locator('.desk-alerts > :not(.desk-more)').count()
        if (there !== alerts) failures.push(`${shape} ${sel}: ${there} alerts, not ${alerts}`)
        await sweep(p, `${shape} alerts ${alerts} ${task ? 'task ' : ''}${sel}`)
        console.log(shape, 'alerts', alerts, task ? 'task' : 'no task', sel, 'checks', counts.checks, 'failures', failures.length)
      }
      // (The last state of all is left as it is.)
      if (task && alerts !== 4) {
        await p.keyboard.press('Escape')
        await p.click('.player > .status-strip.task button:visible >> nth=0')
        await p.waitForSelector('.player > .status-strip.task', { state: 'detached' })
      }
    }
  }

  await stage(0)
  // One alert: subtitles made, a word bleeped, made again without it.
  await p.keyboard.press('Escape')
  await F.openTab(p, 'subs')
  await F.openTool(p, 'make')
  await p.click('.panel-body .subs-delete')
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
  await p.waitForSelector('.player > .status-strip.task', { state: 'detached' })
  if (FULL) await stage(1)
  // Three: the kept word edited out of its line, and the voice change fails.
  await F.openTab(p, 'subs')
  await F.openTool(p, 'list')
  if (!(await p.$('.clip.open .line-input'))) await p.click('.panel-body .cue-list .line-row >> nth=0')
  await p.fill('.clip.open .line-input', 'ברכה אחרת')
  await p.waitForSelector('.editor > .side .mask-warn')
  soundFails = true
  await F.openTab(p, 'sound')
  await F.openTool(p, 'voice')
  await p.locator('.tool-col[data-sec=voice] button:visible').nth(2).click()
  await p.waitForSelector('.editor > .side .sound-error')
  if (FULL) await stage(3)
  // Four: a template whose subtitles step fails.
  speechFails = true
  await p.keyboard.press('Escape')
  await p.click('.template-btn')
  await p.click('.tpl-opt[data-tpl=ufit]')
  await p.click('.tpl-apply')
  await p.waitForSelector('.editor > .side .tpl-run .dn-close')
  await stage(4)
  if (errors.length) failures.push(shape + ': page errors: ' + errors.join(' | '))
  await ctx.close()
}

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const square = `${out}/square.mp4`
  execFileSync('ffmpeg', ['-v', 'error', '-y', '-i', wide, '-t', '6', '-vf', 'crop=ih:ih', '-c:v', 'libx264', '-pix_fmt', 'yuv420p', '-c:a', 'aac', square])
  const b = await chromium.launch()
  try {
    for (const [shape, video] of [['tall', tall], ['wide', wide], ['square', square]]) if (!only || only === shape) await run(b, shape, video)
  } catch (e) {
    failures.push(e.message)
  } finally {
    await b.close()
  }
  console.log(`checks ${counts.checks}, smallest video ${counts.screen} px, smallest timeline ${counts.timeline} px, with "More" ${counts.more}`)
  if (failures.length) { console.error(`FAIL (${failures.length})\n` + failures.slice(0, 300).join('\n')); process.exit(1) }
  console.log('PASS')
})().catch((e) => {
  console.error('FAIL', e.message)
  process.exit(1)
})
