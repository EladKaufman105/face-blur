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
  | { kind: 'check'; text: string; action: string; /** A notice the person can close. */ close?: boolean; /** Suspected holes (lib/holes.ts): the action goes from place to place. */ holes?: boolean }
  /** Blur is on, and faces would show in the export (persistent, with the one fix). */
  | { kind: 'blocked'; text: string; action: string }

/** One task as a line of the strip: its animated icon in its feature's color, the big percent (none when it has none), what it does, and Cancel. */
function TaskLine({ task }: { task: Task }) {
  const pct = task.progress === null ? null : Math.min(99, Math.floor(task.progress * 100))
  return (
    <>
      <span class="ss-ic"><TaskIcon kind={task.kind} /></span>
      {pct !== null && <bdi dir="ltr" class="ss-pct num">{pct}%</bdi>}
      <span class="ss-text ss-det"><span class="ss-label">{task.label}</span>{task.hint && <span class="ss-hint">{task.hint}</span>}</span>
      {task.onCancel && <button class="ss-btn status-cancel" onClick={task.onCancel}>{t('ביטול')}</button>}
    </>
  )
}

/** How far a finger or a mouse moves (px) before it is a swipe between the task cards. */
const SWIPE = 24
/** The height of one card (px): the strip's height, which never changes with the number of tasks. */
const CARD_H = 48

/**
 * Several tasks at once: stacked cards in the one strip, one on top of the other, as an iPhone's Smart Stack. A swipe on the strip (up or down, or sideways) brings the next
 * or the previous task, a tap on the dots (or the arrow keys) does the same; each card has its own icon, percent, label and Cancel. The strip keeps its one-row height
 * whatever the number of tasks, so nothing under or over it moves, and a tap elsewhere on the page changes nothing.
 */
