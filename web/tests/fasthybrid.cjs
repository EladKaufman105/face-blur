// Fast detection, the hybrid, in the browser on the crowded clip: YuNet really runs at the frame's full size (the stream's counter is above 0),
// and the hybrid finds at least as many face tracks as Fast did before it (the fused pass at 5 a second alone: `?detect=stream:0`) on the same clip.
// Also: a stream pinned under its target (`ynrate`) says reduced; unpinned, a fast run that keeps up doesn't.
// Run: node tests/fasthybrid.cjs <url> <classroom.mp4> <walk.mp4> <out dir>
const { chromium } = require('playwright')
const fs = require('fs')
const [, , url, classroom, walk, out] = process.argv

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const b = await chromium.launch()
  const logs = []
  const fail = (m) => { throw new Error(m) }
  try {
    /** One fast analysis of [file] at [query] (the page's ?detect=...): the result line's numbers. */
    const run = async (file, query) => {
      const p = await (await b.newContext({ viewport: { width: 1366, height: 860 }, locale: 'en-US' })).newPage()
      const results = [], streams = []
      p.on('console', (m) => {
        logs.push(`[${m.type()}] ${m.text()}`)
        if (m.text().startsWith('ONIT analyze: result ')) results.push(m.text())
        if (m.text().startsWith('ONIT analyze: stream runs ')) streams.push(m.text())
      })
      p.on('pageerror', (e) => logs.push(`[pageerror] ${e.message}`))
      await p.goto(url + (query ? '&detect=' + query : ''))
      await p.setInputFiles('.hero input[type=file]', file)
      await p.waitForSelector('.ready')
      await p.waitForFunction(() => document.querySelectorAll('.info-chip').length === 3, null, { timeout: 30000 })
      if (!(await p.$('.detect-controls'))) await p.click('.blur-settings')
      await p.click('.detect-mode .mode-fast')
      await p.click('.blur-faces')
      await p.waitForSelector('.editor .tabs, .no-faces', { timeout: 600000 })
      const line = results[results.length - 1] ?? fail('no result line')
      const m = /tracks (\d+), reduced (\w+), yunet (\d+);.*; mode (\w+),/.exec(line) ?? fail('result line: ' + line)
      // The YuNet stream's own line, logged just before the result: its runs, the faces in them, its stride.
      const sm = /stream runs (\d+), faces (\d+), stride (\d+)/.exec(streams[streams.length - 1] ?? '') ?? fail('no stream line: ' + line)
      await p.context().close()
      return { tracks: Number(m[1]), reduced: m[2] === 'true', streamRuns: Number(sm[1]), streamFaces: Number(sm[2]), stride: Number(sm[3]), mode: m[4], line: line + ' | ' + streams[streams.length - 1] }
    }
    // The crowded clip: the same frames through the old Fast (no stream) and the hybrid.
    const old = await run(classroom, 'stream:0')
    // (Pinned at its target: both runs have no pacing, so the stride and the fused schedule don't depend on the machine's load.)
    const hybrid = await run(classroom, 'ynrate:15')
    console.log(`classroom: old Fast ${old.tracks} tracks (stream runs ${old.streamRuns}); hybrid ${hybrid.tracks} tracks, ${hybrid.streamRuns} YuNet runs with ${hybrid.streamFaces} faces, stride ${hybrid.stride}, reduced ${hybrid.reduced}`)
    if (old.mode !== 'fast' || hybrid.mode !== 'fast') fail('the mode')
    if (old.streamRuns !== 0) fail('the old Fast ran the stream')
    if (hybrid.streamRuns === 0 || hybrid.streamFaces === 0) fail('the YuNet stream never ran / found nothing: ' + hybrid.line)
    if (hybrid.tracks < old.tracks) fail(`the hybrid found fewer face tracks (${hybrid.tracks}) than the old Fast (${old.tracks})`)
    // A stream pinned under its target (12 fps: every frame is the target) is reduced, and still runs; pinned at its target it is not reduced by the pin.
    const slow = await run(walk, 'ynrate:5')
    if (!slow.reduced || slow.streamRuns === 0 || slow.stride !== 3) fail('a stream pinned to 5 a second (target every frame of 12 fps) is not reduced: ' + slow.line)
    const pinned = await run(walk, 'ynrate:12')
    if (pinned.reduced || pinned.streamRuns === 0 || pinned.stride !== 1) fail('a stream pinned at its target: ' + pinned.line)
    // A fine pass pinned under Fast's own frame size (the frames are decoded at 1280 px on every backend, CPU too) is a weaker pin: reduced.
    const side = await run(classroom, 'side:960')
    if (!side.reduced) fail('side:960 with Fast is not reduced: ' + side.line)
    console.log(`ynrate 5: reduced, stride ${slow.stride}; ynrate 12: not reduced, stride ${pinned.stride}`)
    console.log('fasthybrid: ok')
  } catch (e) {
    console.error(logs.slice(-40).join('\n'))
    console.error(e)
    process.exitCode = 1
  } finally {
    fs.writeFileSync(`${out}/log.txt`, logs.join('\n'))
    await b.close()
  }
})()
