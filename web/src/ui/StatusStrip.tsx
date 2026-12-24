import { useEffect, useLayoutEffect, useRef, useState } from 'preact/hooks'
import { t } from '../i18n'
import { sortedTasks, TASK_GROUP, tasks, type Task } from '../lib/tasks'
import { CloseIcon, FacesLineIcon, ShieldAlertIcon, ShieldLineIcon, WarnLineIcon } from './icons'
import { TaskIcon } from './TaskIcon'
import './tasks-en'

/** What the face blur is doing, as the status strip under the video says it. */
export type BlurStatus =
  /** Never turned on: neutral, no warning. */
  | { kind: 'off' }
  /** Faces are being looked for (0..1). */
  | { kind: 'detecting'; progress: number; /** The detector is still being made (its files and models load): nothing is found yet. */ preparing?: boolean; /** Which of its two steps (1..2; 0: not known yet). */ step?: number; /** The last step, finding which faces are the same person: progress is its own. */ grouping?: boolean }
  /** Blur is on and every face found is covered. */
  | { kind: 'ok'; blurred: number; total: number }
  /** Blur is on, and something is for the person to look at (persistent). */
  | { kind: 'check'; text: string; action: string; /** A notice the person can close. */ close?: boolean; /** Suspected holes (lib/holes.ts): the action goes from place to place. */ holes?: boolean; /** Which places those are: a notice about other places is another notice. */ places?: string }
  /** Blur is on, and faces would show in the export (persistent, with the one fix). */
  | { kind: 'blocked'; text: string; action: string }

/** One task as a line of the strip: its animated icon in its feature's color, the big percent (none when it has none), what it does, and Cancel. */
function TaskLine({ task }: { task: Task }) {
  const pct = task.progress === null ? null : Math.min(99, Math.floor(task.progress * 100))
  return (
    <>
      {/* One line where all fit whole; else the hint takes its own line under the rest, from the card's start, inside the same height. */}
      <span class="ss-body">
        <span class="ss-head">
          <span class="ss-ic"><TaskIcon kind={task.kind} /></span>
          {pct !== null && <bdi dir="ltr" class="ss-pct num">{pct}%</bdi>}
          <span class="ss-label">{task.label}</span>
        </span>
        {task.hint && <span class="ss-hint">{task.hint}</span>}
      </span>
      {task.onCancel && <button class="ss-btn status-cancel" onClick={task.onCancel}>{t('ביטול')}</button>}
    </>
  )
}

/** How far a finger or a mouse moves (px) before it is a drag of the front card. */
const SLOP = 6
/** An offset under this (px) is a card at rest: it looks still, so it takes a click and a swipe either way. */
const REST = 1
/** How much of the card's height it has to go before letting go sends it away. */
const FAR = 0.4
/** The room between the card that leaves and the one that arrives (px): a card's way is its height and this. Shrunk as they are, they show 8 between them at the most. */
const GAP = 5.5
/** How much smaller two moving cards get, half way. */
const SHRINK = 0.05
/** How much narrower at each side a card is down where the edges show (the edges' own inset), and over how much of the way the edges make way for the moving cards. */
const EDGE_INSET = 8
const EDGES_GO = 6
/** Past a card's way the finger moves the arriving card no more than this (px; never more than the gap between cards). */
const RUBBER = 5.5
/** A release this fast (px a second) sends the card away however short the drag. */
const FLING = 400
/** The spring a card settles with: critically damped (no overshoot), there in about 300 ms (the app's stiffness). */
const OMEGA = Math.sqrt(600)
const SETTLED = 0.5
/** With motion reduced a card does not slide: the new one fades in over this long (ms). */
const FADE_MS = 150

/**
 * Where the deck stands (kept outside the render: the finger and the animations move it, and the cards are painted from it at once). Up and down only, like a stack of widgets:
 * [y] is the front card's offset, the card joined to it on the side it came from lies against it. A card sent away is the back one at once: the offset is counted from the
 * arriving card, the picture stays as it was, and every motion left is that card settling at 0, so a new finger takes over wherever the cards are.
 */
