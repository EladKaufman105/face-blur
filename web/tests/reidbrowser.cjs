// Face re-identification in the browser (docs/face-reid.md): the real pipeline (detection, tracking, SFace on the device) groups the
// stretches of one face into a person as part of the detection itself, and the editor shows one tile and one row for each person.
//  - stress_cuts (two men and a woman seen again after cuts), the person never asked: the faces come in already grouped (fewer people than
//    blurs) with no tap, the face model fetched by the detection, no "group" button; the blurs are exactly the same stretches as with
//    the grouping off (coverage never shrinks) and the exported video is the same as the one made with grouping off (every face blurred,
//    Cancel on the comparing step keeps the faces blurred and ungrouped); a person's stretches share a lane row and never overlap; a
//    person's tile turns all its stretches off and on; one undo step each for separate and merge; two people on screen together cannot
//    be merged by hand.
//  - Grouping turned off in Settings (stored 'off': kept off): nothing fetched, nothing grouped, the button says the size and groups by hand.
//  - The rule "Wi-Fi only" on mobile data: the detection completes without grouping and the blurs are intact, the Faces panel says
//    "Grouping into people runs on Wi-Fi", and when Wi-Fi comes the faces are grouped by themselves.
//  - classroom (four people on screen together, all the time): nobody is grouped.
// Run: node tests/reidbrowser.cjs <url> <out dir> <stress_cuts.mp4> <classroom.mp4>
const { chromium } = require('playwright')
const F = require('./flow.cjs')
const fs = require('fs')
const [, , url, out, stress, classroom] = process.argv

/**
 * A page with the clip's blur on. [o.choice]: the stored 'onit.identity'; [o.metered]: the browser says mobile data (and [o.wifiOnly] the
 * person's rule is Wi-Fi only); [o.wait] false: returns as soon as the detection started (a test cancels it).
 */
