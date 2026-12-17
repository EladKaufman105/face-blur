// The offer to add ONIT to the home screen (lib/install.ts, ui/InstallPrompt.tsx): only in a phone's or tablet's browser tab,
// the browser's own prompt in Chromium (a fake beforeinstallprompt here), the steps in Safari on iPhone and other browsers,
// "Not now" asks again after 14 days, never on a computer, in the installed app or in an app's built-in browser.
// Run: node tests/install.cjs <url> <out dir>
const { chromium } = require('playwright')
const fs = require('fs')
const [, , url, out] = process.argv

const UA = {
  android: 'Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36',
  ios: 'Mozilla/5.0 (iPhone; CPU iPhone OS 17_5 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.5 Mobile/15E148 Safari/604.1',
  ipad: 'Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.5 Safari/605.1.15',
  iosChrome: 'Mozilla/5.0 (iPhone; CPU iPhone OS 17_5 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) CriOS/126.0.0.0 Mobile/15E148 Safari/604.1',
  firefox: 'Mozilla/5.0 (Android 14; Mobile; rv:127.0) Gecko/127.0 Firefox/127.0',
  instagram: 'Mozilla/5.0 (Linux; Android 14; Pixel 8; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/126.0.0.0 Mobile Safari/537.36 Instagram 330.0.0.0 Android',
  desktop: 'Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36',
}

