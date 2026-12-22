// The label over the player while the faces are searched for ("the faces aren't blurred yet") fits the player box: at 320, 360 and 390 px wide, in Hebrew and English, with a
// portrait video (a narrow picture in a wider box) and a landscape one, with the low-memory play lock on and off, in wider letters too: the label is whole (not cut), inside the
// player box, at its top, centred, at most three lines, a polite status that takes no touches; where playing is locked its reason is a line of the same pill; it does not touch
// the transport or a toast, in a very short box and in full screen too.
// Then everything that can share the picture's edges with it, the app's own: a message, the add hint, the guides' menu, the stall notice and subtitles at the top (the
// label then at the foot), alone and together, in normal and full screen, in short and narrow boxes: the label is whole and nothing overlaps it, nor each other.
// Run: node tests/detectlabel.cjs <url> <out dir> [extras: not the matrix of sizes | combos: only the combinations]
const { chromium } = require('playwright')
const fs = require('fs')
const { execFileSync } = require('child_process')
const F = require('./flow.cjs')
const [, , url, out] = process.argv
const fail = (m) => { throw new Error(m) }

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const clips = { portrait: [360, 640], landscape: [640, 360] }
  for (const [k, [w, h]] of Object.entries(clips)) {
    execFileSync('ffmpeg', ['-v', 'error', '-y', '-f', 'lavfi', '-i', `testsrc2=size=${w}x${h}:rate=10:duration=40`, '-c:v', 'libx264', '-preset', 'ultrafast', '-pix_fmt', 'yuv420p', '-g', '10', '-an', `${out}/${k}.mp4`])
  }
  // (Longer: the combinations are all made during one search. Subtitles to put at the top.)
  execFileSync('ffmpeg', ['-v', 'error', '-y', '-f', 'lavfi', '-i', 'testsrc2=size=360x640:rate=10:duration=150', '-c:v', 'libx264', '-preset', 'ultrafast', '-pix_fmt', 'yuv420p', '-g', '10', '-an', `${out}/long.mp4`])
  fs.writeFileSync(`${out}/a.srt`, '1\n00:00:00,000 --> 00:02:00,000\nשלום לכולם, אלה כתוביות בראש התמונה\n')
  // The player frozen (a time that stands still once window.__freeze is set, no frame callbacks): what brings the stall notice, as in playback.cjs.
  const FREEZE = () => {
    HTMLVideoElement.prototype.requestVideoFrameCallback = function () { return 0 }
    const d = Object.getOwnPropertyDescriptor(HTMLMediaElement.prototype, 'currentTime')
    Object.defineProperty(HTMLMediaElement.prototype, 'currentTime', { get() { return typeof window.__freeze === 'number' ? window.__freeze : d.get.call(this) }, set(v) { d.set.call(this, v) } })
    const pd = Object.getOwnPropertyDescriptor(HTMLMediaElement.prototype, 'paused')
    Object.defineProperty(HTMLMediaElement.prototype, 'paused', { get() { return typeof window.__freeze === 'number' && !window.__paused ? false : pd.get.call(this) } })
    const pause = HTMLMediaElement.prototype.pause, play = HTMLMediaElement.prototype.play
    HTMLMediaElement.prototype.pause = function () { window.__paused = true; return pause.call(this) }
    HTMLMediaElement.prototype.play = function () { window.__paused = false; return play.call(this) }
  }
  /** Asks the app for a message: the export, pressed while it waits, says why. */
  const message = async (p) => {
    // (One already up would go on its own time, too soon to be looked at.)
    await p.waitForSelector('.screen .toast', { state: 'detached', timeout: 20000 })
    await p.evaluate(() => document.querySelector('.export-bar .btn.primary').click())
    await p.waitForSelector('.screen .toast', { timeout: 5000 })
  }
  const b = await chromium.launch()
  const U = url + (url.includes('?') ? '&' : '?') + 'detect=side:640,rate:10,delay:90'
  let n = 0
  const sizes = [[320, 640], [360, 740], [390, 844]]
  try {
    const one = async (vw, vh, lang, clip, low, wide, mode) => {
      const tag = `${vw}x${vh}px ${lang} ${clip} lowmem=${low}${wide ? ' wide-letters' : ''}${mode ? ' ' + mode : ''}`
      const ctx = await b.newContext({ viewport: { width: vw, height: vh }, deviceScaleFactor: 2, isMobile: true, hasTouch: true, locale: lang, colorScheme: 'dark' })
      await ctx.route(/huggingface\.co|\.hf\.co/, (r) => r.abort())
      const p = await ctx.newPage()
      await p.addInitScript((l) => { try { localStorage.setItem('onit.lang', l); localStorage.setItem('onit-beta.lang', l) } catch {} }, lang === 'he-IL' ? 'he' : 'en')
      p.on('pageerror', (e) => console.log('[pageerror]', e.message))
      await p.goto(`${U}&lowmem=${low}`)
      await p.waitForTimeout(800)
      await F.openEditor(p, `${out}/${clip}.mp4`)
      await p.waitForFunction(() => document.querySelector('.view canvas')?.width > 0 && document.querySelector('video')?.readyState >= 2, null, { timeout: 30000 })
      if (wide) await p.addStyleTag({ content: '* { letter-spacing: 0.08em !important; word-spacing: 0.1em !important; }' })
      await p.click('.status-on')
      await p.waitForFunction(() => document.querySelector('.status-strip')?.dataset.state === 'detecting', null, { timeout: 30000 })
      await p.waitForSelector('.not-yet', { timeout: 10000 })
      await p.waitForTimeout(500)
      if (mode === 'toast-short') await p.addStyleTag({ content: '.screen { --screen-h: 120px !important; }' })
      // (The app's own message: the export says why it waits.)
      if (mode.startsWith('toast')) await message(p)
      if (mode === 'fullscreen') {
        await p.click('.transport .fs-open')
        await p.waitForSelector('.screen.fs', { timeout: 5000 })
        await p.waitForTimeout(400)
      }
      const m = await p.evaluate(() => {
        const r = (e) => { const x = e.getBoundingClientRect(); return { l: x.left, r: x.right, t: x.top, b: x.bottom, w: x.width, h: x.height } }
        const screen = document.querySelector('.screen'), view = screen.querySelector('.view')
        const labels = [...document.querySelectorAll('.screen .not-yet, .screen .play-hint')]
        // A word never breaks in the middle: each word's own box is on one line.
        const split = []
        for (const e of labels) {
          const w = document.createTreeWalker(e, NodeFilter.SHOW_TEXT)
          for (let nd = w.nextNode(); nd; nd = w.nextNode()) for (const mt of nd.textContent.matchAll(/\S+/g)) {
            const rg = document.createRange(); rg.setStart(nd, mt.index); rg.setEnd(nd, mt.index + mt[0].length)
            if (new Set([...rg.getClientRects()].map((q) => Math.round(q.top / 4))).size > 1) split.push(mt[0])
          }
        }
        const toast = screen.querySelector('.toast')
        const canvas = view.querySelector('canvas:not(.layer)')
        const tr = document.querySelector('.transport')
        return {
          screen: r(screen), view: r(view), canvas: r(canvas), transport: tr ? r(tr) : null, vw: innerWidth,
          labels: labels.map((e) => ({ cls: e.className, text: e.textContent.trim(), id: e.id, ...r(e), fits: e.scrollWidth <= e.clientWidth + 1, lh: parseFloat(getComputedStyle(e).lineHeight), role: e.getAttribute('role'), pe: getComputedStyle(e).pointerEvents, inView: !!e.closest('.view') })),
          split, toast: toast ? r(toast) : null, fs: screen.classList.contains('fs'),
        }
      })
      const sc = m.screen
      // The label that the faces are not blurred yet, for the whole search; beside it the play lock's hint, only where playing is locked.
      const label = m.labels.filter((l) => l.cls.includes('not-yet')), hint = m.labels.filter((l) => l.cls.includes('play-hint'))
      if (label.length !== 1) fail(`${tag}: ${label.length} labels, expected one: ` + JSON.stringify(m.labels.map((l) => l.text)))
      // Where playing is locked, the reason is a line of the label's own pill: never a second one.
      if (hint.length) fail(`${tag}: a second pill beside the label`)
      const said = lang === 'he-IL' ? ['הפנים עוד לא טושטשו · הטשטוש יופיע בסיום', 'הנגינה תחזור בסיום הזיהוי'] : ["Faces aren't blurred yet · the blur appears when it's done", 'Playback resumes when detection finishes']
      if (!label[0].text.startsWith(said[0])) fail(`${tag}: the label says ${label[0].text}`)
      const rest = label[0].text.slice(said[0].length)
      if (low ? !/הנגינה|[Pp]layback/.test(rest) : rest !== '') fail(`${tag}: the play lock's line is wrong: "${rest}"`)
      if (label[0].role !== 'status' || label[0].pe !== 'none') fail(`${tag}: the label is not a polite status that takes no touches: ${label[0].role} ${label[0].pe}`)
      // In a short box the pill says only that the faces aren't blurred yet, whole.
      const shown = await p.$eval('.screen .not-yet', (e) => e.innerText.trim())
      if (sc.h < 150 && !low && shown !== said[0].split(' · ')[0]) fail(`${tag}: in a short box the label should be the short form: "${shown}" (${sc.h} px)`)
      if (sc.h > 200 && !low && shown !== said[0]) fail(`${tag}: the label is not whole: "${shown}"`)
      for (const L of m.labels) {
        if (L.w < 20 || L.h < 10) fail(`${tag}: a notice is not shown (${L.w}x${L.h})`)
        if (L.inView) fail(`${tag}: a notice is inside the video rectangle (it would be cut by it)`)
        if (L.l < sc.l - 0.5 || L.r > sc.r + 0.5 || L.t < sc.t - 0.5 || L.b > sc.b + 0.5 || L.l < 0 || L.r > m.vw) fail(`${tag}: a notice is outside the player box: ` + JSON.stringify([L, sc]))
        if (!L.fits) fail(`${tag}: a notice's text is cut (${L.text})`)
        if (m.toast && !(L.b <= m.toast.t + 0.5 || L.t >= m.toast.b - 0.5)) fail(`${tag}: a notice overlaps the toast: ` + JSON.stringify([L, m.toast]))
        if (Math.abs((L.l + L.r) / 2 - (sc.l + sc.r) / 2) > 1.5) fail(`${tag}: a notice is not centred`)
        if (L.h > L.lh * 3 + 14) fail(`${tag}: a notice is over three lines (${L.h} px)`)
        if (mode !== 'fullscreen' && m.transport && L.b > m.transport.t + 0.5 && L.t < m.transport.b) fail(`${tag}: a notice touches the transport`)
      }
      // At the top of the player box.
      if (label[0].t - sc.t > (mode === 'fullscreen' ? 80 : 12)) fail(`${tag}: the label is not at the top: ${label[0].t - sc.t}`)
      if (m.split.length) fail(`${tag}: a word is broken in the middle: ${m.split.join(', ')}`)
      if (mode === 'fullscreen' && !m.fs) fail(`${tag}: not in full screen`)
      // The picture fills the whole video rectangle: its canvas is the view.
      for (const k of ['l', 'r', 't', 'b']) if (Math.abs(m.canvas[k] - m.view[k]) > 0.6) fail(`${tag}: the picture does not fill the video rectangle (${k}): ` + JSON.stringify([m.canvas, m.view]))
      if (clip === 'portrait' && !mode && !(m.view.w < sc.w - 20)) fail(`${tag}: the test needs a video narrower than the player box (${m.view.w} vs ${sc.w})`)
      if (n++ % 4 === 0 || wide || vw === 360 || mode === 'fullscreen') await p.screenshot({ path: `${out}/${tag.replace(/[ =]/g, '_')}.png` })
      console.log(`${tag}: ok (${Math.round(label[0].w)}x${Math.round(label[0].h)} in ${Math.round(sc.w)}, video ${Math.round(m.view.w)})`)
      await ctx.close()
    }
    /** What is on the picture now: the label whole, inside the box, and neither under nor over anything else that is there. */
    const clear = async (p, tag, want, { low = false, short = false } = {}) => {
      await p.waitForTimeout(450)
      const m = await p.evaluate(() => {
        const screen = document.querySelector('.screen'), notes = screen.querySelector('.notes')
        if (!notes) return null
        const r = (e) => { const x = e.getBoundingClientRect(); return { l: x.left, r: x.right, t: x.top, b: x.bottom } }
        // What of a box is seen: cut to the column it is in.
        const nb = r(notes)
        const cut = (q) => ({ l: Math.max(q.l, nb.l), r: Math.min(q.r, nb.r), t: Math.max(q.t, nb.t), b: Math.min(q.b, nb.b) })
        const vis = (e) => { const c = getComputedStyle(e); const x = e.getBoundingClientRect(); return c.display !== 'none' && c.visibility === 'visible' && x.width > 0 && x.height > 0 }
        const L = notes.querySelector('.not-yet')
        const others = {}
        for (const [k, sel] of Object.entries({ toast: '.toast', hint: '.screen-hint', guides: '.safe-wrap', stalled: '.preview-stalled', badge: '.orig-badge', exit: '.fs-exit', bar: '.fs-bar' })) {
          const e = screen.querySelector(sel)
          if (e && vis(e)) others[k] = e.closest('.notes') ? cut(r(e.closest('.notes > *'))) : r(e)
        }
        const ncs = getComputedStyle(notes)
        return { room: notes.clientHeight - parseFloat(ncs.paddingTop) - parseFloat(ncs.paddingBottom), screen: r(screen), label: L && vis(L) ? r(L) : null, text: L ? L.innerText.trim() : '', over: L ? [L.scrollWidth - L.clientWidth, L.scrollHeight - L.clientHeight] : [9, 9], others, inside: notes.scrollWidth <= notes.clientWidth + 1 }
      })
      const bad = (why) => fail(`${tag}: ${why}: ` + JSON.stringify(m))
      if (!m || !m.label) bad('no label')
      for (const k of want) if (!m.others[k]) bad(`the ${k} is not on screen (the case is not the one meant)`)
      const L = m.label, sc = m.screen
      if (L.l < sc.l - 0.5 || L.r > sc.r + 0.5 || L.t < sc.t - 0.5 || L.b > sc.b + 0.5) bad('the label is cut by the box')
      if (m.over[0] > 1 || m.over[1] > 1) bad('the label has text overflow')
      if (!m.inside) bad('something is wider than the box')
      const hit = (a, c) => a.r - a.l > 0.5 && c.r - c.l > 0.5 && a.b - a.t > 0.5 && c.b - c.t > 0.5 && a.l < c.r - 0.5 && c.l < a.r - 0.5 && a.t < c.b - 0.5 && c.t < a.b - 0.5
      const all = [['label', L], ...Object.entries(m.others)]
      for (let i = 0; i < all.length; i++) for (let j = i + 1; j < all.length; j++) {
        // (The exit button and the bar are the full screen's own, not notices: only the notices have to keep clear of them.)
        if (all[i][0] === 'exit' && all[j][0] === 'bar') continue
        if (hit(all[i][1], all[j][1])) bad(`${all[i][0]} and ${all[j][0]} overlap`)
      }
      // The label comes first at its edge: nothing of the column is between it and that edge.
      for (const k of ['toast', 'hint', 'guides', 'stalled']) if (m.others[k] && (low ? m.others[k].t > L.t : m.others[k].t < L.t) && m.others[k].b - m.others[k].t > 0.5) bad(`the ${k} comes before the label`)
      if (low ? sc.b - L.b > 90 : L.t - sc.t > 80) bad(`the label is not at the ${low ? 'foot' : 'top'}`)
      const short_ = !/·/.test(m.text)
      if (short && m.room >= 160) bad('the case is not a short box')
      if (short_ !== m.room < 160) bad(short_ ? 'the label is not whole' : 'a short box should have the short label')
      await p.screenshot({ path: `${out}/${tag.replace(/[ =:,+]/g, '_')}.png` })
      console.log(`${tag}: ok`)
    }
    const combos = async (vw, vh, lang, wide) => {
      const T = (w) => `combos ${vw}x${vh} ${lang}${wide ? ' wide-letters' : ''}: ${w}`
      const ctx = await b.newContext({ viewport: { width: vw, height: vh }, deviceScaleFactor: 2, isMobile: true, hasTouch: true, locale: lang, colorScheme: 'dark' })
      await ctx.route(/huggingface\.co|\.hf\.co/, (r) => r.abort())
      const p = await ctx.newPage()
      await p.addInitScript(FREEZE)
      await p.addInitScript((l) => { try { localStorage.setItem('onit.lang', l); localStorage.setItem('onit-beta.lang', l) } catch {} }, lang === 'he-IL' ? 'he' : 'en')
      p.on('pageerror', (e) => console.log('[pageerror]', e.message))
      await p.goto(U)
      await p.waitForTimeout(800)
      await F.openEditor(p, `${out}/long.mp4`)
      await p.waitForFunction(() => document.querySelector('.view canvas')?.width > 0 && document.querySelector('video')?.readyState >= 2, null, { timeout: 30000 })
      if (wide) await p.addStyleTag({ content: '* { letter-spacing: 0.08em !important; word-spacing: 0.1em !important; }' })
      await p.click('.status-on')
      await p.waitForSelector('.screen .not-yet', { timeout: 30000 })
      // (Set on the box itself: the editor's own rules for its smallest height are important too, and more exact.)
      const short = () => p.evaluate(() => { const s = document.querySelector('.screen'); for (const [k, v] of [['flex', 'none'], ['height', '120px'], ['min-height', '0'], ['--screen-h', '120px']]) s.style.setProperty(k, v, 'important') })
      const unshort = () => p.evaluate(() => { const s = document.querySelector('.screen'); for (const k of ['flex', 'height', 'min-height', '--screen-h']) s.style.removeProperty(k) })
      const full = async (on) => {
        if (on) { await p.click('.transport .fs-open'); await p.waitForSelector('.screen.fs', { timeout: 5000 }) }
        else { await p.click('.fs-exit'); await p.waitForSelector('.screen.fs', { state: 'detached', timeout: 5000 }) }
        await p.waitForTimeout(400)
      }
      /** The guides' menu (their toggle shows it, or takes it and the guides away). */
      const guides = async (on) => {
        await F.tapMenu(p, '.safe-toggle')
        await p.waitForTimeout(400)
        if (!!(await p.$('.safe-float.open')) !== on) await F.tapMenu(p, '.safe-toggle')
        if (on) await p.waitForSelector('.safe-float.open .safe-wrap', { state: 'visible' })
      }
      const adding = async (on) => {
        if (on) { await F.openFaces(p); await p.click('.add-blur') } else { await F.openFaces(p); await p.click('.add-blur') }
        await p.waitForTimeout(300)
      }
      const stall = async () => {
        await p.evaluate(() => { const v = document.querySelector('video'); v.play(); })
        await p.waitForTimeout(600)
        await p.evaluate(() => { window.__onitStallMs = 800; window.__freeze = document.querySelector('video').currentTime; window.__paused = false })
        await p.waitForSelector('.screen .preview-stalled', { timeout: 15000 })
      }
      const run = async (low) => {
        const at = low ? 'subtitles at the top, ' : ''
        const o = (x = {}) => ({ low, ...x })
        await message(p); await clear(p, T(at + 'a message'), ['toast'], o())
        await guides(true); await message(p); await clear(p, T(at + 'guides + a message'), ['guides', 'toast'], o())
        await adding(true); await message(p); await clear(p, T(at + 'add mode + guides + a message'), ['hint', 'toast'], o())
        await short(); await message(p); await clear(p, T(at + 'short: add mode + guides + a message'), ['hint'], o({ short: true })); await unshort()
        await adding(false)
        await guides(false)
        await full(true); await clear(p, T(at + 'full screen'), ['exit', 'bar'], o()); await full(false)
        await message(p); await full(true); await message(p).catch(() => {}); await clear(p, T(at + 'full screen + a message'), ['exit', 'bar'], o()); await full(false)
      }
      await run(false)
      await stall()
      await message(p); await clear(p, T('stall notice + a message'), ['stalled', 'toast'])
      await short(); await message(p); await clear(p, T('short: stall notice + a message'), [], { short: true }); await unshort()
      await full(true); await clear(p, T('full screen + stall notice'), ['stalled', 'exit', 'bar']); await full(false)
      // Subtitles at the top of the picture: the label goes to the foot, under the message and the stall notice.
      await F.openTab(p, 'subs')
      await p.setInputFiles('.srt-import input', `${out}/a.srt`)
      await p.waitForSelector('.cue-list .clip', { timeout: 15000 })
      // (On a phone the looks are a part of the subtitles' panel; the exact place is under their "manual tuning".)
      if (await p.$('.panel-head [data-sub=style]')) await p.click('.panel-head [data-sub=style]')
      await p.click('.sub-fine > summary')
      await p.click('.sub-style .positions-seg button >> nth=0')
      await p.waitForSelector('.screen .notes > .not-yet:last-child', { timeout: 10000 })
      if (await p.$('.panel:not([hidden]) .panel-close')) await p.click('.panel-close').catch(() => {})
      // (Editing let go of the stall notice: the player is let run and frozen again.)
      const thaw = () => p.evaluate(() => { window.__freeze = undefined; window.__onitStallMs = undefined })
      await thaw(); await stall()
      await message(p); await clear(p, T('subtitles at the top + stall notice + a message'), ['stalled', 'toast'], { low: true })
      await short(); await message(p); await clear(p, T('subtitles at the top, short: stall notice + a message'), [], { low: true, short: true }); await unshort()
      await full(true); await clear(p, T('subtitles at the top, full screen + stall notice'), ['exit', 'bar'], { low: true }); await full(false)
      await thaw()
      await run(true)
      if ((await F.state(p)) !== 'detecting') fail(T('the detection ended before the combinations did (the test needs a longer video)'))
      await ctx.close()
    }
    if (!process.argv[4]) for (const [vw, vh] of sizes) for (const lang of ['he-IL', 'en-US']) for (const clip of ['portrait', 'landscape']) for (const low of [0, 1]) await one(vw, vh, lang, clip, low, vw === 320 && clip === 'portrait', '')
    // A toast under the picture, and a very short box (the notice moves up, never cut or over the toast), and full screen (the notice stays).
    if (process.argv[4] !== 'combos') for (const low of [0, 1]) for (const lang of ['he-IL', 'en-US']) {
      await one(320, 640, lang, 'portrait', low, true, 'toast-short')
      await one(390, 844, lang, 'landscape', low, false, 'toast')
      await one(390, 844, lang, 'portrait', low, false, 'fullscreen')
    }
    await combos(390, 844, 'he-IL', false)
    await combos(320, 640, 'en-US', true)
  } finally { await b.close() }
  console.log('detectlabel: ok')
})().catch((e) => { console.log('FAIL ' + e.message); process.exit(1) })
