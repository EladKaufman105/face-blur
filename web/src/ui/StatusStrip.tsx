import { useEffect, useLayoutEffect, useRef, useState } from 'preact/hooks'
import { t } from '../i18n'
import { sortedTasks, TASK_GROUP, tasks, type Task } from '../lib/tasks'
import { FacesLineIcon, ShieldAlertIcon, ShieldLineIcon, WarnLineIcon } from './icons'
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
  | { kind: 'check'; text: string; action: string }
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
/** How far up or down a card goes (px) before letting go sends it away (sideways: a third of its width). */
const SWIPE_UP = 24
/** A release this fast (px a second) sends the card away however short the drag. */
const FLING = 400
/** The time a card takes to leave, and to spring back (ms). */
const LEAVE_MS = 180
const BACK_MS = 220

/** Where the deck stands (kept outside the render: the finger and the animations move it, and the cards are painted from it at once). */
type Deck = {
  ids: string[]
  cur: string
  /** The one value the drag and the animations move: the front card's offset (px) along the axis. */
  x: number
  vertical: boolean
  /** The card a leaving front card makes way for; null while none is leaving. */
  to: string | null
  held: boolean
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
 * tasks on). The front card follows the finger (sideways, or up and down where the page does not scroll) and, sent away, goes to the back: round and round in both
 * directions. The arrow keys do the same. All the cards share one height, so nothing under or over the strip moves. Nothing here is ever empty: the card under is
 * laid out all the time and painted in the same step that moves the front one.
 */
