// The home screen's picture of a project with face blur (privacy): a picture saved by an earlier build has no stamp (it may have been taken before the detection
// ended, so it can show a face the project blurs), so the home shows a coarse stand-in made from its pixels (never the frame, and not a black tile); opening the project in the editor with its detection done draws a
// new picture from the blurred render and stamps it, and the home shows that one. A new project is stamped once its detection is done; with the detection
// not finished it has no picture.
// Run: node tests/homestamp.cjs <url> <video with faces> <out dir>
const { chromium } = require('playwright')
const F = require('./flow.cjs')
const fs = require('fs')
const [, , url, video, out] = process.argv

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const b = await chromium.launch({ args: ['--autoplay-policy=no-user-gesture-required'] })
  const p = await (await b.newContext({ viewport: { width: 390, height: 844 }, isMobile: true, hasTouch: true, locale: 'he-IL' })).newPage()
  const errors = []
  p.on('pageerror', (e) => errors.push(e.message))
  const fail = (m) => { throw new Error(m) }
  const meta = () => p.evaluate(async () => {
    const d = await new Promise((res, rej) => { const r = indexedDB.open('onit-projects', 3); r.onsuccess = () => res(r.result); r.onerror = () => rej(r.error) })
    const all = await new Promise((res) => { const q = d.transaction('meta').objectStore('meta').getAll(); q.onsuccess = () => res(q.result) })
    d.close()
    return all.map((m) => ({ id: m.id, blurs: m.blurs, stamp: m.thumbStamp ?? null, thumb: m.thumb, unfinished: !!m.unfinished }))
  })
  const home = async () => { await p.click('.editor .back-btn, .editor .btn.ghost >> nth=0'); await p.waitForSelector('.project', { timeout: 15000 }) }
  const pics = () => p.$$eval('.project .pthumb', (e) => e.map((x) => !!x.querySelector('img')))
  try {
    await p.goto(url)
    await p.waitForTimeout(800)
    await F.openEditor(p, video)
    await F.runDetect(p, { mode: 'fast' })
    let m
    for (let i = 0; i < 40; i++) { m = (await meta())[0]; if (m && m.blurs > 0 && m.stamp === 1 && m.thumb) break; await p.waitForTimeout(500) }
    console.log('after the detection', JSON.stringify({ ...m, thumb: !!m?.thumb }))
    if (!m || !(m.blurs > 0)) fail('the video has no faces found: ' + JSON.stringify(m))
    if (m.stamp !== 1 || !m.thumb) fail('the picture is not stamped after the detection')
    await home()
    if ((await pics()).join() !== 'true') fail('a stamped picture is not shown on the home screen')
    // An old picture (no stamp; a red frame stands for one that shows a face): a placeholder, not the frame.
    const oldPic = await p.evaluate(async () => {
      const c = document.createElement('canvas'); c.width = 160; c.height = 90; const g = c.getContext('2d'); g.fillStyle = '#d22'; g.fillRect(0, 0, 160, 90); g.fillStyle = '#fff'; g.beginPath(); g.arc(80, 45, 22, 0, 7); g.fill(); g.fillStyle = '#000'; g.fillRect(70, 38, 6, 6); g.fillRect(86, 38, 6, 6)
      const old = c.toDataURL('image/jpeg', 0.7)
      const d = await new Promise((res, rej) => { const r = indexedDB.open('onit-projects', 3); r.onsuccess = () => res(r.result); r.onerror = () => rej(r.error) })
      await new Promise((res) => { const t = d.transaction('meta', 'readwrite'); const s = t.objectStore('meta'); const q = s.getAll(); q.onsuccess = () => { for (const m of q.result) { delete m.thumbStamp; m.thumb = old; s.put(m, m.id) } }; t.oncomplete = res })
      d.close()
      return old
    })
    await p.reload()
    await p.waitForSelector('.project')
    if ((await pics()).join() !== 'true') fail('an old unstamped picture of a project with blurs shows nothing (black tile)')
    const ob = await p.evaluate(async (oldPic) => {
      const img = document.querySelector('.project .pthumb img')
      await img.decode()
      const c = document.createElement('canvas'); c.width = img.naturalWidth; c.height = img.naturalHeight; const g = c.getContext('2d'); g.drawImage(img, 0, 0); const d = g.getImageData(0, 0, c.width, c.height).data
      let max = 0, lo = 255, hi = 0
      for (let y = 0; y < c.height; y++) for (let x = 0; x < c.width - 1; x++) { const i = (y * c.width + x) * 4; const l = (k) => 0.3 * d[k] + 0.59 * d[k + 1] + 0.11 * d[k + 2]; max = Math.max(max, Math.abs(l(i) - l(i + 4))); lo = Math.min(lo, l(i)); hi = Math.max(hi, l(i)) }
      return { obscured: img.dataset.obscured === '1', same: img.src === oldPic, w: img.naturalWidth, max, range: hi - lo }
    }, oldPic)
    console.log('old picture shown as', JSON.stringify(ob))
    // The raw frame (the circle with two dark squares: steps of 150+ between neighbours) is not in the page; a coarse stand-in is: 96 px wide, gentle steps, not flat.
    if (!ob.obscured || ob.same) fail('the old picture is shown as it is, not obscured: ' + JSON.stringify(ob))
    if (ob.w > 128 || ob.max > 60 || ob.range < 5) fail('the stand-in is not a coarse picture: ' + JSON.stringify(ob))
    if (await p.$$eval('.project img', (e, o) => e.some((x) => x.src === o), oldPic)) fail('the old picture is in the page')
    await p.screenshot({ path: `${out}/old_picture_obscured.png` })
    // Opened again with its detection done: a new picture, stamped, from the blurred render; the home shows it.
    await p.click('.project-open')
    await p.waitForSelector('.editor .tabs', { timeout: 60000 })
    const old = oldPic
    let m2
    for (let i = 0; i < 60; i++) { m2 = (await meta())[0]; if (m2 && m2.stamp === 1 && m2.thumb) break; await p.waitForTimeout(500) }
    if (!m2 || m2.stamp !== 1 || !m2.thumb) fail('the picture is not drawn again when the project is opened: ' + JSON.stringify({ ...m2, thumb: !!m2?.thumb }))
    if (old && m2.thumb === old) fail('the old picture was kept')
    await home()
    if ((await pics()).join() !== 'true') fail('the new stamped picture is not shown')
    if (errors.length) fail('page errors: ' + errors.join(' | '))
    console.log('PASS')
  } finally {
    await b.close()
  }
})().catch((e) => { console.error('FAIL', e.message); process.exit(1) })
