// The reference for ReidRunTests: the WEB app's own face embedding (web/src/lib/reid-embed.ts, run unchanged in Chrome:
// its canvas drawing, YuNet and SFace on ONNX Runtime Web) on frames of the test clip headpose.mp4, decoded by ffmpeg.
// Writes ios/ONITTests/Fixtures/reid_headpose.json.
//
// Needs: `npm ci` in web/, python3 with onnx, ffmpeg, Chrome or Chromium (CHROME=/path, default /usr/bin/google-chrome),
// and the branches' files (fetched from origin unless given):
//   node ios/scripts/make_fixtures_reid.mjs [headpose.mp4] [face_recognition_sface_2021dec.onnx]
import { execFileSync } from 'node:child_process'
import { createHash } from 'node:crypto'
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { createServer } from 'node:http'
import { createRequire } from 'node:module'
import { tmpdir } from 'node:os'
import { dirname, extname, join, resolve } from 'node:path'
import { fileURLToPath, pathToFileURL } from 'node:url'

const root = resolve(dirname(fileURLToPath(import.meta.url)), '../..')
const web = join(root, 'web')
const need = createRequire(join(web, 'package.json'))
const { build } = await import(pathToFileURL(join(dirname(need.resolve('vite/package.json')), 'dist/node/index.js')))
const { chromium } = need('playwright')

const git = (...a) => execFileSync('git', ['-C', root, ...a], { maxBuffer: 1 << 28 })
const tmp = mkdtempSync(join(tmpdir(), 'reid-'))
const fromOrigin = (ref, name) => { git('fetch', '-q', '--depth', '1', 'origin', ref); const p = join(tmp, name); writeFileSync(p, git('show', `FETCH_HEAD:${name}`)); return p }
const sha = (p) => createHash('sha256').update(readFileSync(p)).digest('hex')

