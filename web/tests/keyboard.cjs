// The keyboard and the viewport (pure, no browser): --kb from the visual viewport (nothing under 80 px, the offset counted), and which
// screens let the keyboard shrink the layout viewport ('resizes-content': a phone) and which keep it (a tablet, either way up: its layout
// is picked by the viewport's height and orientation, which a keyboard would flip).
// Run: node tests/keyboard.cjs
const path = require('path')
const { execFileSync } = require('child_process')
const script = `
const K = await import('./src/lib/keyboard.ts')
const fail = (m) => { console.log(JSON.stringify({ fail: m })); process.exit(0) }
if (K.kbHeight(844, null) !== 0) fail('no visual viewport')
if (K.kbHeight(844, { height: 844, offsetTop: 0 }) !== 0) fail('no keyboard')
if (K.kbHeight(844, { height: 520, offsetTop: 0 }) !== 324) fail('a keyboard')
if (K.kbHeight(844, { height: 500, offsetTop: 20 }) !== 324) fail('a keyboard with the viewport panned')
if (K.kbHeight(844, { height: 790, offsetTop: 0 }) !== 0) fail('a browser bar is not a keyboard')
for (const [w, h] of [[360, 640], [390, 844], [412, 915], [360, 800], [599, 900]]) if (K.interactiveWidget(w, h) !== 'resizes-content') fail('a phone upright ' + w + 'x' + h)
for (const [w, h] of [[844, 390], [915, 412], [640, 360]]) if (K.interactiveWidget(w, h) !== 'resizes-visual') fail('a phone on its side ' + w + 'x' + h)
for (const [w, h] of [[600, 900], [601, 900], [800, 1280], [1280, 800], [820, 1180], [1024, 768], [768, 1024]]) if (K.interactiveWidget(w, h) !== 'resizes-visual') fail('a tablet ' + w + 'x' + h)
console.log(JSON.stringify({ ok: true }))
`
const r = JSON.parse(execFileSync(process.execPath, ['--experimental-strip-types', '--no-warnings', '--input-type=module', '-e', script], { cwd: path.join(__dirname, '..') }).toString().trim().split('\n').pop())
if (!r.ok) { console.error('FAIL', r.fail); process.exit(1) }
console.log('keyboard: ok')
