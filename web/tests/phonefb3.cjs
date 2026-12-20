// Phone feedback, third round (Android Chrome, Hebrew and English, 360x640 and 390x844, dark, both phone layouts):
//  1. the speech model's choice (Subtitles > Create) is a list: one option a row, full width, name and size on one line, the warnings (Hebrew model: memory, slow) each in a full-width line of their own, nothing overlapping or cut;
//  2. the speaker count chips ("Automatic" and 2..6): the Automatic pill holds its words, the numbers are equal circles (44 px) on one row under it, no two overlap;
//  3. the timeline's filmstrip ends where the video ends: its last tile is cropped at the duration (the tracks' end), never past it.
// Run: node tests/phonefb3.cjs <url> <video with speech (speech_two.mp4)> <out dir>
const { chromium } = require('playwright')
const F = require('./flow.cjs')
const fs = require('fs')
const { execFileSync } = require('child_process')
const [, , url, video, out] = process.argv
const fail = (m) => { throw new Error(m) }
const spans = [[0.3, 2.1], [3.3, 4.3], [5.4, 7.5], [8.2, 11.0]]
const ts = (t) => new Date(t * 1000).toISOString().slice(11, 23).replace('.', ',')
const SRT = spans.map(([a, b], i) => `${i + 1}\n${ts(a)} --> ${ts(b)}\nמשפט ${i + 1}\n`).join('\n')
const sep = url.includes('?') ? '&' : '?'

