// The renderer's frame cache never names a frame the texture does not hold: the same key is not uploaded twice, but after another way of changing the
// frame (invalidateFrame, an unkeyed draw, a key that changed) the next draw uploads; a frame with no key is always uploaded; mips asked for later are made. Pure (a fake GL).
// Run: node tests/framecache.cjs
const fs = require('fs')
const path = require('path')
const ts = require('typescript')
const code = ts.transpileModule(fs.readFileSync(path.join(__dirname, '../src/lib/renderer.ts'), 'utf8'), { compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022 } }).outputText
const mod = { exports: {} }
new Function('module', 'exports', 'require', code)(mod, mod.exports, () => ({}))
const { BlurRenderer } = mod.exports
const fail = (m) => { console.error('FAIL', m); process.exit(1) }
const calls = { tex: 0, mip: 0 }
const gl = new Proxy({}, { get(_, k) {
  if (k === 'texImage2D') return (...a) => { if (a.length === 6) calls.tex++ }
  if (k === 'generateMipmap') return () => { calls.mip++ }
  if (k === 'getShaderParameter' || k === 'getProgramParameter') return () => true
  if (typeof k === 'string' && /^[A-Z_0-9]+$/.test(k)) return 1
  return () => ({})
} })
const canvas = { width: 0, height: 0, getContext: () => gl }
const r = new BlurRenderer(canvas)
const face = [{ cx: 50, cy: 50, rx: 20, ry: 20, alpha: 1 }]
const look = { mode: 'blur', strength: 0.5 }
const src = {}
const d = (key, faces = face) => r.draw(src, 100, 100, faces, look, key)
const eq = (got, want, what) => { if (got !== want) fail(`${what}: ${got}, wanted ${want}`) }
d(7); eq(calls.tex, 1, 'first draw uploads'); eq(calls.mip, 1, 'with mips')
d(7); eq(calls.tex, 1, 'same key: not again'); eq(calls.mip, 1, 'same key: no mips again')
d(8); eq(calls.tex, 2, 'a new key uploads')
d(8, []); eq(calls.tex, 2, 'no faces needs no mips: the cache holds'); d(8); eq(calls.tex, 2, 'mips are still there')
d(undefined); eq(calls.tex, 3, 'no key: always uploaded')
d(undefined); eq(calls.tex, 4, 'no key: always uploaded, again')
d(9); eq(calls.tex, 5, 'key after an unkeyed draw uploads')
// The frame in the texture changed some other way: the key means nothing until a new upload.
r.invalidateFrame(); d(9); eq(calls.tex, 6, 'after invalidateFrame: uploaded')
d(9); eq(calls.tex, 6, 'and cached again')
// Mips wanted after a draw without them.
d(10, []); eq(calls.tex, 7, 'new key, no faces'); const m = calls.mip; d(10); eq(calls.tex, 8, 'faces now need mips: uploaded with them'); eq(calls.mip, m + 1, 'mips made')
console.log('framecache: ok')
