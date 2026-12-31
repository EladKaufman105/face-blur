// The hidden game: swipe over cartoon faces to pixelate them before they fall, over the settings page it was opened from.
// Settings imports this file only at the first tap on the version, so none of it is in the page's first download.
// The rules are lib/egg.ts (the app: ui/egg/); this file draws, listens and plays.
import { language, t } from '../../i18n'
import { Egg, LIVES, type Ev, type Thing } from '../../lib/egg'
import { storageKey } from '../../lib/channel'
import facesUrl from '../../../../shared/assets/game/faces.webp?url'
import animalsUrl from '../../../../shared/assets/game/animals.webp?url'
import { voice } from './sounds'
import './strings'
import './egg.css'

const TAU = Math.PI * 2, CELL = 13, SZ = 360
const rnd = (a: number, b: number) => a + Math.random() * (b - a)
const pick = <T>(a: T[]) => a[Math.floor(Math.random() * a.length)]
const newCanvas = (w: number, h: number) => { const c = document.createElement('canvas'); c.width = w; c.height = h; return c }

const store = {
  get(k: string) { try { return localStorage.getItem(storageKey(k)) } catch { return null } },
  set(k: string, v: string) { try { localStorage.setItem(storageKey(k), v) } catch {} },
}
const muted = () => store.get('eggMute') === '1'

/** A version row's tap: the next wooden note, nothing else. */
export function tapNote(ac: AudioContext | null, note: number) {
  if (ac && !muted()) voice(ac).note(note)
}

interface Face { img: HTMLCanvasElement; blur: HTMLCanvasElement; cols: string[] }

/** The mosaic: the sprite averaged down to a few blocks and drawn back without smoothing. */
function mosaic(src: HTMLCanvasElement, n = 10) {
  const s = newCanvas(n, n), c = s.getContext('2d', { willReadFrequently: true })!
  const mid = newCanvas(n * 4, n * 4), m = mid.getContext('2d')!
  c.imageSmoothingQuality = m.imageSmoothingQuality = 'high'
  m.drawImage(src, 0, 0, n * 4, n * 4)
  c.drawImage(mid, 0, 0, n, n)
  const d = c.getImageData(0, 0, n, n), cols: string[] = []
  for (let i = 0; i < d.data.length; i += 4) {
    const on = d.data[i + 3] > 95
    d.data[i + 3] = on ? 255 : 0
    if (on) cols.push(`rgb(${d.data[i]},${d.data[i + 1]},${d.data[i + 2]})`)
  }
  c.putImageData(d, 0, 0)
  const o = newCanvas(SZ, SZ), q = o.getContext('2d')!
  q.imageSmoothingEnabled = false
  q.drawImage(s, 0, 0, SZ, SZ)
  return { blur: o, cols }
}

const load = (src: string) => new Promise<HTMLImageElement>((ok, no) => { const i = new Image(); i.onload = () => ok(i); i.onerror = no; i.src = src })
const cell = (im: HTMLImageElement, i: number, cols: number) => {
  const c = newCanvas(SZ, SZ)
  c.getContext('2d')!.drawImage(im, (i % cols) * SZ, Math.floor(i / cols) * SZ, SZ, SZ, 0, 0, SZ, SZ)
  return c
}

const ICON = (d: string) => `<svg width="24" height="24" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">${d}</svg>`
const PAGE = `<canvas class="egg-stage"></canvas>
<div class="egg-hud">
 <div class="egg-score" aria-live="off">0</div>
 <div class="egg-lives" role="img"></div>
 <button type="button" class="egg-icon egg-mute">${ICON('<path d="M4 9.5v5h3.5L12 18.5v-13L7.5 9.5z" fill="currentColor"/><path class="wave" d="M15.5 9a4.2 4.2 0 0 1 0 6M18 6.5a7.8 7.8 0 0 1 0 11"/><path class="cross" d="M16 9.5l5 5M21 9.5l-5 5"/>')}</button>
 <button type="button" class="egg-icon egg-close">${ICON('<path d="M6 6l12 12M18 6L6 18"/>')}</button>
</div>
<section class="egg-panel egg-start">
 <h1></h1><p></p>
 <div class="egg-no"><canvas width="92" height="92"></canvas><canvas width="92" height="92"></canvas><span></span></div>
 <button type="button" class="egg-go egg-play"></button>
 <div class="egg-best"></div>
</section>
<section class="egg-panel egg-over" hidden>
 <h2></h2><p></p>
 <div class="egg-wall" aria-hidden="true"></div>
 <button type="button" class="egg-go egg-again"></button>
 <div class="egg-best"></div>
</section>
<section class="egg-panel egg-paused" hidden><h2></h2><button type="button" class="egg-go egg-resume"></button></section>`