async function open(b, clip, detect, o = {}) {
  const ctx = await b.newContext({ viewport: { width: 1366, height: 860 }, locale: 'he-IL' })
  // The person's choice about grouping (lib/identity.ts): never made unless given (grouping is then on).
  if (o.choice) await ctx.addInitScript((c) => { try { localStorage.setItem('onit.identity', c) } catch {} }, o.choice)
  if (o.wifiOnly) await ctx.addInitScript(() => { try { localStorage.setItem('onit.models.rule', JSON.stringify({ wifiOnly: true, askOverMb: 50 })) } catch {} })
  // A connection the test moves between mobile data and Wi-Fi (the browser's own 'change' event).
  await ctx.addInitScript((m) => {
    const c = new EventTarget(); c.type = m ? 'cellular' : 'wifi'; c.saveData = false
    Object.defineProperty(navigator, 'connection', { value: c, configurable: true })
    window.__setConn = (t) => { c.type = t; c.dispatchEvent(new Event('change')) }
  }, !!o.metered)
  const p = await ctx.newPage()
  const logs = []
  const requests = []
  p.on('request', (r) => requests.push(r.url()))
  p.on('console', (m) => logs.push(m.text()))
  p.on('pageerror', (e) => logs.push(`[pageerror] ${e.message}`))
  await p.goto(url + (url.includes('?') ? '&' : '?') + 'detect=' + detect)
  if (o.wait === false) {
    await F.openEditor(p, clip)
    await F.runDetect(p, { wait: false })
    return { p, logs, requests }
  }
  await F.startBlur(p, clip)
  await p.waitForSelector('.editor, .no-faces, .card.error', { timeout: 900000 })
  const err = await p.evaluate(() => document.querySelector('.card.error')?.textContent).catch(() => null)
  if (err) throw new Error('analysis: ' + err)
  await p.waitForSelector('.faces .face')
  await p.waitForTimeout(800)
  return { p, logs, requests }
}
const gray = (f, t, w, h) => require('child_process').execFileSync('ffmpeg', ['-v', 'error', '-ss', String(t), '-i', f, '-frames:v', '1', '-vf', `scale=${w}:${h},format=gray`, '-f', 'rawvideo', '-'], { maxBuffer: 1 << 26 })
/** Export from the editor and save the file as [name]. */
async function exportTo(p, name) {
  await p.click('.export-bar .btn.primary')
  await p.click('.export-go')
  await p.waitForSelector('.result video, .card.error', { timeout: 900000 })
  const err = await p.evaluate(() => document.querySelector('.card.error')?.textContent)
  if (err) throw new Error('export: ' + err)
  const href = await p.getAttribute('a[download]', 'href')
  const bytes = await p.evaluate(async (h) => Array.from(new Uint8Array(await (await fetch(h)).arrayBuffer())), href)
  fs.writeFileSync(`${out}/${name}`, Buffer.from(bytes))
  return `${out}/${name}`
}
/** The biggest 12 px block's mean difference between two videos' frames at [ts] (the pictures are the same where it is near 0). */
function maxBlockDiff(a, c, ts, W = 144, H = 252) {
  let most = 0
  for (const t of ts) {
    const x = gray(a, t, W, H), y = gray(c, t, W, H)
    for (let by = 0; by < H; by += 12) for (let bx = 0; bx < W; bx += 12) {
      let d = 0
      for (let yy = by; yy < by + 12; yy++) for (let xx = bx; xx < bx + 12; xx++) d += Math.abs(x[yy * W + xx] - y[yy * W + xx])
      most = Math.max(most, d / 144)
    }
  }
  if (!Number.isFinite(most)) throw new Error('the pictures could not be compared')
  return most
}
const state = (p) => p.evaluate(() => ({
  tiles: [...document.querySelectorAll('.faces .face')].map((e) => ({ person: Number(e.dataset.person), segments: Number(e.dataset.segments), off: e.classList.contains('off') })),
  blocks: [...document.querySelectorAll('.tl-face')].map((e) => ({ no: Number(e.dataset.person), a: Number(e.dataset.a), b: Number(e.dataset.b), off: e.classList.contains('off'), multi: e.classList.contains('multi'), row: [...e.parentElement.parentElement.children].indexOf(e.parentElement) })),
}))
const reidLine = (logs) => logs.find((l) => /ONIT analyze: reid /.test(l))
const times = (blocks) => blocks.map((x) => `${x.a.toFixed(3)}-${x.b.toFixed(3)}`).sort()
const toast = (p) => p.evaluate(() => document.querySelector('.toast')?.textContent ?? '')

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const b = await chromium.launch()
  try {
    // ---- stress_cuts, grouping turned off (stored 'off': stays off): nothing fetched, nothing grouped, the button asks by hand
    const pin = 'yunet:1,side:640,rate:8,reid:1'
    const off = await open(b, stress, pin, { choice: 'off' })
    const s0 = await state(off.p)
    if (reidLine(off.logs)) throw new Error('grouped with the grouping turned off')
    if (off.requests.some((u) => /sface/.test(u))) throw new Error('the face model was fetched with the grouping turned off')
    const label = await off.p.textContent('.group-people')
    if (!/38|MB/.test(label)) throw new Error('the button shows no size: ' + label)
    if (await off.p.$('.group-wifi-note')) throw new Error('the Wi-Fi note with the grouping turned off')
    if (s0.tiles.length !== s0.blocks.length || s0.tiles.some((t) => t.segments !== 1)) throw new Error('without grouping every blur is a person: ' + JSON.stringify(s0.tiles))
    await off.p.click('.group-people')
    await off.p.waitForFunction(() => !document.querySelector('.group-people') || document.querySelector('.faces .face.multi'), null, { timeout: 300000 })
    await off.p.waitForTimeout(500)
    if (!off.requests.some((u) => /sface/.test(u))) throw new Error('the face model was not fetched after the tap')
    const sLate = await state(off.p)
    if (sLate.tiles.length >= s0.tiles.length) throw new Error('grouping by hand grouped nothing: ' + sLate.tiles.length + ' of ' + s0.tiles.length)
    if (JSON.stringify(times(sLate.blocks)) !== JSON.stringify(times(s0.blocks))) throw new Error('grouping by hand changed the blurs')
    if ((await off.p.evaluate(() => localStorage.getItem('onit.identity'))) !== 'off') throw new Error('a tap on the button turned the setting back on')
    const offFile = await exportTo(off.p, 'off.mp4')
    await off.p.context().close()

    // ---- the person never chose: the faces come in grouped, with no tap
    const on = await open(b, stress, pin)
    const p = on.p
    const line = reidLine(on.logs)
    if (!line) throw new Error('no grouping line in the log:\n' + on.logs.join('\n'))
    console.log(line.slice(0, 330))
    const m = /reid (\d+) tracks -> (\d+) people.*crops (\d+)\/(\d+)/.exec(line)
    if (!m) throw new Error('grouping line: ' + line)
    if (!on.requests.some((u) => /sface/.test(u))) throw new Error('the detection did not fetch the face model')
    if (await p.$('.group-people, .group-wifi-note, .group-later-note')) throw new Error('a group button or note after an automatic grouping')
    const s1 = await state(p)
    await p.screenshot({ path: `${out}/1_grouped.png` })
    // The blurs are the same stretches at the same times: grouping only labels them (coverage never shrinks).
    if (JSON.stringify(times(s0.blocks)) !== JSON.stringify(times(s1.blocks))) throw new Error('grouping changed the blurs:\n' + times(s0.blocks) + '\n' + times(s1.blocks))
    if (s1.blocks.length !== Number(m[1])) throw new Error('blocks ' + s1.blocks.length + ' tracks ' + m[1])
    if (s1.tiles.length !== sLate.tiles.length) throw new Error(`grouping by hand gave ${sLate.tiles.length} people, the detection ${s1.tiles.length}`)
    if (s1.tiles.length !== Number(m[2]) || s1.tiles.length >= s1.blocks.length) throw new Error(`people ${s1.tiles.length} of ${s1.blocks.length} blurs (log ${m[2]}): nothing was grouped`)
    if (Number(m[3]) < 20) throw new Error('only ' + m[3] + ' crops were embedded')
    // Each person: its stretches in one row, in time, never overlapping; the tile says how many.
    s1.tiles.forEach((t, i) => {
      const mine = s1.blocks.filter((x) => x.no === i + 1).sort((x, y) => x.a - y.a)
      if (mine.length !== t.segments) throw new Error(`person ${i + 1}: tile says ${t.segments}, lane has ${mine.length}`)
      if (new Set(mine.map((x) => x.row)).size !== 1) throw new Error(`person ${i + 1}: stretches in several rows`)
      for (let k = 1; k < mine.length; k++) if (mine[k].a < mine[k - 1].b - 0.001) throw new Error(`person ${i + 1}: two stretches on screen together`)
    })
    const multi = s1.tiles.findIndex((t) => t.segments > 1)
    const segs = s1.tiles[multi].segments

    // A person's tile turns all its stretches off, and on.
    await p.click(`.faces .face >> nth=${multi}`)
    await p.waitForTimeout(300)
    let s = await state(p)
    if (s.blocks.filter((x) => x.off).length !== segs || s.blocks.filter((x) => x.off).some((x) => x.no !== multi + 1)) throw new Error('the tile did not turn its stretches off: ' + JSON.stringify(s.blocks.filter((x) => x.off)))
    await p.click(`.faces .face >> nth=${multi}`)
    await p.waitForTimeout(300)
    s = await state(p)
    if (s.blocks.some((x) => x.off)) throw new Error('the tile did not turn its stretches back on')

    // Separate one stretch (the bar's button), undo.
    await p.click(`.tl-face.multi >> nth=0`)
    await p.waitForSelector('.blur-separate')
    await p.click('.blur-separate')
    await p.waitForTimeout(300)
    s = await state(p)
    if (s.tiles.length !== s1.tiles.length + 1) throw new Error('separate: people ' + s.tiles.length)
    if (JSON.stringify(times(s.blocks)) !== JSON.stringify(times(s0.blocks))) throw new Error('separate changed the blurs')
    await p.keyboard.press('Control+z')
    await p.waitForTimeout(300)
    s = await state(p)
    if (s.tiles.length !== s1.tiles.length) throw new Error('undo of separate: people ' + s.tiles.length)

    // Merge by hand: two people that are never on screen together, then two that are (refused); undo.
    const span = (i) => { const bl = s1.blocks.filter((x) => x.no === i + 1); return [Math.min(...bl.map((x) => x.a)), Math.max(...bl.map((x) => x.b))] }
    const clash = (i, j) => s1.blocks.some((x) => x.no === i + 1 && s1.blocks.some((y) => y.no === j + 1 && !(x.b <= y.a || y.b <= x.a)))
    let free = null, busy = null
    for (let i = 0; i < s1.tiles.length; i++) for (let j = i + 1; j < s1.tiles.length; j++) { if (!clash(i, j) && !free) free = [i, j]; if (clash(i, j) && !busy) busy = [i, j] }
    void span
    if (!free || !busy) throw new Error('no pair to merge by hand')
    await p.click('.merge-people')
    await p.click(`.faces .face >> nth=${busy[0]}`)
    await p.click(`.faces .face >> nth=${busy[1]}`)
    await p.waitForTimeout(300)
    s = await state(p)
    if (s.tiles.length !== s1.tiles.length) throw new Error('merged two people on screen together')
    if (!/לא אותו אדם|not the same person/.test(await toast(p))) throw new Error('no reason given: ' + (await toast(p)))
    await p.click(`.faces .face >> nth=${free[0]}`)
    await p.click(`.faces .face >> nth=${free[1]}`)
    await p.waitForTimeout(300)
    s = await state(p)
    if (s.tiles.length !== s1.tiles.length - 1) throw new Error('merge by hand: people ' + s.tiles.length)
    if (JSON.stringify(times(s.blocks)) !== JSON.stringify(times(s0.blocks))) throw new Error('merge by hand changed the blurs')
    await p.keyboard.press('Control+z')
    await p.waitForTimeout(300)
    s = await state(p)
    if (s.tiles.length !== s1.tiles.length) throw new Error('undo of merge: people ' + s.tiles.length)
    await p.screenshot({ path: `${out}/2_edited.png` })
    await p.context().close()

    // ---- every face is still blurred in the export: the video is the one made with the grouping off, and it is blurred (not the clip as it is)
    const ex = await open(b, stress, pin)
    if (!reidLine(ex.logs)) throw new Error('the export test: no grouping')
    const onFile = await exportTo(ex.p, 'on.mp4')
    const ts = [1, 4, 7, 10, 13]
    const same = maxBlockDiff(offFile, onFile, ts)
    const blurred = maxBlockDiff(stress, onFile, ts)
    console.log('export: grouped vs grouping off, most', same.toFixed(2), '; grouped vs the clip, most', blurred.toFixed(1))
    if (same > 4) throw new Error('the export with grouping differs from the one without: ' + same)
    if (blurred < 15) throw new Error('the faces are not blurred in the export: ' + blurred)
    await ex.p.context().close()

    // ---- Cancel while the faces are being compared: the faces found stay (blurred, ungrouped), the export opens, the panel says so
    const cx = await open(b, stress, pin, { wait: false })
    await cx.p.waitForFunction(() => /משווה פנים/.test(document.querySelector('.rerun-progress')?.textContent ?? ''), null, { timeout: 600000 })
    if (!(await cx.p.isDisabled('.export-bar .btn.primary'))) throw new Error('export enabled while the faces are being compared')
    await cx.p.click('.status-cancel')
    await F.waitDetected(cx.p)
    await cx.p.waitForSelector('.faces .face')
    if (await cx.p.isDisabled('.export-bar .btn.primary')) throw new Error('export still blocked after Cancel on the grouping')
    const sc = await state(cx.p)
    if (JSON.stringify(times(sc.blocks)) !== JSON.stringify(times(s0.blocks))) throw new Error('Cancel on the grouping changed the blurs')
    if (sc.tiles.length !== sc.blocks.length) throw new Error('grouped after Cancel')
    if (!['ok', 'check'].includes(await F.state(cx.p))) throw new Error('the strip after Cancel: ' + (await F.state(cx.p)))
    await cx.p.waitForSelector('.group-later-note')
    await cx.p.waitForSelector('.group-people')
    await cx.p.waitForTimeout(1500)
    if ((await state(cx.p)).tiles.length !== sc.tiles.length) throw new Error('the skipped grouping was tried again by itself')
    await cx.p.context().close()

    // ---- the rule is Wi-Fi only and the network is mobile data: the detection completes without grouping, the blurs are intact, the model is not fetched
    const wf = await open(b, stress, pin, { metered: true, wifiOnly: true })
    const sw = await state(wf.p)
    if (JSON.stringify(times(sw.blocks)) !== JSON.stringify(times(s0.blocks))) throw new Error('the blurs differ on mobile data:\n' + times(s0.blocks) + '\n' + times(sw.blocks))
    if (reidLine(wf.logs) || wf.requests.some((u) => /sface/.test(u))) throw new Error('grouped or fetched the model on mobile data under "Wi-Fi only"')
    if (sw.tiles.length !== sw.blocks.length) throw new Error('grouped on mobile data')
    if (!['ok', 'check'].includes(await F.state(wf.p))) throw new Error('the strip on mobile data: ' + (await F.state(wf.p)))
    if (await wf.p.isDisabled('.export-bar .btn.primary')) throw new Error('export blocked on mobile data')
    const note = await wf.p.textContent('.group-wifi-note')
    if (!/Wi-Fi/.test(note)) throw new Error('the note: ' + note)
    await wf.p.waitForSelector('.group-people')
    await wf.p.screenshot({ path: `${out}/3_wifi_note.png` })
    // Wi-Fi comes: the faces are grouped by themselves, the blurs the same.
    await wf.p.evaluate(() => window.__setConn('wifi'))
    await wf.p.waitForFunction(() => !document.querySelector('.group-people') && document.querySelector('.faces .face.multi'), null, { timeout: 300000 })
    if (!wf.requests.some((u) => /sface/.test(u))) throw new Error('the model was not fetched when Wi-Fi came')
    const sw2 = await state(wf.p)
    if (JSON.stringify(times(sw2.blocks)) !== JSON.stringify(times(s0.blocks))) throw new Error('grouping on Wi-Fi changed the blurs')
    if (sw2.tiles.length !== s1.tiles.length) throw new Error(`on Wi-Fi ${sw2.tiles.length} people, the detection ${s1.tiles.length}`)
    await wf.p.context().close()

    // ---- classroom: four people on screen together: none grouped
    const cr = await open(b, classroom, 'yunet:1,side:640,rate:5,reid:1')
    const c = await state(cr.p)
    const cl = reidLine(cr.logs)
    console.log((cl ?? 'no grouping line').slice(0, 200))
    if (c.tiles.length !== c.blocks.length || c.blocks.some((x) => x.multi)) throw new Error('classroom: people on screen together were grouped')
    if (c.tiles.length < 3) throw new Error('classroom: only ' + c.tiles.length + ' faces')
    await cr.p.context().close()
    console.log(`reidbrowser: ok (stress_cuts ${s1.blocks.length} blurs -> ${s1.tiles.length} people, ${m[3]} crops, ${(Number(/total (\d+) ms/.exec(line)[1]) / 1000).toFixed(1)} s; classroom ${c.tiles.length} people)`)
  } finally {
    await b.close()
  }
})().catch((e) => { console.error('FAIL', e.message); process.exit(1) })