// A fake beforeinstallprompt, sent once the page's own listener is there; counts the calls of prompt().
const fakeEvent = () => {
  window.__prompted = 0
  window.__fake = null
  addEventListener('DOMContentLoaded', () => setTimeout(() => {
    const e = new Event('beforeinstallprompt', { cancelable: true })
    e.prompt = () => { window.__prompted++; return Promise.resolve() }
    e.userChoice = Promise.resolve({ outcome: 'accepted', platform: 'web' })
    window.__fake = e
    dispatchEvent(e)
  }, 200))
}
const standalone = () => {
  const mm = window.matchMedia.bind(window)
  window.matchMedia = (q) => (/display-mode:\s*standalone/.test(q) ? { matches: true, media: q, onchange: null, addEventListener() {}, removeEventListener() {}, addListener() {}, removeListener() {}, dispatchEvent: () => false } : mm(q))
}

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const b = await chromium.launch()
  const logs = []
  const fail = (m) => { throw new Error(m) }
  const page = async (o) => {
    const ctx = await b.newContext({ viewport: { width: 390, height: 844 }, isMobile: true, hasTouch: true, deviceScaleFactor: 2, locale: 'he-IL', ...o.ctx })
    const p = await ctx.newPage()
    p.on('pageerror', (e) => logs.push(`[pageerror] ${e.message}`))
    await p.addInitScript((s) => { try { for (const [k, v] of Object.entries(s)) if (!sessionStorage.getItem('seed')) localStorage.setItem(k, v) } catch {} }, o.store || {})
    for (const f of o.init || []) await p.addInitScript(f)
    await p.goto(url)
    return { ctx, p }
  }
  const sheet = (p, ms = 3500) => p.waitForSelector('.install-sheet', { timeout: ms }).then(() => true, () => false)
  const none = async (p, what, wait = 5200) => {
    await p.waitForSelector('.home-grid', { state: 'attached' })
    await p.waitForTimeout(wait)
    if (await p.$('.install-sheet')) fail('sheet shown: ' + what)
    console.log('no sheet:', what)
  }

  // 1. Android Chrome: the sheet, and "הוספה" asks the browser.
  {
    const { ctx, p } = await page({ ctx: { userAgent: UA.android }, init: [fakeEvent] })
    if (!(await sheet(p))) fail('android: no sheet')
    if (!(await p.evaluate(() => window.__fake.defaultPrevented))) fail('android: the browser bar was not held back')
    const d = await p.evaluate(() => {
      const s = document.querySelector('.install-sheet')
      return { role: s.getAttribute('role'), modal: s.getAttribute('aria-modal'), title: document.getElementById('inst-title').textContent, img: document.querySelector('.inst-icon').getAttribute('src'),
        btns: [...s.querySelectorAll('button')].map((x) => x.textContent), focus: document.activeElement.classList.contains('install-sheet'), steps: s.querySelectorAll('.inst-steps').length }
    })
    console.log('android:', JSON.stringify(d))
    if (d.role !== 'dialog' || d.modal !== 'true' || d.title !== 'הוסיפו את ONIT למסך הבית' || !d.img.endsWith('icons/icon-192.png') || d.btns.join() !== 'לא עכשיו,הוספה' || !d.focus || d.steps) fail('android sheet')
    if ((await p.evaluate(() => window.__prompted)) !== 0) fail('prompt() before the tap')
    await p.click('.install-sheet .btn.primary')
    await p.waitForSelector('.install-sheet', { state: 'detached' })
    if ((await p.evaluate(() => window.__prompted)) !== 1) fail('prompt() not called')
    await p.reload()
    await none(p, 'after installing', 3000)
    await ctx.close()
  }

  // 2. "Not now" asks again after 14 days only. Escape and the back button do the same.
  {
    const { ctx, p } = await page({ ctx: { userAgent: UA.android }, init: [fakeEvent] })
    if (!(await sheet(p))) fail('snooze: no sheet')
    await p.click('text=לא עכשיו')
    await p.waitForSelector('.install-sheet', { state: 'detached' })
    const at = await p.evaluate(() => Number(localStorage.getItem('onit.install-snooze')))
    if (!at || Math.abs(Date.now() - at) > 60000) fail('snooze not stored')
    if ((await p.evaluate(() => window.__prompted)) !== 0) fail('Not now asked the browser')
    await p.reload()
    await none(p, 'snoozed')
    await p.evaluate(() => localStorage.setItem('onit.install-snooze', String(Date.now() - 13 * 864e5)))
    await p.reload()
    await none(p, 'snoozed 13 days ago', 3000)
    await p.evaluate(() => localStorage.setItem('onit.install-snooze', String(Date.now() - 15 * 864e5)))
    await p.reload()
    if (!(await sheet(p))) fail('not shown again after 15 days')
    await p.keyboard.press('Escape')
    await p.waitForSelector('.install-sheet', { state: 'detached' })
    console.log('shown again after 15 days; Escape closed it')
    await p.evaluate(() => localStorage.setItem('onit.install-snooze', String(Date.now() - 15 * 864e5)))
    await p.reload()
    if (!(await sheet(p))) fail('back: no sheet')
    await p.goBack()
    await p.waitForSelector('.install-sheet', { state: 'detached' })
    console.log('back closed it')
    await ctx.close()
  }

  // 3. Never on a computer, in the installed app, in an app's browser; Chromium without its prompt shows nothing.
  for (const [name, o] of [
    ['desktop', { ctx: { userAgent: UA.desktop, viewport: { width: 1280, height: 800 }, isMobile: false, hasTouch: false }, init: [fakeEvent] }],
    ['installed (standalone)', { ctx: { userAgent: UA.android }, init: [fakeEvent, standalone] }],
    ["an app's browser (Instagram)", { ctx: { userAgent: UA.instagram }, init: [fakeEvent] }],
    ['Chromium phone without the prompt', { ctx: { userAgent: UA.android } }],
    ['Chrome on iPhone', { ctx: { userAgent: UA.iosChrome } }],
  ]) {
    const { ctx, p } = await page(o)
    await none(p, name)
    await ctx.close()
  }
  {
    const { ctx, p } = await page({ ctx: { userAgent: UA.ios }, init: [() => { Object.defineProperty(navigator, 'standalone', { value: true }) }] })
    await none(p, 'iOS home screen app', 3000)
    await ctx.close()
  }

  // 4. Safari on iPhone and iPad (desktop user agent, with touch), Firefox: the steps.
  for (const [name, o, steps] of [
    ['ios', { ctx: { userAgent: UA.ios } }, 'ios'],
    ['ipad', { ctx: { userAgent: UA.ipad, viewport: { width: 820, height: 1180 } }, init: [() => Object.defineProperty(Navigator.prototype, 'maxTouchPoints', { get: () => 5 })] }, 'ios'],
    ['firefox', { ctx: { userAgent: UA.firefox } }, 'manual'],
  ]) {
    const { ctx, p } = await page(o)
    if (!(await sheet(p))) fail(name + ': no sheet')
    const d = await p.evaluate(() => ({ li: [...document.querySelectorAll('.inst-steps li')].map((x) => x.textContent.trim()), svgs: document.querySelectorAll('.inst-steps svg').length, btns: [...document.querySelectorAll('.install-sheet button')].map((x) => x.textContent) }))
    console.log(name + ':', JSON.stringify(d))
    if (d.li.length !== 2 || d.svgs !== 2 || d.btns.join() !== 'הבנתי') fail(name + ' steps')
    if (steps === 'ios' && !d.li[0].includes('כפתור השיתוף')) fail(name + ' text')
    if (steps === 'manual' && !d.li[1].includes('התקנה')) fail(name + ' text')
    await p.click('.install-sheet .btn.primary')
    await p.waitForSelector('.install-sheet', { state: 'detached' })
    await p.reload()
    await none(p, name + ' after "Got it"', 2500)
    await ctx.close()
  }

  // 5. Not over another sheet: the settings open at the time.
  {
    const { ctx, p } = await page({ ctx: { userAgent: UA.android }, init: [fakeEvent, () => addEventListener('DOMContentLoaded', () => setTimeout(() => dispatchEvent(new Event('onit:settings')), 300))] })
    await p.waitForSelector('.settings-sheet')
    await p.waitForTimeout(3500)
    if (await p.$('.install-sheet')) fail('shown over the settings')
    console.log('no sheet over the settings')
    await ctx.close()
  }

  // 6. Screenshots (390 x 844): Android and iOS, dark and light, Hebrew and English.
  for (const kind of ['android', 'ios']) for (const theme of ['dark', 'light']) for (const lang of ['he', 'en']) {
    const { ctx, p } = await page({ ctx: { userAgent: kind === 'ios' ? UA.ios : UA.android, colorScheme: theme }, init: kind === 'ios' ? [] : [fakeEvent], store: { 'onit.theme': theme, 'onit.lang': lang } })
    if (!(await sheet(p))) fail(`${kind} ${theme} ${lang}: no sheet`)
    await p.waitForTimeout(700)
    const dir = await p.evaluate(() => [document.documentElement.dir, document.documentElement.lang].join())
    if (dir !== (lang === 'he' ? 'rtl,he' : 'ltr,en')) fail('direction ' + dir)
    await p.screenshot({ path: `${out}/${kind}_${theme}_${lang}.png` })
    await ctx.close()
  }
  console.log('PASS')
  fs.writeFileSync(`${out}/console.txt`, logs.join('\n'))
  await b.close()
})().catch((e) => {
  console.error('FAIL', e.message)
  process.exit(1)
})
