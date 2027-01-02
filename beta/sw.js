// ONIT's service worker does three things. It receives a video shared to the installed app (the Web
// Share Target, as sharing from the gallery to the Android app) and hands it to the page. It
// makes the page cross-origin isolated: GitHub Pages can't send the COOP / COEP headers, so this
// adds them to the page and to the workers' scripts (see lib/isolation.ts). Isolation is what lets
// WebAssembly use several threads (speech recognition is about as many times faster as the phone has
// big cores). And, only when the person turns "Keep the app for offline" on (Settings > Models), it keeps
// the app itself for use with no connection (the app shell, below). Nothing of the person's is cached
// and nothing leaves the device; every other request goes to the network as usual.
//
// Without that choice this worker does no caching at all and every request goes to the network. With it:
//  - The build lists its own files (vite.config.ts puts the list, with sizes, hashes and groups, and a
//    version into this file: SHELL). The page asks for the groups it wants (the core every device needs;
//    models of features the person picks), and each build has a cache of its own, "onit-shell-<version>",
//    that only the fill for that build ever writes to. A file whose hash did not change is copied from the
//    last complete cache instead of fetched again. When every wanted file is in, a marker is written; a
//    cache without one is never read.
//  - Requests go to the network first while there is one (a short wait for the first bytes), so a page
//    opened online is always the current build. The cache answers when the network fails or is gone, and
//    for a file the network no longer has (a 404: an open page of an older build asking for its own
//    chunks). It answers from the newest complete cache, as a whole: an older build's index.html comes with
//    that build's own files. Nothing is written to a cache except by a fill.
//  - A page tells the worker which build it is (a meta tag of index.html); the worker keeps the page-to-build map in
//    Cache Storage. A page of an older build gets that build's own unhashed files (models, fonts, sounds) from its
//    cache first, so builds are never mixed. Older builds' caches stay while a page of that build is open, and go
//    once the current build's cache is complete.
//  - A fill is resumable: it skips what is stored, stops by itself after four minutes (a worker's work after one
//    message is limited), and the page starts it again while the choice is on and the cache is not complete.
// The models the speech recognition downloads are not here: Transformers.js keeps those in its own cache
// ("transformers-cache", see lib/modeldl.ts). A cached page, script or worker still gets the isolation headers.
// Only where the page is isolated (Chromium): elsewhere this worker keeps no shell (WebKit can't start module
// workers in parallel when a worker answers for them, and offline use there is not reliable).
//
// The beta web app (beta/ under the release) registers its own copy as sw.js?channel=beta, scoped
// to beta/. The two share Cache Storage (one origin), so each uses its own cache names, and the
// release's worker leaves everything under beta/ alone.
const BETA = new URL(self.location.href).searchParams.get('channel') === 'beta'
const SHARE = BETA ? 'onit-beta-share' : 'onit-share'
// The page says which COEP its browser knows (?coep=). Only "credentialless" (Chromium) isolates:
// it lets the cross-origin downloads (the speech models) work without the host's cooperation.
// Every other value, or none, is "off": the worker then only serves the share target and touches no
// other request (WebKit and Firefox are left alone on purpose).
const COEP = new URL(self.location.href).searchParams.get('coep') === 'credentialless' ? 'credentialless' : 'off'
const OTHER = BETA ? null : new URL('beta/', self.registration.scope).href