let isOpen = false

/** The Escape that closed the game is still held: its repeats are not the page's (Settings would close too). */
function swallowHeldEscape() {
  const down = (e: KeyboardEvent) => {
    if (e.key !== 'Escape') return
    if (!e.repeat) return done()
    e.stopPropagation()
    e.preventDefault()
  }
  const up = (e: KeyboardEvent) => { if (e.key === 'Escape') done() }
  const done = () => { removeEventListener('keydown', down, true); removeEventListener('keyup', up, true) }
  addEventListener('keydown', down, true)
  addEventListener('keyup', up, true)
}

/** The theme as it is seen: "system" on a light device is light. */
const lightTheme = () => {
  const set = document.documentElement.dataset.theme
  return set === 'light' || (set === 'system' && matchMedia('(prefers-color-scheme: light)').matches)
}

/** The game over [under] (the settings page, blurred while it is there). X, Escape or Back close it (in a round, Escape and Back pause first). */
export function openEgg({ ac, under, onClose }: { ac: AudioContext | null; under: HTMLElement | null; onClose?: () => void }) {
  if (isOpen) return () => {}
  isOpen = true
  const calm = matchMedia('(prefers-reduced-motion: reduce)').matches
  const from = document.activeElement
  const root = document.createElement('div')
  root.className = 'egg'
  root.dir = language().dir
  root.setAttribute('role', 'dialog')
  root.setAttribute('aria-modal', 'true')
  root.setAttribute('aria-label', t('טשטש!'))
  root.innerHTML = PAGE
  const $ = <T extends HTMLElement = HTMLElement>(q: string) => root.querySelector<T>(q)!
  const cv = $<HTMLCanvasElement>('.egg-stage'), g = cv.getContext('2d')!
  cv.setAttribute('aria-label', t('שדה המשחק. מחליקים עם האצבע או עם העכבר על הפרצופים.'))
  $('h1').textContent = t('טשטש!')
  $('.egg-start p').textContent = t('החלק עם האצבע על הפרצופים לפני שהם בורחים.')
  $('.egg-no span').textContent = t('באלה לא נוגעים')
  $('.egg-play').textContent = t('שחק')
  $('.egg-again').textContent = t('עוד סיבוב')
  $('.egg-paused h2').textContent = t('הפסקה')
  $('.egg-resume').textContent = t('המשך')
  $('.egg-close').setAttribute('aria-label', t('סגור'))
  $('.egg-mute').setAttribute('aria-label', t('צליל'))
  document.body.append(root)
  const light = lightTheme()
  under?.classList.add('egg-under', ...(light ? ['egg-light'] : []))
  if (under) under.inert = true

  const egg = new Egg(Math.random, calm)
  // For tests/egggame.cjs, which plays a round: it is told where the faces are.
  ;(window as { __eggTest?: (e: Egg) => void }).__eggTest?.(egg)
  // ---------- sound ----------
  let loud = !muted(), lastBrush = 0
  const play = ac ? voice(ac) : null
  const snd = () => (loud ? play : null)
  const muteUi = () => {
    $('.egg-mute').setAttribute('aria-pressed', String(loud))
    root.querySelector<SVGElement>('.wave')!.style.display = loud ? '' : 'none'
    root.querySelector<SVGElement>('.cross')!.style.display = loud ? 'none' : ''
  }
  muteUi()

  // ---------- the pictures ----------
  let faces: Face[] = [], animals: HTMLCanvasElement[] = [], closed = false
  Promise.all([load(facesUrl), load(animalsUrl)]).then(([f, a]) => {
    if (closed) return
    faces = Array.from({ length: f.width / SZ * (f.height / SZ) }, (_, i) => { const img = cell(f, i, 5); return { img, ...mosaic(img) } })
    animals = [0, 1, 2].map((i) => cell(a, i, 3))
    root.querySelectorAll<HTMLCanvasElement>('.egg-no canvas').forEach((c, i) => c.getContext('2d')!.drawImage(animals[i], 0, 0, 92, 92))
  }).catch(() => {})
  const sprite = (o: Thing) => (o.kind === 'face' ? (o.done ? faces[o.face].blur : faces[o.face].img) : animals[o.kind === 'dog' ? 0 : o.kind === 'cat' ? 1 : 2])

  let W = 0, H = 0, D = 1
  const size = () => {
    const was = egg.mode
    D = Math.min(2, devicePixelRatio || 1)
    W = cv.clientWidth || innerWidth
    H = cv.clientHeight || innerHeight
    cv.width = W * D
    cv.height = H * D
    egg.resize(W, H)
    // A new size paused the round.
    if (was === 'play' && egg.mode === 'pause') showPaused()
  }
  let down: { x: number; y: number } | null = null
  const ro = new ResizeObserver(size)
  ro.observe(cv)
  size()

  // ---------- what is only seen ----------
  let bits: { x: number; y: number; vx: number; vy: number; c: string; s: number; t: number; l: number }[] = []
  let words: { x: number; y: number; text: string; col: string; s: number; t: number }[] = []
  let trail: { x: number; y: number; t: number }[] = []
  let best = Number(store.get('eggBest')) || 0
  const bestText = () => (best ? t('השיא שלך: %d', best) : '')
  $('.egg-start .egg-best').textContent = bestText()

  const say = (x: number, y: number, text: string, col = '#fff', s = 26) => words.push({ x: Math.max(70, Math.min(W - 70, x)), y: Math.max(110, y), text, col, s, t: 0 })
  const burst = (x: number, y: number, cols: string[], n: number, v: number) => {
    for (let i = 0; i < n; i++) {
      const a = rnd(0, TAU), s = rnd(0.3, 1) * v
      bits.push({ x, y, vx: Math.cos(a) * s, vy: Math.sin(a) * s - v * 0.3, c: pick(cols), s: rnd(6, 13), t: 0, l: rnd(0.4, 0.8) })
    }
  }
  function hud() {
    $('.egg-score').textContent = String(egg.score)
    const l = $('.egg-lives')
    if (l.dataset.lives === String(egg.lives) || !faces.length) return
    l.dataset.lives = String(egg.lives)
    l.replaceChildren(...[faces[3], faces[1], faces[6]].map((s, i) => {
      const c = newCanvas(88, 88), out = i < LIVES - egg.lives
      c.className = out ? 'out' : ''
      c.getContext('2d')!.drawImage(out ? s.img : s.blur, -2, -2, 92, 92)
      return c
    }))
    l.setAttribute('aria-label', t('חיים: %d', Math.max(0, egg.lives)))
  }

  let overTimer = 0
  function finish() {
    const top = egg.score > best, n = egg.wall.length
    if (top) { best = egg.score; store.set('eggBest', String(best)) }
    $('.egg-over h2').textContent = top && n > 5 ? t('שיא חדש!') : t('נחשפת!')
    $('.egg-over p').textContent = (n === 0 ? t('לא טשטשת אף פרצוף.') : n === 1 ? t('טשטשת פרצוף אחד.') : t('טשטשת %d פרצופים.', n))
      + (egg.score > n ? ' ' + t('עם הבונוס: %d נקודות.', egg.score) : '')
    $('.egg-wall').replaceChildren(...egg.wall.slice(-12).map((f) => { const c = newCanvas(88, 88); c.getContext('2d')!.drawImage(faces[f].blur, 0, 0, 88, 88); return c }))
    $('.egg-over .egg-best').textContent = bestText()
    overTimer = window.setTimeout(() => {
      $('.egg-over').hidden = false
      $('.egg-hud').classList.remove('playing')
      $('.egg-again').focus({ preventScroll: true })
    }, calm ? 0 : 700)
  }

  function on(events: Ev[]) {
    for (const e of events) {
      if (e.e === 'hide') {
        snd()?.crumble()
        snd()?.note(e.streak)
        burst(e.x, e.y, faces[e.face].cols, 14, egg.r * 7)
        say(e.x, e.y - e.r, pick([t('טשש!'), t('טושטש!'), t('פףף!')]), e.streak > 1 ? '#FFC53D' : '#fff', 20 + Math.min(e.streak + 1, 6) * 3)
        navigator.vibrate?.(12)
      } else if (e.e === 'magic') {
        snd()?.magic()
        burst(e.x, e.y, ['#3DDCFF', '#8B6CFF', '#fff'], 30, egg.r * 10)
        say(e.x, e.y, t('טשטוש לכולם!'), '#3DDCFF', 30)
      } else if (e.e === 'animal') {
        snd()?.[e.kind]()
        say(e.x, H * 0.72, e.kind === 'dog' ? pick([t('זה כלב!'), t('הכלב לא ביקש צנזורה')]) : pick([t('זה חתול!'), t('החתול של השכונה')]), '#FFD9E1', 24)
      } else if (e.e === 'miss') {
        snd()?.miss()
        say(e.x, H * 0.72, t('צולם!'), '#FFD9E1', 24)
      } else if (e.e === 'combo') {
        say(W / 2, H * 0.34, t('%d בהחלקה אחת! +%d', e.n, e.n), '#FFC53D', 32)
        snd()?.combo(e.n)
      } else {
        snd()?.end()
        finish()
      }
    }
    if (events.length) hud()
  }

  // ---------- the buttons ----------
  const wake = () => { ac?.resume().catch(() => {}) }
  const begin = () => {
    if (!faces.length) return
    wake()
    guard()
    clearTimeout(overTimer)
    bits = []; words = []; trail = []
    egg.begin()
    for (const p of ['.egg-start', '.egg-over', '.egg-paused']) $(p).hidden = true
    $('.egg-hud').classList.add('playing')
    delete $('.egg-lives').dataset.lives
    hud()
  }
  const resume = () => { wake(); guard(); egg.resume(); $('.egg-paused').hidden = true }
  function showPaused() {
    down = null
    $('.egg-paused').hidden = false
    $('.egg-resume').focus({ preventScroll: true })
  }
  const pause = () => {
    if (egg.mode !== 'play') return
    egg.pause()
    showPaused()
  }
  $('.egg-play').onclick = begin
  $('.egg-again').onclick = begin
  $('.egg-resume').onclick = resume
  $('.egg-mute').onclick = () => { loud = !loud; wake(); muteUi(); store.set('eggMute', loud ? '0' : '1') }
  const hidden = () => { if (document.hidden) pause() }
  document.addEventListener('visibilitychange', hidden)

  // ---------- the finger: every move is a stroke; what the stroke crosses is blurred ----------
  cv.addEventListener('pointerdown', (e) => {
    if (!e.isPrimary) return
    wake()
    down = { x: e.clientX, y: e.clientY }
    try { cv.setPointerCapture(e.pointerId) } catch {}
  })
  cv.addEventListener('pointermove', (e) => {
    if (!down || !e.isPrimary) return
    const all = e.getCoalescedEvents?.()
    for (const m of all?.length ? all : [e]) {
      const x = m.clientX, y = m.clientY, far = Math.hypot(x - down.x, y - down.y)
      if (far < 3) continue
      const n = Math.ceil(far / 9)
      if (egg.mode === 'play' && far > 9 && performance.now() - lastBrush >= 170) { lastBrush = performance.now(); snd()?.brush() }
      for (let i = 1; i <= n; i++) trail.push({ x: down.x + (x - down.x) * i / n, y: down.y + (y - down.y) * i / n, t: 0 })
      on(egg.swipe(down.x, down.y, x, y))
      down = { x, y }
    }
  })
  for (const n of ['pointerup', 'pointercancel']) cv.addEventListener(n, (e) => { if ((e as PointerEvent).isPrimary) down = null })

  // ---------- the frame ----------
  // In the light theme the veil is the app's deep indigo (Night), so the game looks as it does in the dark one.
  const [veil, dim] = light ? ['43,30,102', 0.88] : ['11,13,28', 0.12]
  function step(dt: number) {
    for (const p of trail) p.t += dt
    while (trail.length && (trail[0].t > 0.26 || trail.length > 260)) trail.shift()
    for (const w of words) w.t += dt
    words = words.filter((w) => w.t < 0.9)
    for (const b of bits) { b.t += dt; b.vy += H * 1.25 * 0.8 * dt; b.x += b.vx * dt; b.y += b.vy * dt }
    bits = bits.filter((b) => b.t < b.l)
    if (!faces.length) return
    on(egg.step(dt))
    if (egg.open >= 1) $('.egg-start').classList.add('in')
  }
  function draw() {
    g.setTransform(D, 0, 0, D, 0, 0)
    g.clearRect(0, 0, W, H)
    g.fillStyle = `rgba(${veil},${dim * Math.max(0, Math.min(1, egg.open))})`
    g.fillRect(0, 0, W, H)
    const s = egg.shake > 0 ? egg.shake * 26 : 0
    g.save()
    if (s) g.translate(rnd(-s, s) * 0.5, rnd(-s, s) * 0.5)
    g.imageSmoothingEnabled = true
    for (const o of egg.things) {
      const z = o.r * (o.kind === 'face' ? 2.72 : 2.2) * (1 + o.pop * 1.8)
      g.save()
      g.translate(o.x, o.y)
      g.rotate(o.done && o.kind === 'face' ? o.a * 0.35 : o.a)
      g.drawImage(sprite(o), -z / 2, -z / 2, z, z)
      g.restore()
    }
    for (const b of bits) { g.globalAlpha = 1 - b.t / b.l; g.fillStyle = b.c; g.fillRect(b.x - b.s / 2, b.y - b.s / 2, b.s, b.s) }
    // The stroke is a mosaic too: blocks on a grid.
    const cells = new Map<number, [number, number, number]>()
    for (const p of trail) {
      const f = 1 - p.t / 0.26, w = f * 15
      for (let x = -w; x <= w; x += CELL) for (let y = -w; y <= w; y += CELL) {
        if (x * x + y * y > w * w + 1) continue
        const cx = Math.floor((p.x + x) / CELL), cy = Math.floor((p.y + y) / CELL), k = cx * 4096 + cy, v = cells.get(k)
        if (!v || v[2] < f) cells.set(k, [cx, cy, f])
      }
    }
    for (const [x, y, f] of cells.values()) {
      g.globalAlpha = Math.max(0, f) * 0.95
      g.fillStyle = (x * 7 + y * 13) % 5 === 0 ? '#3DDCFF' : (x * 5 + y * 3) % 4 === 0 ? '#CFE9FF' : '#fff'
      g.fillRect(x * CELL, y * CELL, CELL - 1, CELL - 1)
    }
    g.textAlign = 'center'
    g.lineJoin = 'round'
    g.direction = language().dir
    for (const w of words) {
      const k = Math.min(1, w.t / 0.09)
      g.globalAlpha = Math.max(0, Math.min(1, (0.9 - w.t) * 4))
      g.font = `800 ${w.s * (0.6 + 0.4 * k)}px 'Allo Hebrew', 'ONIT Arabic', system-ui, sans-serif`
      g.lineWidth = 6
      g.strokeStyle = 'rgba(11,13,28,.75)'
      g.strokeText(w.text, w.x, w.y - w.t * 36)
      g.fillStyle = w.col
      g.fillText(w.text, w.x, w.y - w.t * 36)
    }
    g.globalAlpha = 1
    g.restore()
    if (egg.flash > 0) { g.fillStyle = `rgba(255,255,255,${egg.flash})`; g.fillRect(0, 0, W, H) }
  }
  let last = 0, raf = requestAnimationFrame(function frame(now) {
    const dt = last ? Math.max(0, Math.min(0.033, (now - last) / 1000)) : 0
    last = now
    step(dt)
    draw()
    raf = requestAnimationFrame(frame)
  })

  // ---------- leaving: everything is let go ----------
  // Back is a step in the browser's history. The game has one from the tap that opened it, and a second from the press of
  // Play or Resume: Back takes the second to pause and the first to close. Steps are only added inside a press: one added
  // without it (from popstate, say) makes Chrome skip the page's own step, and the next Back would leave the site.
  const depth = () => Number((history.state as { onitEgg?: number } | null)?.onitEgg) || 0
  const addStep = (n: number) => { try { history.pushState({ onitEgg: n }, '') } catch {} }
  function guard() { if (depth() === 1) addStep(2) }
  /** The round is over and its end card is not up yet. */
  const ending = () => egg.mode === 'over' && $('.egg-over').hidden
  function close() {
    if (closed) return
    closed = true
    isOpen = false
    cancelAnimationFrame(raf)
    clearTimeout(overTimer)
    ro.disconnect()
    removeEventListener('keydown', key, true)
    removeEventListener('popstate', pop, true)
    document.removeEventListener('visibilitychange', hidden)
    root.remove()
    under?.classList.remove('egg-under', 'egg-light')
    if (under) under.inert = false
    ac?.close().catch(() => {})
    faces = []
    animals = []
    if (from instanceof HTMLElement && from.isConnected) { try { from.focus({ preventScroll: true }) } catch {} }
    onClose?.()
    // The steps added for Back that are still there are taken off.
    const left = depth()
    if (left) { try { history.go(-left) } catch {} }
  }
  // Every key is the game's while it is open (the page under it has its own shortcuts and its own Escape).
  function key(e: KeyboardEvent) {
    e.stopPropagation()
    if (e.key !== 'Escape') return
    e.preventDefault()
    // In a round the first one only pauses; between the last life and the end card it does nothing.
    if (e.repeat || ending()) return
    if (egg.mode === 'play') return pause()
    close()
    swallowHeldEscape()
  }
  // Back the same way (on a phone it is also a swipe from the edge).
  const pop = () => {
    // The game's first step is gone too: nothing left to stand on.
    if (!depth()) return close()
    if (egg.mode === 'play') return pause()
    if (!ending()) close()
  }
  addEventListener('keydown', key, true)
  addEventListener('popstate', pop, true)
  addStep(1)
  $('.egg-close').onclick = () => close()
  $('.egg-play').focus({ preventScroll: true })
  return () => close()
}
