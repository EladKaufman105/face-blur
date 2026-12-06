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
