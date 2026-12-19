// The built web app installs as a full-screen app (no browser bar) in both channels, each as an app of its own that stays inside its folder:
//  - the page links its manifest relatively; the manifest is standalone (display and display_override), has an id that differs between the channels,
//    a relative start_url and scope (so it works under /face-blur/, /face-blur/beta/ or any custom domain), the start page, the share target and the file handler inside the
//    scope, icons 192 and 512 (real PNGs of that size) and a maskable 512;
//  - the service worker the page registers is a relative file that exists, answers fetches and is scoped to the channel's folder (Chrome makes a WebAPK only for an installable page; else
//    the shortcut opens in a browser tab or frame);
//  - checked against the real files of the build, and the two channels side by side (as they sit on the site: the beta under beta/).
// Run: node tests/manifest.cjs <dist dir> <release|beta>
const fs = require('fs')
const path = require('path')
const [, , dist, channel] = process.argv
const fail = (m) => { throw new Error(m) }
const ORIGINS = ['https://eladkaufman105.github.io', 'https://eladkaufman.com']

const png = (f) => {
  const d = fs.readFileSync(f)
  if (d.length < 24 || d.readUInt32BE(0) !== 0x89504e47) fail(`${f} is not a PNG`)
  return [d.readUInt32BE(16), d.readUInt32BE(20)]
}
const relative = (v, what) => {
  if (typeof v !== 'string' || !v) fail(`${what} is missing`)
  if (/^([a-z][a-z0-9+.-]*:|\/)/i.test(v)) fail(`${what} is not relative: ${v}`)
}