const registry = JSON.parse(readFileSync(join(root, 'app/src/main/assets/model-registry.json'), 'utf8'))
const pin = registry.packs.find((p) => p.id === 'identity').files[0]
const clip = process.argv[2] ?? fromOrigin('test-media', 'headpose.mp4')
const sface = process.argv[3] ?? fromOrigin(/\/([0-9a-f]{40})\//.exec(pin.url)[1], pin.name)
if (sha(sface) !== pin.sha256) throw new Error('SFace does not match the registry')
const yunet = join(tmp, 'yunet_full.onnx')
execFileSync('python3', [join(web, 'scripts/yunet_dynamic.py'), join(root, 'models/face_detection_yunet_2023mar.onnx'), yunet])

const [W, H] = execFileSync('ffprobe', ['-v', 'error', '-select_streams', 'v', '-show_entries', 'stream=width,height', '-of', 'csv=p=0', clip]).toString().trim().split(',').map(Number)
if (W > 1280 || H > 1280) throw new Error('the reference assumes a clip the grouping does not shrink')
const times = execFileSync('ffprobe', ['-v', 'error', '-select_streams', 'v', '-show_entries', 'frame=pts_time', '-of', 'csv=p=0', clip]).toString().trim().split('\n').map((l) => parseFloat(l))
const raw = execFileSync('ffmpeg', ['-v', 'error', '-i', clip, '-fps_mode', 'passthrough', '-pix_fmt', 'rgba', '-f', 'rawvideo', '-'], { maxBuffer: 1 << 29 })
const frames = raw.length / (W * H * 4)
if (frames !== times.length) throw new Error(`decoded ${frames} frames, ${times.length} times`)

// The page: the web app's own modules, bundled as they are.
const entry = join(tmp, 'entry.js')
writeFileSync(entry, `
import { FaceEmbedder, decodeYunetKps } from ${JSON.stringify(join(web, 'src/lib/reid-embed.ts'))}
import { loadOrt, ort } from ${JSON.stringify(join(web, 'src/lib/ort-api.ts'))}
const bytes = async (u) => new Uint8Array(await (await fetch(u)).arrayBuffer())
window.run = async (W, H, n) => {
  const sface = await bytes('/sface.onnx'), yunet = await bytes('/yunet_full.onnx')
  const e = await FaceEmbedder.create(sface, yunet, false)
  await loadOrt()
  const det = await ort.InferenceSession.create(yunet, { executionProviders: ['wasm'] })
  const out = []
  for (let f = 0; f < n; f++) {
    const rgba = await bytes('/frame/' + f)
    const frame = new OffscreenCanvas(W, H)
    frame.getContext('2d').putImageData(new ImageData(new Uint8ClampedArray(rgba.buffer), W, H), 0, 0)
    // The face's box: the web's YuNet on the whole frame (its sides padded to multiples of 32).
    const pw = Math.ceil(W / 32) * 32, ph = Math.ceil(H / 32) * 32, m = pw * ph, data = new Float32Array(3 * m)
    for (let y = 0; y < H; y++) for (let x = 0; x < W; x++) { const i = y * pw + x, j = (y * W + x) * 4; data[i] = rgba[j + 2]; data[m + i] = rgba[j + 1]; data[2 * m + i] = rgba[j] }
    const r = await det.run({ input: new ort.Tensor('float32', data, [1, 3, ph, pw]) })
    const get = (k) => [8, 16, 32].map((s) => r[k + '_' + s].data)
    const faces = decodeYunetKps({ cls: get('cls'), obj: get('obj'), bbox: get('bbox'), kps: get('kps') }, W, H, 0.6, pw, ph)
    if (!faces.length) continue
    // The clip has two people side by side: person 0 is the one on the left, 1 on the right.
    for (const { det: d } of faces) {
      const box = [d.cx, d.cy, d.w, d.h]
      const marks = await e.landmarks(frame, box)
      const emb = await e.embed(frame, box)
      out.push({ frame: f, person: d.cx < 0.5 ? 0 : 1, box, kps: marks?.kps ?? null, score: marks?.score ?? 0, widthPx: marks?.widthPx ?? 0, embedding: emb ? Array.from(emb) : null })
    }
  }
  return out
}
`)
const dist = join(tmp, 'dist')
await build({ configFile: false, root: web, logLevel: 'warn', base: '/', publicDir: false,
  build: { outDir: dist, target: 'es2022', modulePreload: false, rollupOptions: { input: entry, output: { entryFileNames: 'entry.js' } } } })

const server = createServer((req, res) => {
  const path = req.url.split('?')[0]
  // (Cross-origin isolation isn't needed: one WebAssembly thread.)
  const send = (body, type) => { res.writeHead(200, { 'content-type': type }); res.end(body) }
  if (path === '/') return send('<!doctype html><script type="module" src="/entry.js"></script>', 'text/html')
  if (path === '/sface.onnx') return send(readFileSync(sface), 'application/octet-stream')
  if (path === '/yunet_full.onnx') return send(readFileSync(yunet), 'application/octet-stream')
  if (path.startsWith('/frame/')) { const f = +path.slice(7); return send(raw.subarray(f * W * H * 4, (f + 1) * W * H * 4), 'application/octet-stream') }
  try { send(readFileSync(join(dist, path)), { '.js': 'text/javascript', '.mjs': 'text/javascript', '.wasm': 'application/wasm' }[extname(path)] ?? 'application/octet-stream') } catch { res.writeHead(404); res.end() }
})
await new Promise((r) => server.listen(0, '127.0.0.1', r))
const browser = await chromium.launch({ executablePath: process.env.CHROME ?? '/usr/bin/google-chrome', args: ['--disable-background-networking'] })
let all, chrome
try {
  const page = await browser.newPage()
  page.on('pageerror', (e) => console.error(e))
  await page.goto(`http://127.0.0.1:${server.address().port}/`)
  await page.waitForFunction(() => typeof window.run === 'function')
  all = await page.evaluate(([w, h, n]) => window.run(w, h, n), [W, H, frames])
  chrome = browser.version()
} finally {
  await browser.close()
  server.close()
}

const cos = (a, b) => a.reduce((s, v, i) => s + v * b[i], 0)
const summary = (v) => ({ pairs: v.length, mean: +(v.reduce((s, x) => s + x, 0) / v.length).toFixed(4), min: +Math.min(...v).toFixed(4), max: +Math.max(...v).toFixed(4) })
const within = (list) => summary(list.flatMap((a, i) => list.slice(i + 1).map((b) => cos(a.embedding, b.embedding))))
// As the grouping's plan takes them from the first 6 s (what the test analyses): 6, spread evenly.
const six = (list) => list.length <= 6 ? list : Array.from({ length: 6 }, (_, i) => list[Math.round((i * (list.length - 1)) / 5)])
for (const f of new Set(all.map((r) => r.frame))) {
  const who = all.filter((r) => r.frame === f).map((r) => r.person)
  if (new Set(who).size !== who.length) throw new Error(`two faces on one side in frame ${f}`)
}
const usable = [0, 1].map((p) => all.filter((r) => r.person === p && r.embedding))
// The web pipeline's own numbers: crops of one person among themselves, and one person's against the other's.
const clipStats = {
  people: usable.map((u) => ({ crops: u.length, allCrops: within(u), sixOfFirst6s: within(six(u.filter((r) => times[r.frame] < 6))) })),
  different: summary(usable[0].flatMap((a) => usable[1].map((b) => cos(a.embedding, b.embedding)))),
}
console.log(`frames ${frames}, faces ${all.length}, embedded ${usable[0].length} + ${usable[1].length}`)
console.log(JSON.stringify(clipStats))

const round = (v, d) => v === null ? null : v.map((x) => +x.toFixed(d))
const fixed = [0, 8, 16, 24, 32, 40, 48, 56, 64, 72, 80, 88]
const out = join(root, 'ios/ONITTests/Fixtures/reid_headpose.json')
writeFileSync(out, JSON.stringify({
  from: `ios/scripts/make_fixtures_reid.mjs: web/src/lib/reid-embed.ts in Chrome ${chrome}, frames decoded by ${execFileSync('ffmpeg', ['-version']).toString().split(' ').slice(0, 3).join(' ')}`,
  clip: 'headpose.mp4', clipSha256: sha(clip), sfaceSha256: pin.sha256, width: W, height: H,
  web: clipStats,
  frames: all.filter((r) => fixed.includes(r.frame)).map((r) => ({ frame: r.frame, person: r.person, time: +times[r.frame].toFixed(6), box: round(r.box, 6), kps: round(r.kps, 3), score: +r.score.toFixed(4), widthPx: +r.widthPx.toFixed(2), embedding: round(r.embedding, 6) })),
}) + '\n')
rmSync(tmp, { recursive: true, force: true })
console.log('wrote', out)
