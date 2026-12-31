// Settings > Models, as the app's: the speech models in this browser (Cache Storage "transformers-cache", where Transformers.js
// keeps the Hugging Face files) among the packs the web can use: each pack's row with its state (On device when its files are all
// there, else Not downloaded; a pack with only some files stored shows what is stored and can still be deleted), size and
// Delete after a question, "Delete all", Escape closing only the Models sheet. The cache is seeded with fake files of known
// sizes under the real names and URLs; a file that is not a model's (the site's own) is never listed and never deleted.
// No model is downloaded (downloads and offline are tests/modeldl.cjs and offline.cjs).
// Run: node tests/modelstore.cjs <url> <out dir>
const { chromium } = require('playwright')
const fs = require('fs')
const [, , url, out] = process.argv

const CACHE = 'transformers-cache'
const BASE = 'https://huggingface.co/onnx-community/whisper-base_timestamped/resolve/main/'
const IVRIT = 'https://huggingface.co/instush/ivrit-whisper-large-v3-turbo-timestamped-onnx/resolve/c71eadaca74c0923a06632bdaeb7413ff9cff4cf/'
const OTHER = 'https://example.org/ort-wasm.wasm' // not a model: never listed, never deleted
const FILES = [
  [BASE + 'onnx/encoder_model_q4.onnx', 5_400_000, false], // (not the files a job on this page reads: some of a model only)
  [BASE + 'onnx/decoder_model_merged_q4.onnx', 2_000_000, true], // stored with its length: read from the header
  [BASE + 'config.json', 1_000, false],
  [IVRIT + 'onnx/encoder_model_q4.onnx', 150_000_000, true],
  [IVRIT + 'onnx/decoder_model_merged_q4.onnx', 1_000_000, true], // the Hebrew model's two files: its pack is whole
  [OTHER, 777, false],
]
const IVRIT_REPO = 'instush/ivrit-whisper-large-v3-turbo-timestamped-onnx'
const BASE_REPO = 'onnx-community/whisper-base_timestamped'
const R = (repo) => `.model-item[data-repo="${repo}"]`

