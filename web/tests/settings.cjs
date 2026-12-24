// Settings, as the app's: language and light / dark / the device's mode (the colour themes are gone) - each
// applied at once, kept after a reload.
// Run: node tests/settings.cjs <url> <out dir>
const { chromium } = require('playwright')
const fs = require('fs')
const [, , url, out] = process.argv

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const b = await chromium.launch()
  const ctx = await b.newContext({ viewport: { width: 1366, height: 860 }, locale: 'he-IL', colorScheme: 'dark' })
  const p = await ctx.newPage()
  const logs = []
  p.on('console', (m) => logs.push(`[${m.type()}] ${m.text()}`))
  p.on('pageerror', (e) => logs.push(`[pageerror] ${e.message}`))
  /** The accent (the primary color, whatever the palette) and the background as drawn. */
  const colors = () => p.evaluate(() => ({
    accent: (() => { const d = document.createElement('i'); d.style.background = 'var(--primary)'; document.body.appendChild(d); const c = getComputedStyle(d).backgroundColor; d.remove(); return c })(),
    bg: getComputedStyle(document.body).backgroundColor,
    dir: document.documentElement.dir,
    title: document.querySelector('.sheet-title').textContent,
  }))
  try {
    await p.goto(url)
    await p.click('.settings-btn')
    await p.waitForSelector('.settings-sheet')
    const start = await colors()
    if (await p.$('.palettes, .palette')) throw new Error('the colour theme picker is still in Settings')
    await p.click('.theme-seg button >> nth=1')
    const light = await colors()
    await p.waitForTimeout(400)
    await p.screenshot({ path: `${out}/1_light.png` })
    await p.click('.lang-seg button >> text=English')
    const en = await colors()
    console.log('ONIT dark', JSON.stringify(start), '→ light', JSON.stringify(light), '→ English', en.title, en.dir)
    if (start.accent !== 'rgb(255, 77, 109)' || light.accent === start.accent || light.bg !== 'rgb(247, 246, 251)') throw new Error('theme')
    if (en.title !== 'Settings' || en.dir !== 'ltr') throw new Error('language')
    await p.keyboard.press('Escape')
    await p.waitForSelector('.settings-sheet', { state: 'detached' })

    // Kept: after a reload the page is light, in English.
    await p.reload()
    await p.click('.settings-btn')
    const kept = await colors()
    console.log('after a reload:', JSON.stringify(kept))
    if (kept.accent !== light.accent || kept.bg !== 'rgb(247, 246, 251)' || kept.title !== 'Settings') throw new Error('not kept')

    // The device's mode follows the device.
    await p.click('.theme-seg button >> nth=2')
    const sysDark = await colors()
    await p.emulateMedia({ colorScheme: 'light' })
    const sysLight = await colors()
    console.log("the device's: dark", sysDark.accent, sysDark.bg, '· light', sysLight.accent, sysLight.bg)
    if (sysDark.accent !== 'rgb(255, 77, 109)' || sysLight.accent !== light.accent || sysLight.bg !== 'rgb(247, 246, 251)') throw new Error("the device's mode")

    // A colour theme stored by an older version is ignored: the default colours, no error, no attribute.
    {
      const old = await (await b.newContext({ viewport: { width: 1366, height: 860 }, locale: 'he-IL', colorScheme: 'dark' })).newPage()
      const errs = []
      old.on('pageerror', (e) => errs.push(e.message))
      await old.addInitScript(() => { try { for (const k of ['onit.palette', 'onit-beta.palette']) localStorage.setItem(k, 'blue') } catch {} })
      await old.goto(url)
      await old.waitForSelector('.settings-btn')
      const c = await old.evaluate(() => { const d = document.createElement('i'); d.style.background = 'var(--primary)'; document.body.appendChild(d); const v = getComputedStyle(d).backgroundColor; d.remove(); return { accent: v, attr: document.documentElement.dataset.palette ?? null } })
      if (c.accent !== 'rgb(255, 77, 109)' || c.attr !== null || errs.length) throw new Error('a stored colour theme was not ignored: ' + JSON.stringify([c, errs]))
      await old.context().close()
    }

    // On a phone.
    const ph = await (await b.newContext({ viewport: { width: 393, height: 851 }, deviceScaleFactor: 2, isMobile: true, hasTouch: true, locale: 'he-IL' })).newPage()
    await ph.goto(url)
    await ph.click('.settings-btn')
    await ph.waitForSelector('.settings-sheet')
    const over = await ph.evaluate(() => document.documentElement.scrollWidth - innerWidth)
    await ph.waitForTimeout(400)
    await ph.screenshot({ path: `${out}/2_phone.png` })
    console.log('phone overflow', over)
    if (over > 0) throw new Error('phone overflow')
    console.log('PASS')
  } finally {
    fs.writeFileSync(`${out}/console.txt`, logs.join('\n'))
    await b.close()
  }
})().catch((e) => {
  console.error('FAIL', e.message)
  process.exit(1)
})
