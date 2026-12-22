// The soft cover (a frame whose faces are not found yet, BlurRenderer.obscure), over test pictures on a real WebGL2: at every size, landscape and portrait, the blur is
// at least 5.5% of the frame's long side on both axes, fine detail is gone, large areas keep their colour the right way up, and where the soft cover fails (a shader
// that does not compile, a frame that can't be uploaded) the canvas is a plain dark fill, never the frame.
// Run: node tests/softcover.cjs
const { chromium } = require('playwright')
const fs = require('fs')
const path = require('path')
const ts = require('typescript')
const code = ts.transpileModule(fs.readFileSync(path.join(__dirname, '../src/lib/renderer.ts'), 'utf8'), { compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022 } }).outputText

/** In the page: everything below. Returns the failures. */
const RUN = (code) => {
  const mod = { exports: {} }
  new Function('module', 'exports', 'require', code)(mod, mod.exports, () => ({}))
  const { BlurRenderer } = mod.exports
  const bad = []
  const check = (ok, what) => { if (!ok && bad.length < 30) bad.push(what) }
  const picture = (w, h, at) => {
    const c = document.createElement('canvas'); c.width = w; c.height = h
    const x = c.getContext('2d')
    const d = x.createImageData(w, h)
    for (let j = 0; j < h; j++) for (let i = 0; i < w; i++) { const v = at(i, j); d.data.set([v >> 16 & 255, v >> 8 & 255, v & 255, 255], (j * w + i) * 4) }
    x.putImageData(d, 0, 0)
    return c
  }
  const read = (c) => {
    const o = document.createElement('canvas'); o.width = c.width; o.height = c.height
    const x = o.getContext('2d', { willReadFrequently: true })
    x.drawImage(c, 0, 0)
    return x.getImageData(0, 0, c.width, c.height).data
  }
  const renderer = new BlurRenderer(document.createElement('canvas'))
  /** [src] under the cover, on a canvas of w x h (the preview's canvas may be smaller than the frame). */
  const cover = (src, w = src.width, h = src.height, r = renderer) => { r.obscure(src, w, h); return read(r.canvas) }
  /** The spread of an edge between black and white: the sigma of the Gaussian that would blur it so. */
  const edgeSigma = (line) => {
    let sum = 0, mean = 0
    const d = line.slice(1).map((v, i) => Math.max(0, v - line[i]))
    d.forEach((v, i) => { sum += v; mean += v * i })
    if (sum < 100) return 0
    mean /= sum
    return Math.sqrt(d.reduce((a, v, i) => a + v * (i - mean) ** 2, 0) / sum)
  }
  const sizes = [[640, 360], [360, 640], [1280, 720], [1920, 1080], [1080, 1920], [1081, 607], [90, 160], [160, 90], [48, 27]]
  for (const [w, h] of sizes) {
    const long = Math.max(w, h), at = `${w}x${h}`
    const across = cover(picture(w, h, (x) => (x < w / 2 ? 0 : 0xffffff)))
    const sx = edgeSigma(Array.from({ length: w }, (_, x) => across[((h >> 1) * w + x) * 4 + 1]))
    check(sx >= 0.055 * long, `${at}: sigma across ${sx.toFixed(1)} of ${long}`)
    const down = cover(picture(w, h, (_, y) => (y < h / 2 ? 0 : 0xffffff)))
    const sy = edgeSigma(Array.from({ length: h }, (_, y) => down[(y * w + (w >> 1)) * 4 + 1]))
    check(sy >= 0.055 * long, `${at}: sigma down ${sy.toFixed(1)} of ${long}`)
    // Left half: a fine checkerboard. Right half: red over blue (asymmetric both ways). On a canvas of the frame's size, and on a half-size one.
    const input = picture(w, h, (x, y) => (x < w / 2 ? (((x >> 1) + (y >> 1)) % 2 === 0 ? 0xffffff : 0) : y < h / 2 ? 0xdc1e1e : 0x1e1edc))
    for (const k of [1, 2]) {
      const cw = Math.round(w / k), ch = Math.round(h / k)
      const out = cover(input, cw, ch)
      // No step between neighbours is larger than a Gaussian of 5.5% of the long side leaves of the hardest edge (+2: rounding).
      const most = (0.75 * 255) / (0.055 * Math.max(cw, ch) * 2.5066) + 2
      let step = 0
      for (let y = 0; y < ch; y++) for (let x = 0; x < cw; x++) for (const [dx, dy] of [[1, 0], [0, 1]]) {
        if (x + dx >= cw || y + dy >= ch) continue
        for (let c = 0; c < 3; c++) step = Math.max(step, Math.abs(out[(y * cw + x) * 4 + c] - out[((y + dy) * cw + x + dx) * 4 + c]))
      }
      check(step <= most, `${at} on ${cw}x${ch}: a step of ${step} (most ${most.toFixed(1)})`)
      // Three quarters of the colour and a quarter of the dark tone (about 18, 18, 23).
      const near = (fx, fy, want, what) => {
        const i = (Math.floor(fy * ch) * cw + Math.floor(fx * cw)) * 4
        check(want.every((v, c) => Math.abs(out[i + c] - v) <= 25), `${at} on ${cw}x${ch}, ${what}: ${Array.from(out.slice(i, i + 3))}`)
      }
      near(7 / 8, 1 / 8, [170, 27, 28], 'red at the top')
      near(7 / 8, 7 / 8, [27, 27, 171], 'blue at the bottom')
      near(1 / 8, 1 / 2, [100, 100, 101], 'the checkerboard is one grey')
    }
  }
  const dark = (out) => { for (let i = 0; i < out.length; i += 4) if (Math.abs(out[i] - 15) > 2 || Math.abs(out[i + 1] - 15) > 2 || Math.abs(out[i + 2] - 18) > 2) return false; return true }
  const sharp = picture(320, 180, (x, y) => (((x >> 1) + (y >> 1)) % 2 === 0 ? 0xffffff : 0xff0000))
  // A frame that can't be uploaded, over a canvas that holds a picture: dark.
  const r = new BlurRenderer(document.createElement('canvas'))
  r.draw(sharp, 320, 180, [], { mode: 'blur', strength: 0.5 })
  check(!dark(read(r.canvas)), 'the control picture was not drawn')
  r.obscure({}, 320, 180)
  check(dark(read(r.canvas)), 'a frame that can not be uploaded: the canvas is not dark')
  // A soft cover whose shader does not compile: dark, over the picture drawn before.
  const original = WebGL2RenderingContext.prototype.shaderSource
  WebGL2RenderingContext.prototype.shaderSource = function (s, src) { original.call(this, s, src.includes('uRegion') ? src + 'broken' : src) }
  const broken = new BlurRenderer(document.createElement('canvas'))
  broken.draw(sharp, 320, 180, [], { mode: 'blur', strength: 0.5 })
  check(dark(cover(sharp, 320, 180, broken)), 'a shader that does not compile: the canvas is not dark')
  WebGL2RenderingContext.prototype.shaderSource = original
  return bad
}

;(async () => {
  const b = await chromium.launch()
  try {
    const p = await b.newPage()
    const bad = await p.evaluate(RUN, code)
    if (bad.length) throw new Error(bad.join('\n'))
    console.log('softcover: ok (at least 5.5% of the long side at every size, detail gone, colours and orientation kept, dark where it fails)')
  } finally {
    await b.close()
  }
})().catch((e) => { console.error('FAIL', e.message); process.exit(1) })
