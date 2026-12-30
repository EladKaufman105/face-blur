// The app's language: with nothing chosen, a new visitor gets the browser's first language that the app has (Hebrew, also as "iw",
// Arabic, English), else English; a browser that used the app before a language was saved stays in Hebrew; a saved choice always wins.
// Settings offers the three, fitting a 360 px phone; Arabic is right to left, with its own letters and the digits 0-9.
// Run: node tests/langfirst.cjs <url> <out dir>
const { chromium } = require('playwright')
const fs = require('fs')
const [, , url, out] = process.argv
const fail = (m) => { throw new Error(m) }

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const b = await chromium.launch()
  try {
    const open = async (languages, stored = {}) => {
      const ctx = await b.newContext({ viewport: { width: 360, height: 780 }, deviceScaleFactor: 2, isMobile: true, hasTouch: true, locale: languages[0] })
      await ctx.addInitScript(([languages, stored]) => {
        Object.defineProperty(Navigator.prototype, 'languages', { get: () => languages })
        try { if (!sessionStorage.getItem('set')) { for (const [k, v] of Object.entries(stored)) localStorage.setItem(k, v); sessionStorage.setItem('set', '1') } } catch {}
      }, [languages, stored])
      const p = await ctx.newPage()
      const errors = []
      p.on('pageerror', (e) => errors.push(e.message))
      await p.goto(url)
      await p.waitForSelector('.hero .pick')
      return { ctx, p, errors }
    }
    const seen = (p) => p.evaluate(() => ({ lang: document.documentElement.lang, dir: document.documentElement.dir, saved: localStorage.getItem('onit.lang') ?? localStorage.getItem('onit-beta.lang') }))

    for (const [name, languages, stored, lang] of [
      ['a new visitor in Hebrew', ['he-IL', 'en-US'], {}, 'he'],
      ['a new visitor with the old Hebrew code', ['iw-IL'], {}, 'he'],
      ['a new visitor in Arabic', ['ar-EG'], {}, 'ar'],
      ['a new visitor in English', ['en-US', 'he-IL'], {}, 'en'],
      ['a new visitor whose second language is one of the app\'s', ['fr-FR', 'ar'], {}, 'ar'],
      ['a new visitor in another language', ['fr-FR', 'ru-RU'], {}, 'en'],
      ['used before, no language saved', ['en-US'], { 'onit.theme': 'dark', 'onit-beta.theme': 'dark' }, 'he'],
      ['a saved choice', ['ar-EG'], { 'onit.lang': 'en', 'onit-beta.lang': 'en' }, 'en'],
    ]) {
      const { ctx, p, errors } = await open(languages, stored)
      const s = await seen(p)
      console.log(name + ':', JSON.stringify(s))
      if (s.lang !== lang || s.saved !== lang || s.dir !== (lang === 'en' ? 'ltr' : 'rtl')) fail(name + ': ' + JSON.stringify(s))
      // The decision holds: a reload in the same browser says the same.
      await p.reload()
      await p.waitForSelector('.hero .pick')
      if ((await seen(p)).lang !== lang) fail(name + ': changed after a reload')
      if (errors.length) fail('page errors: ' + errors.join(' | '))
      await ctx.close()
    }

    const { ctx, p } = await open(['ar-EG'])
    await p.screenshot({ path: `${out}/1_home_ar.png` })
    await p.click('.settings-btn')
    await p.waitForSelector('.lang-seg')
    await p.waitForTimeout(700) // the page fades in
    const picker = await p.$$eval('.lang-seg button', (e) => e.map((x) => ({ text: x.textContent, cut: x.scrollWidth > x.clientWidth, top: Math.round(x.getBoundingClientRect().top) })))
    if (JSON.stringify(picker.map((x) => x.text)) !== JSON.stringify(['עברית', 'English', 'العربية']) || picker.some((x) => x.cut || x.top !== picker[0].top)) fail('the language picker: ' + JSON.stringify(picker))
    const wide = await p.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth)
    if (wide > 0) fail('sideways scroll in Arabic: ' + wide)
    if (!(await p.evaluate(async () => (await document.fonts.load("16px 'ONIT Arabic'", 'ع')).length > 0))) fail('the Arabic font did not load')
    await p.screenshot({ path: `${out}/2_settings_ar.png` })
    await p.click('.lang-seg button >> text=English')
    if ((await seen(p)).dir !== 'ltr') fail('English is not left to right')
    await p.click('.lang-seg button >> text=العربية')
    const s = await seen(p)
    if (s.lang !== 'ar' || s.dir !== 'rtl' || s.saved !== 'ar') fail('Arabic picked: ' + JSON.stringify(s))
    await ctx.close()
    console.log('PASS')
  } finally {
    await b.close()
  }
})().catch((e) => { console.error('FAIL', e.message); process.exit(1) })