type Deck = {
  ids: string[]
  cur: string
  y: number
  /** Past a card's way: how far the arriving card gives. */
  rub: number
  held: boolean
  /** The card the front one came from, on the side ([leftSide]) it went to: joined to it while it settles. */
  left: string | null
  leftSide: number
  /** Reduced motion: the card fading out over the new front one, and how much of it is left. */
  fading: string | null
  fade: number
  /** Grows when the card a finger holds is taken from under it: that finger's gesture is over. */
  gesture: number
  frame: number
  /** A task that came to lead while a finger or a moving card had the deck. */
  lead: string | null
  /** The pointer now down (or last down) dragged the deck or caught it moving: its own click is not a press of a button. */
  swiped: boolean
}

/**
 * Several tasks at once: a deck. The front card is as wide as the strip; the next one really lies under it, a slim edge of it showing below (two edges from three
 * tasks on). Up and down only: the front card and the one joined to it move with the finger, inside the strip (up brings the next from below, down the previous from
 * above), round and round. A sideways drag is not the deck's, and no drag from the strip scrolls the page. The up and down arrow keys do the same. All the cards share
 * one height, so nothing under or over the strip moves. Nothing here is ever empty: the card joined to the front one is painted in the same step that moves it.
 */
function TaskStack({ cards, lead }: { cards: Task[]; lead: boolean }) {
  const ids = cards.map((c) => c.id)
  const [, setTick] = useState(0)
  const draw = () => setTick((v) => v + 1)
  const ref = useRef<Deck>({ ids, cur: ids[0], y: 0, rub: 0, held: false, left: null, leftSide: 0, fading: null, fade: 0, gesture: 0, frame: 0, lead: null, swiped: false })
  const d = ref.current
  const viewRef = useRef<HTMLDivElement>(null)
  const stripRef = useRef<HTMLDivElement>(null)
  const leadId = useRef(ids[0])
  // Whether the focus was inside the cards when the card changed: it is gone to the page by the time the new card is drawn (the card it was in went inert), so it is noted here and given back to the strip after the draw.
  const refocus = useRef(false)

  const still = () => matchMedia('(prefers-reduced-motion: reduce)').matches
  const neighbour = (step: number) => d.ids[(((Math.max(0, d.ids.indexOf(d.cur)) + step) % d.ids.length) + d.ids.length) % d.ids.length]
  // The card joined to the front one: below it (the next) once it moved up, above it (the previous) once it moved down.
  const under = () => (d.left !== null && Math.sign(d.y) === d.leftSide && d.left !== d.cur && d.ids.includes(d.left) ? d.left : neighbour(d.y > 0 ? -1 : 1))
  /** How far a card goes to make way for the next: its height and the gap. */
  const travel = () => (viewRef.current?.clientHeight ? viewRef.current.clientHeight + GAP : 0)

  /** Puts the cards where [d] says they are. */
  const paint = () => {
    const view = viewRef.current
    if (!view) return
    const way = travel()
    const H = view.clientHeight
    const W = view.clientWidth || 1
    const below = under()
    const far = way ? Math.abs(d.y) / way : 0
    // A little smaller half way.
    const small = 1 - SHRINK * Math.sin(Math.PI * far)
    // Past the way, only the card that has arrived gives.
    const arriving = d.y === 0 ? d.cur : Math.abs(d.y) >= way ? below : null
    view.toggleAttribute('data-moving', d.y !== 0)
    stripRef.current?.style.setProperty('--edges', String(1 - Math.max(0, Math.min(1, Math.min(Math.abs(d.y), way - Math.abs(d.y)) / EDGES_GO))))
    for (const el of view.children as unknown as HTMLElement[]) {
      const id = el.dataset.id!
      const role = id === d.cur ? 'front' : id === d.fading ? 'fading' : d.y !== 0 && id === below ? 'under' : 'back'
      el.dataset.role = role
      const at = (role === 'front' ? d.y : role === 'under' ? d.y - Math.sign(d.y) * way : 0) + (id === arriving ? d.rub : 0)
      // Down where the edges show, a card is as narrow and as dim as they are: it comes up from among them.
      const low = (role === 'front' || role === 'under') && way > H / 2 ? Math.max(0, Math.min(1, (at - H / 2) / (way - H / 2))) : 0
      el.style.transform = (role === 'front' || role === 'under') && (d.y !== 0 || d.rub !== 0) ? `translateY(${at}px) scale(${small * (1 - (2 * EDGE_INSET * low) / W)}, ${small})` : ''
      el.style.opacity = role === 'fading' ? String(d.fade) : ''
      el.style.setProperty('--low', `${low * 100}%`)
    }
  }
  const stop = () => { cancelAnimationFrame(d.frame); d.frame = 0; d.fading = null }
  const note = () => { const a = document.activeElement; refocus.current = !!a && !!viewRef.current?.contains(a) }
  const rest = () => { stop(); d.left = null; d.y = 0; d.rub = 0 }
  const lastLead = () => {
    const to = d.lead
    if (to === null || d.held || d.y !== 0 || d.rub !== 0 || d.fading !== null) return
    d.lead = null
    if (d.ids.includes(to)) go(to, true)
  }
  /** The front card goes home from where it is, on a soft spring that does not pass it, keeping the finger's [velocity] (px a second). */
  const settle = (velocity: number) => {
    stop()
    const y0 = d.y, r0 = d.rub
    const side = Math.sign(y0)
    const v = -side * velocity > OMEGA * Math.abs(y0) ? -side * OMEGA * Math.abs(y0) : velocity
    const spring = (x: number, v0: number, t: number) => (x + (v0 + OMEGA * x) * t) * Math.exp(-OMEGA * t)
    let t0 = -1
    const step = (now: number) => {
      if (t0 < 0) t0 = now - 16
      const t = (now - t0) / 1000
      d.y = spring(y0, v, t)
      d.rub = spring(r0, 0, t)
      const done = Math.abs(d.y) < SETTLED && Math.abs(d.rub) < SETTLED
      if (done) { d.y = 0; d.rub = 0; d.left = null; d.frame = 0 }
      paint()
      if (!done) d.frame = requestAnimationFrame(step)
      else lastLead()
    }
    d.frame = requestAnimationFrame(step)
  }
  /** [to] is the front card from now on; [offset] is where it is, so that nothing on screen moves. */
  const turn = (to: string, offset: number) => {
    note()
    d.left = d.cur
    d.leftSide = Math.sign(offset)
    d.cur = to
    d.y = offset
    paint(); draw()
  }
  /** Reduced motion: [to] is in front at once, the card before it fading away over it. Nothing slides. */
  const crossfade = (to: string) => {
    const from = d.cur
    rest()
    note()
    d.cur = to
    d.fading = from
    d.fade = 1
    paint(); draw()
    let t0 = -1
    const step = (now: number) => {
      if (t0 < 0) t0 = now
      d.fade = Math.max(0, 1 - (now - t0) / FADE_MS)
      if (d.fade === 0) { d.fading = null; d.frame = 0 }
      paint()
      if (d.fading !== null) d.frame = requestAnimationFrame(step)
      else lastLead()
    }
    d.frame = requestAnimationFrame(step)
  }
  /** [to] takes the front, arriving from below ([forward]) or from above (the keys, a task that comes to lead). */
  function go(to: string, forward: boolean) {
    rest()
    if (to === d.cur) { paint(); return }
    const h = travel()
    if (still() || h <= 0) { crossfade(to); return }
    turn(to, forward ? h : -h)
    settle(0)
  }
  const next = () => go(neighbour(1), true)
  const previous = () => go(neighbour(-1), false)

  // The list of tasks changed: a front card whose task ended makes way for the card that was under it (before the draw, so no frame is without a front card).
  if (ids.join('\n') !== d.ids.join('\n')) {
    if (!ids.includes(d.cur)) {
      const old = d.ids
      const at = Math.max(0, old.indexOf(d.cur))
      const below = d.y !== 0 ? under() : null
      note()
      d.cur = below !== null && ids.includes(below) && below !== d.cur ? below : old.map((_, k) => old[(at + k + 1) % old.length]).find((id) => ids.includes(id)) ?? ids[0]
      rest(); d.gesture++
    }
    d.ids = ids
  }
  // A task that blocks the export (the face detection, its engine) coming to lead is brought to the front, so it is never behind; never from under a finger or a moving card. Another change of the lead leaves the card the person looks at.
  if (leadId.current !== cards[0].id) { leadId.current = cards[0].id; if (cards[0].kind === 'faces' || cards[0].kind === 'engine') d.lead = cards[0].id }

  const i = Math.max(0, ids.indexOf(d.cur))
  const cur = cards[i]
  const n = cards.length

  /** The finger is [to] px from where the card rests. One card a gesture: past its way only the arriving card gives a little. */
  const finger = (to: number) => {
    const h = travel()
    d.y = Math.max(-h, Math.min(h, to))
    const over = Math.abs(to) - h
    d.rub = over > 0 ? Math.sign(to) * RUBBER * (1 - 1 / (over / (2 * RUBBER) + 1)) : 0
  }
  /** The finger let go at [velocity] (down is positive): past FAR of the card, or flung on, the card leaves; else it springs back. A gesture that was taken away only springs back. */
  const release = (velocity: number, sends: boolean) => {
    const side = Math.sign(d.y)
    const onward = velocity * side
    const h = travel()
    if (sends && d.y !== 0 && (onward > FLING || (Math.abs(d.y) > h * FAR && onward > -FLING))) {
      const to = under()
      if (still()) { crossfade(to); return }
      turn(to, d.y - side * h)
    } else if (still()) { rest(); paint(); return }
    settle(velocity)
  }
  // The finger (a pen, the mouse): the front card moves with it, one to one.
  const down = (e: PointerEvent) => {
    // One finger at a time: another one does not drive the deck.
    if (d.held) return
    d.swiped = false
    if (e.button > 0 || ((e.target as Element).closest('button') && e.pointerType === 'mouse')) return
    if (Math.abs(d.y) >= REST) d.swiped = true
    // A card that is settling is caught where it is.
    stop()
    if (Math.abs(d.y) < REST) { d.y = 0; d.rub = 0 }
    paint()
    d.held = true
    const view = viewRef.current!
    const gesture = d.gesture
    const x0 = e.clientX, y0 = e.clientY, base = d.y
    const trail: [number, number][] = [[e.timeStamp, y0]]
    let drag = false
    // Where the drag was recognized: the card starts from there, so it does not jump by the slop.
    let from = 0
    const move = (m: PointerEvent) => {
      if (m.pointerId !== e.pointerId || d.gesture !== gesture) return
      const dx = m.clientX - x0, dy = m.clientY - y0
      trail.push([m.timeStamp, m.clientY])
      while (trail.length > 2 && m.timeStamp - trail[0][0] > 100) trail.shift()
      if (!drag && Math.max(Math.abs(dx), Math.abs(dy)) > SLOP) {
        // Sideways is not the deck's: left to whoever wants it.
        if (Math.abs(dx) > Math.abs(dy)) { finish(m, false); return }
        drag = true
        from = Math.max(-SLOP, Math.min(SLOP, dy))
        try { view.setPointerCapture(e.pointerId) } catch { /* the pointer is gone */ }
      }
      if (!drag) return
      finger(base + dy - from)
      paint()
    }
    const finish = (u: PointerEvent, lifted: boolean) => {
      removeEventListener('pointermove', move); removeEventListener('pointerup', end); removeEventListener('pointercancel', end)
      d.held = false
      if (drag) d.swiped = true
      if (d.gesture === gesture && (d.y !== 0 || d.rub !== 0)) {
        const [t0, ay] = trail[0]
        const rested = u.timeStamp - trail[trail.length - 1][0] > 60
        release(!drag || rested ? 0 : ((u.clientY - ay) / Math.max(1, u.timeStamp - t0)) * 1000, lifted)
      }
      lastLead()
    }
    const end = (u: PointerEvent) => { if (u.pointerId === e.pointerId) finish(u, u.type === 'pointerup') }
    addEventListener('pointermove', move); addEventListener('pointerup', end); addEventListener('pointercancel', end)
  }
  const key = (e: KeyboardEvent) => {
    const k = e.key
    // The editor's own shortcuts (arrows step the video, Space plays) are not for a focused deck: its keys stay here.
    if (k === ' ' || k === 'Enter') { e.stopPropagation(); return }
    if (k.startsWith('Arrow') || k === 'Home' || k === 'End') e.stopPropagation()
    if (k === 'ArrowDown') { e.preventDefault(); next() }
    else if (k === 'ArrowUp') { e.preventDefault(); previous() }
    else if (k === 'Home') { e.preventDefault(); go(d.ids[0], false) }
    else if (k === 'End') { e.preventDefault(); go(d.ids[d.ids.length - 1], true) }
  }
  useLayoutEffect(() => {
    paint()
    lastLead()
    // The card in front changed while the focus was in a card that is inert now (its Cancel): the focus goes to the strip, not to the page.
    if (!refocus.current) return
    refocus.current = false
    stripRef.current?.focus({ preventScroll: true })
  })
  useEffect(() => stop, [])
  // What a screen reader hears: the front task, and its progress in steps of 10 % (not every percent).
  const pct = cur.progress === null ? null : Math.min(99, Math.floor(cur.progress * 100))
  const said = pct === null ? cur.label : `${cur.label} ${Math.floor(pct / 10) * 10}%`
  return (
    <div class={'status-strip stack ' + (lead && i === 0 ? 'detecting' : 'task')} role="group" aria-roledescription={t('קרוסלה')} aria-label={t('משימות ברקע')} tabIndex={0} ref={stripRef} data-state={lead && i === 0 ? 'detecting' : 'task'} data-task={cur.kind} data-g={TASK_GROUP[cur.kind]} data-count={n} data-i={i} onKeyDown={key}>
      {n > 2 && <span class="ts-edge e2" aria-hidden="true" />}
      <span class="ts-edge e1" aria-hidden="true" />
      <div class="ts-view" ref={viewRef} onPointerDown={down} onClickCapture={(e) => { if (Math.abs(d.y) >= REST || (e.detail > 0 && d.swiped)) { e.stopPropagation(); e.preventDefault() } }}>
        {cards.map((c, k) => (
          <div key={c.id} class={'ts-card' + (k === i ? ' cur' : '')} role="group" aria-roledescription={t('משימה')} aria-label={t('משימה %d מתוך %d', k + 1, n)} aria-hidden={k === i ? undefined : 'true'} {...(k === i ? {} : { inert: true })} data-id={c.id} data-task={c.kind} data-g={TASK_GROUP[c.kind]}>
            <TaskLine task={c} />
          </div>
        ))}
      </div>
      <span class="sr-only" role="status" aria-live="polite" aria-atomic="true">{said}</span>
      {/* (For a screen reader and switch access, which make no swipes: the next and the previous task.) */}
      <button type="button" class="sr-only ts-next" tabIndex={-1} onClick={next}>{t('המשימה הבאה (%d מתוך %d)', i + 1, n)}</button>
      <button type="button" class="sr-only ts-prev" tabIndex={-1} onClick={previous}>{t('המשימה הקודמת (%d מתוך %d)', i + 1, n)}</button>
    </div>
  )
}