function TaskStack({ cards, lead }: { cards: Task[]; lead: boolean }) {
  const [curId, setCurId] = useState(cards[0].id)
  // A task that blocks the export (the face detection, its engine) coming to lead is brought to the front, so it is never behind; another change of the lead leaves the card the person looks at.
  const leadId = useRef(cards[0].id)
  if (leadId.current !== cards[0].id) { leadId.current = cards[0].id; if (cards[0].kind === 'faces' || cards[0].kind === 'engine') setCurId(cards[0].id) }
  const found = cards.findIndex((c) => c.id === curId)
  const i = found < 0 ? 0 : found
  const cur = cards[i]
  const n = cards.length
  // Whether the focus was inside the cards when the card changed: it is gone to the page by the time the new card is drawn (the card it was in went inert), so it is noted here and given back to the strip after the draw.
  const refocus = useRef(false)
  const note = () => { const a = document.activeElement; refocus.current = !!a && !!trackRef.current?.contains(a) }
  const go = (to: number) => { const k = Math.max(0, Math.min(n - 1, to)); note(); setCurId(cards[k].id) }
  const next = () => { note(); setCurId(cards[(i + 1) % n].id) }
  const rtl = () => getComputedStyle(viewRef.current ?? document.documentElement).direction === 'rtl'
  const viewRef = useRef<HTMLDivElement>(null)
  const trackRef = useRef<HTMLDivElement>(null)
  const swipedAt = useRef(-1e9)
  const stripRef = useRef<HTMLDivElement>(null)
  const live = useRef({ i, n })
  live.current = { i, n }
  // A swipe: the pointer's own move (a finger, a pen or the mouse), up or down (the stack follows the finger) or sideways; it ends at the next card or the previous.
  const down = (e: PointerEvent) => {
    if ((e.target as Element).closest('button') && e.pointerType === 'mouse') return
    const x0 = e.clientX, y0 = e.clientY
    let dx = 0, dy = 0, drag = false
    const track = trackRef.current
    const move = (m: PointerEvent) => {
      dx = m.clientX - x0; dy = m.clientY - y0
      if (!drag && Math.max(Math.abs(dx), Math.abs(dy)) > 6) drag = true
      if (drag && Math.abs(dy) >= Math.abs(dx) && track) {
        const { i: at, n: len } = live.current
        const edge = (dy < 0 && at === len - 1) || (dy > 0 && at === 0)
        track.style.setProperty('--dy', `${Math.max(-CARD_H, Math.min(CARD_H, dy)) * (edge ? 0.25 : 1)}px`)
        track.classList.add('dragging')
      }
    }
    const end = (u: PointerEvent) => {
      removeEventListener('pointermove', move); removeEventListener('pointerup', end); removeEventListener('pointercancel', end)
      track?.classList.remove('dragging'); track?.style.removeProperty('--dy')
      // (A vertical move the browser took as a page scroll (touch-action: pan-y) ends in a pointercancel: that is the page's scroll, not a change of card.)
      if (u.type === 'pointercancel') return
      const vertical = Math.abs(dy) >= Math.abs(dx)
      const d = vertical ? dy : dx
      if (Math.abs(d) < SWIPE) return
      swipedAt.current = performance.now()
      // Up (or toward the line's start sideways) is the next card, as a stack of pages.
      const forward = vertical ? d < 0 : rtl() ? d > 0 : d < 0
      const { i: at } = live.current
      go(forward ? at + 1 : at - 1)
    }
    addEventListener('pointermove', move); addEventListener('pointerup', end); addEventListener('pointercancel', end)
  }
  const key = (e: KeyboardEvent) => {
    const r = rtl()
    const k = e.key
    // The editor's own shortcuts (arrows step the video, Space plays) are not for a focused stack: its keys stay here.
    if (k === ' ' || k === 'Enter') { e.stopPropagation(); return }
    if (k.startsWith('Arrow') || k === 'Home' || k === 'End') e.stopPropagation()
    if (k === 'ArrowDown' || k === (r ? 'ArrowLeft' : 'ArrowRight')) { e.preventDefault(); go(i + 1) }
    else if (k === 'ArrowUp' || k === (r ? 'ArrowRight' : 'ArrowLeft')) { e.preventDefault(); go(i - 1) }
    else if (k === 'Home') { e.preventDefault(); go(0) }
    else if (k === 'End') { e.preventDefault(); go(n - 1) }
  }
  // The card in front changed while the focus was in a card that is inert now (its Cancel): the focus goes to the strip, not to the page.
  useLayoutEffect(() => {
    if (!refocus.current) return
    refocus.current = false
    stripRef.current?.focus({ preventScroll: true })
  }, [i, curId])
  // The strip takes both swipe directions (touch-action none) where the page does not scroll (the tool-sheet layout); where the page does scroll, only the sideways swipe is the strip's and a vertical drag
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
  const dots = n <= 6
  return (
    <div class={'status-strip stack ' + (lead && i === 0 ? 'detecting' : 'task')} role="group" aria-roledescription={t('קרוסלה')} aria-label={t('משימות ברקע')} tabIndex={0} ref={stripRef} data-state={lead && i === 0 ? 'detecting' : 'task'} data-task={cur.kind} data-g={TASK_GROUP[cur.kind]} data-count={n} data-i={i} onKeyDown={key}>
      <div class="ts-view" ref={viewRef} onPointerDown={down} onClickCapture={(e) => { if (performance.now() - swipedAt.current < 400) { e.stopPropagation(); e.preventDefault() } }}>
        <div class="ts-track" ref={trackRef} style={{ '--i': i } as any}>
          {cards.map((c, k) => (
            <div class={'ts-card' + (k === i ? ' cur' : '')} role="group" aria-roledescription={t('משימה')} aria-label={t('משימה %d מתוך %d', k + 1, n)} aria-hidden={k === i ? undefined : 'true'} {...(k === i ? {} : { inert: true })} data-task={c.kind} data-g={TASK_GROUP[c.kind]}>
              <TaskLine task={c} />
            </div>
          ))}
        </div>
      </div>
      <span class="sr-only" role="status" aria-live="polite" aria-atomic="true">{said}</span>
      <button type="button" class="ss-pager" aria-label={t('המשימה הבאה (%d מתוך %d)', i + 1, n)} onClick={next}>
        {dots ? <span class="pg-dots" aria-hidden="true">{cards.map((_, k) => <i class={k === i ? 'on' : ''} />)}</span> : <bdi dir="ltr" class="pg-num num" aria-hidden="true">{i + 1}/{n}</bdi>}
      </button>
    </div>
  )
}

/**
 * The status strip, directly under the video (never over the picture): one line, one state, at most one button. Blur off is grey and quiet; "protected"
 * (cyan) only when blur is on and everything found is covered; what needs a look or would show a face stays until it is dealt with.
 *
 * It is also where every background task shows (lib/tasks.ts): loading the detection engine, face detection, speech, translation, speakers, the background,
 * a model download, the sound. One line: the animated icon, the big percent, what it does, Cancel. The face detection leads (it blocks the export); with
 * several tasks the strip is a stack of cards (TaskStack) to swipe between, in the same one line. A warning (check, blocked) is never hidden by a task: it stays in its own line.
 */
export function StatusStrip({ status, onOn, onCancel, onFix, onClose, low, busy, hideStatus }: { status: BlurStatus; onOn: () => void; onCancel: () => void; onFix: () => void; onClose?: () => void; low?: boolean; /** A blur is being tracked: the buttons wait (as the Faces panel's Detect does). */ busy?: boolean; /** The state's own line is shown elsewhere (the phone's alert strip): only the tasks show here. */ hideStatus?: boolean }) {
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
