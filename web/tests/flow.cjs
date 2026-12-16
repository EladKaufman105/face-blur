// The editor-first flow, for the tests: a picked video opens the editor at once (no setup screen, no face detection); face blur is turned on
// from the editor (the Faces panel's detection, or the status strip's "Turn on") and runs in the background.

/** The status strip's state: off | detecting | ok | check | blocked. */
const state = (p) => p.evaluate(() => document.querySelector('.status-strip')?.dataset.state ?? null)

/** Picks [file] on the home screen and waits for the editor (nothing is detected). */
async function openEditor(p, file) {
  await p.setInputFiles('.hero input[type=file]', file)
  await p.waitForSelector('.editor .tabs', { timeout: 60000 })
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
  await p.waitForFunction(() => document.querySelector('.status-strip')?.dataset.state !== 'off', null, { timeout: 60000 })
  await p.waitForFunction(() => document.querySelector('.status-strip')?.dataset.state !== 'detecting', null, { timeout })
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
  await p.click('.template-btn')
  await p.waitForSelector('.template-sheet')
  await p.click(`.tpl-opt[data-tpl="${id ?? 'none'}"]`)
  await p.click('.tpl-apply')
}

/** Closes the open sheet with Escape (the key handler is attached a moment after the sheet shows: press until it is gone). */
async function closeSheet(p) {
  for (let i = 0; i < 20 && (await p.$('.sheet-back')); i++) { await p.keyboard.press('Escape'); await p.waitForTimeout(250) }
}

module.exports = { closeSheet, applyTemplate, state, openEditor, openFaces, chooseDetect, waitDetected, runDetect, startBlur }