// The build's file list and version ({ id, files: [{ p: path, h: hash, s: bytes, g: group }] }), written at build time; null while developing.
const SHELL = {"id":"b1175b303d36","files":[{"p":"assets/InstallPrompt-C0ifsMaB.js","h":"18f851ef02141807","s":3865,"g":"core"},{"p":"assets/Licences-C5tPAdeS.js","h":"5591f244750b1876","s":2546,"g":"core"},{"p":"assets/analyze.worker-BFxFL3VL.js","h":"04e4337ca2068d92","s":475845,"g":"core"},{"p":"assets/animals-B4QeZ-3F.webp","h":"0e47d885cb8ea4d8","s":23228,"g":"core"},{"p":"assets/ar-BR4aKf8t.js","h":"1d3fc1f51fccb3d2","s":129268,"g":"core"},{"p":"assets/ar-BuWFfiPx.js","h":"1e9d542c7d1012fa","s":129266,"g":"core"},{"p":"assets/audio.worker-gGCHhVoL.js","h":"13fd019a0a6d9d76","s":373175,"g":"core"},{"p":"assets/detect.worker-CCwPSL7q.js","h":"cc14c48515fa6c50","s":18757,"g":"core"},{"p":"assets/export.worker-KqYpQ_eM.js","h":"d12b3fd4b719072c","s":1143652,"g":"core"},{"p":"assets/faces-soXihgVF.webp","h":"1cea6950fd5adb6d","s":200742,"g":"core"},{"p":"assets/follow.worker-eaA4yDZX.js","h":"5396a19b802c4f99","s":404484,"g":"core"},{"p":"assets/game-B5eql3oj.css","h":"78a73f0e17efebf3","s":2770,"g":"core"},{"p":"assets/game-C1RW1r0v.js","h":"a8e9474b6c733d35","s":18686,"g":"core"},{"p":"assets/i18n-CFAG_9CR.js","h":"51302d1b8d0e9b79","s":92046,"g":"core"},{"p":"assets/index-C-0sK9Bz.css","h":"9dff3591fa8618fd","s":182064,"g":"core"},{"p":"assets/index-CbLT4OQT.js","h":"ccffa11f35e13a8e","s":648721,"g":"core"},{"p":"assets/ort-wasm-simd-threaded-qh98TCA_.wasm","h":"4b884c203b0fa48d","s":14848852,"g":"core"},{"p":"assets/ort-wasm-simd-threaded.asyncify-AkdHdxrx.wasm","h":"ca319e9539cd0f1e","s":28747738,"g":"core"},{"p":"assets/ort-wasm-simd-threaded.asyncify-C87S2c-s.mjs","h":"59cf781530e1a16d","s":53457,"g":"core"},{"p":"assets/ort.wasm.bundle.min-Be0a47vl.js","h":"e92a4cbcb4ab8d44","s":74791,"g":"core"},{"p":"assets/ort.wasm.bundle.min-Bhf3q2SF.js","h":"037cf15f5cff9b2d","s":74794,"g":"core"},{"p":"assets/ort.wasm.bundle.min-LlL5QW7M.js","h":"e0772fac6ea326df","s":74796,"g":"core"},{"p":"assets/ort.webgpu.bundle.min-Bfu58gt6.js","h":"4bf994054c125488","s":120387,"g":"core"},{"p":"assets/ort.webgpu.bundle.min-CxjVs99r.js","h":"08bc99bdbdeaceef","s":120392,"g":"core"},{"p":"assets/ort.webgpu.bundle.min-DUl0GLCy.js","h":"35eb39ee8289eca4","s":120390,"g":"core"},{"p":"assets/picture.worker-BvjjsRJ-.js","h":"25d54bb474ff5ff2","s":526710,"g":"core"},{"p":"assets/placement.worker-B6_5_cQn.js","h":"0df203c5f7d87d3b","s":121334,"g":"core"},{"p":"assets/reid.worker-CkkbLUEU.js","h":"bd36c3c3822885dd","s":405713,"g":"core"},{"p":"assets/rolldown-runtime-I1t7kcUN.js","h":"f41e72321e98bcc0","s":418,"g":"core"},{"p":"assets/ru-BZdsetqt.js","h":"fd2d995564dba096","s":141049,"g":"core"},{"p":"assets/ru-wo_tZJHU.js","h":"1000270210ae7926","s":141051,"g":"core"},{"p":"assets/speakers.worker-B2q858nk.js","h":"97c264e8f2368491","s":488309,"g":"core"},{"p":"assets/src-BLfTnZUt.js","h":"258aee7dd92e8e77","s":15065,"g":"core"},{"p":"assets/subs.worker-BXlLG3F5.js","h":"bb56eae9bda0c7f1","s":923218,"g":"core"},{"p":"assets/thumbs.worker-DqQKcRqr.js","h":"9b271f56a25ab764","s":397347,"g":"core"},{"p":"assets/yunet.worker-C7ldOyFm.js","h":"61c0e706548f484f","s":3709,"g":"core"},{"p":"fonts/allo_hebrew.ttf","h":"4cc210d1edf22289","s":2262108,"g":"core"},{"p":"fonts/allo_hebrew_r0.ttf","h":"080aa94d62c6f4d1","s":684808,"g":"core"},{"p":"fonts/allo_hebrew_r100.ttf","h":"b09c2f946e0d0e64","s":825060,"g":"core"},{"p":"fonts/allo_hebrew_r25.ttf","h":"4806fb99a03d0a5f","s":825676,"g":"core"},{"p":"fonts/allo_hebrew_r75.ttf","h":"52c99f58746aa2e8","s":833596,"g":"core"},{"p":"fonts/amatic_sc.ttf","h":"5306c476baab700f","s":125340,"g":"core"},{"p":"fonts/assistant.ttf","h":"d70cc287b19b76ae","s":63856,"g":"core"},{"p":"fonts/fredoka.ttf","h":"111f6b5b1f9be881","s":153732,"g":"core"},{"p":"fonts/heebo.ttf","h":"4f1bb494d7165630","s":113228,"g":"core"},{"p":"fonts/karantina.ttf","h":"a90b487d23d0a852","s":47832,"g":"core"},{"p":"fonts/licenses/OFL-allohebrew.txt","h":"ea2d0aa34e1a923b","s":4725,"g":"core"},{"p":"fonts/licenses/OFL-amaticsc.txt","h":"301f77908df2b001","s":4390,"g":"core"},{"p":"fonts/licenses/OFL-assistant.txt","h":"7eaf6282cfab122b","s":4613,"g":"core"},{"p":"fonts/licenses/OFL-fredoka.txt","h":"5c9e7eee5c6b25f4","s":4388,"g":"core"},{"p":"fonts/licenses/OFL-heebo.txt","h":"866747cbccae2294","s":4474,"g":"core"},{"p":"fonts/licenses/OFL-karantina.txt","h":"d2dcb5c24a68a08b","s":4388,"g":"core"},{"p":"fonts/licenses/OFL-rubik.txt","h":"472cbe7c25441df6","s":4384,"g":"core"},{"p":"fonts/licenses/OFL-secularone.txt","h":"0b27313ffedb61d9","s":4392,"g":"core"},{"p":"fonts/licenses/OFL-suezone.txt","h":"aa8a8196a3e22c3b","s":4446,"g":"core"},{"p":"fonts/licenses/OFL-varelaround.txt","h":"4544673263581251","s":4465,"g":"core"},{"p":"fonts/rubik.ttf","h":"3de854122c1f754d","s":147572,"g":"core"},{"p":"fonts/rubik_arabic.ttf","h":"f454b9c131e0b828","s":144748,"g":"core"},{"p":"fonts/rubik_cyrillic.ttf","h":"60c1bb5674f01b38","s":49820,"g":"core"},{"p":"fonts/secular_one.ttf","h":"92e81c1f0b3c072c","s":76604,"g":"core"},{"p":"fonts/suez_one.ttf","h":"e27e206b0a823b4e","s":61924,"g":"core"},{"p":"fonts/varela_round.ttf","h":"0975ebd882a9dc63","s":102776,"g":"core"},{"p":"icons/apple-touch-icon.png","h":"af0e3c05706bb255","s":21237,"g":"core"},{"p":"icons/favicon.png","h":"c4a38ef8b949949a","s":6040,"g":"core"},{"p":"icons/icon-192.png","h":"41ec1b0519a634f5","s":26495,"g":"core"},{"p":"icons/icon-512.png","h":"4d3e66d255ae7331","s":101490,"g":"core"},{"p":"icons/icon-maskable-512.png","h":"ebca92d9103833a5","s":77122,"g":"core"},{"p":"icons/logo-dark.png","h":"a95eeac87ae1d2a0","s":48591,"g":"core"},{"p":"icons/logo-light.png","h":"c4f195d95fc7fb41","s":43320,"g":"core"},{"p":"index.html","h":"862318107fd2193a","s":1160,"g":"core"},{"p":"licences/Apache-2.0.txt","h":"cfc7749b96f63bd3","s":11358,"g":"core"},{"p":"licences/BSD-2-Clause.txt","h":"a982426537d79770","s":1258,"g":"core"},{"p":"licences/BSD-3-Clause.txt","h":"3df3cfd5ca347ada","s":1450,"g":"core"},{"p":"licences/CC-BY-4.0.txt","h":"d557539df68e771c","s":17023,"g":"core"},{"p":"licences/LGPL-2.0.txt","h":"bfe4a52dc4645385","s":25284,"g":"core"},{"p":"licences/MIT.txt","h":"9645fb6e878aebd5","s":1036,"g":"core"},{"p":"licences/MPL-2.0.txt","h":"3f3d9e0024b1921b","s":16726,"g":"core"},{"p":"licences/Zlib.txt","h":"2cbd1387b8e6b754","s":831,"g":"core"},{"p":"licences/components.json","h":"ad029fc1f44cacc2","s":22532,"g":"core"},{"p":"licences/model-registry.json","h":"fb8504e0184125e3","s":54752,"g":"core"},{"p":"manifest.webmanifest","h":"202d8e9e381b29e5","s":1257,"g":"core"},{"p":"models/blazeface_full_range.onnx","h":"ebcc49d0758387c4","s":2076660,"g":"selfie"},{"p":"models/people.onnx","h":"ed14b645b4e4d275","s":6163938,"g":"people"},{"p":"models/retinaface_fp16.onnx","h":"6f203154fc94c900","s":6313085,"g":"fp16"},{"p":"models/retinaface_fp32.onnx","h":"7eb39b2576cac06a","s":12506811,"g":"core"},{"p":"models/sface.onnx","h":"0ba9fbfa01b5270c","s":38696353,"g":"identity"},{"p":"models/speaker.onnx","h":"70ef6933a82ca25c","s":26533401,"g":"speakers"},{"p":"models/yunet.onnx","h":"8f2383e4dd3cfbb4","s":232589,"g":"core"},{"p":"models/yunet_full.onnx","h":"65443783acc01baa","s":229821,"g":"core"},{"p":"privacy/index.html","h":"e996834f97b1f54c","s":45419,"g":"core"},{"p":"sfx/CREDITS.txt","h":"49e1dcb8ab8794b3","s":4042,"g":"core"},{"p":"sfx/applause.m4a","h":"8126e3e82d100c02","s":50634,"g":"core"},{"p":"sfx/bass_drop.m4a","h":"c1b3dd721f7b81cf","s":43753,"g":"core"},{"p":"sfx/bell.m4a","h":"2820bb162f5e3038","s":17260,"g":"core"},{"p":"sfx/boo.m4a","h":"aac632e9a618b433","s":43929,"g":"core"},{"p":"sfx/boom.m4a","h":"e94924a9bd78530d","s":34757,"g":"core"},{"p":"sfx/braam.m4a","h":"51abf64af7fab1ce","s":29336,"g":"core"},{"p":"sfx/bubble.m4a","h":"7583f78a56b02b7d","s":5761,"g":"core"},{"p":"sfx/buildup.m4a","h":"8a2519f873aa59c3","s":34012,"g":"core"},{"p":"sfx/buzzer.m4a","h":"0a627279f6ccfdd7","s":4575,"g":"core"},{"p":"sfx/camera.m4a","h":"1aac8c78c79e2aa5","s":8218,"g":"core"},{"p":"sfx/cash.m4a","h":"30b3f2d9958f68a9","s":15763,"g":"core"},{"p":"sfx/cheer.m4a","h":"685ba5bc4138c8a9","s":50291,"g":"core"},{"p":"sfx/click.m4a","h":"483883a4c7c899dd","s":1946,"g":"core"},{"p":"sfx/coins.m4a","h":"65f20a386b2c3892","s":7399,"g":"core"},{"p":"sfx/confetti.m4a","h":"6cd94ed0f914e361","s":8680,"g":"core"},{"p":"sfx/cork.m4a","h":"69ea4c7048cf98b7","s":7689,"g":"core"},{"p":"sfx/countdown.m4a","h":"6c44e31af053e86f","s":57327,"g":"core"},{"p":"sfx/crash.m4a","h":"451a5a042cd9ef89","s":18884,"g":"core"},{"p":"sfx/crickets.m4a","h":"e1b1f30eebbd0385","s":50081,"g":"core"},{"p":"sfx/ding.m4a","h":"7e217ba93d288c4f","s":7775,"g":"core"},{"p":"sfx/drama.m4a","h":"d124562738277834","s":26997,"g":"core"},{"p":"sfx/drumroll.m4a","h":"cdbcad8f76ef2e9c","s":43890,"g":"core"},{"p":"sfx/error.m4a","h":"902c2fca9bf820a6","s":4858,"g":"core"},{"p":"sfx/fail.m4a","h":"572ab6f3160ae8f4","s":48860,"g":"core"},{"p":"sfx/glitch.m4a","h":"cb9c0f9c99313350","s":15977,"g":"core"},{"p":"sfx/heartbeat.m4a","h":"8222faeeaa8947e3","s":51298,"g":"core"},{"p":"sfx/impact.m4a","h":"6eb6214e86939f85","s":31683,"g":"core"},{"p":"sfx/laugh.m4a","h":"42cbec3307ac4b52","s":42403,"g":"core"},{"p":"sfx/levelup.m4a","h":"caf93a7173cf42e1","s":43354,"g":"core"},{"p":"sfx/notify.m4a","h":"c2559ad2a59b0083","s":16012,"g":"core"},{"p":"sfx/page.m4a","h":"cc936ab6bba32d76","s":14394,"g":"core"},{"p":"sfx/poof.m4a","h":"3b4a1e70bb51bcaf","s":37516,"g":"core"},{"p":"sfx/pop.m4a","h":"20b8389c9d4e1e1f","s":2723,"g":"core"},{"p":"sfx/punch.m4a","h":"52debcafffc25614","s":4548,"g":"core"},{"p":"sfx/reverse.m4a","h":"9ebe7d652c962233","s":10081,"g":"core"},{"p":"sfx/reverse_cymbal.m4a","h":"aa0431648902b3a4","s":38710,"g":"core"},{"p":"sfx/rewind.m4a","h":"148f69af35ac66c7","s":18595,"g":"core"},{"p":"sfx/rimshot.m4a","h":"85f0981ef7500db8","s":35622,"g":"core"},{"p":"sfx/riser.m4a","h":"053b8fdf2441a76d","s":18123,"g":"core"},{"p":"sfx/scratch.m4a","h":"986365d2bee25c7c","s":10983,"g":"core"},{"p":"sfx/snap.m4a","h":"5c9d8b9dc05fe563","s":3697,"g":"core"},{"p":"sfx/sparkle.m4a","h":"d0ce3a608d765752","s":35967,"g":"core"},{"p":"sfx/static.m4a","h":"952c709596c2a7b6","s":17093,"g":"core"},{"p":"sfx/swipe.m4a","h":"bfe9a9ee61ec0b9d","s":12200,"g":"core"},{"p":"sfx/swoosh.m4a","h":"11959cbeb2f2f96d","s":5139,"g":"core"},{"p":"sfx/tada.m4a","h":"9844190a949c037d","s":47574,"g":"core"},{"p":"sfx/thump.m4a","h":"47d5ae16fe3f1066","s":16248,"g":"core"},{"p":"sfx/typing.m4a","h":"96f862f08a2083d3","s":21691,"g":"core"},{"p":"sfx/whip.m4a","h":"ed5fad2c9d419b88","s":6393,"g":"core"},{"p":"sfx/whoosh.m4a","h":"acc2dc51c79e3616","s":10013,"g":"core"},{"p":"sfx/zap.m4a","h":"4515643530141d5c","s":3100,"g":"core"}]}
const SCOPE = self.registration.scope
const PREFIX = BETA ? 'onit-beta-shell-' : 'onit-shell-'
const META = PREFIX + 'meta'
const BUILD = new RegExp('^' + PREFIX + '[0-9a-f]{12}$')
const CACHE = SHELL ? PREFIX + SHELL.id : null
const SHELL_OK = !!SHELL && COEP === 'credentialless'
/** Written last into a build's cache, when every wanted file is in: { t, groups }. The page reads the state through the worker (lib/offline.ts). */
const DONE = SCOPE + 'shell-complete'
/** The files of the build the cache was made for, { url: hash }: a later build copies what did not change. */
const MANIFEST = SCOPE + 'shell-manifest'
const OPTIN = SCOPE + 'shell-optin'
const ENTRIES = new Map((SHELL ? SHELL.files : []).map((f) => [new URL(f.p, SCOPE).href, f]))

