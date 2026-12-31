// The editor-first flow, for the tests: a picked video opens the editor at once (no setup screen, no face detection); face blur is turned on
// from the editor (the Faces panel's detection) and runs in the background. While blur is off there is no line under the video.

/** The status strip's state: detecting | ok | check | blocked; null where no line shows (always so while blur is off). */
const state = (p) => p.evaluate(() => document.querySelector('.status-strip:not(.task)')?.dataset.state ?? null)

/** The face blur's state as the editor holds it, shown or not: off | detecting | ok | check | blocked. */
const blurState = (p) => p.evaluate(() => document.querySelector('main.editor')?.dataset.blur ?? null)

/** Blur is off and nothing is said of it: the state is "off" and no status line (nor a warning) is under the video. Returns what is wrong, else null. */
async function offAndSilent(p) {
  const st = await blurState(p), line = await state(p)
  if (st !== 'off') return 'blur is not off: ' + st
  if (line !== null) return 'a status line shows while blur is off: ' + line + ' "' + (await p.textContent('.status-strip:not(.task)')) + '"'
  return null
}

/**
 * Turns blur on as a person does: the Faces group, "Find faces", then the group that was open before (a phone's closed panel closes again).
 * Returns once the detection was asked for; it does not wait for it.
 */
async function turnOn(p) {
  const was = await p.evaluate(() => document.querySelector('.tabs [role=tab][aria-selected=true]')?.dataset.g ?? null)
  if (was !== 'faces') await p.click('.tabs [data-g=faces]')
  await p.click('.detect-faces')
  if (was === null) await p.click('.tabs [data-g=faces]')
  else if (was !== 'faces') await p.click(`.tabs [data-g=${was}]`)
}

/** Picks [file] on the home screen and waits for the editor (nothing is detected). */
async function openEditor(p, file) {
  await p.setInputFiles('.hero input[type=file]', file)
  await p.waitForSelector('.editor .tabs', { timeout: 60000 })
}

/**
 * The home screen has one way in (the "pick a video" button): picks [file] there, waits for the editor and opens the group [tab]
 * ('subs', 'sound', 'picture', 'edit', 'faces'; the editor itself opens on Faces). A phone's panel is closed at first: a tap on the open group would close it, so it is left alone.
 */
async function pickIn(p, file, tab) {
  const chooser = p.waitForEvent('filechooser')
  await p.click('.hero .pick')
  await (await chooser).setFiles(file)
  await p.waitForSelector('.editor .tabs', { timeout: 60000 })
  if (tab) await openTab(p, tab)
}

/** Opens the group [tab] of the editor (nothing if it is open already). */
async function openTab(p, tab) {
  await p.waitForSelector('.editor .tabs', { timeout: 60000 })
  const g = `.tabs [data-g=${tab}]`
  if ((await p.getAttribute(g, 'aria-selected')) !== 'true') await p.click(g)
}

/** Opens one of a group's tools where the group has tabs (nothing where its tools stand side by side, or there is only one). */
async function openTool(p, id) {
  const t = `.panel-head [data-sub=${id}]`
  if (await p.isVisible(t)) await p.click(t)
}

/**
 * The phone's top bar keeps its quiet actions (guides `.safe-toggle`, the original / blurred view `.blur-view`, `.template-btn`,
 * `.settings-open`) in the ⋮ menu (`.top-more`): opens it when [sel] is one of those and the menu is closed, then returns [sel]. Where the bar
 * has no menu (a desktop editor) it is just [sel].
 */
async function inMenu(p, sel) {
  if (!(await p.$('.top-more'))) return sel
  if (!(await p.$('.top-menu'))) await p.click('.top-more')
  await p.waitForSelector(`.top-menu ${sel}`)
  return `.top-menu ${sel}`
}

/** Taps (clicks) one of the menu's actions on a phone, or the button itself where there is no menu. */
async function tapMenu(p, sel) {
  await p.click(await inMenu(p, sel))
}

