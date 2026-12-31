// While face blur was never asked for, nothing is said under the video (no "Blur off" line, no room for one) on a phone, a tablet on its side and a
// computer (a phone on its side gets the "turn your phone" screen); a running task still shows there. Blur is turned on from the Faces menu; every other state has its line (detecting, a check, blocked):
// a cancelled detection says the faces are not blurred, until "No face blur". The strength of all the faces is also in a selected blur's bar, and
// the "Look" fold's title says it is there.
// Run: node tests/bluroff.cjs <url> <video with faces> <out dir>
const { chromium } = require('playwright')
const F = require('./flow.cjs')
const fs = require('fs')
const [, , url, video, out] = process.argv
const fail = (m) => { throw new Error(m) }

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const b = await chromium.launch()
  const errors = []
  try {
    const U = url.replace('&sheet=0', '').replace('&sheet=1', '')
    for (const [w, h, sheet] of [[390, 844, 1], [1180, 820, 1], [1366, 860, 0]]) {
      const tag = `${w}x${h}`
      const ctx = await b.newContext({ viewport: { width: w, height: h }, isMobile: !!sheet, hasTouch: !!sheet, locale: 'he-IL' })
      const p = await ctx.newPage()
      p.on('pageerror', (e) => errors.push(e.message))
      await p.goto(U + (sheet ? '&sheet=1' : '') + '&taskdemo')
      await p.waitForTimeout(800)
      await F.openEditor(p, video)
      await p.waitForTimeout(500)
      const silent = async (what) => {
        const calm = await F.offAndSilent(p)
        if (calm) fail(`${tag} ${what}: ${calm}`)
        if (await p.$('.status-strip:not(.task), .status-on')) fail(`${tag} ${what}: a strip with no task while blur is off`)
      }
      await silent('a video just opened')
      if (await p.$('.status-strip')) fail(`${tag}: an empty strip takes room under the video`)
      // A task while off: its strip shows, and still no line about the faces.
      await p.evaluate(() => window.onitTasks.setTask({ id: 'demo', kind: 'speech', label: 'demo', progress: 0.4 }))
      await p.waitForSelector('.status-strip[data-task=speech]', { timeout: 10000 })
      await silent('with a task running')
      await p.screenshot({ path: `${out}/off_task_${tag}.png` })
      await p.evaluate(() => window.onitTasks.endTask('demo'))
      await p.waitForSelector('.status-strip', { state: 'detached', timeout: 10000 })
      await silent('after the task')

      // Turned on from the Faces menu: the detection has its line, and Cancel leaves "the faces are not blurred".
      await F.turnOn(p)
      await p.waitForFunction(() => document.querySelector('.status-strip:not(.task)')?.dataset.state === 'detecting', null, { timeout: 30000 })
      await p.click('.status-strip .status-cancel')
      await p.waitForFunction(() => document.querySelector('.status-strip:not(.task)')?.dataset.state === 'blocked', null, { timeout: 30000 }).catch(async () => fail(`${tag}: after Cancel: ${await F.blurState(p)} / ${await F.state(p)}`))
      await p.waitForTimeout(500)
      const line = await p.textContent('.status-strip:not(.task)')
      if (!line.includes('הפנים לא מטושטשות')) fail(`${tag}: after Cancel the line says: ${line}`)
      if ((await F.state(p)) !== 'blocked') fail(`${tag}: the warning went away`)
      await p.click('.export-bar .btn.primary')
      await p.waitForSelector('.no-blur-warning', { timeout: 5000 })
      await F.closeSheet(p)
      await p.screenshot({ path: `${out}/cancelled_${tag}.png` })
      // "No face blur": the person's own choice, so off again and nothing said.
      await F.openFaces(p)
      await p.click('.drop-blur')
      await p.waitForFunction(() => document.querySelector('main.editor')?.dataset.blur === 'off', null, { timeout: 10000 })
      await silent('after "No face blur"')

      // The detection to its end: a line says what it did; a selected blur has the strength of all of them.
      await F.runDetect(p, { wait: false })
      await F.waitDetected(p, 300000)
      if (!['ok', 'check'].includes(await F.blurState(p))) fail(`${tag}: after a detection: ${await F.blurState(p)}`)
      await F.openFaces(p)
      const fold = await p.textContent('.look-fold > summary .more-title')
      if (fold !== 'עיצוב הטשטוש: סגנון, עוצמה וגודל') fail(`${tag}: the fold's title: ${fold}`)
      await p.$eval('.tl-face:not(.manual)', (e) => e.click())
      await p.waitForSelector('.ctx-bar .ctx-strength input', { state: 'attached', timeout: 10000 })
      await p.$eval('.ctx-bar .ctx-strength input', (e) => { e.value = '0.25'; e.dispatchEvent(new Event('input', { bubbles: true })) })
      await p.waitForFunction(() => document.querySelector('.ctx-strength .num')?.textContent === '25%', null, { timeout: 5000 })
      await p.screenshot({ path: `${out}/selected_${tag}.png` })
      const fold2 = await p.$eval('.look-fold .slider-row input[type=range]', (e) => e.value).catch(() => null)
      if (fold2 !== null && fold2 !== '0.25') fail(`${tag}: the Look fold's strength is ${fold2}, the bar's 0.25`)
      console.log(tag, 'off says nothing (also with a task); on from the Faces menu; cancel is blocked until "No face blur"; the strength in the bar', fold2 === null ? '(fold not rendered with a blur selected)' : 'and the fold agree')
      await ctx.close()
    }
    if (errors.length) fail('page errors: ' + errors.join(' | '))
    console.log('PASS')
  } finally {
    await b.close()
  }
})().catch((e) => {
  console.error('FAIL', e.message)
  process.exit(1)
})
