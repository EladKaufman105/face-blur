// The status line's "protected" state can be thrown away, and nothing else can:
//  1. a tap, an up-and-down move and a short swipe do nothing (the line springs back); a swipe left, a swipe right, a fling and its X do;
//  2. thrown away it takes no room, also after the project is reopened; a face turned off shows the warning all the same (and can't be
//     swiped), turned on again the line stays away; a blocked state can't be swiped; a new detection brings the line back;
//  3. a closable notice takes the same swipe, which does what its X does; right to left and left to right; a mouse; with reduced motion.
//  4. a notice whose places change mid-swipe stays, and closes nothing.
// Run: node tests/statusdismiss.cjs <url> <video with faces> <out dir>
const { chromium } = require('playwright')
require('./langpatch.cjs')
const F = require('./flow.cjs')
const fs = require('fs')
const [, , url, video, out] = process.argv
const fail = (m) => { throw new Error(m) }
const strip = (p) => p.evaluate(() => { const s = document.querySelector('.status-strip:not(.task)'); if (!s) return null; const r = s.getBoundingClientRect(), x = s.querySelector('.status-close')?.getBoundingClientRect(); return { state: s.dataset.state, text: s.textContent, x: r.x, y: r.y, w: r.width, h: r.height, swipe: s.dataset.swipe === '1', close: x ? [x.width, x.height] : null, moved: getComputedStyle(s).transform !== 'none' } })
const screenH = (p) => p.evaluate(() => document.querySelector('.editor .screen').getBoundingClientRect().height)

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const b = await chromium.launch()
  const logs = []
  const tune = url + (url.includes('?') ? '&' : '?') + 'detect=yunet:1,side:640,rate:1.5'
  const open = async (opts) => {
    const ctx = await b.newContext({ viewport: { width: 360, height: 780 }, deviceScaleFactor: 2, isMobile: true, hasTouch: true, locale: 'he-IL', ...opts })
    const p = await ctx.newPage()
    p.on('console', (m) => logs.push(`[${m.type()}] ${m.text()}`))
    p.on('pageerror', (e) => logs.push(`[pageerror] ${e.message}`))
    await p.goto(tune)
    await p.waitForTimeout(800)
    await F.startBlur(p, video, { timeout: 600000 })
    await p.waitForTimeout(800)
    // (A detection this quick may be one to go over: its notice closed, "protected" stands.)
    if (await p.$('.status-close') && (await strip(p)).state === 'check') await p.click('.status-strip .status-close')
    await p.waitForTimeout(500)
    return p
  }
  let p
  /** Home again (once the editor has saved), then the one project opened; [change] edits the saved project first. */
  const reopen = async (change) => {
    await p.waitForTimeout(2500)
    await p.goto(tune)
    await p.waitForSelector('.project', { timeout: 20000 })
    if (change) await p.evaluate((how) => new Promise((resolve, reject) => indexedDB.databases().then((dbs) => {
      const r = indexedDB.open(dbs.find((x) => x.name.endsWith('-projects')).name)
      r.onerror = () => reject(r.error)
      r.onsuccess = () => {
        const t = r.result.transaction('state', 'readwrite'), st = t.objectStore('state')
        const keys = st.getAllKeys()
        keys.onsuccess = () => {
          const g = st.get(keys.result[0])
          g.onsuccess = () => {
            const s = g.result
            const blur = (id, first) => { const boxes = new Float32Array(30 * 4); for (let k = 0; k < 30; k++) boxes.set([0.5, 0.4, 0.2, 0.15], k * 4); return { id, first, boxes, best: first, person: 900 } }
            if (how === 'shown') s.okDone = false
            if (how === 'two') { const span = (id, first, cx, person) => { const boxes = new Float32Array(12 * 4); for (let k = 0; k < 12; k++) boxes.set([cx, 0.4, 0.2, 0.15], k * 4); return { id, first, boxes, best: first, person } }; s.tracks = [span(950, 0, 0.2, 950), span(951, 36, 0.2, 950), span(952, 60, 0.8, 952), span(953, 90, 0.8, 952)]; s.off = []; s.seenHoles = []; s.okDone = false }
            if (how === 'holes') { s.tracks = [blur(900, 0), blur(901, 45), blur(902, 90)]; s.off = []; s.seenHoles = []; s.okDone = false }
            st.put(s, keys.result[0])
          }
        }
        t.oncomplete = () => { r.result.close(); resolve() }
        t.onerror = () => reject(t.error)
      }
    })), change)
    await p.click('.project-open')
    await p.waitForSelector('.editor .tabs', { timeout: 30000 })
    await p.waitForTimeout(800)
  }
  /** A finger from the middle of the line's words, [dx] and [dy] px away, in [ms]; [hold]: it is not lifted. */
  const swipe = async (dx, dy = 0, { ms = 250, steps = 10, hold } = {}) => {
    const r = await p.evaluate(() => { const x = document.querySelector('.status-strip:not(.task) .ss-text').getBoundingClientRect(); return { x: x.x + x.width / 2, y: x.y + x.height / 2 } })
    const cdp = await p.context().newCDPSession(p)
    const at = (type, k) => cdp.send('Input.dispatchTouchEvent', { type, touchPoints: type === 'touchEnd' ? [] : [{ x: r.x + dx * k, y: r.y + dy * k }] })
    await at('touchStart', 0)
    for (let i = 1; i <= steps; i++) { if (ms) await p.waitForTimeout(ms / steps); await at('touchMove', i / steps) }
    if (!hold) await at('touchEnd', 1)
    return () => at('touchEnd', 1)
  }
  const stays = async (when, state = 'ok') => { await p.waitForTimeout(700); const s = await strip(p); if (!s || s.state !== state || s.moved) fail(`${when}: ${JSON.stringify(s)}`); return s }
  const gone = async (when) => { await p.waitForTimeout(900); const s = await strip(p); if (s) fail(`${when}: the line is still there ${JSON.stringify(s)}`) }
  try {
    p = await open()
    let s = await strip(p)
    if (s.state !== 'ok' || !s.swipe) fail('after the detection: ' + JSON.stringify(s))
    if (!s.close || s.close[0] < 44 || s.close[1] < 44 || s.h > 41) fail('the close button, or the line taller for it: ' + JSON.stringify(s))
    const small = await screenH(p)
    await p.screenshot({ path: `${out}/status-before.png` })
    // ---- 1
    await p.tap('.status-strip .ss-text')
    await stays('a tap')
    await swipe(4, -90)
    await stays('a move up')
    await swipe(6, 90)
    await stays('a move down')
    const lift = await swipe(-70, 0, { ms: 600, hold: true })
    s = await strip(p)
    if (!s.moved) fail('the line does not follow the finger: ' + JSON.stringify(s))
    const wide = await p.evaluate(() => [document.documentElement.scrollWidth, document.querySelector('.editor').scrollWidth, innerWidth, scrollX, visualViewport.width])
    if (wide[0] > 360 || wide[1] > 360 || wide[2] !== 360 || wide[3] !== 0) fail('the moving line widens the page: ' + wide)
    await p.screenshot({ path: `${out}/status-mid.png` })
    await lift()
    await stays('a short swipe let go')
    console.log('1: a tap, up and down and a short swipe leave the line; it follows the finger')
    await swipe(-200)
    await gone('swiped left')
    if (!(await screenH(p) >= small)) fail('the video lost room')
    console.log(`1: swiped left: gone, the video ${small} -> ${await screenH(p)} px`)
    await p.screenshot({ path: `${out}/status-after.png` })
    await reopen()
    await gone('swiped, then reopened')
    await reopen('shown')
    await swipe(200)
    await gone('swiped right')
    await reopen('shown')
    await swipe(70, 0, { ms: 0, steps: 3 })
    await gone('a short fast fling')
    await reopen('shown')
    await p.tap('.status-strip .status-close')
    await gone('the X')
    console.log('1: swiped right, flung and closed with the X: gone each time')
    // ---- 2
    await F.openFaces(p)
    await p.click('.faces .face >> nth=0')
    await p.waitForTimeout(700)
    s = await strip(p)
    if (!s || !['check', 'blocked'].includes(s.state) || s.swipe || s.close) fail('a face turned off after the line was thrown away: ' + JSON.stringify(s))
    console.log(`2: a face turned off says "${s.state}" all the same`)
    await p.screenshot({ path: `${out}/status-warning.png` })
    await swipe(-220)
    await stays('a warning swiped', s.state)
    await swipe(220, 0, { ms: 0, steps: 3 })
    await stays('a warning flung', s.state)
    await p.click('.faces .face >> nth=0')
    await gone('the face on again')
    await reopen()
    await gone('after all that, reopened')
    console.log('2: a warning can be neither swiped nor closed; protected again stays thrown away')
    // A blocked state (every face off): the same.
    await F.openFaces(p)
    for (let i = 0, n = await p.$$eval('.faces .face', (x) => x.length); i < n; i++) await p.click(`.faces .face >> nth=${i}`)
    await p.waitForTimeout(700)
    s = await strip(p)
    if (!s || s.state !== 'blocked' || s.swipe || s.close) fail('every face off: ' + JSON.stringify(s))
    await swipe(-220)
    await stays('a blocked line swiped', 'blocked')
    for (let i = 0, n = await p.$$eval('.faces .face', (x) => x.length); i < n; i++) await p.click(`.faces .face >> nth=${i}`)
    await gone('every face on again')
    // A new detection brings the line back.
    await F.openFaces(p)
    await p.click('.rerun-open')
    await p.waitForSelector('.rerun-sheet')
    await p.click('.rerun-run')
    await p.waitForSelector('.rerun-ask', { timeout: 10000 })
    await p.click('.opt-replace')
    await p.click('.rerun-ask-go')
    await p.waitForSelector('.rerun-progress', { timeout: 10000 })
    await p.waitForFunction(() => !document.querySelector('.rerun-progress'), null, { timeout: 600000 })
    await p.waitForTimeout(800)
    // (Its own notice first: closed, "protected" is back in its place.)
    if ((await strip(p))?.state === 'check') await p.click('.status-strip .status-close')
    await p.waitForTimeout(700)
    s = await strip(p)
    if (!s || s.state !== 'ok') fail('after a new detection: ' + JSON.stringify(s))
    console.log('2: a blocked line stays; a new detection brings "protected" back')
    // ---- 3: a closable notice (suspected holes).
    await reopen('holes')
    s = await strip(p)
    if (s.state !== 'check' || !s.swipe || !s.close) fail('two holes: ' + JSON.stringify(s))
    await swipe(30, 0, { ms: 500 })
    await stays('a notice swiped a little', 'check')
    await swipe(230)
    await p.waitForTimeout(900)
    s = await strip(p)
    if (!s || s.state !== 'ok' || s.moved) fail('the notice swiped away: ' + JSON.stringify(s))
    await reopen()
    s = await strip(p)
    if (!s || s.state !== 'ok') fail('the notice swiped, then reopened: ' + JSON.stringify(s))
    console.log('3: a notice swiped is closed, as with its X, and "protected" stands in its place')
    // ---- 4: the places change under a swipe (a blur of one of them turned off, as a follow that ends would): nothing is closed.
    await reopen('two')
    await F.openFaces(p)
    const flip = () => p.evaluate(() => document.querySelectorAll('.faces .face')[1].click())
    const whole = async (when, text) => { await p.waitForTimeout(700); const s = await strip(p); if (!s || s.state !== 'check' || s.moved || !s.text.includes(text)) fail(`${when}: ${JSON.stringify(s)}`) }
    await whole('two places', 'ב-2 מקומות')
    let up = await swipe(230, 0, { hold: true })
    await flip()
    await p.waitForTimeout(100)
    await up()
    await whole('other places mid-swipe', 'במקום אחד')
    await flip()
    await whole('and back: nothing was closed', 'ב-2 מקומות')
    await swipe(230)
    await flip()
    await whole('other places during the slide out', 'במקום אחד')
    await flip()
    await whole('and back after the slide: nothing was closed', 'ב-2 מקומות')
    console.log('4: places that change under a swipe end it, and nothing is closed')
    await p.context().close()
    // Left to right, a mouse on a desktop, and reduced motion.
    p = await open({ locale: 'en-US' })
    await swipe(-200)
    await gone('left to right, swiped left')
    await reopen('shown')
    await swipe(200)
    await gone('left to right, swiped right')
    await p.context().close()
    p = await open({ viewport: { width: 1280, height: 800 }, isMobile: false, hasTouch: false, deviceScaleFactor: 1 })
    s = await strip(p)
    await p.mouse.click(s.x + s.w / 2, s.y + s.h / 2)
    await stays('a click')
    await p.mouse.move(s.x + s.w / 2, s.y + s.h / 2)
    await p.mouse.down()
    await p.mouse.move(s.x + s.w / 2 + s.w * 0.6, s.y + s.h / 2, { steps: 12 })
    await p.mouse.up()
    await gone('dragged by a mouse')
    console.log('3: left to right and a mouse')
    await p.context().close()
    p = await open({ reducedMotion: 'reduce' })
    await swipe(-200)
    const n = await p.evaluate(() => document.getAnimations().filter((a) => a.effect?.target?.classList?.contains('status-strip')).length)
    await p.waitForTimeout(60)
    if (n || await strip(p)) fail(`reduced motion: ${n} animations, ${JSON.stringify(await strip(p))}`)
    console.log('3: with reduced motion it is just gone')
  } catch (e) {
    await p?.screenshot({ path: `${out}/fail.png` }).catch(() => {})
    fs.writeFileSync(`${out}/log.txt`, logs.join('\n'))
    console.error('FAIL: ' + e.message)
    process.exitCode = 1
  } finally {
    await b.close()
  }
})()