/** How far of its width the status line has to go, before letting go sends it away. */
const FAR_X = 0.35

/**
 * The status line thrown away sideways, either way: it follows the finger and fades; far enough or flung it goes ([gone]), else it springs
 * back. [state] names what the line says now (null: it can't be thrown): a change of it ends a drag or a slide under way, so what is said
 * next is never moved or hidden by it. [folds]: nothing takes the line's place, so its room closes too. With motion reduced it is just gone.
 */
function useSwipeAway(state: string | null, gone: (() => void) | undefined, folds: boolean) {
  const ref = useRef<HTMLDivElement>(null)
  const s = useRef({ gen: 0, going: false, done: false, swiped: false }).current
  const clear = () => {
    const el = ref.current
    if (!el) return
    el.getAnimations().forEach((a) => a.cancel())
    el.style.transform = el.style.opacity = el.style.overflow = ''
    delete el.dataset.moving
  }
  useLayoutEffect(() => () => { s.gen++; s.going = s.done = false; clear() }, [state])
  // (Gone, and the line is still there: it stands whole again.)
  useLayoutEffect(() => { if (s.done) { s.going = s.done = false; clear() } })
  /** Away from [x]: to the side [side] (0: in place), then its room. */
  const leave = (x: number, side: number) => {
    const el = ref.current
    if (!el || s.going || !gone) return
    if (matchMedia('(prefers-reduced-motion: reduce)').matches) { clear(); gone(); return }
    s.going = true
    el.dataset.moving = '1'
    const gen = s.gen
    const end = () => { s.done = true; gone() }
    el.animate([{ transform: `translateX(${x}px)`, opacity: el.style.opacity || 1 }, { transform: `translateX(${side * el.offsetWidth}px)`, opacity: 0 }], { duration: 160, easing: 'ease-in', fill: 'forwards' }).onfinish = () => {
      if (gen !== s.gen) return
      if (!folds) { end(); return }
      el.style.overflow = 'hidden'
      el.animate([{ height: `${el.offsetHeight}px`, minHeight: '0px', marginTop: getComputedStyle(el).marginTop }, { height: '0px', minHeight: '0px', marginTop: '0px' }], { duration: 200, easing: 'ease-in-out', fill: 'forwards' }).onfinish = () => { if (gen === s.gen) end() }
    }
  }
  const down = (e: PointerEvent) => {
    const el = ref.current
    s.swiped = false
    if (state === null || !el || s.going || !e.isPrimary || e.button > 0 || (e.pointerType === 'mouse' && (e.target as Element).closest('button'))) return
    const gen = s.gen, x0 = e.clientX, y0 = e.clientY
    const trail: [number, number][] = [[e.timeStamp, x0]]
    let drag = false, from = 0, x = 0
    const move = (m: PointerEvent) => {
      if (m.pointerId !== e.pointerId || gen !== s.gen) return
      const dx = m.clientX - x0, dy = m.clientY - y0
      trail.push([m.timeStamp, m.clientX])
      while (trail.length > 2 && m.timeStamp - trail[0][0] > 100) trail.shift()
      if (!drag && Math.max(Math.abs(dx), Math.abs(dy)) > SLOP) {
        // Up and down is the page's.
        if (Math.abs(dy) >= Math.abs(dx)) { finish(m, false); return }
        drag = true
        el.dataset.moving = '1'
        from = Math.sign(dx) * SLOP
        try { el.setPointerCapture(e.pointerId) } catch { /* the pointer is gone */ }
      }
      if (!drag) return
      x = dx - from
      el.style.transform = `translateX(${x}px)`
      el.style.opacity = String(Math.max(0, 1 - Math.abs(x) / el.offsetWidth))
    }
    const finish = (u: PointerEvent, lifted: boolean) => {
      removeEventListener('pointermove', move); removeEventListener('pointerup', end); removeEventListener('pointercancel', end)
      if (!drag || gen !== s.gen) return
      s.swiped = true
      const side = Math.sign(x)
      const rested = u.timeStamp - trail[trail.length - 1][0] > 60
      const onward = rested ? 0 : (((u.clientX - trail[0][1]) / Math.max(1, u.timeStamp - trail[0][0])) * 1000) * side
      if (lifted && side !== 0 && (onward > FLING || (Math.abs(x) > el.offsetWidth * FAR_X && onward > -FLING))) { leave(x, side); return }
      const was = { transform: el.style.transform, opacity: el.style.opacity }
      clear()
      if (matchMedia('(prefers-reduced-motion: reduce)').matches) return
      el.dataset.moving = '1'
      el.animate([was, { transform: 'none', opacity: 1 }], { duration: 200, easing: 'ease-out' }).onfinish = () => { delete el.dataset.moving }
    }
    const end = (u: PointerEvent) => { if (u.pointerId === e.pointerId) finish(u, u.type === 'pointerup') }
    addEventListener('pointermove', move); addEventListener('pointerup', end); addEventListener('pointercancel', end)
  }
  // (A drag that began on the line's button is not a press of it.)
  const click = (e: MouseEvent) => { if (e.detail > 0 && s.swiped) { e.stopPropagation(); e.preventDefault() } }
  return { line: { ref, onPointerDown: down, onClickCapture: click, 'data-swipe': state === null ? undefined : '1' }, close: () => leave(0, 0) }
}