// A new version takes over at once (the page's isolation reload needs it quickly).
self.addEventListener('install', () => self.skipWaiting())
self.addEventListener('activate', (e) => e.waitUntil((async () => {
  await self.clients.claim()
  try { await loaded; if (want) await cleanup() } catch {}
})()))

// ------------------------------------------------------------------ the person's choice and the pages' builds, kept in Cache Storage (a worker has no localStorage, and is stopped now and then)

const CLIENTS = SCOPE + 'shell-clients'
/** The last fill's error { error, t }: kept, so a worker that was stopped does not turn a failure into "paused". */
const FAILED = SCOPE + 'shell-failed'
/** null: not read yet; false: off; { groups }: on, with the optional groups wanted. */
let want = null
/** Which build each open page (and worker) of this site is: { clientId: build id }. */
let clientBuild = {}
const loaded = (async () => {
  try {
    const c = SHELL_OK ? await caches.open(META) : null
    const r = c ? await c.match(OPTIN) : null
    want = r ? await r.json() : false
    const m = c ? await c.match(CLIENTS) : null
    if (m) clientBuild = await m.json()
    const f = c ? await c.match(FAILED) : null
    if (f) { const j = await f.json(); lastError = j.error; errorAt = j.t }
  } catch { want = false }
})()
async function setWant(w) {
  want = w
  const c = await caches.open(META)
  if (w) await c.put(OPTIN, new Response(JSON.stringify(w))); else await c.delete(OPTIN)
}
/** Remembers (or, with null, forgets) the fill's error. */
async function setFailed(error) {
  lastError = error
  errorAt = error ? Date.now() : 0
  try {
    const c = await caches.open(META)
    if (error) await c.put(FAILED, new Response(JSON.stringify({ error, t: errorAt }))); else await c.delete(FAILED)
  } catch {}
}
async function saveClients() {
  try { await (await caches.open(META)).put(CLIENTS, new Response(JSON.stringify(clientBuild))) } catch {}
}
async function noteClient(id, build) {
  if (!id || !build || clientBuild[id] === build) return
  clientBuild[id] = build
  await saveClients()
}
const groupsOf = (w) => new Set(['core', ...((w && w.groups) || [])])

