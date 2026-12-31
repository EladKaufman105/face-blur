// A blurred or pixelated face has no ring of the original background around it when a background effect is on (a green
// screen keyed out, or the people's mask), as the app (it blurs the faces over the frame with the new background). The renderer
// is run directly, on a synthetic frame (a pure green background, a skin-coloured ellipse as the "face"): no clip, no server.
// Also: with no background the output is what it was before (the faces' pixels on a grid, tests/ringbg-golden.json, within 1:
// the golden was written by develop's renderer before the offscreen frame; to write it again run this with RINGBG_WRITE_GOLDEN=1 on a
// renderer that draws every look straight from the frame as shot).
// Run: node tests/ringbg.cjs <out dir>
// Env: RINGBG_RENDERER=<renderer.ts>  test another renderer (the one before the fix, to see the ring);
//      RINGBG_WRITE_GOLDEN=1          write tests/ringbg-golden.json from this renderer (run it with the renderer of develop's before the fix).
const { chromium } = require('playwright')
const ts = require('typescript')
const fs = require('fs')
const path = require('path')
const [, , out] = process.argv
const fail = (m) => { console.error('FAIL', m); process.exit(1) }

const W = 320, H = 240
const FACE = { cx: 150, cy: 110, rx: 40, ry: 52, alpha: 1 }
const GOLDEN = path.join(__dirname, 'ringbg-golden.json')

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const entry = process.env.RINGBG_RENDERER || path.join(__dirname, '../src/lib/renderer.ts')
  // The renderer only imports types: transpiled alone, it runs as is.
  const code = ts.transpileModule(fs.readFileSync(entry, 'utf8'), { compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022 } }).outputText
  const js = `var R = (function () { var module = { exports: {} }; (function (module, exports) {\n${code}\n})(module, module.exports); return module.exports })()`
  const b = await chromium.launch({ args: ['--use-angle=swiftshader', '--enable-unsafe-swiftshader', '--ignore-gpu-blocklist'] })
  const p = await (await b.newContext({ locale: 'he-IL' })).newPage()
  p.on('pageerror', (e) => console.log('[pageerror]', e.message))
  await p.setContent('<canvas id=c></canvas>')
  await p.addScriptTag({ content: js })

  const { list: res, extra } = await p.evaluate(async ({ W, H, FACE }) => {
    // The frame: green (0, 200, 0), a skin-coloured ellipse as the face, two dark eyes so the blur has something to blur.
    // Hard edges (no antialiasing: a blended edge pixel would be green-ish by itself, whatever the renderer does).
    const frame = document.createElement('canvas')
    frame.width = W; frame.height = H
    const f = frame.getContext('2d')
    const img = f.createImageData(W, H)
    const inEll = (x, y, cx, cy, rx, ry) => ((x + 0.5 - cx) / rx) ** 2 + ((y + 0.5 - cy) / ry) ** 2 <= 1
    // The people's mask: the ellipse is the person.
    const mask = new Uint8Array(W * H)
    for (let y = 0; y < H; y++) for (let x = 0; x < W; x++) {
      const face = inEll(x, y, FACE.cx, FACE.cy, FACE.rx, FACE.ry)
      const eye = [-14, 14].some((dx) => inEll(x, y, FACE.cx + dx, FACE.cy - 12, 5, 3))
      // A 5 x 5 blue marker off centre (top left, off the golden's grid): a background drawn upside down or mirrored moves it.
      const mark = x >= 16 && x < 21 && y >= 16 && y < 21
      const c = mark ? [0, 0, 255] : eye ? [40, 30, 30] : face ? [224, 172, 140] : [0, 200, 0]
      img.data.set([...c, 255], (y * W + x) * 4)
      mask[y * W + x] = face ? 255 : 0
    }
    f.putImageData(img, 0, 0)
    const out = document.createElement('canvas')
    const rMain = new R.BlurRenderer(out)
    const read = (r = rMain) => {
      const gl = r.gl
      const px = new Uint8Array(W * H * 4)
      gl.bindFramebuffer(gl.FRAMEBUFFER, null)
      gl.readPixels(0, 0, W, H, gl.RGBA, gl.UNSIGNED_BYTE, px)
      const top = new Uint8Array(W * H * 4) // flipped: row 0 at the top
      for (let y = 0; y < H; y++) top.set(px.subarray((H - 1 - y) * W * 4, (H - y) * W * 4), y * W * 4)
      return top
    }
    const purple = '#8000a0'
    // The export draws on an OffscreenCanvas (its worker): the same renderer, the same pixels.
    const rOff = new R.BlurRenderer(new OffscreenCanvas(1, 1))
    const run = (name, bg, look, maskOn, r = rMain, faces = [FACE]) => {
      r.setBackground(bg)
      if (maskOn) r.setMask(W, H, mask, name); else r.setMask(1, 1, null, null)
      r.draw(frame, W, H, faces, look)
      return { name, px: Array.from(read(r)) }
    }
    const blur = { mode: 'blur', strength: 0.5 }, pix = { mode: 'pixelate', strength: 0.5 }
    const green = { key: 'green', fill: 'color', color: purple, tolerance: 0.8, image: null }
    const person = { key: 'person', fill: 'color', color: purple, tolerance: 0.5, image: null }
    const r = rMain
    const picture = document.createElement('canvas')
    picture.width = 16; picture.height = 16
    picture.getContext('2d').fillStyle = purple
    picture.getContext('2d').fillRect(0, 0, 16, 16)
    const image = { key: 'green', fill: 'image', color: purple, tolerance: 0.8, image: null }
    const solid = { mode: 'solid', strength: 0.5 }
    const list = []
    const add = (...a) => { list.push(run(...a)) }
    add('export-green-blur', green, blur, false, rOff)
    add('export-person-pixelate', person, pix, true, rOff)
    add('green-blur', green, blur, false)
    add('green-pixelate', green, pix, false)
    add('person-blur', person, blur, true)
    add('person-pixelate', person, pix, true)
    add('none-blur', null, blur, false)
    // The background is off: the offscreen frame is freed. An empty frame draws nothing and does not throw.
    const extra = { offFreedWhenOff: rMain.offTex === null && rMain.offFbo === null }
    try { rMain.draw(frame, 0, 0, [FACE], blur); extra.emptyOk = true } catch (e) { extra.emptyOk = false }
    add('none-pixelate', null, pix, false)
    // A solid cover, or no faces at all, reads nothing of the new frame: the background goes straight to the canvas.
    add('green-solid', green, solid, false)
    add('green-nofaces', green, blur, false, rMain, [])
    extra.noOffForSolid = rMain.offTex === null
    // A picture behind.
    rMain.setBackgroundImage(picture, 'p')
    add('image-blur', image, blur, false)
    // A size change and back (the offscreen frame is made again), then the first again.
    { const o = document.createElement('canvas'); o.width = 64; o.height = 48; r.setBackground(green); r.setMask(1, 1, null, null); r.draw(o, 64, 48, [{ cx: 30, cy: 20, rx: 8, ry: 10, alpha: 1 }], blur) }
    add('green-blur-again', green, blur, false)
    return { list, extra }
  }, { W, H, FACE })

  const at = (px, x, y) => { const i = (y * W + x) * 4; return [px[i], px[i + 1], px[i + 2]] }
  const norm = (x, y) => Math.hypot((x + 0.5 - FACE.cx) / FACE.rx, (y + 0.5 - FACE.cy) / FACE.ry)
  // Strongly green (G > R + 40 and G > B + 40), and faintly green: the screen's colour mixed into the skin's (an olive: G about as high
  // as R, where skin, the fill and their blends have G well under R).
  const strong = ([r, g, bl]) => g > r + 40 && g > bl + 40
  const faint = ([r, g, bl]) => g > 0.85 * r && g > bl + 30
  const isGreen = (c) => strong(c) || faint(c)
  const ringGreen = (px) => { let n = 0; for (let y = 0; y < H; y++) for (let x = 0; x < W; x++) { const e = norm(x, y); if (e >= 0.9 && e <= 1.6 && isGreen(at(px, x, y))) n++ } return n }
  const allGreen = (px) => { let n = 0; for (let y = 0; y < H; y++) for (let x = 0; x < W; x++) if (isGreen(at(px, x, y))) n++; return n }
  const by = Object.fromEntries(res.map((r) => [r.name, r.px]))
  const lines = []
  for (const r of res) lines.push(`${r.name}: green pixels (strong or faint) in the ring ${ringGreen(r.px)}, in the frame ${allGreen(r.px)}`)
  console.log(lines.join('\n'))

  // The pictures, for a look.
  for (const n of res.map((r) => r.name)) {
    const png = await p.evaluate(({ px, W, H }) => { const c = document.createElement('canvas'); c.width = W; c.height = H; c.getContext('2d').putImageData(new ImageData(new Uint8ClampedArray(px), W, H), 0, 0); return c.toDataURL('image/png').split(',')[1] }, { px: by[n], W, H })
    fs.writeFileSync(`${out}/${n}.png`, Buffer.from(png, 'base64'))
  }
  const grid = (px) => { const g = []; for (let y = 4; y < H; y += 10) for (let x = 4; x < W; x += 10) g.push(...at(px, x, y)); return g }
  if (process.env.RINGBG_WRITE_GOLDEN === '1') {
    fs.writeFileSync(GOLDEN, JSON.stringify({ W, H, blur: grid(by['none-blur']), pixelate: grid(by['none-pixelate']) }))
    console.log('wrote', GOLDEN)
    await b.close()
    return
  }
  if (!extra.offFreedWhenOff) fail('the offscreen frame is not freed when the background turns off')
  if (!extra.emptyOk) fail('a frame of size 0 throws')
  if (!extra.noOffForSolid) fail('the offscreen frame is made for a solid cover or for no faces')
  // 0. A solid cover and no faces (the background straight to the canvas): the ring shows the fill colour, the face the cover, the
  // corner the fill.
  {
    const near = (c, t, d) => c.every((v, i) => Math.abs(v - t[i]) <= d)
    const sol = by['green-solid'], nf = by['green-nofaces'], im = by['image-blur']
    if (!near(at(sol, FACE.cx, FACE.cy), [18, 18, 23], 4)) fail(`green-solid: the face is not covered (${at(sol, FACE.cx, FACE.cy)})`)
    if (!near(at(sol, 5, 5), [128, 0, 160], 4)) fail(`green-solid: the corner is not the fill (${at(sol, 5, 5)})`)
    if (!near(at(nf, 5, 5), [128, 0, 160], 4)) fail(`green-nofaces: the corner is not the fill (${at(nf, 5, 5)})`)
    if (ringGreen(sol) >= 20 || ringGreen(nf) >= 20) fail('a green ring with a solid cover or no faces')
    // The picture behind is the same purple here, and the offscreen path: the corner and the ring.
    if (!near(at(im, 5, 5), [128, 0, 160], 4)) fail(`image-blur: the corner is not the picture (${at(im, 5, 5)})`)
    if (ringGreen(im) >= 20) fail('image-blur: a green ring')
  }
  // 0b. The marker stays where it is in the keyed-out (green screen) outputs, on every path (offscreen, direct): never flipped or mirrored.
  for (const n of ['green-blur', 'green-pixelate', 'green-solid', 'green-nofaces', 'image-blur', 'export-green-blur']) {
    const m = at(by[n], 18, 18), flipped = at(by[n], 18, H - 1 - 18), mirrored = at(by[n], W - 1 - 18, 18)
    if (!(m[2] > 200 && m[0] < 60 && m[1] < 60)) fail(`${n}: the marker is not at its place (${m})`)
    if (flipped[2] > 200 || mirrored[2] > 200) fail(`${n}: the marker is also where a flipped or mirrored picture would put it`)
  }
  // 1. No green ring (the limit of the brief: under 20; it is 0 here).
  for (const n of ['green-blur', 'green-pixelate', 'person-blur', 'person-pixelate', 'green-blur-again']) {
    const g = ringGreen(by[n])
    if (g >= 20) fail(`${n}: ${g} green pixels in the ring (0.9 to 1.6 x the ellipse)`)
  }
  // 2. Past the ellipse's soft edge the ring shows the fill colour (purple), for the colour fills.
  for (const n of ['green-blur', 'green-pixelate', 'person-blur', 'person-pixelate']) {
    let bad = 0, total = 0
    for (let y = 0; y < H; y++) for (let x = 0; x < W; x++) {
      const e = norm(x, y)
      if (e < 1.3 || e > 1.6) continue
      total++
      const c = at(by[n], x, y)
      if (Math.abs(c[0] - 128) > 12 || Math.abs(c[1] - 0) > 12 || Math.abs(c[2] - 160) > 12) bad++
    }
    if (bad > 0) fail(`${n}: ${bad} of ${total} pixels past the face are not the fill colour`)
  }
  // 3. The face is still blurred / pixelated: the eyes (dark) are gone from the picture.
  for (const n of ['green-blur', 'person-blur', 'green-pixelate', 'person-pixelate']) {
    const c = at(by[n], FACE.cx - 14, FACE.cy - 12)
    if (c[0] < 100) fail(`${n}: the eye is still sharp (${c})`)
  }
  // 3a. The face's core (inside half the ellipse) is the same blurred / pixelated picture whatever the background (within 3): the
  // faces read the frame with the new background, whose core is the face itself.
  for (const [n, ref] of [['green-blur', 'none-blur'], ['person-blur', 'none-blur'], ['green-pixelate', 'none-pixelate'], ['person-pixelate', 'none-pixelate'], ['image-blur', 'none-blur']]) {
    let d = 0
    for (let y = 0; y < H; y++) for (let x = 0; x < W; x++) {
      if (norm(x, y) >= 0.5) continue
      const a = at(by[n], x, y), c = at(by[ref], x, y)
      d = Math.max(d, Math.abs(a[0] - c[0]), Math.abs(a[1] - c[1]), Math.abs(a[2] - c[2]))
    }
    if (d > 3) fail(`${n}: the face's core differs from the picture with no background by ${d}`)
  }
  // 3b. The export's canvas (an OffscreenCanvas) draws the same as the editor's.
  for (const [a, c] of [['green-blur', 'export-green-blur'], ['person-pixelate', 'export-person-pixelate']]) {
    let d = 0; for (let i = 0; i < by[a].length; i++) d = Math.max(d, Math.abs(by[a][i] - by[c][i]))
    if (d > 1) fail(`${c} differs from ${a} by ${d}`)
    if (ringGreen(by[c]) >= 20) fail(`${c}: a green ring`)
  }
  // 4. The offscreen frame made again after a size change draws the same.
  { let d = 0; const a = by['green-blur'], c = by['green-blur-again']; for (let i = 0; i < a.length; i++) d = Math.max(d, Math.abs(a[i] - c[i])); if (d > 1) fail(`after a size change the picture differs by ${d}`) }
  // 5. No background: the same pixels as before the fix, on a grid.
  {
    const gold = JSON.parse(fs.readFileSync(GOLDEN, 'utf8'))
    for (const [k, n] of [['blur', 'none-blur'], ['pixelate', 'none-pixelate']]) {
      const g = grid(by[n]); let d = 0
      for (let i = 0; i < g.length; i++) d = Math.max(d, Math.abs(g[i] - gold[k][i]))
      console.log(`no background, ${k}: largest difference from before ${d}`)
      if (d > 1) fail(`no background, ${k}: differs from the output before the fix by ${d}`)
    }
  }
  await b.close()
  console.log('OK')
})().catch((e) => { console.error('FAIL', e); process.exit(1) })