const hit = (a, b) => Math.min(a.bottom, b.bottom) - Math.max(a.top, b.top) > 1 && Math.min(a.right, b.right) - Math.max(a.left, b.left) > 1

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  fs.writeFileSync(`${out}/in.srt`, SRT)
  const b = await chromium.launch()
  const errors = []
  const ctxFor = async (w, h, lang, weak = true) => {
    const ctx = await b.newContext({ viewport: { width: w, height: h }, deviceScaleFactor: 2, isMobile: true, hasTouch: true, locale: lang === 'he' ? 'he-IL' : 'en-US', colorScheme: 'dark' })
    await ctx.addInitScript(([x, weak]) => {
      try { localStorage.setItem('onit.lang', x) } catch {}
      // A weak device (a phone): the Hebrew model is its own choice, with its warnings.
      Object.defineProperty(navigator, 'hardwareConcurrency', { get: () => (weak ? 2 : 8) })
      Object.defineProperty(navigator, 'deviceMemory', { get: () => (weak ? 2 : 8) })
    }, [lang, weak])
    await ctx.route(/huggingface\.co|\.hf\.co/, (r) => r.abort())
    return ctx
  }
  try {
    // ---- 1 and 2: the model chooser and the speaker chips
    for (const lang of ['he', 'en']) for (const sheet of [1, 0]) for (const [w, h] of [[360, 640], [390, 844]]) {
      const tag = `${lang} ${w}x${h} sheet=${sheet}`
      const ctx = await ctxFor(w, h, lang)
      const p = await ctx.newPage()
      p.on('pageerror', (e) => errors.push(e.message))
      await p.goto(`${url}${sep}sheet=${sheet}`)
      await p.waitForTimeout(600)
      await F.pickIn(p, video, 'subs')
      await p.waitForSelector('.editor .tabs', { timeout: 60000 })
      await p.waitForSelector('.speech-quality', { state: 'attached', timeout: 20000 })
      await p.evaluate(() => document.querySelectorAll('details.subs-more, details.sub-fine').forEach((d) => { d.open = true }))
      // Hebrew speech, the Hebrew model chosen: all three options and both warnings.
      await p.locator('.lang-chips .chip', { hasText: /^(✓\s*)?(עברית|Hebrew)$/ }).first().click().catch(() => {})
      await p.waitForSelector('.speech-quality [data-q=hebrew]', { timeout: 10000 }).catch(() => fail(`${tag}: no Hebrew model option on a weak device`))
      await p.click('.speech-quality [data-q=hebrew]')
      await p.waitForSelector('.speech-memory', { timeout: 5000 }).catch(() => fail(`${tag}: no memory warning`))
      await p.waitForTimeout(1500) // (the device is asked once: the slow warning may follow)
      await p.locator('.speech-quality').scrollIntoViewIfNeeded()
      const g = await p.evaluate(() => {
        const rc = (e) => { const r = e.getBoundingClientRect(); return { top: r.top, bottom: r.bottom, left: r.left, right: r.right, w: r.width, h: r.height } }
        const box = document.querySelector('.speech-quality')
        const opts = [...box.querySelectorAll('.qopt')].map((e) => ({ q: e.dataset.q, ...rc(e), cut: [...e.querySelectorAll('.qname, .qsize, .qdesc')].some((x) => x.scrollWidth > x.clientWidth + 1) }))
        const warns = [...box.querySelectorAll('.qwarn')].map((e) => ({ cls: e.className, ...rc(e), cut: e.scrollWidth > e.clientWidth + 1 }))
        return { box: rc(box), opts, warns, vw: innerWidth, over: document.documentElement.scrollWidth - innerWidth }
      })
      if (g.opts.length !== 3) fail(`${tag}: ${g.opts.length} options, wanted 3`)
      if (!g.warns.some((x) => /speech-memory/.test(x.cls))) fail(`${tag}: the memory warning is not in its own line`)
      const all = [...g.opts, ...g.warns]
      for (let i = 0; i < all.length; i++) {
        const a = all[i]
        if (a.left < -0.5 || a.right > g.vw + 0.5) fail(`${tag}: ${a.q ?? a.cls} is off the screen ${JSON.stringify(a)}`)
        if (a.w < g.box.w * 0.9) fail(`${tag}: ${a.q ?? a.cls} is not full width (${a.w} of ${g.box.w})`)
        if (a.cut) fail(`${tag}: ${a.q ?? a.cls} has cut text`)
        for (let j = i + 1; j < all.length; j++) if (hit(a, all[j])) fail(`${tag}: ${a.q ?? a.cls} overlaps ${all[j].q ?? all[j].cls}`)
      }
      for (let i = 1; i < g.opts.length; i++) if (g.opts[i].top < g.opts[i - 1].bottom - 0.5) fail(`${tag}: options are not one per row`)
      for (const o of g.opts) if (o.h > 90) fail(`${tag}: ${o.q} is a tall pill (${o.h}px)`)
      if (g.over > 0) fail(`${tag}: the page overflows sideways`)
      for (let i = 0; i < 2; i++) { const up = await p.$('.ts-bigger:not([disabled])'); if (up) { await up.click(); await p.waitForTimeout(500) } }
      await p.locator('.speech-quality').evaluate((e) => e.scrollIntoView({ block: 'center' }))
      await p.waitForTimeout(300)
      await p.screenshot({ path: `${out}/model_chooser_${lang}_${w}x${h}_sheet${sheet}.png` })
      // The speaker chips (the card shows once there are subtitles).
      await p.setInputFiles('.srt-import input', `${out}/in.srt`)
      await p.waitForSelector('.cue-speaker, .tl-cue, .cue', { timeout: 20000 }).catch(() => {})
      const mk = await p.$('.panel-head [data-sub=make]')
      if (mk) await mk.click()
      await p.waitForSelector('.speaker-count', { state: 'attached', timeout: 15000 })
      await p.evaluate(() => document.querySelectorAll('details.subs-more, details.sub-fine').forEach((d) => { d.open = true }))
      await p.locator('.speaker-count').scrollIntoViewIfNeeded()
      await p.waitForTimeout(400)
      const s = await p.evaluate(() => {
        const rc = (e) => { const r = e.getBoundingClientRect(); return { top: r.top, bottom: r.bottom, left: r.left, right: r.right, w: r.width, h: r.height } }
        const chips = [...document.querySelectorAll('.speaker-count .chip')].map((e) => ({ auto: e.classList.contains('spk-auto'), ...rc(e), cut: e.scrollWidth > e.clientWidth + 1, text: e.textContent.trim() }))
        return { chips, box: rc(document.querySelector('.speaker-count')), vw: innerWidth }
      })
      if (s.chips.length !== 6) fail(`${tag}: ${s.chips.length} speaker chips, wanted 6`)
      for (let i = 0; i < s.chips.length; i++) {
        const a = s.chips[i]
        if (a.cut) fail(`${tag}: speaker chip "${a.text}" overflows itself ${JSON.stringify(a)}`)
        if (a.left < -0.5 || a.right > s.vw + 0.5) fail(`${tag}: speaker chip off the screen`)
        if (!a.auto && Math.abs(a.w - a.h) > 1) fail(`${tag}: the number chip "${a.text}" is not a circle (${a.w}x${a.h})`)
        if (a.auto && a.w < a.h * 2) fail(`${tag}: the Automatic chip is not a pill (${a.w}x${a.h})`)
        for (let j = i + 1; j < s.chips.length; j++) if (hit(a, s.chips[j])) fail(`${tag}: speaker chip "${a.text}" overlaps "${s.chips[j].text}"`)
      }
      const nums = s.chips.filter((x) => !x.auto)
      if (new Set(nums.map((x) => Math.round(x.w))).size !== 1) fail(`${tag}: the number chips are not equal`)
      if (new Set(nums.map((x) => Math.round(x.top))).size !== 1) fail(`${tag}: the number chips are not on one row ${JSON.stringify(s)}`)
      const au = s.chips.find((x) => x.auto)
      if (au.bottom > nums[0].top + 0.5 || au.right - au.left < 90) fail(`${tag}: the Automatic pill is not a roomy row above the numbers ${JSON.stringify(au)}`)
      await p.screenshot({ path: `${out}/speaker_chips_${lang}_${w}x${h}_sheet${sheet}.png` })
      await ctx.close()
      console.log(`ok   ${tag}: model chooser and speaker chips`)
    }

    // ---- 3: the filmstrip ends at the video's end
    {
      const clip = `${out}/bars.mp4`
      execFileSync('ffmpeg', ['-v', 'error', '-y', '-f', 'lavfi', '-i', 'testsrc2=size=640x360:rate=24:duration=17.3', '-c:v', 'libx264', '-pix_fmt', 'yuv420p', '-g', '12', clip])
      for (const [w, h] of [[360, 640], [390, 844]]) {
        const ctx = await ctxFor(w, h, 'he', false)
        const p = await ctx.newPage()
        p.on('pageerror', (e) => errors.push(e.message))
        await p.goto(url)
        await F.openEditor(p, clip)
        await p.waitForSelector('.tl-strip .tl-thumb', { timeout: 30000 })
        await p.waitForFunction(() => document.querySelectorAll('.tl-strip .tl-thumb').length >= 30, null, { timeout: 60000 })
        await p.evaluate(() => { const v = document.querySelector('video'); v.pause(); v.currentTime = v.duration - 0.05 })
        await p.waitForTimeout(800)
        const r = await p.evaluate(() => {
          const inner = document.querySelector('.tl-inner').getBoundingClientRect()
          const scroll = document.querySelector('.tl-scroll')
          const pad = scroll.clientWidth / 2
          const end = inner.right - pad // the duration's right edge (the tracks' end)
          const th = [...document.querySelectorAll('.tl-strip .tl-thumb')].map((e) => e.getBoundingClientRect())
          const maxR = Math.max(...th.map((x) => x.right))
          const strip = document.querySelector('.tl-strip').getBoundingClientRect()
          return { end, maxR, n: th.length, stripR: strip.right, innerR: inner.right, pad }
        })
        if (r.maxR > r.end + 0.5) fail(`${w}x${h}: the filmstrip runs ${(r.maxR - r.end).toFixed(1)}px past the video's end ${JSON.stringify(r)}`)
        if (r.maxR < r.end - 3) fail(`${w}x${h}: the filmstrip stops ${(r.end - r.maxR).toFixed(1)}px short of the end ${JSON.stringify(r)}`)
        await ctx.close()
        console.log(`ok   ${w}x${h}: the filmstrip ends at the video's end (${r.n} tiles)`)
      }
    }
    if (errors.length) fail('page errors: ' + errors.join(' | '))
    console.log('PASS')
  } finally {
    await b.close()
  }
})().catch((e) => { console.error('FAIL', e.message); process.exit(1) })