// ------------------------------------------------------------------ the caches

let memo = null
/** The complete caches (a marker in them), newest first: [{ name, t, groups }]. */
function completeCaches() {
  if (!memo) {
    memo = (async () => {
      const out = []
      for (const name of await caches.keys()) {
        if (!BUILD.test(name)) continue
        try {
          const m = await (await caches.open(name)).match(DONE)
          if (m) out.push({ name, ...(await m.json()) })
        } catch {}
      }
      return out.sort((a, b) => b.t - a.t)
    })()
    memo.catch(() => { memo = null })
  }
  return memo
}
const forget = () => { memo = null }
const buildOfName = (name) => name.slice(PREFIX.length)

/** The cache key of a request of this site: its address without the query and the fragment, a folder as its index.html. */
function keyOf(url) {
  const u = new URL(url.href)
  u.search = ''
  u.hash = ''
  if (u.pathname.endsWith('/')) u.pathname += 'index.html'
  return u.href
}

/** Older builds' caches go once the current build's is complete, except those of a build a page that is open now is on. */
async function cleanup() {
  if (!CACHE) return
  await loaded
  const all = await completeCaches()
  if (!all.some((c) => c.name === CACHE)) return
  const open = await self.clients.matchAll({ type: 'window', includeUncontrolled: true })
  // (The map, workers' entries too, forgets what is gone.)
  const live = new Set((await self.clients.matchAll({ type: 'all', includeUncontrolled: true })).map((c) => c.id))
  let changed = false
  for (const id of Object.keys(clientBuild)) if (!live.has(id)) { delete clientBuild[id]; changed = true }
  if (changed) await saveClients()
  const used = new Set(open.map((c) => clientBuild[c.id]).filter(Boolean))
  for (const name of await caches.keys()) if (BUILD.test(name) && name !== CACHE && !used.has(buildOfName(name))) await caches.delete(name)
  forget()
}

