// The privacy policy (Google Play asks for it at a public page and inside the app): Settings' row opens privacy/ in a new tab; the page
// is in Hebrew, English, Arabic and Russian with the date and the contact, needs no script and nothing from another site, fits a 390 px phone in light and
// dark, and the app's service worker (which answers pages once it is installed) does not put the app in its place.
// Run: node tests/privacypolicy.cjs <url> <out dir>
const { chromium } = require('playwright')
const fs = require('fs')
const [, , url, out] = process.argv
const fail = (m) => { throw new Error(m) }
const MAIL = 'me@EladKaufman.com'

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const b = await chromium.launch()
  try {
    const origin = new URL(url).origin
    const outside = []
    const open = async (opts) => {
      const ctx = await b.newContext({ viewport: { width: 390, height: 844 }, locale: 'he-IL', ...opts })
      await ctx.route('**/*', (r) => { if (r.request().url().startsWith(origin)) return r.continue(); outside.push(r.request().url()); return r.abort() })
      return ctx
    }
    const check = async (page, hash) => {
      await page.waitForLoadState('load')
      const u = new URL(page.url())
      if (!u.pathname.endsWith('/privacy/') || u.hash !== hash) fail('address: ' + page.url())
      if (await page.$('#app')) fail('the app was served instead of the privacy page')
      if (await page.$('script')) fail('the page has a script')
      for (const [id, dir, title] of [['he', 'rtl', 'מדיניות פרטיות של ONIT'], ['en', 'ltr', 'ONIT privacy policy'], ['ar', 'rtl', 'سياسة خصوصية ONIT'], ['ru', 'ltr', 'Политика конфиденциальности ONIT']]) {
        const s = await page.$eval('#' + id, (e) => ({ dir: e.dir, lang: e.lang, h1: e.querySelector('h1').textContent, mail: e.querySelector('a[href^="mailto:"]')?.getAttribute('href') }))
        if (s.dir !== dir || s.lang !== id || s.h1 !== title || s.mail !== 'mailto:' + MAIL) fail(id + ': ' + JSON.stringify(s))
      }
      const wide = await page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth)
      if (wide > 0) fail('sideways scroll: ' + wide)
    }

    // From Settings, in each language. The service worker is on (no ?coi=0): it controls the page by the time the row is tapped.
    for (const [lang, title, hash] of [['he', 'מדיניות פרטיות', ''], ['en', 'Privacy policy', '#en'], ['ar', 'سياسة الخصوصية', '#ar'], ['ru', 'Политика конфиденциальности', '#ru']]) {
      const ctx = await open({ colorScheme: 'dark' })
      await ctx.addInitScript((l) => { try { if (!localStorage.getItem('onit.lang')) localStorage.setItem('onit.lang', l) } catch {} }, lang)
      const p = await ctx.newPage()
      const home = new URL(url)
      home.searchParams.delete('coi')
      await p.goto(home.href)
      await p.waitForFunction(() => !!navigator.serviceWorker.controller && window.crossOriginIsolated, null, { timeout: 30000 })
      await p.click('.settings-btn')
      const row = p.locator('.privacy-row')
      if ((await row.locator('strong').textContent()) !== title) fail('row: ' + (await row.textContent()))
      await row.scrollIntoViewIfNeeded()
      await p.waitForTimeout(700) // (the page fades in)
      await p.screenshot({ path: `${out}/settings_${lang}.png` })
      const [page] = await Promise.all([ctx.waitForEvent('page'), row.click()])
      await check(page, hash)
      // (The same tab again, now surely answered through the worker.)
      await page.reload()
      await check(page, hash)
      await ctx.close()
    }

    // With no script at all, light and dark.
    for (const scheme of ['light', 'dark']) {
      const ctx = await open({ colorScheme: scheme, javaScriptEnabled: false })
      const p = await ctx.newPage()
      await p.goto(new URL('privacy/', url).href)
      await check(p, '')
      await p.screenshot({ path: `${out}/he_${scheme}.png` })
      await p.screenshot({ path: `${out}/full_${scheme}.png`, fullPage: true })
      await p.click('nav a[href="#en"]')
      await p.screenshot({ path: `${out}/en_${scheme}.png` })
      await p.click('nav a[href="#ar"]')
      await p.screenshot({ path: `${out}/ar_${scheme}.png` })
      await p.click('nav a[href="#ru"]')
      await p.screenshot({ path: `${out}/ru_${scheme}.png` })
      await ctx.close()
    }
    if (outside.length) fail('requests off the site: ' + outside.join(', '))
    console.log('privacy policy: ok')
  } finally {
    await b.close()
  }
})().catch((e) => { console.error('FAIL', e.message); process.exit(1) })
