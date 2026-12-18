// The faces' grouping never blocks or delays the blur (docs/face-reid.md), on stress_cuts:
//  - the rule is "Wi-Fi only" and the network is mobile data: the detection completes without grouping, every blur is there and the export is
//    open, the model is not fetched, the Faces panel says "Grouping into people runs on Wi-Fi" with the button; when Wi-Fi comes the faces
//    are grouped by themselves, the blurs the same stretches;
//  - Cancel while the faces are being compared (the export waits until then): the faces found stay, blurred and ungrouped, the export opens,
//    the panel says the grouping did not finish, and it is not tried again by itself.
//  - the rule is asked again when the model is about to be fetched (Wi-Fi at the start, mobile data before the grouping: nothing fetched), an
//    Undo of the grouping is not redone by itself and Redo still works, and nothing groups while an export runs.
// Run: node tests/reidwifi.cjs <url> <out dir> <stress_cuts.mp4>
const R = require('./reidflow.cjs')
const fs = require('fs')
const [, , url, out, stress] = process.argv
const { chromium, F, open, state, reidLine, times } = R(url, out)

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const b = await chromium.launch()
  try {
    const pin = 'yunet:1,side:640,rate:8,reid:1'
    // ---- the rule is Wi-Fi only and the network is mobile data: the detection completes without grouping, the blurs are intact, the model is not fetched
    const wf = await open(b, stress, pin, { metered: true, wifiOnly: true })
    const sw = await state(wf.p)
    if (sw.blocks.length < 5) throw new Error('few blurs on mobile data: ' + sw.blocks.length)
    if (reidLine(wf.logs) || wf.requests.some((u) => /sface/.test(u))) throw new Error('grouped or fetched the model on mobile data under "Wi-Fi only"')
    if (sw.tiles.length !== sw.blocks.length) throw new Error('grouped on mobile data')
    if (!['ok', 'check'].includes(await F.state(wf.p))) throw new Error('the strip on mobile data: ' + (await F.state(wf.p)))
    if (await wf.p.isDisabled('.export-bar .btn.primary')) throw new Error('export blocked on mobile data')
    const note = await wf.p.textContent('.group-wifi-note')
    if (!/Wi-Fi/.test(note)) throw new Error('the note: ' + note)
    await wf.p.waitForSelector('.group-people')
    await wf.p.screenshot({ path: `${out}/3_wifi_note.png` })
    // A face turned off (track 0, a person the model matches with others) and its Undo (a redo step stays): grouping by itself waits while a
    // redo step exists, so Wi-Fi coming fetches nothing; the Redo ends the wait and the faces group. An off face is never put into a person with
    // a blurred one (a tap on that person's tile would unblur the blurred face): every person is all on or all off.
    await wf.p.click('.faces .face[data-person="-1"]')
    await wf.p.waitForTimeout(300)
    await wf.p.keyboard.press('Control+z')
    await wf.p.waitForTimeout(300)
    await wf.p.evaluate(() => window.__setConn('wifi'))
    await wf.p.waitForTimeout(4000)
    if (wf.requests.some((u) => /sface/.test(u)) || (await state(wf.p)).tiles.length !== sw.tiles.length) throw new Error('grouped while a redo step existed')
    await wf.p.keyboard.press('Control+Shift+z')
    await wf.p.waitForFunction(() => !document.querySelector('.group-people') && document.querySelector('.faces .face.multi'), null, { timeout: 300000 })
    if (!wf.requests.some((u) => /sface/.test(u))) throw new Error('the model was not fetched when the redo step ended')
    const sw2 = await state(wf.p)
    if (JSON.stringify(times(sw2.blocks)) !== JSON.stringify(times(sw.blocks))) throw new Error('grouping on Wi-Fi changed the blurs')
    if (sw2.tiles.length >= sw.tiles.length) throw new Error(`on Wi-Fi ${sw2.tiles.length} people of ${sw.blocks.length} blurs: nothing was grouped`)
    if (sw2.blocks.filter((x) => x.off).length < 1) throw new Error('the face turned off is not off')
    for (const t of sw2.tiles) { const bs = sw2.blocks.filter((x) => x.no === sw2.tiles.indexOf(t) + 1); if (new Set(bs.map((x) => x.off)).size > 1) throw new Error('a person holds an off and a blurred face: ' + JSON.stringify(bs)) }
    await wf.p.context().close()

    // ---- Cancel while the faces are being compared: the faces found stay (blurred, ungrouped), the export opens, the panel says so
    const cx = await open(b, stress, pin, { wait: false })
    await cx.p.waitForFunction(() => /משווה פנים/.test(document.querySelector('.rerun-progress')?.textContent ?? ''), null, { timeout: 600000 })
    if (!(await cx.p.isDisabled('.export-bar .btn.primary'))) throw new Error('export enabled while the faces are being compared')
    await cx.p.click('.status-cancel')
    await F.waitDetected(cx.p)
    await cx.p.waitForSelector('.faces .face')
    if (await cx.p.isDisabled('.export-bar .btn.primary')) throw new Error('export still blocked after Cancel on the grouping')
    const sc = await state(cx.p)
    if (JSON.stringify(times(sc.blocks)) !== JSON.stringify(times(sw.blocks))) throw new Error('Cancel on the grouping changed the blurs')
    if (sc.tiles.length !== sc.blocks.length) throw new Error('grouped after Cancel')
    if (!['ok', 'check'].includes(await F.state(cx.p))) throw new Error('the strip after Cancel: ' + (await F.state(cx.p)))
    await cx.p.waitForSelector('.group-later-note')
    await cx.p.waitForSelector('.group-people')
    await cx.p.waitForTimeout(1500)
    if ((await state(cx.p)).tiles.length !== sc.tiles.length) throw new Error('the skipped grouping was tried again by itself')
    await cx.p.context().close()

    // ---- the rule is asked again when the model is about to be fetched: the detection starts on Wi-Fi, the network turns to mobile data
    //      before the grouping, and nothing is fetched; Wi-Fi coming back groups by itself. Then Undo and Redo of that grouping.
    const mv = await open(b, stress, pin, { wifiOnly: true, wait: false })
    await mv.p.evaluate(() => window.__setConn('cellular'))
    await F.waitDetected(mv.p)
    await mv.p.waitForSelector('.faces .face')
    await mv.p.waitForTimeout(1500)
    if (mv.requests.some((u) => /sface/.test(u))) throw new Error('the model was fetched after the network went to mobile data')
    if (mv.logs.some((l) => /ONIT analyze: reid \d+ tracks/.test(l))) throw new Error('the faces were grouped after the network went to mobile data')
    const sm = await state(mv.p)
    if (JSON.stringify(times(sm.blocks)) !== JSON.stringify(times(sw.blocks))) throw new Error('the blurs differ when the network changed mid-detection')
    if (sm.tiles.length !== sm.blocks.length) throw new Error('grouped on mobile data')
    await mv.p.waitForSelector('.group-wifi-note')
    await mv.p.evaluate(() => window.__setConn('wifi'))
    // Two taps on a face while the faces are being compared (two edits): the grouping still lands.
    await mv.p.waitForFunction(() => /משווה/.test(document.querySelector('.group-people')?.textContent ?? ''), null, { timeout: 60000 })
    await mv.p.click('.faces .face >> nth=0')
    await mv.p.click('.faces .face >> nth=0')
    await mv.p.waitForFunction(() => !document.querySelector('.group-people') && document.querySelector('.faces .face.multi'), null, { timeout: 300000 })
    if ((await state(mv.p)).tiles.some((t) => t.off)) throw new Error('the two taps left a face off')
    const grouped = (await state(mv.p)).tiles.length
    const fetched = mv.requests.filter((u) => /sface/.test(u)).length
    // Undo takes the grouping back; the network going and coming does not bring it back by itself; Redo does.
    await mv.p.keyboard.press('Control+z')
    await mv.p.waitForTimeout(400)
    if ((await state(mv.p)).tiles.length !== sm.tiles.length) throw new Error('Undo did not take the grouping back')
    await mv.p.evaluate(() => window.__setConn('cellular'))
    await mv.p.evaluate(() => window.__setConn('wifi'))
    await mv.p.waitForTimeout(5000)
    if ((await state(mv.p)).tiles.length !== sm.tiles.length || mv.requests.filter((u) => /sface/.test(u)).length !== fetched) throw new Error('an undone grouping was applied again by itself')
    await mv.p.keyboard.press('Control+Shift+z')
    await mv.p.waitForTimeout(400)
    if ((await state(mv.p)).tiles.length !== grouped) throw new Error('Redo was lost after the undone grouping')
    await mv.p.context().close()

    // ---- no grouping by itself while an export runs (the editor is hidden): Wi-Fi coming then fetches nothing
    const ex = await open(b, stress, pin, { metered: true, wifiOnly: true })
    await ex.p.click('.export-bar .btn.primary')
    await ex.p.click('.export-go')
    await ex.p.waitForFunction(() => getComputedStyle(document.querySelector('main.editor')).display === 'none', null, { timeout: 30000 })
    await ex.p.evaluate(() => window.__setConn('wifi'))
    await ex.p.waitForTimeout(5000)
    if (ex.requests.some((u) => /sface/.test(u))) throw new Error('grouping started while the export ran')
    await ex.p.context().close()

    // ---- Undo never brings a grouping back by itself, whatever was edited around it (a blur deleted)
    const dele = async (p) => { await p.click('.tl-face >> nth=0'); await p.waitForSelector('.blur-delete'); await p.click('.blur-delete'); await p.waitForTimeout(400) }
    const waitGrouped = (p) => p.waitForFunction(() => !document.querySelector('.group-people') && document.querySelector('.faces .face.multi'), null, { timeout: 300000 })
    const still = async (p, req, n, what) => { await p.waitForTimeout(5000); const s = await state(p); if (s.tiles.length !== s.blocks.length || false) throw new Error(what + ': grouped again by itself'); if (req.filter((u) => /sface/.test(u)).length !== n) throw new Error(what + ': the model was fetched again') }
    // (A) a blur deleted while the faces are compared, the result, Undo
    const da = await open(b, stress, pin, { wifiOnly: true, wait: false })
    await da.p.evaluate(() => window.__setConn('cellular'))
    await F.waitDetected(da.p)
    await da.p.waitForSelector('.group-wifi-note')
    await da.p.evaluate(() => window.__setConn('wifi'))
    await da.p.waitForFunction(() => /משווה/.test(document.querySelector('.group-people')?.textContent ?? ''), null, { timeout: 60000 })
    await dele(da.p)
    await waitGrouped(da.p)
    const na = da.requests.filter((u) => /sface/.test(u)).length
    await da.p.keyboard.press('Control+z')
    await still(da.p, da.requests, na, 'delete during the run, then Undo')
    await da.p.context().close()
    // (B) a blur deleted while waiting for Wi-Fi, the grouping, Undo twice
    const db = await open(b, stress, pin, { wifiOnly: true, wait: false })
    await db.p.evaluate(() => window.__setConn('cellular'))
    await F.waitDetected(db.p)
    await db.p.waitForSelector('.group-wifi-note')
    await dele(db.p)
    await db.p.evaluate(() => window.__setConn('wifi'))
    await waitGrouped(db.p)
    const nb = db.requests.filter((u) => /sface/.test(u)).length
    await db.p.keyboard.press('Control+z')
    await db.p.waitForTimeout(400)
    await db.p.keyboard.press('Control+z')
    await still(db.p, db.requests, nb, 'delete while waiting, the grouping, Undo twice')
    await db.p.context().close()

    console.log('reidwifi: ok')
  } finally {
    await b.close()
  }
})().catch((e) => { console.error('FAIL', e.message); process.exit(1) })