// ------------------------------------------------------------------ the fill

/** The files being fetched by the fill right now (a page request for the same file waits for it instead of asking twice). */
const pending = new Map()
/** The running fill: { done, total, stop, paused, error }. */
let run = null
let lastError = null
let errorAt = 0
let filling = null
/** A fill asked for while another ends (after a stop, or with a group added): started when that one is over. */
let queued = null
/** Counts every start, stop and "off": a fill that is not the latest stops and removes what it stored. */
let gen = 0
/** The most a fill runs after one message (a worker is stopped some minutes after a message's work began). */
const SLICE_MS = 4 * 60 * 1000

/** The older complete builds' manifests, { url: hash }, with their caches. */
async function olderManifests() {
  const olders = []
  for (const c of await completeCaches()) {
    if (c.name === CACHE) continue
    try {
      const oc = await caches.open(c.name)
      const m = await oc.match(MANIFEST)
      if (m) olders.push({ cache: oc, files: await m.json() })
    } catch {}
  }
  return olders
}

async function doFill(groups, g) {
  const cache = await caches.open(CACHE)
  const wanted = groupsOf({ groups })
  const mark = await cache.match(DONE)
  if (mark) {
    const have = new Set((await mark.json()).groups || [])
    if ([...wanted].every((x) => x === 'core' || have.has(x))) return
  }
  const todo = [...ENTRIES].filter(([, f]) => wanted.has(f.g))
  const state = { done: 0, total: todo.reduce((n, [, f]) => n + f.s, 0), stop: false, paused: false, error: null, stored: 0, ctls: new Set() }
  run = state
  const t0 = Date.now()
  // The older complete builds' files with their hashes: what did not change is copied.
  const olders = await olderManifests()
  await cache.put(MANIFEST, new Response(JSON.stringify(Object.fromEntries([...ENTRIES].map(([u, f]) => [u, f.h])))))
  const queue = todo.slice()
  const stopped = () => state.stop || g !== gen
  const ends = () => state.paused || stopped() || !!state.error
  const fail = (e) => { if (!state.error) state.error = e && e.name === 'QuotaExceededError' ? 'space' : 'network' }
  const next = async () => {
    for (let item = queue.pop(); item && !ends(); item = queue.pop()) {
      if (Date.now() - t0 > SLICE_MS) { state.paused = true; break }
      const [u, f] = item
      try {
        if (await cache.match(u)) { state.done += f.s; continue }
        let copied = false
        for (const o of olders) {
          if (o.files[u] !== f.h) continue
          const r = await o.cache.match(u)
          if (r) { await cache.put(u, r); copied = true; break }
        }
        if (copied) { state.done += f.s; continue }
        // Another request is fetching it: wait, then look again (it may have failed); fetch it here if it is still missing.
        if (pending.has(u)) { await pending.get(u); if (await cache.match(u)) { state.done += f.s; continue } }
        if (stopped()) break
        // A file is given what is left of this slice: one that can't finish in it is not restarted for ever (see below).
        const ctl = new AbortController()
        state.ctls.add(ctl) // (a pause or a stop aborts what is being fetched)
        let late = false
        const timer = setTimeout(() => { late = true; ctl.abort() }, Math.max(1000, SLICE_MS - (Date.now() - t0)))
        const job = (async () => {
          const res = await fetch(new Request(u, { cache: 'no-cache' }), { signal: ctl.signal })
          if (!res.ok) throw new Error(String(res.status))
          await cache.put(u, res)
        })()
        pending.set(u, job.catch(() => {}))
        try { await job } catch (e) {
          // Paused or stopped while this file came in: not a failure; the file stays missing and is fetched again when the fill goes on.
          if (!late && (state.paused || stopped())) break
          if (!late) throw e
          // Out of time in the middle of a file. If nothing else was stored in this slice, this file alone does not fit one: say so and stop trying
          // (the whole file would start again every time); otherwise the next slice tries it again.
          if (state.stored === 0) state.error = 'slow'; else state.paused = true
          break
        } finally { clearTimeout(timer); state.ctls.delete(ctl); pending.delete(u) }
        state.stored++
        state.done += f.s
      } catch (e) { fail(e) }
    }
  }
  await Promise.all([next(), next()])
  if (run === state) run = null
  // Stopped (Cancel, "off", a newer start): what it stored goes, a partial cache is nothing.
  if (stopped()) {
    if (!(await cache.match(DONE))) await caches.delete(CACHE)
    forget()
    return
  }
  // A failure is kept (a worker that is stopped must not turn it into "paused"); a pause is not one.
  if (state.error) { await setFailed(state.error); return }
  if (state.paused) return
  // Every wanted file must really be in (a fetch cut short stores nothing) before the marker says so.
  const have = new Set((await cache.keys()).map((r) => r.url))
  if (!todo.every(([u]) => have.has(u))) { await setFailed('network'); return }
  const prev = mark ? (await mark.json()).groups || [] : []
  await cache.put(DONE, new Response(JSON.stringify({ t: Date.now(), groups: [...new Set([...prev, ...wanted])].filter((x) => x !== 'core') })))
  forget()
  await setFailed(null)
  await cleanup()
}

