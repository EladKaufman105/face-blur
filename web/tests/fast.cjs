// Fast detection and the sensitivity, in the browser:
//  - the Faces panel's detection options: four modes, selfie's the last (fast's warning shows when it is picked), the sensitivity slider and the summary line;
//  - a fast run (the hybrid: the fused pass measured near 2.5 detections a second, YuNet's stream running; reduced only with its notice, as on a CPU-only
//    machine whose full-size YuNet can't hold 15 a second), its notice kept in the editor (Hebrew; English on a
//    phone as a pill over the video);
//  - a higher sensitivity on a clip with distant faces (classroom, detection pinned at 320 px: many borderline faces): extra
//    detections found, no fewer face tracks than the default.
// Run: node tests/fast.cjs <url> <video> <video with distant faces> <out dir>
const { chromium } = require('playwright')
require('./langpatch.cjs')
const fs = require('fs')
const F = require('./flow.cjs')
const [, , url, video, crowd, out] = process.argv
const WARN_HE = 'זיהוי מהיר מפספס פחות פנים מבעבר, אבל עלול לטשטש גם כמה דברים שאינם פנים. בקהל כדאי לבדוק את התוצאה בעורך לפני ששומרים או משתפים.'
const WARN_FAST_EN = "Fast detection misses fewer faces than before, but it may also blur a few things that aren't faces. In a crowd, check the result in the editor before you share it."

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const b = await chromium.launch()
  const logs = []
  const fail = (m) => { throw new Error(m) }
  try {
    const page = async (locale, phone) => {
      const p = await (await b.newContext(phone ? { viewport: { width: 390, height: 844 }, deviceScaleFactor: 2, isMobile: true, hasTouch: true, locale } : { viewport: { width: 1366, height: 860 }, locale })).newPage()
      p.results = []
      p.streams = []
      p.on('console', (m) => {
        logs.push(`[${m.type()}] ${m.text()}`)
        if (m.text().startsWith('ONIT analyze: result ')) p.results.push(m.text())
        if (m.text().startsWith('ONIT analyze: stream runs ')) p.streams.push(m.text())
      })
      p.on('pageerror', (e) => logs.push(`[pageerror] ${e.message}`))
      await p.goto(url)
      return p
    }
    /** The editor with [file], the Faces panel's detection options open, [mode] and [sens] chosen (nothing is started). */
    const ready = async (p, file, mode, sens) => {
      await F.openEditor(p, file)
      await F.chooseDetect(p, { mode, sensitivity: sens })
    }
    /** The analysis's result line: mode, sensitivity, tracks, reduced, the YuNet stream's runs and D (detections a second of the fused pass). */
    const result = async (p) => {
      await p.waitForFunction(() => true)
      const line = p.results[p.results.length - 1] ?? fail('no result line')
      const m = /tracks (\d+), reduced (\w+), .*; D ([\d.]+)\/s.*; mode (\w+), sensitivity ([\d.]+), extra (\d+)$/.exec(line) ?? fail('result line: ' + line)
      // Fast: the YuNet stream's own line (runs, faces, stride), logged just before the result.
      const sm = /stream runs (\d+), faces (\d+), stride (\d+) of ([\d.]+) fps/.exec(p.streams[p.streams.length - 1] ?? '')
      return { tracks: Number(m[1]), reduced: m[2] === 'true', streamRuns: sm ? Number(sm[1]) : 0, stride: sm ? Number(sm[3]) : 0, fps: sm ? Number(sm[4]) : 0, rate: Number(m[3]), mode: m[4], sensitivity: Number(m[5]), extra: Number(m[6]), line }
    }

    // ---- the Faces panel's detection options (Hebrew): the modes, fast's warning, the slider and the summary
    let p = await page('he-IL')
    await ready(p, video, 'normal', 0)
    let ui = await p.evaluate(() => ({
      modes: [...document.querySelectorAll('.detect-mode button')].map((e) => [e.textContent.trim(), e.getAttribute('aria-checked')]),
      warning: document.querySelector('.fast-warning')?.textContent.trim() ?? null,
      summary: document.querySelector('.detect-opts .more-val')?.textContent.trim(),
      overflow: document.documentElement.scrollWidth > document.documentElement.clientWidth,
    }))
    if (JSON.stringify(ui.modes) !== JSON.stringify([['מהיר', 'false'], ['רגיל', 'true'], ['מעמיק', 'false'], ['סלפי', 'false']]) || ui.warning !== null || !ui.summary.endsWith('זיהוי רגיל')) fail('the detection options: ' + JSON.stringify(ui))
    await p.click('.detect-mode .mode-fast')
    await p.evaluate(() => { const r = document.querySelector('input.sensitivity'); r.value = '0.4'; r.dispatchEvent(new Event('input', { bubbles: true })) })
    ui = await p.evaluate(() => ({ warning: document.querySelector('.fast-warning')?.textContent.trim() ?? null, summary: document.querySelector('.detect-opts .more-val')?.textContent.trim(), value: document.querySelector('.sensitivity-value')?.textContent.trim() }))
    if (ui.warning !== WARN_HE || !ui.summary.endsWith('זיהוי מהיר · מידת זהירות 40%') || ui.value !== '40%') fail('the detection options, fast at 40%: ' + JSON.stringify(ui))
    await p.screenshot({ path: `${out}/0_ready_fast.png`, fullPage: true })
    console.log('detection options:', ui.summary)

    // ---- a fast run: the fused pass about 2.5 detections a second (5 if a loaded machine's stream fell under 5 a second), YuNet's stream running, not reduced; the notice stays in the editor
    await p.click('.detect-faces')
    await F.waitDetected(p, 600000)
    let r = await result(p)
    if (r.mode !== 'fast' || r.sensitivity !== 0.4 || r.streamRuns === 0 || r.rate < 2 || r.rate > 5.6) fail('a fast run: ' + r.line)
    // reduced agrees with the stream's measured stride, per the rule (a stride over round(fps / 15) is reduced); a loaded runner may reduce, never silently.
    // (The deterministic not-reduced case is fasthybrid.cjs's pinned ynrate:12.)
    if (r.stride > Math.max(1, Math.round(r.fps / 15)) && !r.reduced) fail('a fast run with a larger stride than the target is not reduced: ' + r.line + ' stride ' + r.stride)
    let notice = await p.evaluate(() => document.querySelector('.dn-card.detect-fast .dn-text')?.textContent.trim() ?? null)
    // On a CPU-only machine (CI forces wasm) full-size YuNet often can't hold 15 a second: then the run is reduced and the notice shows, never silently.
    if (notice !== WARN_HE || !!(await p.$('.detect-reduced')) !== r.reduced) fail(`the editor after a fast run (reduced ${r.reduced}): ` + notice)
    await p.click('.tabs button[data-g=sound]')
    await p.waitForTimeout(300)
    if ((await p.evaluate(() => document.querySelector('.dn-card.detect-fast .dn-text')?.textContent.trim())) !== WARN_HE) fail('the fast notice went away with a tab')
    await p.screenshot({ path: `${out}/1_editor_fast.png` })
    console.log(`fast run: fused ${r.rate}/s, ${r.streamRuns} stream runs, ${r.tracks} tracks, reduced ${r.reduced}, notice kept`)

    // ---- a normal run of the same clip: its full rate, no fast notice
    p = await page('he-IL')
    await ready(p, video, 'normal', 0)
    await p.click('.detect-faces')
    await F.waitDetected(p, 600000)
    const n = await result(p)
    // (On a slow machine normal detection may run reduced, down to 8 a second: still well over fast's fused 2.5.)
    if (n.mode !== 'normal' || n.sensitivity !== 0 || n.rate < 1.5 * r.rate || (await p.$('.detect-fast'))) fail('a normal run: ' + n.line)
    console.log(`normal run: ${n.rate}/s, ${n.tracks} tracks`)

    // ---- English on a phone: the fast notice as a pill over the video
    p = await page('en-US', true)
    await ready(p, video, 'fast', 0)
    if ((await p.evaluate(() => document.querySelector('.fast-warning')?.textContent.trim())) !== "Fast detection misses fewer faces than before, but it may also blur a few things that aren't faces. In a crowd, check the result in the editor before you share it.") fail('the English warning')
    if (await p.evaluate(() => document.documentElement.scrollWidth > document.documentElement.clientWidth)) fail('the detection options scroll sideways on a phone')
    await p.screenshot({ path: `${out}/2_ready_phone_en.png`, fullPage: true })
    await p.click('.detect-faces')
    await F.waitDetected(p, 600000)
    const pill = await p.evaluate(() => document.querySelector('.dn-card.detect-fast .dn-text')?.textContent.trim() ?? null)
    if (pill !== WARN_FAST_EN) fail('the English notice under the video: ' + pill)
    const cut = await F.cardCut(p, 'fast')
    if (cut) fail('the fast card is cut: ' + cut)
    await p.screenshot({ path: `${out}/3_editor_phone_en.png` })
    console.log('phone en: pill')
    // The same in Hebrew: the whole card on 360x640 and 390x844.
    p = await page('he-IL', true)
    await ready(p, video, 'fast', 0)
    await p.click('.detect-faces')
    await F.waitDetected(p, 600000)
    const cutHe = await F.cardCut(p, 'fast')
    if (cutHe) fail('the fast card is cut (he): ' + cutHe)
    console.log('phone he: fast card whole')
    // Fast and reduced (forced, as a device too slow would): both said, one under the other, over the video.
    p = await page('en-US', true)
    await p.goto(url + '&detect=yunet:1,side:960,reduced:1')
    await ready(p, video, 'fast', 0)
    await p.click('.detect-faces')
    await F.waitDetected(p, 600000)
    const both = await p.evaluate(() => [...document.querySelectorAll('.detect-reduced, .detect-fast')].map((e) => (e.classList.contains('detect-reduced') ? 'detect-reduced' : 'detect-fast')))
    if (JSON.stringify(both) !== JSON.stringify(['detect-reduced', 'detect-fast'])) fail('fast and reduced on a phone: ' + JSON.stringify(both))
    await p.screenshot({ path: `${out}/3b_editor_phone_both.png` })
    console.log('phone: both notices')

    // ---- the sensitivity on a clip with distant faces: extra detections, no fewer face tracks than the default
    // Detection pinned (320 px, 15 a second, no pacing), so both runs detect the same frames whatever the machine's timing:
    // the default detections are then the same, and a sensitivity can only add. At 320 px the distant faces are borderline.
    const counts = []
    for (const s of [0, 1]) {
      p = await page('he-IL')
      await p.goto(url + '&detect=yunet:1,side:320,rate:15')
      await ready(p, crowd, 'normal', s)
      await p.click('.detect-faces')
      await F.waitDetected(p, 600000)
      const c = await result(p)
      if (c.sensitivity !== s || c.mode !== 'normal') fail('sensitivity run: ' + c.line)
      counts.push(c)
    }
    if (counts[1].tracks < counts[0].tracks) fail(`sensitivity 1 found fewer faces: ${counts[1].tracks} < ${counts[0].tracks}`)
    if (counts[0].extra !== 0 || counts[1].extra === 0) fail(`extra detections: ${counts[0].extra} at 0, ${counts[1].extra} at 1`)
    console.log(`sensitivity: ${counts[0].tracks} tracks at 0, ${counts[1].tracks} at 1 (${counts[1].extra} extra detections)`)
    console.log('fast: ok')
  } catch (e) {
    console.error(logs.slice(-40).join('\n'))
    console.error(e)
    process.exitCode = 1
  } finally {
    fs.writeFileSync(`${out}/log.txt`, logs.join('\n'))
    await b.close()
  }
})()