/**
 * The status strip, directly under the video (never over the picture): one line, one state, at most one button. Blur off is grey and quiet; "protected"
 * (cyan) only when blur is on and everything found is covered; what needs a look or would show a face stays until it is dealt with.
 *
 * It is also where every background task shows (lib/tasks.ts): loading the detection engine, face detection, speech, translation, speakers, the background,
 * a model download, the sound. One line: the animated icon, the big percent, what it does, Cancel. The face detection leads (it blocks the export); with
 * several tasks the strip is a deck of cards (TaskStack) to swipe through, in the same place. A warning (check, blocked) is never hidden by a task: it stays in its own line.
 */
export function StatusStrip({ status, onOn, onCancel, onFix, onClose, onCloseOk, okDone, low, busy, hideStatus }: { status: BlurStatus; onOn: () => void; onCancel: () => void; onFix: () => void; onClose?: () => void; /** The "protected" line was thrown away ([okDone] from then on, until a new detection): no other state is ever hidden by it. */ onCloseOk?: () => void; okDone?: boolean; low?: boolean; /** A blur is being tracked: the buttons wait (as the Faces panel's Detect does). */ busy?: boolean; /** The state's own line is shown elsewhere (the phone's alert strip): only the tasks show here. */ hideStatus?: boolean }) {
  const k = status.kind
  const list = sortedTasks(tasks.value)
  // A low-memory device runs faces and speech one after the other (lib/lowmem.ts): while the detection waits for the speech, the strip says that, not "loading the engine".
  const waitsForSpeech = list.some((x) => x.id === 'wait-faces')
  const detect: Task | null = k === 'detecting'
    ? { id: 'detect', kind: status.preparing ? 'engine' : 'faces', label: status.preparing ? (waitsForSpeech ? t('מחכה לסיום זיהוי הדיבור…') : status.step ? t('טוען את מנוע הזיהוי… %d/2', status.step) : t('טוען את מנוע הזיהוי…')) : status.grouping ? t('משווה פנים…') : t('מזהה פנים…'), progress: status.preparing ? null : status.progress, onCancel }
    : null
  const sayingWait = waitsForSpeech && status.kind === 'detecting' && !!status.preparing
  // The face detection leads (it blocks the export); the other tasks are cards behind it, in the order of lib/tasks.ts.
  // (The wait is said by the detect line itself: its own task is not a card again.)
  const cards = detect ? [detect, ...list.filter((x) => !(sayingWait && x.id === 'wait-faces'))] : list
  const lead = cards[0] ?? null
  // The state's own line: kept whenever it has something to say (a warning), left out of the way when a task shows and it is only "off" or "protected".
  const statusLine = !hideStatus && k !== 'detecting' && !(lead && (k === 'off' || k === 'ok')) && !(k === 'ok' && okDone)
  // What can be thrown away: "protected", and a notice with a close button (which the throw does the same as).
  const thrown = !statusLine ? null : status.kind === 'ok' ? 'ok' : status.kind === 'check' && status.close ? (status.holes ? `holes ${status.places}` : 'partial') : null
  const away = useSwipeAway(thrown, k === 'ok' ? onCloseOk : onClose, k === 'ok' || !!okDone)
  return (
    <>
      {lead && cards.length > 1 && <TaskStack cards={cards} lead={!!detect} />}
      {lead && cards.length === 1 && (
        <div class={'status-strip ' + (detect ? 'detecting' : 'task')} role="status" data-state={detect ? 'detecting' : 'task'} data-task={lead.kind} data-g={TASK_GROUP[lead.kind]}>
          <TaskLine task={lead} />
        </div>
      )}
      {statusLine && (
        <div class={'status-strip ' + k} role="status" data-state={k} data-low={low ? '1' : undefined} {...away.line}>
          {k === 'off' && <><FacesLineIcon size={20} /><span class="ss-text">{t('טשטוש כבוי')}</span><button class="ss-btn status-on" aria-label={t('הפעל טשטוש פנים')} disabled={busy} onClick={onOn}>{t('הפעל')}</button></>}
          {k === 'ok' && <><ShieldLineIcon size={20} /><span class="ss-text">{t('מוגן: %d מתוך %d פנים מטושטשות', status.blurred, status.total)}</span><button type="button" class="ss-close status-close" aria-label={t('סגור')} title={t('סגור')} onClick={away.close}><CloseIcon size={18} /></button></>}
          {k === 'check' && <><WarnLineIcon size={20} /><span class="ss-text">{status.text}</span><button class="ss-btn status-fix" disabled={busy} onClick={onFix}>{status.action}</button>{status.close && <button type="button" class="ss-close status-close" aria-label={t('סגור')} title={t('סגור')} onClick={onClose}><CloseIcon size={18} /></button>}</>}
          {k === 'blocked' && <><ShieldAlertIcon size={20} /><span class="ss-text">{status.text}</span><button class="ss-btn status-fix" disabled={busy} onClick={onFix}>{status.action}</button></>}
        </div>
      )}
    </>
  )
}

/** What a screen says in place of its own progress bar: the task's progress is in the strip under the video. */
export function TaskPointer({ cls = '' }: { cls?: string }) {
  return <p class={'small muted task-pointer ' + cls} style="margin:0">{t('ההתקדמות מוצגת מתחת לסרטון')}</p>
}