function startFill(groups) {
  if (!SHELL_OK) return
  const w = { groups: [...new Set(groups)] }
  // One fill at a time: a fill asked for while another is ending (a stop, "off" then "on", a group added) starts when that one is over.
  if (filling) { queued = w; return filling }
  const g = ++gen
  queued = null
  const me = setWant(w).then(() => setFailed(null)).then(() => (g === gen ? doFill(w.groups, g) : undefined)).catch((e) => setFailed(e && e.name === 'QuotaExceededError' ? 'space' : 'network')).finally(() => {
    // ("off" may have taken the place of this one: it starts the queued fill itself, after its own work.)
    if (filling !== me) return
    filling = null
    if (run && g === gen) run = null
    const q = queued
    queued = null
    if (q) startFill(q.groups)
  })
  filling = me
  return me
}

/** Pauses the running fill: the files it stored stay (Stop and "off" delete them); the page starts it again when the rule allows. */
function pauseFill() {
  if (!run) return
  run.paused = true
  // The files on their way are cut off now, not finished over a connection the rule no longer allows.
  for (const c of run.ctls) c.abort()
}

/** Stops a fill that is running or about to start (and whatever it has stored). */
function stopFill() {
  gen++
  queued = null
  if (run) { run.stop = true; for (const c of run.ctls) c.abort() }
}