/** An attribute of one of the menu's actions, read with the menu opened for it and closed again (where there is no menu: read in place). */
async function menuAttr(p, sel, attr) {
  if (!(await p.$('.top-more'))) return p.getAttribute(sel, attr)
  const was = !!(await p.$('.top-menu'))
  const s = await inMenu(p, sel)
  const v = await p.getAttribute(s, attr)
  if (!was) { await p.keyboard.press('Escape'); await p.waitForSelector('.top-menu', { state: 'detached' }) }
  return v
}

/** The Faces group's panel open (a phone's panel is closed at first; a tap on the open one would close it). */
async function openFaces(p) {
  const sel = await p.getAttribute('.tabs [data-g=faces]', 'aria-selected')
  if (sel !== 'true') await p.click('.tabs [data-g=faces]')
  await p.waitForSelector('.detect-faces, .faces, .rerun-open, .rerun-stop', { timeout: 30000 })
}

/** Chooses the detection in the Faces panel ({ mode, sensitivity }) without starting it. */
async function chooseDetect(p, o = {}) {
  await openFaces(p)
  if (!(await p.$('.detect-opts[open]'))) await p.click('.detect-opts > summary')
  if (o.mode) await p.click(`.detect-mode .mode-${o.mode}`)
  if (o.sensitivity !== undefined) {
    await p.evaluate((v) => { const r = document.querySelector('input.sensitivity'); r.value = String(v); r.dispatchEvent(new Event('input', { bubbles: true })) }, o.sensitivity)
  }
}

/** Waits until a started detection has ended (its faces are in, or it failed or found none). */
async function waitDetected(p, timeout = 900000) {
  // (The editor's own state, not the line: the line may be hidden, and a missing one must not pass for a finished detection.)
  await p.waitForFunction(() => { const s = document.querySelector('main.editor')?.dataset.blur; return !!s && s !== 'off' }, null, { timeout: 60000 })
  await p.waitForFunction(() => document.querySelector('main.editor')?.dataset.blur !== 'detecting', null, { timeout })
}

/**
 * Turns blur on from the Faces panel with the detection chosen ({ mode: 'fast' | 'normal' | 'extended' | 'selfie', sensitivity }) and, unless
 * [wait] is false, waits until the detection has ended.
 */
async function runDetect(p, o = {}) {
  await openFaces(p)
  if (o.mode || o.sensitivity !== undefined) await chooseDetect(p, o)
  await p.click('.detect-faces')
  if (o.wait !== false) await waitDetected(p, o.timeout)
}

/** Picks [file], opens the editor and turns blur on (the old "Blur faces" button's path). */
async function startBlur(p, file, o = {}) {
  await openEditor(p, file)
  await runDetect(p, o)
}

/** Opens the Template sheet, picks the template [id] ('look.clean', or a saved one's id; null: none) and applies it. */
async function applyTemplate(p, id) {
  await tapMenu(p, '.template-btn')
  await p.waitForSelector('.template-sheet')
  await p.click(`.tpl-opt[data-tpl="${id ?? 'none'}"]`)
  await p.click('.tpl-apply')
}

/** Closes the open sheet with Escape (the key handler is attached a moment after the sheet shows: press until it is gone). */
async function closeSheet(p) {
  for (let i = 0; i < 20 && (await p.$('.sheet-back')); i++) { await p.keyboard.press('Escape'); await p.waitForTimeout(250) }
}

/**
 * The detection caveat cards (reduced, fast, selfie) are read whole, never cut: at 360x640 and 390x844 every `.dn-card .dn-body`'s text lies inside its own box
 * and inside every clipping ancestor (so no ellipsis, no line clamp, no fixed height hides a word), and the card is on the screen.
 * Returns a message when something is cut, else null. [kind] is the card's class ('reduced', 'fast', 'selfie').
 */