async function seed(p) {
  await p.evaluate(async ({ CACHE, FILES }) => {
    await caches.delete(CACHE)
    const c = await caches.open(CACHE)
    for (const [u, n, withLength] of FILES) {
      await c.put(u, new Response(new Uint8Array(n), withLength ? { headers: { 'content-length': String(n) } } : {}))
    }
  }, { CACHE, FILES })
}
const keys = (p) => p.evaluate(async (CACHE) => (await caches.has(CACHE)) ? (await (await caches.open(CACHE)).keys()).map((r) => r.url) : [], CACHE)

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const b = await chromium.launch()
  const logs = []
  const sizes = [['phone', { width: 393, height: 851 }, { deviceScaleFactor: 2, isMobile: true, hasTouch: true }], ['desktop', { width: 1000, height: 800 }, {}]]
  try {
    for (const [name, viewport, extra] of sizes) {
      const ctx = await b.newContext({ viewport, locale: 'he-IL', ...extra })
      const p = await ctx.newPage()
      p.on('console', (m) => logs.push(`[${m.type()}] ${m.text()}`))
      p.on('pageerror', (e) => logs.push(`[pageerror] ${e.message}`))
      // The Hub is never reached: the list reads what is stored.
      let hub = 0
      await ctx.route(/huggingface\.co|\.hf\.co/, (r) => { hub++; r.abort() })
      await p.goto(url)
      await seed(p)
      const open = async () => { await p.click('.models-row'); await p.waitForSelector('.models-sheet') }
      const rows = () => p.$$eval('.model-item', (els) => els.map((e) => ({ repo: e.dataset.repo, name: e.querySelector('.model-name').textContent, size: e.querySelector('.model-size').textContent, state: e.querySelector('.model-state')?.textContent ?? '', dl: !!e.querySelector('.model-download'), del: !!e.querySelector('.model-delete') })))

      await p.click('.settings-btn')
      await p.waitForSelector('.settings-sheet')
      await open()
      await p.waitForSelector(`${R(IVRIT_REPO)}[data-state=ready]`)
      let r = await rows()
      console.log(name, 'he', JSON.stringify(r))
      if (r.length !== 4) throw new Error(`${name}: ${r.length} rows, wanted the 4 packs (the site's own file must not show)`)
      const ivrit = r.find((x) => x.repo === IVRIT_REPO)
      if (ivrit.size !== '151 MB' || !ivrit.name.startsWith('ivrit.ai large-v3-turbo') || ivrit.state !== 'במכשיר' || !ivrit.del) throw new Error(`${name}: the Hebrew model's row: ${JSON.stringify(ivrit)}`)
      const base = r.find((x) => x.repo === BASE_REPO)
      if (base.size !== '7.4 MB' || base.name !== 'Whisper base' || base.state !== '' || !base.dl || !base.del) throw new Error(`${name}: the multilingual model's row (some files only): ${JSON.stringify(base)}`)
      if (r.filter((x) => x.state === '' && x.dl && !x.del).length !== 2) throw new Error(`${name}: the other two packs are not "not downloaded": ${JSON.stringify(r)}`)
      const total = await p.textContent('.models-total')
      if (!total.includes('158 MB')) throw new Error(`${name}: total: ${total}`)
      console.log(name, 'total:', total, '· storage line:', await p.textContent('.models-site').catch(() => '(none)'))
      if (hub) throw new Error('the Hub was asked for something just to list the models')
      await p.waitForTimeout(500)
      await p.screenshot({ path: `${out}/${name}_he_list.png` })

      // Delete one: asked first (Cancel changes nothing), then the files are gone from Cache Storage; the others stay.
      await p.click(`${R(BASE_REPO)} .model-delete`)
      await p.waitForSelector('.model-confirm')
      await p.waitForTimeout(500)
      await p.screenshot({ path: `${out}/${name}_he_confirm.png` })
      await p.click('.model-confirm .model-confirm-no')
      if ((await keys(p)).length !== FILES.length) throw new Error(`${name}: Cancel deleted something`)
      // In use (a job in any tab holds a shared Web Lock on the model): Delete is refused, nothing is removed.
      if (await p.evaluate(() => 'locks' in navigator)) {
        await p.evaluate(() => new Promise((ok) => { navigator.locks.request('onit-model:onnx-community/whisper-base_timestamped', { mode: 'shared' }, () => new Promise((r) => { window.__release = r })); setTimeout(ok, 200) }))
        await p.click(`${R(BASE_REPO)} .model-delete`)
        await p.click('.model-confirm-yes')
        await p.waitForFunction(() => document.querySelector('.models-note')?.textContent.includes('בשימוש עכשיו'))
        if ((await keys(p)).length !== FILES.length) throw new Error(`${name}: a model in use was deleted`)
        await p.evaluate(() => window.__release())
        await p.waitForTimeout(100)
      }
      await p.click(`${R(BASE_REPO)} .model-delete`)
      await p.click('.model-confirm-yes')
      await p.waitForFunction((sel) => !document.querySelector(sel + ' .model-delete'), R(BASE_REPO))
      let left = await keys(p)
      console.log(name, 'after deleting one:', JSON.stringify(left))
      if (left.some((u) => u.startsWith(BASE))) throw new Error(`${name}: the model's files are still in Cache Storage`)
      if (!left.some((u) => u.startsWith(IVRIT)) || !left.includes(OTHER)) throw new Error(`${name}: deleted too much: ${JSON.stringify(left)}`)
      if (!(await p.textContent('.models-note')).includes('Whisper base')) throw new Error(`${name}: no "deleted" message`)
      if ((await rows()).length !== 4) throw new Error(`${name}: a pack's row went with its files`)

      // Escape closes the Models sheet alone; the settings stay; a second Escape closes them.
      await p.keyboard.press('Escape')
      await p.waitForSelector('.models-sheet', { state: 'detached' })
      if (!(await p.$('.settings-sheet'))) throw new Error(`${name}: Escape closed the settings with the models`)
      await open()
      await p.waitForSelector('.model-item')
      await p.keyboard.press('Escape')
      await p.waitForSelector('.models-sheet', { state: 'detached' })
      await p.keyboard.press('Escape')
      await p.waitForSelector('.settings-sheet', { state: 'detached' })

      // Delete all (after a question) leaves every pack "not downloaded"; the site's own file is still there.
      await p.click('.settings-btn')
      await open()
      await p.waitForSelector('.model-item')
      await p.click('.models-delete-all')
      await p.waitForSelector('.model-confirm-all')
      await p.waitForTimeout(500)
      await p.screenshot({ path: `${out}/${name}_he_confirm_all.png` })
      await p.click('.model-confirm-all .model-confirm-yes')
      await p.waitForFunction(() => !document.querySelector('.model-delete') && !document.querySelector('.models-delete-all'))
      left = await keys(p)
      if (left.length !== 1 || left[0] !== OTHER) throw new Error(`${name}: after Delete all: ${JSON.stringify(left)}`)
      r = await rows()
      if (r.length !== 4 || r.some((x) => x.state !== '' || !x.dl)) throw new Error(`${name}: after Delete all: ${JSON.stringify(r)}`)
      await p.waitForTimeout(500)
      await p.screenshot({ path: `${out}/${name}_he_empty.png` })

      // English: the same list.
      await p.keyboard.press('Escape')
      await p.click('.lang-seg button >> text=English')
      await seed(p)
      await open()
      await p.waitForSelector(`${R(IVRIT_REPO)}[data-state=ready]`)
      r = await rows()
      if (r.find((x) => x.repo === IVRIT_REPO).state !== 'On device' || r.find((x) => x.repo === BASE_REPO).size !== '7.4 MB' || r.find((x) => x.repo === BASE_REPO).state !== '') throw new Error(`${name}: English rows: ${JSON.stringify(r)}`)
      if ((await p.textContent('.models-sheet .sheet-title')) !== 'Models') throw new Error(`${name}: English title`)
      await p.waitForTimeout(500)
      await p.screenshot({ path: `${out}/${name}_en_list.png` })
      await p.click(`${R(IVRIT_REPO)} .model-delete`)
      await p.waitForSelector('.model-confirm')
      if (!(await p.textContent('.model-confirm')).includes('ivrit.ai large-v3-turbo')) throw new Error(`${name}: English confirm`)
      await p.waitForTimeout(500)
      await p.screenshot({ path: `${out}/${name}_en_confirm.png` })
      await p.click('.model-confirm .model-confirm-no')
      await p.click('.models-delete-all')
      await p.click('.model-confirm-all .model-confirm-yes')
      await p.waitForFunction(() => !document.querySelector('.model-delete'))
      await p.waitForTimeout(500)
      await p.screenshot({ path: `${out}/${name}_en_empty.png` })
      // The page didn't scroll sideways.
      if (await p.evaluate(() => document.documentElement.scrollWidth > innerWidth)) throw new Error(`${name}: sideways scroll`)
      if (hub) throw new Error('the Hub was reached')
      await ctx.close()
    }
    const errors = logs.filter((l) => l.startsWith('[pageerror]'))
    if (errors.length) throw new Error(errors.join('\n'))
    console.log('modelstore: ok')
  } catch (e) {
    console.log(logs.join('\n'))
    console.error(e)
    process.exitCode = 1
  } finally {
    await b.close()
  }
})()
