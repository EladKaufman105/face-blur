// ONIT's service worker does three things. It receives a video shared to the installed app (the Web
// Share Target, as sharing from the gallery to the Android app) and hands it to the page. It
// makes the page cross-origin isolated: GitHub Pages can't send the COOP / COEP headers, so this
// adds them to the page and to the workers' scripts (see lib/isolation.ts). Isolation is what lets
// WebAssembly use several threads (speech recognition is about as many times faster as the phone has
// big cores). And it keeps the app itself for offline use (the app shell, below). Nothing of the
// person's is cached and nothing leaves the device; every other request goes to the network as usual.
//
// The app shell: the build lists its own files (vite.config.ts puts the list and a version, SHELL, into this
// file), and they are kept in Cache Storage, in a cache named for the build. A page loaded once opens with no
// connection: files are served from the cache first and fetched from the network when they are not in it. The
// models the speech recognition downloads are not here: Transformers.js keeps those in its own cache
// ("transformers-cache", see lib/modeldl.ts). A cached page, script or worker still gets the isolation headers below.
//
// The beta web app (beta/ under the release) registers its own copy as sw.js?channel=beta, scoped
// to beta/. The two share Cache Storage (one origin), so each uses its own cache names, and the
// release's worker leaves everything under beta/ alone.
const BETA = new URL(self.location.href).searchParams.get('channel') === 'beta'
const SHARE = BETA ? 'onit-beta-share' : 'onit-share'
// The page says which COEP its browser knows (?coep=). Only "credentialless" (Chromium) isolates:
// it lets the cross-origin downloads (the speech models) work without the host's cooperation.
// Every other value, or none, is "off": the worker then only serves the share target and the app shell and
// touches nothing else (WebKit and Firefox are left alone on purpose).
const COEP = new URL(self.location.href).searchParams.get('coep') === 'credentialless' ? 'credentialless' : 'off'
const OTHER = BETA ? null : new URL('beta/', self.registration.scope).href

// The build's file list and version ({ id, files }), written at build time; null while developing (nothing is cached then).
const SHELL = /*SHELL*/null
const SCOPE = self.registration.scope
const PREFIX = BETA ? 'onit-beta-shell-' : 'onit-shell-'
const CACHE = SHELL ? PREFIX + SHELL.id : null
/** Written last, when every file of the list is in the cache: the page asks for it (lib/offline.ts) to say "ready offline". */
const DONE = SCOPE + 'shell-complete'
const FILES = new Set((SHELL ? SHELL.files : []).map((f) => new URL(f, SCOPE).href))

// A new version takes over at once (the page is isolated by the version it loads with).
self.addEventListener('install', () => self.skipWaiting())
self.addEventListener('activate', (e) => e.waitUntil(self.clients.claim()))

let filling = null
let known = false
/** Puts every file of the list that isn't there into this build's cache (two at a time, after the page asked: it must not compete with the page's own loading); when all are, marks it complete and drops the older builds' caches. */
function fill() {
  if (!CACHE || known) return Promise.resolve()
  if (!filling) filling = doFill().catch(() => {}).finally(() => { filling = null })
  return filling
}
/** The files being fetched into the cache right now (by [fill] or by a request that wasn't in it): one fetch of a file at a time, so nothing asks the network for the same file twice at once. */
const pending = new Map()
async function doFill() {
  const cache = await caches.open(CACHE)
  if (await cache.match(DONE)) { known = true; return }
  const todo = [...FILES]
  let ok = true
  const next = async () => {
    for (let u = todo.pop(); u; u = todo.pop()) {
      try {
        if (await cache.match(u)) continue
        if (pending.has(u)) { await pending.get(u); continue }
        const job = (async () => {
          const res = await fetch(new Request(u, { cache: 'no-cache' }))
          if (!res.ok) throw new Error(String(res.status))
          await cache.put(u, res)
        })()
        pending.set(u, job.catch(() => {}))
        try { await job } finally { pending.delete(u) }
      } catch { ok = false }
    }
  }
  await Promise.all([next(), next()])
  if (!ok) return
  await cache.put(DONE, new Response('1'))
  known = true
  for (const name of await caches.keys()) if (name.startsWith(PREFIX) && name !== CACHE) await caches.delete(name)
}
// The page asks for it a few seconds after it has loaded, on every visit (a worker that was stopped part way continues).
self.addEventListener('message', (e) => { if (e.data === 'onit-shell') e.waitUntil(fill()) })

