// Which device is a phone (the "turn your phone" screen): the short side of its SCREEN under 500 CSS px, a coarse pointer, and a main pointer that can't hover. A touch laptop
// with high display scaling (a short screen in CSS px, a touch screen, a mouse or trackpad that hovers) is never one (pure, no browser: the page's globals are stood in for).
// Run: node tests/orient.cjs
const path = require('path')
const { execFileSync } = require('child_process')
const script = `
const fail = (m) => { console.log(JSON.stringify({ fail: m })); process.exit(0) }
const device = (w, h, media) => {
  globalThis.screen = { width: w, height: h }
  globalThis.window = { innerWidth: w, innerHeight: h }
  globalThis.matchMedia = (q) => ({ matches: media.includes(q) })
}
const O = await import('./src/lib/orient.ts')
const phone = ['(any-pointer: coarse)', '(hover: none)']
device(390, 844, phone)
if (!O.isPhone()) fail('a phone is not a phone')
device(844, 390, phone)
if (!O.isPhone()) fail('a phone held sideways is not a phone')
device(390, 844, ['(any-pointer: coarse)', '(hover: hover)'])
if (O.isPhone()) fail('a touch laptop with a hovering main pointer counts as a phone')
device(390, 844, ['(any-pointer: coarse)', '(pointer: coarse)', '(hover: hover)'])
if (!O.isPhone()) fail('a phone whose main pointer is coarse but reports hover is not a phone')
device(390, 844, ['(hover: hover)'])
if (O.isPhone()) fail('a desktop counts as a phone')
device(768, 1024, phone)
if (O.isPhone()) fail('a tablet counts as a phone')
device(0, 0, [])
if (O.isPhone()) fail('nothing counts as a phone')
console.log(JSON.stringify({ ok: true }))
`
const r = JSON.parse(execFileSync(process.execPath, ['--experimental-strip-types', '--no-warnings', '--input-type=module', '-e', script], { cwd: path.join(__dirname, '..') }).toString().trim().split('\n').pop())
if (!r.ok) { console.error('FAIL', r.fail); process.exit(1) }
console.log('orient: ok')
