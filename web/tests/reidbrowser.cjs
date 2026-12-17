// Face re-identification in the browser (docs/face-reid.md): the real pipeline (detection, tracking, SFace on the device) groups the
// stretches of one face into a person as part of the detection itself, and the editor shows one tile and one row for each person.
//  - stress_cuts (two men and a woman seen again after cuts), the person never asked: the faces come in already grouped (fewer people than
//    blurs) with no tap, the face model fetched by the detection, no "group" button; the blurs are exactly the same stretches as with
//    the grouping off (coverage never shrinks); a person's stretches share a lane row and never overlap; a person's tile turns all its
//    stretches off and on; one undo step each for separate and merge; two people on screen together cannot be merged by hand.
//  - Grouping turned off (stored 'off': kept off): nothing fetched, nothing grouped, the button says the size and groups by hand.
//  - classroom (four people on screen together, all the time): nobody is grouped.
// The export is in reidexport.cjs; Cancel and the Wi-Fi-only rule in reidwifi.cjs.
// Run: node tests/reidbrowser.cjs <url> <out dir> <stress_cuts.mp4> <classroom.mp4>
const fs = require('fs')
const R = require('./reidflow.cjs')
const [, , url, out, stress, classroom] = process.argv
const { chromium, F, open, state, reidLine, times, toast } = R(url, out)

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