self.addEventListener('fetch', (e) => {
  if (OTHER && e.request.url.startsWith(OTHER)) return
  const url = new URL(e.request.url)
  if (e.request.method !== 'POST' || !url.pathname.endsWith('/share')) {
    return serve(e)
  }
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

/** The cache key of a request of the shell: its address without the query and the fragment, a folder as its index.html; null for anything that isn't one of the build's files. */
function shellKey(url) {
  if (url.origin !== self.location.origin) return null
  const u = new URL(url.href)
  u.search = ''
  u.hash = ''
  if (u.pathname.endsWith('/')) u.pathname += 'index.html'
  return FILES.has(u.href) ? u.href : null
}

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

/** A file of the shell from this build's cache, else (no network either) from an older build's. */
async function fromCache(key, anyBuild) {
  const own = await (await caches.open(CACHE)).match(key)
  if (own || !anyBuild) return own
  for (const name of await caches.keys()) {
    if (!name.startsWith(PREFIX) || name === CACHE) continue
    const old = await (await caches.open(name)).match(key)
    if (old) return old
  }
  return undefined
}

/**
 * The page and the workers' scripts of this site get the isolation headers (nothing else needs them); the files of the
 * shell are served from the cache first, and from the network when they aren't in it (then kept for the next time).
 */
function serve(e) {
  const r = e.request
  if (r.cache === 'only-if-cached' && r.mode !== 'same-origin') return
  const url = new URL(r.url)
  const worker = r.destination === 'worker' || r.destination === 'sharedworker'
  const isolate = COEP === 'credentialless' && (r.destination === 'document' || worker) && url.origin === self.location.origin
  const key = CACHE && r.method === 'GET' && !r.headers.has('range') ? shellKey(url) : null
  // Without isolation (WebKit, Firefox) the shell is served as above except a worker's script while online: WebKit
  // can't start module workers in parallel when the worker answers for them, so there it only answers with no connection.
  const cached = key && (COEP === 'credentialless' || !worker || navigator.onLine === false)
  if (!isolate && !cached) return
  e.respondWith((async () => {
    let res
    if (cached) {
      try { res = await fromCache(key, false) } catch {}
      // The page itself is looked at again in the background (a later visit has the new one); the other files are named by their content or change with the build.
      if (res && r.destination === 'document' && navigator.onLine !== false) {
        e.waitUntil(fetch(new Request(r.url, { cache: 'no-cache' })).then(async (fresh) => { if (fresh.ok) await (await caches.open(CACHE)).put(key, fresh) }).catch(() => {}))
      }
    }
    // The file is being fetched into the cache right now: wait for that, not a second request for it.
    if (!res && cached && pending.has(key)) {
      try { await pending.get(key); res = await fromCache(key, false) } catch {}
    }
    if (!res) {
      // Marked as being fetched before the request goes out (the fill of the cache skips it or waits for it).
      let release = null
      if (cached && !pending.has(key)) pending.set(key, new Promise((ok) => { release = () => { pending.delete(key); ok() } }))
      try {
        res = await fetch(r)
        // A file the new build no longer has (a page of the older build still open asks for it): the older build's copy, while it is kept.
        let older = false
        if (cached && res.status === 404) { try { const o = await fromCache(key, true); if (o) { res = o; older = true } } catch {} }
        if (release && !older && res.status === 200 && !res.redirected) {
          const copy = res.clone()
          const done = release
          release = null
          e.waitUntil(caches.open(CACHE).then((c) => c.put(key, copy)).catch(() => {}).finally(done))
        }
      } catch (err) {
        // No connection: an older build's copy is better than nothing.
        if (cached) { try { res = await fromCache(key, true) } catch {} }
        if (!res) throw err
      } finally {
        if (release) release()
      }
    }
    return isolate ? isolated(res) : res
  })())
}