/** What the page shows: the choice, the state of this build's cache, an older complete one, the fill's progress and error, the sizes, and what still has to be fetched. */
async function status() {
  await loaded
  const all = SHELL_OK ? await completeCaches() : []
  const cur = all.find((c) => c.name === CACHE)
  const wanted = groupsOf(want)
  const covers = !!cur && [...wanted].every((x) => x === 'core' || (cur.groups || []).includes(x))
  const sizes = {}
  for (const f of ENTRIES.values()) sizes[f.g] = (sizes[f.g] || 0) + f.s
  // What a fill would still fetch, by group: not stored in this build's cache and not an unchanged file of an older complete one.
  const need = { ...sizes }
  let started = false
  if (SHELL_OK && CACHE && await caches.has(CACHE)) {
    try {
      const cache = await caches.open(CACHE)
      const have = new Set((await cache.keys()).map((r) => r.url))
      started = have.has(MANIFEST)
      const olders = await olderManifests()
      for (const k of Object.keys(need)) need[k] = 0
      for (const [u, f] of ENTRIES) if (!have.has(u) && !olders.some((o) => o.files[u] === f.h)) need[f.g] = (need[f.g] || 0) + f.s
    } catch {}
  } else if (SHELL_OK) {
    try {
      const olders = await olderManifests()
      for (const k of Object.keys(need)) need[k] = 0
      for (const [u, f] of ENTRIES) if (!olders.some((o) => o.files[u] === f.h)) need[f.g] = (need[f.g] || 0) + f.s
    } catch {}
  }
  const filling = !!run && !run.paused
  return {
    supported: SHELL_OK, id: SHELL ? SHELL.id : null, optIn: !!want, groups: (want && want.groups) || [],
    // 'paused': a fill started and stopped part way (the worker was stopped, or its time was up): the page starts it again.
    current: covers ? 'complete' : filling ? 'filling' : started && !lastError && want ? 'paused' : 'none',
    older: all.some((c) => c.name !== CACHE),
    done: run ? run.done : 0, total: run ? run.total : 0, error: lastError, errorAt, sizes, need,
  }
}

self.addEventListener('message', (e) => {
  const d = e.data || {}
  const reply = (v) => { try { if (e.ports[0]) e.ports[0].postMessage(v) } catch {} }
  if (d.type === 'status') e.waitUntil(status().then(reply))
  else if (d.type === 'client') e.waitUntil(loaded.then(() => noteClient(e.source && e.source.id, d.build)).then(() => want && cleanup()).catch(() => {}))
  else if (d.type === 'fill') {
    const f = startFill(d.groups || [])
    if (f) e.waitUntil(f)
    e.waitUntil(loaded.then(() => new Promise((r) => setTimeout(r, 50))).then(status).then(reply))
  } else if (d.type === 'pause') {
    pauseFill()
    e.waitUntil(status().then(reply))
  } else if (d.type === 'stop') {
    stopFill()
    e.waitUntil(status().then(reply))
  } else if (d.type === 'off') {
    // "Off" is a job of its own in the line of fills: a fill asked for right after it (queued) starts only when its deletion is done.
    const prev = filling
    stopFill()
    const job = (async () => {
      try { await prev } catch {}
      await loaded
      await setWant(false)
      for (const name of await caches.keys()) if (BUILD.test(name)) await caches.delete(name)
      forget()
      await setFailed(null)
    })()
    const me = job.catch(() => {}).finally(() => {
      if (filling !== me) return
      filling = null
      const q = queued
      queued = null
      if (q) startFill(q.groups)
    })
    filling = me
    e.waitUntil(me.then(status).then(reply))
  } else if (d.type === 'cleanup') e.waitUntil(cleanup().catch(() => {}))
})

// ------------------------------------------------------------------ requests

