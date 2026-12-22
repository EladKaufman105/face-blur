// The projects on the home screen: "Show more" sits under them (never in the heading), brings ten entries each tap (a batch's folder is one),
// then "Show less" goes back and brings the heading into view; the first new entry gets the focus and the count is announced; a batch's folder
// is one card: closed it holds no video, open its videos are inside its frame and the next loose project is outside; the whole header opens
// and closes it, rename and delete do not; aria-expanded says which.
// Run: node tests/homelist.cjs <url> <out dir>
const { chromium } = require('playwright')
const fs = require('fs')
const [, , url, out] = process.argv

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const b = await chromium.launch()
  const fail = (m) => { throw new Error(m) }
  const errors = []
  const page = async (w, h, lang, extra = {}) => {
    const ctx = await b.newContext({ viewport: { width: w, height: h }, deviceScaleFactor: 2, isMobile: w < 900, hasTouch: w < 900, timezoneId: 'Asia/Jerusalem', locale: lang === 'he' ? 'he-IL' : 'en-US', colorScheme: 'dark', ...extra })
    const p = await ctx.newPage()
    p.on('pageerror', (e) => errors.push(e.message))
    await p.addInitScript((l) => { try { if (!localStorage.getItem('onit.lang')) localStorage.setItem('onit.lang', l) } catch {} }, lang)
    return p
  }
  // Synthetic projects (the meta only, pictures drawn here). "many": 25 loose ones. "batch": the newest, a batch of four, a loose one after it.
  const open = async (p, kind) => {
    await p.goto(url)
    await p.waitForSelector('.home-grid')
    await p.evaluate(async (kind) => {
      const d = await new Promise((res, rej) => { const r = indexedDB.open('onit-projects', 3); r.onupgradeneeded = () => { for (const s of ['meta', 'state', 'picture', 'video', 'fonts', 'sounds']) if (!r.result.objectStoreNames.contains(s)) r.result.createObjectStore(s) }; r.onsuccess = () => res(r.result); r.onerror = () => rej(r.error) })
      const pic = (i) => { const c = document.createElement('canvas'); c.width = 320; c.height = 180; const g = c.getContext('2d'); g.fillStyle = `hsl(${(i * 67) % 360} 50% 40%)`; g.fillRect(0, 0, 320, 180); g.fillStyle = 'rgba(255,255,255,.85)'; g.beginPath(); g.arc(120, 80, 30, 0, 7); g.fill(); g.beginPath(); g.arc(215, 92, 22, 0, 7); g.fill(); return c.toDataURL('image/jpeg', 0.8) }
      const now = Date.now(), day = 86400000
      const he = localStorage.getItem('onit.lang') !== 'en'
      const base = { duration: 46, bytes: 3e6, detected: true, blurs: 0, cues: 0, bleeped: 0, voice: false, sounds: 0, background: false, cuts: 0, unfinished: false }
      const make = (id, name, age, i, more = {}) => ({ id, name, updated: now - age, ...base, blurs: i % 4, cues: i % 3, thumb: pic(i), thumbStamp: 1, ...more })
      const batch = { id: 'x', at: now - day }
      const all = { blurs: 6, cues: 16, cuts: 3, bleeped: 2, voice: true, sounds: 2, background: true }
      const nothing = { blurs: 0, cues: 0, detected: false }
      const mixed = [make('lead', he ? 'ראיון ברחוב' : 'Street interview', 0, 1), make('none', '1000328672', day, 1, nothing), make('one', '1000326661', 2 * day, 2, { blurs: 6, cues: 0 }), make('three', '1000326170', 3 * day, 3, { blurs: 6, cues: 16, cuts: 1 }), make('all', '1000322156', 4 * day, 4, all), make('long', he ? 'טיול בגליל עם שם ארוך מאוד מאוד שלא נכנס בשורה אחת' : 'A trip up north with a very long name that does not fit on one line', 5 * day, 5), make('warn', he ? 'חתונה של נועה' : "Noa's wedding", 400 * day, 6, { ...all, unfinished: true })]
      const list = kind === 'mixed' ? mixed
        : kind === 'warned' ? [...mixed, make('w0', he ? 'קטע 1' : 'Clip 1', 500 * day, 1, { batch }), make('w1', he ? 'קטע 2' : 'Clip 2', 500 * day + 1, 2, { ...all, unfinished: true, batch })]
        : kind === 'days' ? [make('lead', 'newest', 0, 1), make('x', 'one', 60000, 2, { batch: { id: 'x', at: now - 60000 } }), make('y', 'two', 120000, 3, { batch: { id: 'y', at: now - 120000 } })]
        : kind === 'many'
        ? Array.from({ length: 25 }, (_, i) => make('m' + i, (he ? 'סרטון ' : 'Video ') + (i + 1), i * day, i))
        : [make('a', he ? 'ראיון ברחוב' : 'Street interview', 0, 1), ...Array.from({ length: 4 }, (_, i) => make('f' + i, (he ? 'קטע ' : 'Clip ') + (i + 1), day + i, i + 2, { batch })), make('z', he ? 'סיור בשוק' : 'Market tour', 3 * day, 7)]
      await new Promise((res, rej) => { const t = d.transaction(['meta', 'video'], 'readwrite'); for (const m of list) { t.objectStore('meta').put({ ...m, created: m.updated }, m.id); t.objectStore('video').put(new File([new Uint8Array(10)], m.name + '.mp4'), m.id) } t.oncomplete = res; t.onerror = () => rej(t.error) })
      d.close()
    }, kind)
    await p.reload()
    await p.waitForSelector('.project')
  }
  const entries = (p) => p.$$eval('.project-list > .project', (e) => e.length)
  const text = (p, s) => p.$eval(s, (e) => e.textContent.trim())
  const sideways = (p) => p.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth)
  const rect = (p, s) => p.$eval(s, (e) => { const r = e.getBoundingClientRect(); return { top: r.top, bottom: r.bottom, left: r.left, right: r.right, w: r.width, h: r.height } })
  const shot = async (p, name, sel) => { if (sel) await p.$eval(sel, (e) => e.scrollIntoView({ block: 'center' })); await p.waitForTimeout(350); await p.screenshot({ path: `${out}/${name}.png` }) }
  const whole = async (p, name) => { await p.waitForTimeout(350); await p.screenshot({ path: `${out}/${name}.png`, fullPage: true }) }

  try {
    // ---- show more, show less
    for (const [w, h, lang, extra] of [[360, 640, 'he', {}], [412, 915, 'en', {}], [412, 915, 'he', { colorScheme: 'light' }]]) {
      const light = extra.colorScheme === 'light'
      const tag = `${lang}_${w}x${h}${light ? '_light' : ''}`
      const p = await page(w, h, lang, extra)
      await open(p, 'many')
      if (await p.$('.proj-head .btn')) fail(`${tag}: a button in the heading`)
      const label = (n) => (lang === 'he' ? `הצג עוד (${n})` : `Show more (${n})`)
      const less = lang === 'he' ? 'הצג פחות' : 'Show less'
      if ((await entries(p)) !== 5 || (await text(p, '.show-more')) !== label(20)) fail(`${tag}: start: ${await entries(p)} entries, "${await text(p, '.show-more')}"`)
      const more = await rect(p, '.show-more'), list = await rect(p, '.project-list')
      if (more.top < list.bottom || more.h < 48 || Math.abs(more.w - list.w) > 1) fail(`${tag}: the button is not a full-width one under the list: ${JSON.stringify([more, list])}`)
      await shot(p, `1_start_${tag}`, '.show-more')
      for (const [shown, button] of [[15, label(10)], [25, less]]) {
        await p.$eval('.show-more', (e) => e.scrollIntoView({ block: 'center' }))
        const y = await p.evaluate(() => scrollY)
        await p.click('.show-more')
        await p.waitForFunction((n) => document.querySelectorAll('.project-list > .project').length === n, shown)
        // No jump: the page does not scroll by itself, and the first new one has the focus.
        const after = await p.evaluate(() => scrollY)
        if (Math.abs(after - y) > 2) fail(`${tag}: the page jumped from ${y} to ${after}`)
        const focused = await p.evaluate(() => [...document.querySelectorAll('.project-list > .project')].findIndex((c) => c.contains(document.activeElement)))
        if (focused !== shown - 10) fail(`${tag}: focus on entry ${focused}, not the first new one (${shown - 10})`)
        if ((await text(p, '.show-more')) !== button) fail(`${tag}: "${await text(p, '.show-more')}", expected "${button}"`)
        const said = await text(p, '.show-more-row [role=status]')
        if (!said.includes(String(shown)) || !said.includes('25')) fail(`${tag}: announced "${said}"`)
        if (shown === 15) await whole(p, `2_once_${tag}`)
      }
      await whole(p, `3_all_${tag}`)
      await shot(p, `4_less_${tag}`, '.show-more')
      await p.click('.show-more')
      await p.waitForFunction(() => document.querySelectorAll('.project-list > .project').length === 5)
      const head = await rect(p, '.proj-head')
      if (head.top < -1 || head.bottom > h) fail(`${tag}: the heading is not in view after "Show less": ${JSON.stringify(head)}`)
      if ((await text(p, '.show-more')) !== label(20)) fail(`${tag}: after less: "${await text(p, '.show-more')}"`)
      if (await sideways(p) > 0) fail(`${tag}: the page scrolls sideways`)
      await p.context().close()
      console.log(`ok   show more ${tag}`)
    }

    // ---- a batch's folder is one card
    for (const [w, h, lang, view, extra] of [[360, 640, 'he', 'grid', {}], [360, 640, 'he', 'list', {}], [412, 915, 'he', 'list', {}], [412, 915, 'en', 'grid', { colorScheme: 'light' }], [412, 915, 'en', 'list', {}], [1280, 800, 'he', 'grid', {}]]) {
      const light = extra.colorScheme === 'light'
      const tag = `${lang}_${w}x${h}_${view}${light ? '_light' : ''}`
      const p = await page(w, h, lang, extra)
      await open(p, 'batch')
      if (view === 'list') { await p.click('.view-list'); await p.waitForSelector('.project-list.as-list') }
      const toggle = '.folder-name'
      if ((await p.getAttribute(toggle, 'aria-expanded')) !== 'false') fail(`${tag}: closed folder says expanded`)
      if (await p.$('.folder-items')) fail(`${tag}: a closed folder holds videos`)
      const count = await text(p, '.folder-count')
      if (count !== (lang === 'he' ? '4 סרטונים' : '4 videos')) fail(`${tag}: "${count}"`)
      await shot(p, `5_closed_${tag}`, '.batch-folder')
      // A tap on the header's far side (not on the name) opens it.
      const head = await rect(p, '.folder-thumbs')
      await p.mouse.click(head.left + head.w / 2, head.top + head.h / 2)
      await p.waitForSelector('.folder-fold.open')
      await p.waitForTimeout(400)
      if ((await p.getAttribute(toggle, 'aria-expanded')) !== 'true') fail(`${tag}: open folder says collapsed`)
      const box = await rect(p, '.batch-folder')
      const cards = await p.$$eval('.folder-items > .project', (e) => e.map((x) => { const r = x.getBoundingClientRect(); return { top: r.top, bottom: r.bottom, left: r.left, right: r.right } }))
      if (cards.length !== 4 || cards.some((c) => c.left < box.left || c.right > box.right || c.top < box.top || c.bottom > box.bottom)) fail(`${tag}: the videos are not inside the folder: ${JSON.stringify([box, cards])}`)
      const loose = await rect(p, '#project-card-z')
      if (loose.top < box.bottom + 7) fail(`${tag}: the next project is not clearly outside (${loose.top - box.bottom}px)`)
      for (const s of ['.folder-rename', '.folder-delete']) { const r = await rect(p, s); if (w < 900 && (r.w < 43.9 || r.h < 43.9)) fail(`${tag}: ${s} is ${r.w}x${r.h}`) }
      if (await sideways(p) > 0) fail(`${tag}: the page scrolls sideways`)
      // The folder's header in either view: its name readable, the number of videos on one line.
      const headRows = await p.$eval('.folder-head', (e) => ({ name: e.querySelector('.folder-name').getBoundingClientRect().width, count: e.querySelector('.folder-count').getBoundingClientRect().height, cut: e.querySelector('.folder-name').scrollHeight - e.querySelector('.folder-name').clientHeight }))
      if (headRows.name < 90 || headRows.count > 22 || headRows.cut > 1) fail(`${tag}: the folder's header is squeezed: ${JSON.stringify(headRows)}`)
      await whole(p, `6_open_${tag}`)
      await shot(p, `7_open_screen_${tag}`, '.folder-head')
      // Rename and delete are their own buttons: the folder stays as it was.
      await p.click('.folder-rename')
      await p.waitForSelector('.folder-rename-in')
      await p.click('.folder-rename')
      await p.click('.folder-delete')
      await p.click('.folder-confirm .btn.ghost')
      if ((await p.getAttribute(toggle, 'aria-expanded')) !== 'true') fail(`${tag}: rename or delete closed the folder`)
      await p.click(toggle)
      await p.waitForFunction(() => !document.querySelector('.folder-items'))
      await p.context().close()
      console.log(`ok   folder ${tag}`)
    }

    // ---- every card of a shape is one height, whatever was edited; the edits are one line of icons, and all their words are read
    for (const [w, h] of [[320, 640], [360, 640], [412, 915]]) for (const lang of ['he', 'en']) for (const view of ['grid', 'list']) for (const font of [1, 1.3]) {
      const tag = `${lang}_${w}x${h}_${view}_${font}`
      const p = await page(w, h, lang)
      await open(p, 'mixed')
      if (view === 'list') { await p.click('.view-list'); await p.waitForSelector('.project-list.as-list') }
      if (font !== 1) await p.addStyleTag({ content: `.project-name { font-size: ${16 * font}px !important; } .project-when, .ppill, .edit-none { font-size: ${13 * font}px !important; }` })
      await p.click('.show-more')
      await p.waitForFunction(() => document.querySelectorAll('.project-list > .project').length === 7)
      await p.waitForTimeout(150)
      const cards = await p.$$eval('.project-list > .project:not(.lead)', (e) => e.map((x) => ({ id: x.id, h: x.getBoundingClientRect().height, lineH: x.querySelector('.project-pills').getBoundingClientRect().height, nameH: x.querySelector('.project-name').getBoundingClientRect().height, label: x.querySelector('.project-open').getAttribute('aria-label') })))
      const hs = cards.map((c) => c.h)
      if (cards.length !== 6 || Math.max(...hs) - Math.min(...hs) > 0.6) fail(`${tag}: heights ${JSON.stringify(cards.map((c) => [c.id, c.h]))}`)
      // (The line grows, in every row alike, only where the warning takes a second line.)
      const lineH = cards.map((c) => c.lineH)
      if (Math.max(...lineH) - Math.min(...lineH) > 0.6 || (font === 1 && lineH[0] !== 26) || cards.some((c) => c.nameH > 30)) fail(`${tag}: a name or an edits line is not one line ${JSON.stringify(cards)}`)
      const every = cards.find((c) => c.id === 'project-card-all').label
      for (const word of lang === 'he' ? ['6 טשטושים', '16 כתוביות', '3 חיתוכים', 'שינוי קול', 'רקע'] : ['6 blurs', '16 subtitles', '3 cuts']) if (!every.includes(word)) fail(`${tag}: "${word}" is not read: ${every}`)
      // Icons alone (no numbers, no words) with the words as the tooltip; the warning keeps its words; "+N" counts what is left out.
      const lines = await p.$$eval('.project-list > .project:not(.lead) .project-pills', (e) => e.map((x) => { const r = x.getBoundingClientRect(); const seen = [...x.children].filter((c) => !c.hidden).map((c) => { const q = c.getBoundingClientRect(); return { kind: c.dataset.kind || 'more', text: c.textContent.trim(), w: q.width, inside: q.left >= r.left - 0.5 && q.right <= r.right + 0.5 } }); return { id: x.closest('.project').id.replace('project-card-', ''), lineW: r.width, title: x.title, all: x.querySelectorAll(':scope > [data-kind]').length, seen } }))
      for (const l of lines) {
        if (l.seen.some((c) => !c.inside)) fail(`${tag}: ${l.id}: a chip is cut ${JSON.stringify(l.seen)}`)
        if (l.seen.some((c) => !['more', 'none', 'unfinished'].includes(c.kind) && (c.text || Math.abs(c.w - 26) > 0.6))) fail(`${tag}: ${l.id}: not an icon alone ${JSON.stringify(l.seen)}`)
        const kept = l.seen.filter((c) => c.kind !== 'more').length, more = l.seen.find((c) => c.kind === 'more')
        // (Only the warning may stand without its "+N": where its words leave no room for one.)
        if (more ? more.text !== '+' + (l.all - kept) : kept !== l.all && !(kept === 1 && l.seen[0].kind === 'unfinished' && l.seen[0].w + 4 + 26 > l.lineW)) fail(`${tag}: ${l.id}: "+N" is wrong ${JSON.stringify(l)}`)
      }
      const by = Object.fromEntries(lines.map((l) => [l.id, l]))
      if (view === 'list') {
        if (by.warn.seen[0].kind !== 'unfinished' || !by.warn.seen[0].text) fail(`${tag}: the warning is not first, in words`)
        // All seven kinds fit a row from 360 px up.
        if (w >= 360 && (by.all.seen.length !== 7 || by.all.seen.some((c) => c.kind === 'more'))) fail(`${tag}: every kind does not fit: ${JSON.stringify(by.all.seen)}`)
        if (by.none.seen.length !== 1 || by.none.seen[0].kind !== 'none') fail(`${tag}: "no edits yet" is not in the line`)
      } else if (!(await p.$('#project-card-warn .ppill.st[data-kind=unfinished]'))) fail(`${tag}: the warning is not on the picture`)
      if (!by.all.title.includes(lang === 'he' ? '16 כתוביות' : '16 subtitles')) fail(`${tag}: no tooltip with the words`)
      if (await sideways(p) > 0) fail(`${tag}: the page scrolls sideways`)
      if (font === 1) await whole(p, `8_even_${tag}`)
      await p.context().close()
      console.log(`ok   even ${tag}`)
    }

    // ---- the unfinished warning is never cut, loose and in a folder, at every width and text size; the cards keep one height
    for (const [w, h] of [[320, 640], [360, 640], [412, 915]]) for (const lang of ['he', 'en']) for (const view of ['grid', 'list']) {
      const p = await page(w, h, lang)
      await open(p, 'warned')
      if (view === 'list') { await p.click('.view-list'); await p.waitForSelector('.project-list.as-list') }
      await p.click('.show-more')
      await p.click('.folder-name')
      await p.waitForSelector('.folder-fold.open')
      for (const font of [1, 1.3, 1.5, 2]) {
        const tag = `${lang}_${w}_${view}_${font}`
        // The text grows as with a large system font: its size and its line.
        await p.evaluate((f) => {
          let s = document.getElementById('grow')
          if (!s) { s = document.createElement('style'); s.id = 'grow'; document.head.append(s) }
          s.textContent = `.project-list .project-name { font-size: ${16 * f}px !important; line-height: ${22 * f}px !important; } .project-list .project-when, .project-list .project .ppill { font-size: ${13 * f}px !important; line-height: ${18 * f}px !important; } .project-list .edit-none { font-size: ${13 * f}px !important; }`
          dispatchEvent(new Event('resize'))
        }, font)
        await p.waitForTimeout(350)
        const got = await p.evaluate((view) => {
          const sel = view === 'list' ? '.project-pills .ppill[data-kind=unfinished]' : '.ppill.st[data-kind=unfinished]'
          return [...document.querySelectorAll('.project-list ' + sel)].map((chip) => {
            const words = chip.querySelector('.edit-words, .st-words')
            const box = chip.closest(view === 'list' ? '.project-pills' : '.pthumb').getBoundingClientRect()
            const c = chip.getBoundingClientRect()
            const text = words.firstChild
            const bad = []
            for (const e of [chip, words]) if (e.scrollWidth > e.clientWidth + 1 && e.clientWidth || e.scrollHeight > e.clientHeight + 1 && e.clientHeight) bad.push(`overflows ${e.className} ${e.scrollWidth}x${e.scrollHeight} in ${e.clientWidth}x${e.clientHeight}`)
            if (c.left < box.left - 0.6 || c.right > box.right + 0.6 || c.top < box.top - 0.6 || c.bottom > box.bottom + 0.6) bad.push('outside its box ' + JSON.stringify([c, box]))
            let at = 0
            for (const word of text.textContent.split(' ')) {
              const r = document.createRange(); r.setStart(text, at); r.setEnd(text, at + word.length); at += word.length + 1
              const rects = [...r.getClientRects()]
              if (new Set(rects.map((q) => Math.round(q.top))).size !== 1) bad.push('a word is broken: ' + word)
              if (rects.some((q) => q.left < c.left - 0.6 || q.right > c.right + 0.6 || q.top < c.top - 2 || q.bottom > c.bottom + 2)) bad.push('text outside the chip: ' + word)
            }
            return { text: text.textContent, bad }
          })
        }, view)
        if (got.length !== 2) fail(`${tag}: ${got.length} warnings, expected one loose and one in the folder`)
        for (const g of got) if (g.bad.length) fail(`${tag}: "${g.text}": ${g.bad.join('; ')}`)
        const short = lang === 'he' ? 'הפנים לא טושטשו' : 'Faces not blurred'
        if (view === 'list' && got.some((g) => g.text !== short)) fail(`${tag}: "${got[0].text}" in a row`)
        const hs = await p.$$eval('.project-list > .project:not(.lead):not(.batch-folder), .folder-items > .project', (e) => e.map((x) => [x.id.replace('project-card-', ''), Math.round((x.getBoundingClientRect().height - parseFloat(getComputedStyle(x).borderTopWidth)) * 10) / 10]))
        if (hs.length !== 8) fail(`${tag}: ${hs.length} cards`)
        for (const group of view === 'list' ? [hs] : [hs.slice(0, 6), hs.slice(6)]) if (Math.max(...group.map((x) => x[1])) - Math.min(...group.map((x) => x[1])) > 0.7) fail(`${tag}: heights ${JSON.stringify(hs)}`)
        if (await sideways(p) > 0) fail(`${tag}: the page scrolls sideways`)
        if ((font === 1 && w === 360) || (font >= 1.5 && w === 320)) await whole(p, `9_warned_${tag}`)
      }
      // The line is not read a second time: the card's name already says it all.
      if (await p.$('.project-list .project-pills:not([aria-hidden=true])')) fail('an edits line is read twice')
      await p.context().close()
      console.log(`ok   warning ${lang} ${w} ${view}`)
    }

    // ---- two batches of one day are told apart by their names, on one line
    for (const [w, lang] of [[320, 'he'], [320, 'en'], [360, 'he'], [360, 'en']]) {
      const p = await page(w, 640, lang)
      await open(p, 'days')
      const names = await p.$$eval('.folder-name', (e) => e.map((x) => ({ text: x.textContent, h: x.getBoundingClientRect().height, cut: x.scrollWidth - x.clientWidth })))
      if (names.length !== 2 || names[0].text === names[1].text || names.some((n) => n.cut > 0 || n.h > 30)) fail(`${lang} ${w}: folder names ${JSON.stringify(names)}`)
      const meta = await p.$$eval('.folder-meta', (e) => e.map((x) => x.getBoundingClientRect().height))
      if (w >= 360 && meta.some((m) => m > 24)) fail(`${lang} ${w}: the folder's second line wraps ${meta}`)
      await whole(p, `10_days_${lang}_${w}`)
      await p.context().close()
    }

    // ---- what "Show more" announced goes when a project is deleted
    {
      const p = await page(360, 640, 'en')
      await open(p, 'many')
      await p.click('.show-more')
      await p.waitForFunction(() => document.querySelector('.show-more-row [role=status]').textContent)
      await p.click('.project-delete')
      await p.click('.delete-yes')
      await p.waitForFunction(() => !document.querySelector('.show-more-row [role=status]').textContent)
      await p.context().close()
    }

    // ---- reduced motion: the folder opens at once
    {
      const p = await page(360, 640, 'he', { reducedMotion: 'reduce' })
      await open(p, 'batch')
      if ((await p.$eval('.folder-fold', (e) => getComputedStyle(e).transitionDuration)).split(',').some((x) => parseFloat(x) > 0.01)) fail('the folder moves with reduced motion')
      await p.click('.folder-name')
      await p.waitForSelector('.folder-fold.open .folder-items')
      await p.context().close()
    }
    if (errors.length) fail('page errors: ' + errors.join(' | '))
    console.log('PASS')
  } finally {
    await b.close()
  }
})().catch((e) => { console.error('FAIL', e.message); process.exit(1) })
