// The faces' grouping never blocks or delays the blur (docs/face-reid.md), on stress_cuts:
//  - the rule is "Wi-Fi only" and the network is mobile data: the detection completes without grouping, every blur is there and the export is
//    open, the model is not fetched, the Faces panel says "Grouping into people runs on Wi-Fi" with the button; when Wi-Fi comes the faces
//    are grouped by themselves, the blurs the same stretches;
//  - Cancel while the faces are being compared (the export waits until then): the faces found stay, blurred and ungrouped, the export opens,
//    the panel says the grouping did not finish, and it is not tried again by itself.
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
    // Wi-Fi comes: the faces are grouped by themselves, the blurs the same.
    await wf.p.evaluate(() => window.__setConn('wifi'))
    await wf.p.waitForFunction(() => !document.querySelector('.group-people') && document.querySelector('.faces .face.multi'), null, { timeout: 300000 })
    if (!wf.requests.some((u) => /sface/.test(u))) throw new Error('the model was not fetched when Wi-Fi came')
    const sw2 = await state(wf.p)
    if (JSON.stringify(times(sw2.blocks)) !== JSON.stringify(times(sw.blocks))) throw new Error('grouping on Wi-Fi changed the blurs')
    if (sw2.tiles.length >= sw.tiles.length) throw new Error(`on Wi-Fi ${sw2.tiles.length} people of ${sw.blocks.length} blurs: nothing was grouped`)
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

    console.log('reidwifi: ok')
  } finally {
    await b.close()
  }
})().catch((e) => { console.error('FAIL', e.message); process.exit(1) })