self.addEventListener('fetch', (e) => {
  if (OTHER && e.request.url.startsWith(OTHER)) return
  const url = new URL(e.request.url)
  if (e.request.method !== 'POST' || !url.pathname.endsWith('/share')) return serve(e)
  e.respondWith((async () => {
    const back = new URL('./', self.registration.scope)
    try {
      const form = await e.request.formData()
      const file = [...form.getAll('video'), ...form.getAll('file')].find((f) => f && typeof f === 'object' && 'size' in f)
      if (file) {
        const cache = await caches.open(SHARE)
        await cache.put('shared-video', new Response(file, { headers: { 'content-type': file.type || 'video/mp4', 'x-name': encodeURIComponent(file.name || 'video.mp4') } }))
        back.searchParams.set('shared', '1')
      }
    } catch {}
    return Response.redirect(back.href, 303)
  })())
})

/** What a response from the cache or the network gets before the page sees it: the isolation headers. */
function isolated(res) {
  // Redirects and errors pass as they are (the redirect's target is fetched, and isolated, next).
  if (res.status === 0 || res.type === 'opaque' || res.type === 'opaqueredirect') return res
  const headers = new Headers(res.headers)
  headers.set('Cross-Origin-Opener-Policy', 'same-origin')
  headers.set('Cross-Origin-Embedder-Policy', COEP)
  headers.set('Cross-Origin-Resource-Policy', 'same-origin')
  return new Response(res.body, { status: res.status, statusText: res.statusText, headers })
}

/** The file from the cache of build [first] (a page of that build), else the newest complete cache that has it; { res, build } or null. */
async function fromCaches(key, first) {
  const all = await completeCaches()
  const order = first ? [...all.filter((c) => buildOfName(c.name) === first), ...all.filter((c) => buildOfName(c.name) !== first)] : all
  for (const c of order) {
    const hit = await (await caches.open(c.name)).match(key)
    if (hit) return { res: hit, build: buildOfName(c.name) }
  }
  return null
}

/** The first bytes within [ms], or 'slow' (the fetch goes on: [f] is still the answer to wait for). */
const within = (f, ms) => Promise.race([f, new Promise((r) => setTimeout(() => r('slow'), ms))])

/** The app shell while it is kept: the network first, the cache when there is no network, it is slow or fails, or the file is gone. */
async function shellFetch(e, r, url) {
  const key = keyOf(url)
  const doc = r.destination === 'document'
  // The page this request belongs to: which build it is (a worker's script takes its page's build).
  const mine = e.clientId && !doc ? clientBuild[e.clientId] : undefined
  if (e.resultingClientId && !doc && mine) void noteClient(e.resultingClientId, mine)
  // A page of an older build (it was served that build's index.html) gets that build's own unhashed files, never the new build's.
  // (Never for a page itself: a navigation is a new page, of whatever build the network or the cache gives it.)
  const older = !doc && mine && SHELL && mine !== SHELL.id && !/\/assets\//.test(new URL(key).pathname)
  if (older) {
    let own
    try { const c = (await completeCaches()).find((x) => buildOfName(x.name) === mine); if (c) own = await (await caches.open(c.name)).match(key) } catch {}
    if (own) return own
  }
  // The fill is fetching this very file: wait for it, then take it from this build's cache (asking twice at once can abort one of the two).
  if (pending.has(key)) {
    await pending.get(key)
    try { const hit = await (await caches.open(CACHE)).match(key); if (hit) return hit } catch {}
  }
  const cached = async () => {
    let hit = null
    try { hit = await fromCaches(key, mine) } catch {}
    if (hit && doc && e.resultingClientId) void noteClient(e.resultingClientId, hit.build)
    return hit ? hit.res : null
  }
  if (navigator.onLine === false) {
    const hit = await cached()
    if (hit) return hit
    throw new TypeError('offline')
  }
  const f = fetch(r)
  f.catch(() => {})
  let res = await within(f, doc ? 4000 : 8000).catch(() => null)
  if (res && res !== 'slow' && res.status < 400) return res
  // Slow, failed, or a 404 (the network says the file is gone: an older build's chunk): a complete cache that has it answers.
  const hit = await cached()
  if (hit) return hit
  // No cache has it: wait for the network as long as it takes (a slow link is not "offline").
  if (res === 'slow') return await f
  if (res) return res
  throw new TypeError('offline')
}

/**
 * The page and the workers' scripts of this site get the isolation headers (nothing else needs them); with "Keep the app for offline" on,
 * the shell's requests go through shellFetch.
 */
function serve(e) {
  const r = e.request
  if (r.cache === 'only-if-cached' && r.mode !== 'same-origin') return
  const url = new URL(r.url)
  const same = url.origin === self.location.origin
  const isolate = COEP === 'credentialless' && (r.destination === 'document' || r.destination === 'worker' || r.destination === 'sharedworker') && same
  const shellable = SHELL_OK && same && r.method === 'GET' && !r.headers.has('range') && r.url.startsWith(SCOPE)
  // Not kept (the person did not choose it): as before, only what needs the isolation headers is answered here.
  if (!isolate && !(shellable && want !== false)) return
  e.respondWith((async () => {
    if (shellable && want === null) await loaded
    const res = shellable && want ? await shellFetch(e, r, url) : await fetch(r)
    return isolate ? isolated(res) : res
  })())
}
