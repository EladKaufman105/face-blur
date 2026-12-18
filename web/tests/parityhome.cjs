// The home screen, settings and templates as the Android app's: the language starts in Hebrew whatever the
// browser says; the quick tools are subtitles, face blur, sound and effects, remove background, cut, MP3 (no watermark tool);
// "Remove background" opens the editor on the picture tab; the settings sheet has an Open-source licences row;
// restoring an original template asks first, in the template's own editor too; the template editor's export
// choices are the app's (1080 / 720 / 480, 60 / 30 / 24 fps, pauses of 0.5 / 0.8 / 1.2 s) and its watermark
// is a switch ("off: the watermark stays as it is"). (The batch entry hiding while a batch runs and the done
// screen's face count are in templates.cjs and e2e.cjs.)
// Run: node tests/parityhome.cjs <url> <video> <out dir>
const { chromium } = require('playwright')
const fs = require('fs')
const [, , url, video, out] = process.argv

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const b = await chromium.launch()
  const fail = (m) => { throw new Error(m) }
  try {
    // An English browser, nothing chosen: Hebrew, right to left. English is the user's pick, and is kept.
    const ctx = await b.newContext({ viewport: { width: 1280, height: 800 }, locale: 'en-US' })
    const p = await ctx.newPage()
    const errors = []
    p.on('pageerror', (e) => errors.push(e.message))
    await p.goto(url)
    await p.waitForSelector('.tools')
    const root = await p.evaluate(() => ({ lang: document.documentElement.lang, dir: document.documentElement.dir, hero: document.querySelector('.hero h2').textContent, lead: document.querySelector('.hero p').textContent }))
    console.log('first start in an English browser:', JSON.stringify(root))
    if (root.dir !== 'rtl' || root.hero !== 'עורך וידאו פרטי') fail('the app did not start in Hebrew: ' + JSON.stringify(root))

    // The home does not promise automatic face blur: ONIT is an editor and face blur is one tool of it.
    if (/אוטומטית/.test(root.lead) || /טשטוש פנים בסרטון/.test(root.hero)) fail('the home promises automatic blur: ' + JSON.stringify(root))

    // The quick tools: each opens the editor on its group (subtitles, face blur, sound, picture, cut, MP3).
    const tools = await p.$$eval('.tool', (e) => e.map((x) => [x.dataset.tool, x.getAttribute('aria-label')]))
    console.log('tools:', JSON.stringify(tools))
    if (JSON.stringify(tools) !== JSON.stringify([['subs', 'כתוביות'], ['faces', 'טשטוש פנים'], ['sound', 'קול ואפקטים'], ['picture', 'הסרת רקע'], ['edit', 'חיתוך'], ['mp3', 'המרה ל-MP3']])) fail('the quick tools: ' + JSON.stringify(tools))
    if (!(await p.$('.batch-entry'))) fail('no batch entry with no batch running')

    // Settings: the licences row opens the licences over the settings.
    await p.click('.settings-btn')
    await p.waitForSelector('.licences-row')
    if (!(await p.textContent('.licences-row')).includes('רישיונות קוד פתוח')) fail('the licences row text')
    await p.click('.licences-row')
    await p.waitForSelector('[role=dialog] >> text=רישיונות', { timeout: 15000 }).catch(() => fail('the licences did not open'))
    await p.waitForTimeout(600) // the sheet fades in
    await p.screenshot({ path: `${out}/1_licences.png` })
    await p.keyboard.press('Escape')
    await p.waitForTimeout(300)
    if (!(await p.$('.settings-sheet'))) fail('Escape closed the settings with the licences')
    if (await p.$('.licences-row').then((x) => !x)) fail('the settings are gone')

    // The template editor's own restore button asks first.
    await p.goto(url)
    await p.waitForSelector('.settings-btn')
    await p.click('.settings-btn')
    await p.click('.tpl-item[data-tpl="look.clean"] .tpl-edit')
    await p.waitForSelector('.tpl-sheet .tpl-strength')
    await p.fill('.tpl-strength', '0.2')
    await p.click('.tpl-save')
    await p.waitForSelector('.tpl-sheet', { state: 'detached' })
    await p.waitForSelector('.tpl-item[data-tpl="look.clean"] .tpl-restore-row')
    await p.click('.tpl-item[data-tpl="look.clean"] .tpl-edit')
    await p.waitForSelector('.tpl-restore')
    await p.click('.tpl-restore')
    await p.waitForSelector('.tpl-sheet .tpl-restore-ask')
    await p.click('.tpl-sheet .tpl-restore-no')
    if (!(await p.$('.tpl-sheet')) || (await p.$('.tpl-restore-ask'))) fail('Cancel did not keep the edit open')

    // The export category: the app's lists, and the watermark as a switch (off by default).
    await p.$eval('.tpl-inc-export', (e) => { if (!e.checked) e.click() })
    await p.waitForSelector('[data-cat=export].on .tpl-size')
    const sizes = await p.$$eval('.tpl-size .chip', (e) => e.map((x) => x.textContent.trim()))
    const rates = await p.$$eval('.tpl-fps .chip', (e) => e.map((x) => x.textContent.replace(/[⁦⁩]/g, '').trim()))
    console.log('sizes', JSON.stringify(sizes), 'rates', JSON.stringify(rates))
    if (JSON.stringify(sizes) !== JSON.stringify(['מקור', '1080p', '720p', '480p'])) fail('the template sizes: ' + sizes)
    if (JSON.stringify(rates) !== JSON.stringify(['מקור', '60 fps', '30 fps', '24 fps'])) fail('the template frame rates: ' + rates)
    if (await p.$eval('.tpl-wm input', (e) => e.checked)) fail('the template watermark should start off')
    if (await p.$('[data-cat=export] .text-in')) fail('the watermark controls show with the switch off')
    await p.$eval('.tpl-wm input', (e) => e.click())
    await p.waitForSelector('[data-cat=export] .text-in')
    if ((await p.inputValue('[data-cat=export] .text-in')) !== '') fail('the watermark text starts empty')
    await p.$eval('.tpl-wm input', (e) => e.click())
    if (await p.$('[data-cat=export] .text-in')) fail('the watermark controls stay with the switch off')
    await p.screenshot({ path: `${out}/2_template_export.png` })
    // Back to the restore: Restore throws the edit away.
    await p.click('.tpl-sheet .tpl-restore')
    await p.click('.tpl-sheet .tpl-restore-yes')
    await p.waitForSelector('.tpl-sheet', { state: 'detached' })
    if (await p.$('.tpl-item[data-tpl="look.clean"] .tpl-restore-row')) fail('Restore left the look edited')

    // English by choice, kept, and the new strings are in it.
    await p.click('.lang-seg button >> text=English')
    await p.click('.licences-row')
    await p.waitForSelector('text=Open-source licences', { timeout: 15000 })
    if (!(await p.textContent('.licences-row')).includes('The models, libraries and fonts ONIT is made of')) fail('the licences row in English')
    await p.keyboard.press('Escape')
    await p.keyboard.press('Escape')
    await p.click('.settings-btn').catch(() => {})
    await p.goto(url)
    await p.waitForSelector('.tools')
    const tools2 = await p.$$eval('.tool', (e) => e.map((x) => x.getAttribute('aria-label')))
    console.log('tools in English:', JSON.stringify(tools2))
    if (!tools2.includes('Remove background')) fail('Remove background in English: ' + tools2)

    // Remove background opens the editor on the picture tab, without face detection.
    const chooser = p.waitForEvent('filechooser')
    await p.click('.tool[data-tool=picture]')
    await (await chooser).setFiles(video)
    await p.waitForSelector('.editor .tabs', { timeout: 30000 })
    if ((await p.getAttribute('.tabs button[data-g=picture]', 'aria-selected')) !== 'true') fail('the editor did not open on the picture tab')
    await p.screenshot({ path: `${out}/3_remove_background.png` })
    if (errors.length) fail('page errors: ' + errors.join(' | '))
    console.log('PASS')
    await ctx.close()
  } finally {
    await b.close()
  }
})().catch((e) => {
  console.error('FAIL', e.message)
  process.exit(1)
})