function TaskStack({ cards, lead }: { cards: Task[]; lead: boolean }) {
  const ids = cards.map((c) => c.id)
  const [, setTick] = useState(0)
  const draw = () => setTick((v) => v + 1)
  const ref = useRef<Deck>({ ids, cur: ids[0], x: 0, vertical: false, to: null, held: false, gesture: 0, frame: 0, lead: null, swiped: false })
  const d = ref.current
  const viewRef = useRef<HTMLDivElement>(null)
  const stripRef = useRef<HTMLDivElement>(null)
  const leadId = useRef(ids[0])
  // Whether the focus was inside the cards when the card changed: it is gone to the page by the time the new card is drawn (the card it was in went inert), so it is noted here and given back to the strip after the draw.
  const refocus = useRef(false)

  const rtl = () => getComputedStyle(viewRef.current ?? document.documentElement).direction === 'rtl'
  const still = () => matchMedia('(prefers-reduced-motion: reduce)').matches
  const neighbour = (step: number) => d.ids[(((Math.max(0, d.ids.indexOf(d.cur)) + step) % d.ids.length) + d.ids.length) % d.ids.length]
  // Toward the line's start sideways, or up, is the next card.
  const onward = () => (d.vertical ? d.x < 0 : rtl() ? d.x > 0 : d.x < 0)
  const under = () => (d.to && d.ids.includes(d.to) ? d.to : neighbour(d.x === 0 || onward() ? 1 : -1))
  const size = () => { const v = viewRef.current; return (d.vertical ? v?.clientHeight : v?.clientWidth) || 1 }

  /** Puts the cards where [d] says they are. */
  const paint = () => {
    const view = viewRef.current
    if (!view) return
    const below = under()
    for (const el of view.children as unknown as HTMLElement[]) {
      const id = el.dataset.id!
      const role = id === d.cur ? 'front' : d.x !== 0 && id === below ? 'under' : 'back'
      el.dataset.role = role
      el.style.transform = role === 'front' && d.x !== 0 ? (d.vertical ? `translateY(${d.x}px)` : `translateX(${d.x}px)`) : ''
      // The card under rises to the front card's tone as the front card leaves.
      el.style.setProperty('--lift', role === 'under' && d.to ? `${Math.min(100, (Math.abs(d.x) / size()) * 100)}%` : '0%')
    }
  }
  const stop = () => { cancelAnimationFrame(d.frame); d.frame = 0 }
  const note = () => { const a = document.activeElement; refocus.current = !!a && !!viewRef.current?.contains(a) }
  const lastLead = () => {
    const to = d.lead
    if (to === null || d.held || d.to !== null || d.x !== 0) return
    d.lead = null
    if (d.ids.includes(to)) go(to, true)
  }
  /** A leaving card has left: the one under it is the front one. */
  const land = () => {
    stop()
    if (d.to !== null) { note(); d.cur = d.to }
    d.to = null
    d.x = 0
    paint(); draw()
  }
  const run = (end: number, ms: number) => {
    stop()
    const from = d.x
    let t0 = -1
    const step = (now: number) => {
      if (t0 < 0) t0 = now
      const k = Math.min(1, (now - t0) / ms)
      d.x = from + (end - from) * (1 - (1 - k) ** 3)
      paint()
      if (k < 1) { d.frame = requestAnimationFrame(step); return }
      d.frame = 0
      if (d.to !== null) land()
      else { d.x = 0; paint() }
      lastLead()
    }
    d.frame = requestAnimationFrame(step)
  }
  /** The front card leaves and [to] takes its place (the keys, a task that comes to lead). */
  function go(to: string, forward: boolean) {
    land()
    if (to === d.cur) return
    d.vertical = false
    if (still()) { note(); d.cur = to; paint(); draw(); return }
    d.to = to
    run((forward === rtl() ? 1 : -1) * size(), LEAVE_MS)
  }
  const next = () => { land(); go(neighbour(1), true) }
  const previous = () => { land(); go(neighbour(-1), false) }

  // The list of tasks changed: a front card whose task ended makes way for the card that was under it (before the draw, so no frame is without a front card).
  if (ids.join('\n') !== d.ids.join('\n')) {
    if (!ids.includes(d.cur)) {
      const old = d.ids
      const at = Math.max(0, old.indexOf(d.cur))
      const below = under()
      note()
      d.cur = ids.includes(below) && below !== d.cur ? below : old.map((_, k) => old[(at + k + 1) % old.length]).find((id) => ids.includes(id)) ?? ids[0]
      stop(); d.to = null; d.x = 0; d.gesture++
    }
    d.ids = ids
    if (d.to === d.cur) { stop(); d.to = null; d.x = 0 } else if (d.to !== null && !ids.includes(d.to)) d.to = neighbour(onward() ? 1 : -1)
  }
  // A task that blocks the export (the face detection, its engine) coming to lead is brought to the front, so it is never behind; never from under a finger or a moving card. Another change of the lead leaves the card the person looks at.
  if (leadId.current !== cards[0].id) { leadId.current = cards[0].id; if (cards[0].kind === 'faces' || cards[0].kind === 'engine') d.lead = cards[0].id }

  const i = Math.max(0, ids.indexOf(d.cur))
  const cur = cards[i]
  const n = cards.length

  // The finger (a pen, the mouse): the front card moves with it, one to one.
  const down = (e: PointerEvent) => {
    // One finger at a time: another one does not drive the deck.
    if (d.held) return
    d.swiped = false
    if (e.button > 0 || ((e.target as Element).closest('button') && e.pointerType === 'mouse')) return
    if (d.to !== null || Math.abs(d.x) >= REST) d.swiped = true
    // A card on its way out has left; one springing back is caught where it is.
    if (d.to !== null) land()
    else {
      stop()
      if (d.x !== 0 && Math.abs(d.x) < REST) { d.x = 0; paint() }
    }
    d.held = true
    const view = viewRef.current!
    const gesture = d.gesture
    const x0 = e.clientX, y0 = e.clientY, base = d.x
    const trail: [number, number, number][] = [[e.timeStamp, x0, y0]]
    let drag = false
    // Where along the axis the drag was recognized: the card starts from there, so it does not jump by the slop.
    let from = 0
    const move = (m: PointerEvent) => {
      if (m.pointerId !== e.pointerId || d.gesture !== gesture) return
      const dx = m.clientX - x0, dy = m.clientY - y0
      trail.push([m.timeStamp, m.clientX, m.clientY])
      while (trail.length > 2 && m.timeStamp - trail[0][0] > 100) trail.shift()
      if (!drag && Math.max(Math.abs(dx), Math.abs(dy)) > SLOP) {
        drag = true
        // The axis is chosen once, so the card moves the way the finger set out.
        if (base === 0) d.vertical = Math.abs(dy) > Math.abs(dx)
        from = Math.max(-SLOP, Math.min(SLOP, d.vertical ? dy : dx))
        try { view.setPointerCapture(e.pointerId) } catch { /* the pointer is gone */ }
      }
      if (!drag) return
      const max = size()
      d.x = Math.max(-max, Math.min(max, base + (d.vertical ? dy : dx) - from))
      paint()
    }
    const end = (u: PointerEvent) => {
      if (u.pointerId !== e.pointerId) return
      removeEventListener('pointermove', move); removeEventListener('pointerup', end); removeEventListener('pointercancel', end)
      d.held = false
      if (drag) d.swiped = true
      if (d.gesture === gesture && d.x !== 0) {
        const [t0, ax, ay] = trail[0]
        const rest = u.timeStamp - trail[trail.length - 1][0] > 60
        const speed = !drag || rest ? 0 : ((d.vertical ? u.clientY - ay : u.clientX - ax) / Math.max(1, u.timeStamp - t0)) * 1000
        const side = Math.sign(d.x)
        const far = d.vertical ? SWIPE_UP : size() / 3
        // (A gesture the browser took away (a page scroll, its Back) only springs back.)
        const sends = u.type === 'pointerup' && (speed * side > FLING || (Math.abs(d.x) > far && speed * side > -FLING))
        if (sends) {
          d.to = under()
          if (still()) land()
          else run(side * size(), LEAVE_MS)
        } else if (still()) { d.x = 0; paint() } else run(0, BACK_MS)
      }
      lastLead()
    }
    addEventListener('pointermove', move); addEventListener('pointerup', end); addEventListener('pointercancel', end)
  }
  const key = (e: KeyboardEvent) => {
    const r = rtl()
    const k = e.key
    // The editor's own shortcuts (arrows step the video, Space plays) are not for a focused deck: its keys stay here.
    if (k === ' ' || k === 'Enter') { e.stopPropagation(); return }
    if (k.startsWith('Arrow') || k === 'Home' || k === 'End') e.stopPropagation()
    if (k === 'ArrowDown' || k === (r ? 'ArrowLeft' : 'ArrowRight')) { e.preventDefault(); next() }
    else if (k === 'ArrowUp' || k === (r ? 'ArrowRight' : 'ArrowLeft')) { e.preventDefault(); previous() }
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
  // The deck takes both directions (touch-action none) where the page does not scroll (the tool-sheet layout); where the page does scroll, only the sideways drag is the deck's and a vertical drag
  // from the strip scrolls the page (touch-action pan-y), so the strip never blocks it. (Read by the browser at the start of a touch, so it is set ahead, with the layout.)
  useEffect(() => {
    const fit = () => { const v = viewRef.current; if (v) v.style.touchAction = document.documentElement.scrollHeight > innerHeight + 1 ? 'pan-y' : 'none' }
    fit()
    addEventListener('resize', fit)
    // (The page's height changes with the layout around the strip: watched, not polled.)
    const ro = typeof ResizeObserver === 'undefined' ? null : new ResizeObserver(fit)
    for (const el of [document.documentElement, document.body, stripRef.current?.closest('.editor'), stripRef.current?.closest('.player')]) if (el) ro?.observe(el)
    return () => { removeEventListener('resize', fit); ro?.disconnect() }
  }, [])
  // What a screen reader hears: the front task, and its progress in steps of 10 % (not every percent).
  const pct = cur.progress === null ? null : Math.min(99, Math.floor(cur.progress * 100))
  const said = pct === null ? cur.label : `${cur.label} ${Math.floor(pct / 10) * 10}%`
  return (
    <div class={'status-strip stack ' + (lead && i === 0 ? 'detecting' : 'task')} role="group" aria-roledescription={t('קרוסלה')} aria-label={t('משימות ברקע')} tabIndex={0} ref={stripRef} data-state={lead && i === 0 ? 'detecting' : 'task'} data-task={cur.kind} data-g={TASK_GROUP[cur.kind]} data-count={n} data-i={i} onKeyDown={key}>
      {n > 2 && <span class="ts-edge e2" aria-hidden="true" />}
      <span class="ts-edge e1" aria-hidden="true" />
      <div class="ts-view" ref={viewRef} onPointerDown={down} onClickCapture={(e) => { if (Math.abs(d.x) >= REST || d.to !== null || (e.detail > 0 && d.swiped)) { e.stopPropagation(); e.preventDefault() } }}>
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

/**
 * The status strip, directly under the video (never over the picture): one line, one state, at most one button. Blur off is grey and quiet; "protected"
 * (cyan) only when blur is on and everything found is covered; what needs a look or would show a face stays until it is dealt with.
 *
 * It is also where every background task shows (lib/tasks.ts): loading the detection engine, face detection, speech, translation, speakers, the background,
 * a model download, the sound. One line: the animated icon, the big percent, what it does, Cancel. The face detection leads (it blocks the export); with
 * several tasks the strip is a deck of cards (TaskStack) to swipe through, in the same place. A warning (check, blocked) is never hidden by a task: it stays in its own line.
 */
export function StatusStrip({ status, onOn, onCancel, onFix, low, busy, hideStatus }: { status: BlurStatus; onOn: () => void; onCancel: () => void; onFix: () => void; low?: boolean; /** A blur is being tracked: the buttons wait (as the Faces panel's Detect does). */ busy?: boolean; /** The state's own line is shown elsewhere (the phone's alert strip): only the tasks show here. */ hideStatus?: boolean }) {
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
  const statusLine = !hideStatus && k !== 'detecting' && !(lead && (k === 'off' || k === 'ok'))
  return (
    <>
      {lead && cards.length > 1 && <TaskStack cards={cards} lead={!!detect} />}
      {lead && cards.length === 1 && (
        <div class={'status-strip ' + (detect ? 'detecting' : 'task')} role="status" data-state={detect ? 'detecting' : 'task'} data-task={lead.kind} data-g={TASK_GROUP[lead.kind]}>
          <TaskLine task={lead} />
        </div>
      )}
      {statusLine && (
        <div class={'status-strip ' + k} role="status" data-state={k} data-low={low ? '1' : undefined}>
          {k === 'off' && <><FacesLineIcon size={20} /><span class="ss-text">{t('טשטוש כבוי')}</span><button class="ss-btn status-on" aria-label={t('הפעל טשטוש פנים')} disabled={busy} onClick={onOn}>{t('הפעל')}</button></>}
          {k === 'ok' && <><ShieldLineIcon size={20} /><span class="ss-text">{t('מוגן: %d מתוך %d פנים מטושטשות', status.blurred, status.total)}</span></>}
          {k === 'check' && <><WarnLineIcon size={20} /><span class="ss-text">{status.text}</span><button class="ss-btn status-fix" disabled={busy} onClick={onFix}>{status.action}</button></>}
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
