// The hidden game in the browser: five taps on the version in Settings open it (its files are not asked for before), a round is
// played and lost, and Escape, X and Back close it, leaving Settings exactly as it was. Hebrew on a phone, English on a wide screen
// with less motion (in the light theme). In a round Escape and Back pause first, and a new size pauses.
// History: a step is never added from popstate (Chrome would then skip the page's own step, and Back would leave the site; Playwright's
// Back never skips, so only that is asked), and none is left behind. Run: node tests/egggame.cjs <url> <out dir>
const { chromium } = require('playwright')
const fs = require('fs')
const [, , url, out] = process.argv

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const b = await chromium.launch()
  const logs = []
  const check = (c, m) => { if (!c) throw new Error(m) }
  try {
    for (const run of [
      { name: 'he', ctx: { viewport: { width: 390, height: 800 }, deviceScaleFactor: 2, hasTouch: false, locale: 'he-IL', colorScheme: 'dark' } },
      { name: 'en', ctx: { viewport: { width: 1280, height: 800 }, locale: 'en-US', colorScheme: 'light', reducedMotion: 'reduce' } },
    ]) {
      const ctx = await b.newContext(run.ctx)
      const p = await ctx.newPage()
      const asked = [], errors = []
      p.on('console', (m) => logs.push(`[${run.name} ${m.type()}] ${m.text()}`))
      p.on('pageerror', (e) => errors.push(e.message))
      p.on('request', (r) => asked.push(r.url()))
      await p.addInitScript(([theme, lang]) => { window.__eggTest = (e) => { window.__egg = e }; try { localStorage.setItem('onit.theme', theme); localStorage.setItem('onit.lang', lang) } catch {} }, [run.ctx.colorScheme, run.name])
      // Steps added while Back is being handled.
      await p.addInitScript(() => { const push = history.pushState; window.__pushedInPop = 0; history.pushState = function (...a) { if (window.event?.type === 'popstate') window.__pushedInPop++; return push.apply(this, a) } })
      await p.goto(url)
      await p.click('.settings-btn')
      await p.waitForSelector('.settings-sheet')
      await p.locator('.about-version').scrollIntoViewIfNeeded()
      await p.waitForTimeout(400)
      const settings = () => p.evaluate(() => {
        const s = document.querySelector('.settings-sheet'), back = document.querySelector('.settings-back')
        return JSON.stringify({ html: s.outerHTML, scroll: s.querySelector('.settings-body').scrollTop + ':' + s.scrollTop, cls: back.className, inert: back.inert })
      })
      const before = await settings()
      await p.screenshot({ path: `${out}/${run.name}_0_settings.png` })
      const eggFiles = () => asked.filter((u) => /\/(game|faces|animals|egg)-[^/]*\.(js|css|webp)$/.test(u))
      check(!eggFiles().length, 'the game was loaded before any tap: ' + eggFiles())
      const open = async () => { for (let i = 0; i < 5; i++) await p.click('.about-version') }
      for (let i = 0; i < 4; i++) await p.click('.about-version')
      await p.waitForTimeout(600)
      check(!(await p.$('.egg')), 'four taps opened it')
      check(eggFiles().length, 'the taps load the game')
      // (The four taps count for four seconds.)
      await p.waitForTimeout(4100)
      await open()
      await p.waitForSelector('.egg-start.in')
      await p.waitForTimeout(1200)
      await p.screenshot({ path: `${out}/${run.name}_1_start.png` })
      check(await p.evaluate(() => document.querySelector('.settings-back').inert && document.querySelector('.settings-back').classList.contains('egg-under')), 'the page under is not blurred and inert')

      // Play: swipe across faces until a few are blurred, then let the rest fall.
      await p.click('.egg-play')
      const state = () => p.evaluate(() => { const g = window.__egg; return { mode: g.mode, score: g.score, lives: g.lives, flash: g.flash, clock: g.clock, faces: g.things.filter((o) => !o.done && o.kind === 'face' && o.y > 120 && o.y < g.h - 60).map((o) => ({ x: o.x, y: o.y })) } })
      let shot = false, flashed = false
      for (const end = Date.now() + 90000; Date.now() < end; ) {
        const s = await state()
        flashed ||= s.flash > 0
        if (s.mode !== 'play') {
          // Between the last life and the end card Back does nothing.
          if (run.name === 'he' && s.mode === 'over' && await p.$('.egg-over[hidden]')) {
            await p.goBack()
            await p.waitForTimeout(150)
            check(await p.$('.egg'), 'Back before the end card closed the game')
          }
          break
        }
        if (s.score < 6 && s.faces.length) {
          const f = s.faces[0]
          await p.mouse.move(f.x - 60, f.y - 30)
          await p.mouse.down()
          await p.mouse.move(f.x + 60, f.y + 30, { steps: 4 })
          if (!shot && s.score >= 2) { await p.screenshot({ path: `${out}/${run.name}_2_play.png` }); shot = true }
          await p.mouse.up()
        }
        await p.waitForTimeout(80)
      }
      await p.waitForSelector('.egg-over:not([hidden])')
      await p.waitForTimeout(300)
      await p.screenshot({ path: `${out}/${run.name}_3_over.png` })
      const end = await state()
      const text = await p.textContent('.egg-over')
      console.log(run.name, JSON.stringify({ score: end.score, lives: end.lives, flashed }), text.replace(/\s+/g, ' ').trim())
      check(end.mode === 'over' && end.lives <= 0 && end.score > 0, 'the round did not end as expected')
      check(run.name === 'en' ? !flashed : true, 'a flash with less motion')
      check(Number(await p.evaluate(() => localStorage.getItem('onit.eggBest'))) === end.score, 'the best score is not kept')

      const gone = async (how) => {
        await p.waitForSelector('.egg', { state: 'detached' })
        await p.waitForTimeout(300)
        check(await p.$('.settings-sheet'), how + ' closed Settings too')
        const after = await settings()
        check(after === before, how + ' left Settings changed: ' + after.slice(-200))
      }
      await p.keyboard.press('Escape')
      await gone('Escape')
      await open()
      await p.click('.egg-close')
      await gone('X')
      await open()
      await p.waitForSelector('.egg')
      await p.goBack()
      await gone('Back')
      // (After a resize the page under may have scrolled: only that it is back as it was made is asked.)
      const closed = async (how) => {
        await p.waitForSelector('.egg', { state: 'detached' })
        check(await p.evaluate(() => { const b = document.querySelector('.settings-back'); return !!b && !b.inert && !b.classList.contains('egg-under') }), how + ' did not leave Settings')
      }
      // In a round, Escape and Back only pause; the same again closes. A resized window pauses too.
      const paused = async (how) => {
        await p.waitForSelector('.egg-paused:not([hidden])')
        check(await p.evaluate(() => window.__egg.mode === 'pause' && window.__egg.lives === 3), how + ' did not pause')
        await p.click('.egg-resume')
      }
      await open()
      await p.click('.egg-play')
      await p.keyboard.press('Escape')
      await paused('Escape')
      await p.goBack()
      await paused('Back')
      await p.setViewportSize({ width: run.ctx.viewport.height, height: run.ctx.viewport.width })
      await paused('a new size')
      await p.setViewportSize(run.ctx.viewport)
      await paused('the old size again')
      await p.goBack()
      await p.waitForSelector('.egg-paused:not([hidden])')
      await p.goBack()
      await closed('Back twice')
      await open()
      await p.click('.egg-play')
      await p.keyboard.press('Escape')
      await p.waitForSelector('.egg-paused:not([hidden])')
      await p.keyboard.press('Escape')
      await closed('Escape twice')
      // A held Escape closes the game, never Settings after it.
      await open()
      await p.waitForSelector('.egg')
      await p.keyboard.down('Escape')
      for (let i = 0; i < 3; i++) await p.keyboard.down('Escape')
      await p.keyboard.up('Escape')
      await closed('a held Escape')
      check(await p.$('.settings-sheet'), 'a held Escape closed Settings too')
      check(!(await p.evaluate(() => window.__pushedInPop)), 'a step was added from popstate')
      check(!(await p.evaluate(() => history.state?.onitEgg)), 'a step of the game was left in the history')
      // And Settings works as before.
      await p.keyboard.press('Escape')
      await p.waitForSelector('.settings-sheet', { state: 'detached' })
      check(!errors.length, 'page errors: ' + errors.join(' | '))
      await ctx.close()
    }
    // "By the device" on a light device is the light theme.
    {
      const ctx = await b.newContext({ viewport: { width: 390, height: 800 }, locale: 'en-US', colorScheme: 'light' })
      const p = await ctx.newPage()
      await p.addInitScript(() => { try { localStorage.setItem('onit.theme', 'system'); localStorage.setItem('onit.lang', 'en') } catch {} })
      await p.goto(url)
      await p.click('.settings-btn')
      await p.locator('.about-version').scrollIntoViewIfNeeded()
      for (let i = 0; i < 5; i++) await p.click('.about-version')
      await p.waitForSelector('.egg-start.in')
      await p.waitForTimeout(1200)
      await p.screenshot({ path: `${out}/system_light_1_start.png` })
      check(await p.evaluate(() => document.querySelector('.settings-back').classList.contains('egg-light')), 'the light device got the dark treatment')
      await ctx.close()
    }
    console.log('PASS')
  } finally {
    fs.writeFileSync(`${out}/console.txt`, logs.join('\n'))
    await b.close()
  }
})().catch((e) => {
  console.error('FAIL', e.message)
  process.exit(1)
})