async function cardCut(p, kind, sizes = [[360, 640], [390, 844]]) {
  const back = p.viewportSize()
  let bad = null
  for (const [w, h] of sizes) {
    await p.setViewportSize({ width: w, height: h })
    await p.waitForTimeout(400)
    const r = await p.evaluate((k) => {
      const card = document.querySelector(`.dn-card.detect-${k}`)
      if (!card) return 'no card'
      const body = card.querySelector('.dn-body')
      const rg = document.createRange(); rg.selectNodeContents(body)
      const t = rg.getBoundingClientRect(), b = body.getBoundingClientRect()
      const out = []
      if (body.scrollWidth > body.clientWidth + 1 || body.scrollHeight > body.clientHeight + 1) out.push(`scroll ${body.scrollWidth}x${body.scrollHeight} > ${body.clientWidth}x${body.clientHeight}`)
      if (t.bottom > b.bottom + 1 || t.right > b.right + 1 || t.left < b.left - 1) out.push('text outside its box')
      for (let e = body; e && e !== document.documentElement; e = e.parentElement) {
        const cs = getComputedStyle(e)
        if (cs.textOverflow === 'ellipsis' || cs.webkitLineClamp !== 'none') out.push('clamped: ' + e.className)
        if (/hidden|clip|auto|scroll/.test(cs.overflow + cs.overflowY)) { const q = e.getBoundingClientRect(); if (t.bottom > q.bottom + 1 || t.top < q.top - 1) out.push('clipped by ' + e.className) }
      }
      if (t.bottom > innerHeight + 1) out.push('below the screen')
      return out.join('; ') || null
    }, kind)
    if (r) { bad = `${w}x${h}: ${r}`; break }
  }
  if (back) await p.setViewportSize(back)
  return bad
}

/**
 * On a short phone screen (360x560) the caveat card is one short line: `.dn-short` is shown (computed display, not text), the long words are not; a tap opens
 * the whole sentence, and the opened card is not cut. Returns a message when something is wrong, else null.
 */
async function shortCard(p, kind) {
  const back = p.viewportSize()
  await p.setViewportSize({ width: 360, height: 560 })
  await p.waitForTimeout(400)
  const d = (open) => p.evaluate(({ k }) => {
    const c = document.querySelector(`.dn-card.detect-${k}`)
    if (!c) return null
    const disp = (s) => getComputedStyle(c.querySelector(s)).display
    return { short: disp('.dn-short'), title: disp('.dn-title'), text: disp('.dn-text'), open: c.classList.contains('dn-open') }
  }, { k: kind })
  let msg = null
  const a = await d()
  if (!a) msg = 'no card at 360x560'
  else if (a.short === 'none' || a.title !== 'none' || a.text !== 'none' || a.open) msg = 'the short line is not what shows at 360x560: ' + JSON.stringify(a)
  if (!msg) {
    await p.click(`.dn-card.detect-${kind} .dn-body`)
    await p.waitForTimeout(300)
    const o = await d()
    if (!o || !o.open || o.short !== 'none' || o.text === 'none' || o.title === 'none') msg = 'a tap did not open the whole sentence: ' + JSON.stringify(o)
    else msg = await cardCut(p, kind, [[360, 560]]).then((r) => (r ? 'the opened card is cut: ' + r : null))
  }
  if (back) await p.setViewportSize(back)
  return msg
}

/**
 * The subtitles list's texts, in order: a line's text box when it is open, else its row's text. (The list shows compact rows; only the open
 * line has a text box.) An empty line reads '' (its row shows an ellipsis).
 */
const cueTexts = (p) => p.evaluate(() => [...document.querySelectorAll('.cue-list .clip')].map((c) => {
  const ta = c.querySelector('textarea.cue-text:not(.cue-tr)')
  if (ta) return ta.value
  const t = c.querySelector('.line-text')?.textContent ?? ''
  return t === '…' ? '' : t
}))

/** The bleep settings are a fold at the top of the subtitles list (the list is the only place with the lines): opens it (the list tool first, on a phone). */
async function openBleep(p) {
  if (await p.$('.panel-head [data-sub=list]')) await p.click('.panel-head [data-sub=list]')
  await p.waitForSelector('.cue-list .bleep-set')
  if (!(await p.$('.bleep-set[open]'))) await p.click('.bleep-set > summary')
  await p.waitForSelector('.bleep-set[open] .mask-subs')
}

module.exports = { blurState, offAndSilent, turnOn, openBleep, cueTexts, pickIn, openTab, inMenu, tapMenu, menuAttr, shortCard, cardCut, closeSheet, applyTemplate, state, openEditor, openFaces, chooseDetect, waitDetected, runDetect, startBlur, openTool }
