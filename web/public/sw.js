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
//  - Older builds' caches stay while a page that was open before this worker took over is still open, and
//    go once the current build's cache is complete.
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
const SHELL = /*SHELL*/null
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
// The pages open now were loaded before this version: their builds' caches stay while they are open.
let oldClients = new Set()
self.addEventListener('activate', (e) => e.waitUntil((async () => {
  await self.clients.claim()
  oldClients = new Set((await self.clients.matchAll({ type: 'window', includeUncontrolled: true })).map((c) => c.id))
  try { await loaded; if (want) await cleanup() } catch {}
})()))

// ------------------------------------------------------------------ the person's choice, kept in Cache Storage (a worker has no localStorage)

/** null: not read yet; false: off; { groups }: on, with the optional groups wanted. */
let want = null
const loaded = (async () => {
  try {
    const r = SHELL_OK ? await (await caches.open(META)).match(OPTIN) : null
    want = r ? await r.json() : false
  } catch { want = false }
})()
async function setWant(w) {
  want = w
  const c = await caches.open(META)
  if (w) await c.put(OPTIN, new Response(JSON.stringify(w))); else await c.delete(OPTIN)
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

/** The cache key of a request of this site: its address without the query and the fragment, a folder as its index.html. */
function keyOf(url) {
  const u = new URL(url.href)
  u.search = ''
  u.hash = ''
  if (u.pathname.endsWith('/')) u.pathname += 'index.html'
  return u.href
}

/** Older builds' caches go once the current build's is complete and no page that was open before this worker is open any more. */
async function cleanup() {
  if (!CACHE) return
  const all = await completeCaches()
  if (!all.some((c) => c.name === CACHE)) return
  const open = await self.clients.matchAll({ type: 'window', includeUncontrolled: true })
  if (open.some((c) => oldClients.has(c.id))) return
  for (const name of await caches.keys()) if (BUILD.test(name) && name !== CACHE) await caches.delete(name)
  forget()
}

// ------------------------------------------------------------------ the fill

/** The files being fetched by the fill right now (a page request for the same file waits for it instead of asking twice). */
const pending = new Map()
/** The running fill: { done, total, stop, error }. */
let run = null
let lastError = null
let filling = null

async function doFill(groups) {
  const cache = await caches.open(CACHE)
  const wanted = groupsOf({ groups })
  const mark = await cache.match(DONE)
  if (mark) {
    const have = new Set((await mark.json()).groups || [])
    if ([...wanted].every((g) => g === 'core' || have.has(g))) return
  }
  const todo = [...ENTRIES].filter(([, f]) => wanted.has(f.g))
  const state = { done: 0, total: todo.reduce((n, [, f]) => n + f.s, 0), stop: false, error: null }
  run = state
  lastError = null
  // The older complete builds' files with their hashes: what did not change is copied.
  const olders = []
  for (const c of await completeCaches()) {
    if (c.name === CACHE) continue
    try {
      const oc = await caches.open(c.name)
      const m = await oc.match(MANIFEST)
      if (m) olders.push({ cache: oc, files: await m.json() })
    } catch {}
  }
  await cache.put(MANIFEST, new Response(JSON.stringify(Object.fromEntries([...ENTRIES].map(([u, f]) => [u, f.h])))))
  const queue = todo.slice()
  const fail = (e) => { if (!state.error) state.error = e && e.name === 'QuotaExceededError' ? 'space' : 'network' }
  const next = async () => {
    for (let item = queue.pop(); item && !state.stop && !state.error; item = queue.pop()) {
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
        const job = (async () => {
          const res = await fetch(new Request(u, { cache: 'no-cache' }))
          if (!res.ok) throw new Error(String(res.status))
          await cache.put(u, res)
        })()
        pending.set(u, job.catch(() => {}))
        try { await job } finally { pending.delete(u) }
        state.done += f.s
      } catch (e) { fail(e) }
    }
  }
  await Promise.all([next(), next()])
  lastError = state.error
  run = null
  if (state.stop || state.error) return
  // Every wanted file must really be in (a fetch cut short stores nothing) before the marker says so.
  const have = new Set((await cache.keys()).map((r) => r.url))
  if (!todo.every(([u]) => have.has(u))) { lastError = 'network'; return }
  const prev = mark ? (await mark.json()).groups || [] : []
  await cache.put(DONE, new Response(JSON.stringify({ t: Date.now(), groups: [...new Set([...prev, ...wanted])].filter((g) => g !== 'core') })))
  forget()
  await cleanup()
}

