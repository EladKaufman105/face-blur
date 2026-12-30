// The app's language: with nothing chosen, a new visitor gets the browser's first language that the app has (Hebrew, also as "iw",
// Arabic, English, Russian), else English; a browser that used the app before a language was saved stays in Hebrew; a saved choice
// always wins. Settings offers the four, fitting a 360 px phone; Arabic is right to left, with its own letters and the digits 0-9;
// Russian is left to right, in the app's own font. Arabic's and Russian's strings are files of their own, loaded when chosen.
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
      ['a new visitor in Russian', ['ru-RU', 'en-US'], {}, 'ru'],
      ['a new visitor in another language', ['fr-FR', 'de-DE'], {}, 'en'],
      ['a saved Russian choice', ['he-IL'], { 'onit.lang': 'ru', 'onit-beta.lang': 'ru' }, 'ru'],
      ['used before, no language saved', ['en-US'], { 'onit.theme': 'dark', 'onit-beta.theme': 'dark' }, 'he'],
      ['a saved choice', ['ar-EG'], { 'onit.lang': 'en', 'onit-beta.lang': 'en' }, 'en'],
    ]) {
      const { ctx, p, errors } = await open(languages, stored)
      const s = await seen(p)
      console.log(name + ':', JSON.stringify(s))
      if (s.lang !== lang || s.saved !== lang || s.dir !== (lang === 'en' || lang === 'ru' ? 'ltr' : 'rtl')) fail(name + ': ' + JSON.stringify(s))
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
    if (JSON.stringify(picker.map((x) => x.text)) !== JSON.stringify(['עברית', 'English', 'العربية', 'Русский']) || picker.some((x) => x.cut || x.top !== picker[0].top)) fail('the language picker: ' + JSON.stringify(picker))
    const wide = await p.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth)
    if (wide > 0) fail('sideways scroll in Arabic: ' + wide)
    if (!(await p.evaluate(async () => (await document.fonts.load("16px 'ONIT Arabic'", 'ع')).length > 0))) fail('the Arabic font did not load')
    await p.screenshot({ path: `${out}/2_settings_ar.png` })
    await p.click('.lang-seg button >> text=English')
    if ((await seen(p)).dir !== 'ltr') fail('English is not left to right')
    // A language of its own file: the page switches when the file has arrived.
    await p.click('.lang-seg button >> text=Русский')
    await p.waitForFunction(() => document.documentElement.lang === 'ru')
    const r = await seen(p)
    if (r.dir !== 'ltr' || r.saved !== 'ru') fail('Russian picked: ' + JSON.stringify(r))
    if (!(await p.textContent('body')).includes('Настройки')) fail('Russian picked, the page is not in Russian')
    if (!(await p.evaluate(async () => (await document.fonts.load("16px 'Allo Hebrew'", 'ё№')).length > 0))) fail('the app font did not load')
    await p.screenshot({ path: `${out}/3_settings_ru.png` })
    await p.click('.lang-seg button >> text=العربية')
    await p.waitForFunction(() => document.documentElement.lang === 'ar')
    const s = await seen(p)
    if (s.lang !== 'ar' || s.dir !== 'rtl' || s.saved !== 'ar') fail('Arabic picked: ' + JSON.stringify(s))
    await ctx.close()

    // Russian from the first visit: the home screen, on a narrow phone, without a sideways scroll.
    const ru = await open(['ru-RU'])
    if (!(await ru.p.textContent('.hero .pick')).match(/[а-я]/i)) fail('the home screen is not in Russian')
    await ru.p.screenshot({ path: `${out}/4_home_ru.png` })
    const over = await ru.p.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth)
    if (over > 0) fail('sideways scroll in Russian: ' + over)
    await ru.ctx.close()

    // The landing page has Hebrew and English only: its button leaves a language it hasn't got as the app's choice, and keeps its own.
    for (const app of ['ar', 'ru', 'en']) {
      const c = await b.newContext()
      await c.addInitScript((l) => { try { if (!sessionStorage.getItem('set')) { localStorage.setItem('onit.lang', l); localStorage.setItem('onit-beta.lang', l); sessionStorage.setItem('set', '1') } } catch {} }, app)
      const h = await c.newPage()
      await h.goto(new URL('home/', url).href)
      await h.click('#lang') // English -> Hebrew
      const kept = await h.evaluate(() => localStorage.getItem('onit.lang') ?? localStorage.getItem('onit-beta.lang'))
      if (kept !== (app === 'en' ? 'he' : app)) fail('the landing page button with the app in ' + app + ': ' + kept)
      await h.reload()
      if ((await h.evaluate(() => document.documentElement.lang)) !== 'he') fail('the landing page forgot its own language (app in ' + app + ')')
      await c.close()
    }

    // A language file that can't be loaded: the page still opens, with English standing in.
    const ctx2 = await b.newContext({ locale: 'ru-RU' })
    await ctx2.route(/\/assets\/ru-[^/]*\.js$/, (r) => r.abort())
    const p2 = await ctx2.newPage()
    await p2.goto(url)
    await p2.waitForSelector('.hero .pick')
    if (!(await p2.textContent('.hero .pick')).match(/[a-z]/i)) fail('no stand-in without the Russian file')
    await ctx2.close()
    console.log('PASS')
  } finally {
    await b.close()
  }
})().catch((e) => { console.error('FAIL', e.message); process.exit(1) })