/** Checks one channel's build in [dir], mounted at [mount] on [origin]; returns what the two-channel check needs. */
function check(dir, ch, origin, mount) {
  const html = fs.readFileSync(path.join(dir, 'index.html'), 'utf8')
  const link = /<link[^>]*rel="manifest"[^>]*href="([^"]+)"/.exec(html)
  if (!link) fail(`${ch}: index.html has no manifest link`)
  relative(link[1], `${ch}: the manifest link`)
  const m = JSON.parse(fs.readFileSync(path.join(dir, link[1]), 'utf8'))
  const page = origin + mount
  const manifestUrl = new URL(link[1], page)
  const url = (v) => new URL(v, manifestUrl)
  if (m.display !== 'standalone') fail(`${ch}: display is ${m.display}, not standalone (a browser bar would show)`)
  if (!Array.isArray(m.display_override) || m.display_override[0] !== 'standalone') fail(`${ch}: display_override does not start with standalone`)
  if (m.display_override.some((d) => d === 'browser' || d === 'minimal-ui')) fail(`${ch}: display_override allows a browser bar`)
  relative(m.start_url, `${ch}: start_url`)
  relative(m.scope, `${ch}: scope`)
  const start = url(m.start_url), scope = url(m.scope)
  if (!start.href.startsWith(scope.href)) fail(`${ch}: start_url ${start.href} is outside the scope ${scope.href}`)
  if (start.href !== page || scope.href !== page) fail(`${ch}: start_url / scope are ${start.href} / ${scope.href}, not the app's own folder ${page}`)
  if (start.search || start.hash) fail(`${ch}: start_url has a query or fragment (${m.start_url})`)
  // The app's identity: absolute paths and the start URL are the ids; each channel must have its own.
  const id = m.id === undefined ? start.href : new URL(m.id, start.origin + '/').href
  if (m.id !== undefined && /^[a-z][a-z0-9+.-]*:|^\/\//i.test(m.id)) fail(`${ch}: id is not a plain path: ${m.id}`)
  for (const k of ['name', 'short_name']) if (!m[k] || (ch === 'beta') !== /beta/i.test(m[k])) fail(`${ch}: ${k} is "${m[k]}"`)
  // The share target and the file handler (where a video is sent to the installed app) stay in the scope.
  for (const [what, a] of [['share_target.action', m.share_target?.action], ...(m.file_handlers ?? []).map((h) => ['file_handlers.action', h.action])]) {
    relative(a, `${ch}: ${what}`)
    if (!url(a).href.startsWith(scope.href)) fail(`${ch}: ${what} ${a} leaves the scope`)
  }
  // Icons: 192 and 512 of purpose "any", a maskable 512, each a real PNG of the size it says.
  const sized = (size, purpose) => (m.icons ?? []).find((i) => i.sizes === `${size}x${size}` && (i.purpose ?? 'any').split(' ').includes(purpose))
  for (const [size, purpose] of [[192, 'any'], [512, 'any'], [512, 'maskable']]) {
    const i = sized(size, purpose)
    if (!i) fail(`${ch}: no ${size} px icon of purpose ${purpose}`)
    if (i.type !== 'image/png') fail(`${ch}: the ${size} ${purpose} icon's type is ${i.type}`)
    relative(i.src, `${ch}: icon ${i.src}`)
    const f = path.join(dir, i.src)
    if (!fs.existsSync(f)) fail(`${ch}: ${i.src} is not in the build`)
    const [w, h] = png(f)
    if (w !== size || h !== size) fail(`${ch}: ${i.src} is ${w}x${h}, not ${size}x${size}`)
  }
  for (const k of ['background_color', 'theme_color']) if (!/^#[0-9a-f]{6}$/i.test(m[k] ?? '')) fail(`${ch}: ${k} is ${m[k]}`)
  // The service worker: a relative file in the app's folder that answers fetches, registered without a scope that leaves the folder.
  if (!fs.existsSync(path.join(dir, 'sw.js'))) fail(`${ch}: no sw.js in the build`)
  const sw = fs.readFileSync(path.join(dir, 'sw.js'), 'utf8')
  if (!/addEventListener\('fetch'/.test(sw)) fail(`${ch}: the service worker has no fetch handler`)
  const reg = fs.readFileSync(path.join(__dirname, '..', 'src', 'lib', 'isolation.ts'), 'utf8')
  if (!/serviceWorker\.register\(`sw\.js\?/.test(reg)) fail('the service worker is not registered by a relative path (sw.js?...)')
  if (/register\([^)]*scope/.test(reg)) fail('the service worker is registered with a scope of its own')
  // Everything the page loads is relative too (an absolute path would leave the folder the channel is served from).
  for (const [, v] of html.matchAll(/(?:href|src)="([^"]+)"/g)) if (/^\//.test(v) && !/^\/src\//.test(v)) fail(`${ch}: index.html loads an absolute path: ${v}`)
  return { id, scope: scope.href, start: start.href, name: m.name }
}

;(async () => {
  if (!dist || !['release', 'beta'].includes(channel)) fail('usage: manifest.cjs <dist dir> <release|beta>')
  // The built channel, served at the site's root and under a custom domain's root, and (the beta) under beta/: every mount works.
  const mount = channel === 'beta' ? '/face-blur/beta/' : '/face-blur/'
  const got = {}
  for (const o of ORIGINS) got[o] = check(dist, channel, o, mount)
  console.log(`${channel}: ${got[ORIGINS[0]].name}, start ${got[ORIGINS[0]].start}, id ${got[ORIGINS[0]].id}`)
  // The two channels side by side, from the source as the build makes them: different ids, and the beta's folder is inside the release's scope only as a folder
  // (the beta's own scope is narrower, so its links stay in the beta app and the release's service worker leaves beta/ alone: public/sw.js OTHER).
  const { releaseManifest, betaManifest } = await import(path.join(__dirname, '..', 'scripts', 'manifest.mjs'))
  const mount2 = { release: '/face-blur/', beta: '/face-blur/beta/' }
  const eff = (m, at) => { const s = new URL(m.start_url, 'https://x.example' + at); return { id: m.id === undefined ? s.href : new URL(m.id, s.origin + '/').href, scope: new URL(m.scope, s).href } }
  const r = eff(releaseManifest(), mount2.release), b = eff(betaManifest(), mount2.beta)
  if (r.id === b.id) fail(`the two channels have the same app id (${r.id}): the beta would replace the release's install`)
  if (r.scope === b.scope) fail('the two channels have the same scope')
  if (!b.scope.startsWith(r.scope)) fail('the beta lives outside the release folder')
  // The release's manifest is not changed by the beta's build step.
  if (releaseManifest().id !== undefined) fail("the release's id changed: an installed ONIT would become a second app (its id is its start URL)")
  console.log('manifest: ok')
})().catch((e) => { console.error('FAIL', e.message); process.exit(1) })