function startFill(groups) {
  if (!SHELL_OK || filling) return
  const w = { groups: [...new Set(groups)] }
  filling = setWant(w).then(() => doFill(w.groups)).catch((e) => { lastError = e && e.name === 'QuotaExceededError' ? 'space' : 'network' }).finally(() => { filling = null; run = null })
  return filling
}

/** What the page shows: the choice, the state of this build's cache, an older complete one, the fill's progress and error, the sizes. */
async function status() {
  await loaded
  const all = SHELL_OK ? await completeCaches() : []
  const cur = all.find((c) => c.name === CACHE)
  const wanted = groupsOf(want)
  const covers = !!cur && [...wanted].every((g) => g === 'core' || (cur.groups || []).includes(g))
  const sizes = {}
  for (const f of ENTRIES.values()) sizes[f.g] = (sizes[f.g] || 0) + f.s
  return {
    supported: SHELL_OK, id: SHELL ? SHELL.id : null, optIn: !!want, groups: (want && want.groups) || [],
    current: covers ? 'complete' : run ? 'filling' : 'none', older: all.some((c) => c.name !== CACHE),
    done: run ? run.done : 0, total: run ? run.total : 0, error: lastError, sizes,
  }
}

self.addEventListener('message', (e) => {
  const d = e.data || {}
  const reply = (v) => { try { if (e.ports[0]) e.ports[0].postMessage(v) } catch {} }
  if (d.type === 'status') e.waitUntil(status().then(reply))
  else if (d.type === 'fill') {
    const f = startFill(d.groups || [])
    if (f) e.waitUntil(f)
    e.waitUntil(loaded.then(() => new Promise((r) => setTimeout(r, 50))).then(status).then(reply))
  } else if (d.type === 'stop') {
    if (run) run.stop = true
    e.waitUntil(status().then(reply))
  } else if (d.type === 'off') {
    e.waitUntil((async () => {
      if (run) run.stop = true
      await loaded
      await setWant(false)
      for (const name of await caches.keys()) if (BUILD.test(name)) await caches.delete(name)
      forget()
      lastError = null
      reply(await status())
    })())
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

/** [fetch], or a failure when no first bytes come within [ms] (the fetch itself goes on, unseen). */
function fetchWithin(r, ms) {
  const f = fetch(r)
  f.catch(() => {})
  return Promise.race([f, new Promise((_, no) => setTimeout(() => no(new Error('slow')), ms))])
}

/** The file from the newest complete cache that has it (an older build's index.html comes with that build's own files); undefined when none. */
async function fromCaches(key) {
  for (const c of await completeCaches()) {
    const hit = await (await caches.open(c.name)).match(key)
    if (hit) return hit
  }
  return undefined
}

/** The app shell while it is kept: the network first, the cache when there is no network, it fails or the file is gone. */
async function shellFetch(r, url) {
  const key = keyOf(url)
  // The fill is fetching this very file: wait for it, then take it from this build's cache (asking twice at once can abort one of the two).
  if (pending.has(key)) {
    await pending.get(key)
    try { const hit = await (await caches.open(CACHE)).match(key); if (hit) return hit } catch {}
  }
  let res = null
  if (navigator.onLine !== false) {
    try { res = await fetchWithin(r, r.destination === 'document' ? 4000 : 8000) } catch {}
    if (res && res.status < 400) return res
  }
  // A 404 is the network saying the file is gone (an older build's chunk): the older builds' caches still have it.
  let hit
  try { hit = await fromCaches(key) } catch {}
  if (hit) return hit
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
    const res = shellable && want ? await shellFetch(r, url) : await fetch(r)
    return isolate ? isolated(res) : res
  })())
}
