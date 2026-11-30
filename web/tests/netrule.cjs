// The network rule for downloads (the app's NetworkPolicy.decide, ported; pure, no browser), and an unknown size: on mobile data it asks
// or waits and never starts, and it is not a size to print ("Infinity GB"). Run: node tests/netrule.cjs
const path = require('path')
const { execFileSync } = require('child_process')
const script = `
const N = await import('./src/lib/netrule.ts')
const fail = (m) => { console.log(JSON.stringify({ fail: m })); process.exit(0) }
const { decide, sizeKnown } = N
const R = (wifiOnly, askOverMb) => ({ wifiOnly, askOverMb })
const MB = 1e6
// No network waits for one; Wi-Fi (unmetered) always starts.
if (decide(R(false, 50), 'none', MB, { asking: true }) !== 'wait-net') fail('none')
if (decide(R(true, 0), 'unmetered', 900 * MB, { asking: true }) !== 'start') fail('unmetered')
// Mobile data: small goes, big asks (asked) or waits (not asked); Wi-Fi only waits; "Download now" starts; "Wait" waits.
if (decide(R(false, 50), 'metered', 40 * MB, { asking: true }) !== 'start') fail('small on mobile data')
if (decide(R(false, 50), 'metered', 60 * MB, { asking: true }) !== 'ask') fail('big asks')
if (decide(R(false, 50), 'metered', 60 * MB) !== 'wait-wifi') fail('big waits when not asked')
if (decide(R(false, 0), 'metered', 1, { asking: true }) !== 'ask') fail('0 MB always asks')
if (decide(R(true, 50), 'metered', 1, { asking: true }) !== 'wait-wifi') fail('Wi-Fi only waits')
if (decide(R(true, 50), 'metered', 900 * MB, { mobileOk: true }) !== 'start') fail('download now')
if (decide(R(false, 250), 'metered', 1, { wifiWait: true }) !== 'wait-wifi') fail('wait for Wi-Fi')
// An unknown size (infinity) is over any limit on mobile data, and starts on Wi-Fi.
for (const mb of [25, 50, 100, 250]) {
  if (decide(R(false, mb), 'metered', Infinity, { asking: true }) !== 'ask') fail('unknown size asks at ' + mb)
  if (decide(R(false, mb), 'metered', Infinity) !== 'wait-wifi') fail('unknown size waits at ' + mb)
}
if (decide(R(false, 50), 'unmetered', Infinity, { asking: true }) !== 'start') fail('unknown size on Wi-Fi')
if (sizeKnown(Infinity) || sizeKnown(NaN) || !sizeKnown(0) || !sizeKnown(54e6)) fail('sizeKnown')
console.log(JSON.stringify({ ok: true }))
`
const r = JSON.parse(execFileSync(process.execPath, ['--experimental-strip-types', '--no-warnings', '--input-type=module', '-e', script], { cwd: path.join(__dirname, '..'), encoding: 'utf8' }).trim().split('\n').pop())
if (!r.ok) { console.error('FAIL', r.fail); process.exit(1) }
console.log('netrule: ok')
