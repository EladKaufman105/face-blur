import { useEffect, useLayoutEffect, useRef, useState } from 'preact/hooks'
import { t } from '../i18n'
import { listBand, type Band } from '../lib/freeband'
import { sortedTasks, TASK_GROUP, tasks, type Task } from '../lib/tasks'
import { FacesLineIcon, ShieldAlertIcon, ShieldLineIcon, WarnLineIcon } from './icons'
import { TaskIcon } from './TaskIcon'
import './tasks-en'

/** What the face blur is doing, as the status strip under the video says it. */
export type BlurStatus =
  /** Never turned on: neutral, no warning. */
  | { kind: 'off' }
  /** Faces are being looked for (0..1). */
  | { kind: 'detecting'; progress: number; /** The detector is still being made (its files and models load): nothing is found yet. */ preparing?: boolean; /** The last step, finding which faces are the same person: progress is its own. */ grouping?: boolean }
  /** Blur is on and every face found is covered. */
  | { kind: 'ok'; blurred: number; total: number }
  /** Blur is on, and something is for the person to look at (persistent). */
  | { kind: 'check'; text: string; action: string }
  /** Blur is on, and faces would show in the export (persistent, with the one fix). */
  | { kind: 'blocked'; text: string; action: string }

/** What the "+N" list must never cover: the caveat lines, a warning, the alert strip and its cards, the badge and the covers of the picture. */
const PRIVACY = '.player > .detect-reduced, .player > .detect-fast, .player > .detect-selfie, .player > .dn-card, .player > .status-strip:not(.task):not(.detecting), .editor > .alert-strip, .editor > .side > .sound-error, .editor > .side > .tpl-run, .editor > .side > .lost-bleeps, .editor > .side > .mask-warn, .view .orig-badge, .view .preview-cover, .view .preview-stalled'

/** Puts the list (position: fixed) in the tallest free band of the screen: not over any privacy element, nor over its own strip. False (and the list hidden) when no band is tall enough: it must not open then. */
function placeList(list: HTMLElement, strip: HTMLElement): boolean {
  const sr = strip.getBoundingClientRect()
  const cuts: Band[] = [[sr.top - 2, sr.bottom + 2]]
  for (const el of document.querySelectorAll(PRIVACY)) {
    const r = (el as HTMLElement).getBoundingClientRect()
    if (r.height > 0 && r.width > 0) cuts.push([r.top - 2, r.bottom + 2])
  }
  const band = listBand(4, innerHeight - 4, cuts)
  if (!band) { list.style.visibility = 'hidden'; return false }
  list.style.visibility = ''
  list.style.left = sr.left + 'px'
  list.style.width = sr.width + 'px'
  list.style.top = band[0] + 'px'
  list.style.maxHeight = (band[1] - band[0]) + 'px'
  return true
}

/** One task as a line of the strip: its animated icon in its feature's color, the big percent (none when it has none), what it does, and Cancel. */
function TaskLine({ task, extra, onToggle, open }: { task: Task; extra: number; onToggle?: () => void; open?: boolean }) {
  const pct = task.progress === null ? null : Math.min(99, Math.floor(task.progress * 100))
  return (
    <>
      <span class="ss-ic"><TaskIcon kind={task.kind} /></span>
      {pct !== null && <bdi dir="ltr" class="ss-pct num">{pct}%</bdi>}
      <span class="ss-text ss-det"><span class="ss-label">{task.label}</span>{task.hint && <span class="ss-hint">{task.hint}</span>}</span>
      {extra > 0 && <button type="button" class="ss-more" aria-expanded={open ? 'true' : 'false'} aria-label={t('עוד %d משימות ברקע', extra)} onClick={onToggle}><bdi dir="ltr">+{extra}</bdi></button>}
      {task.onCancel && <button class="ss-btn status-cancel" onClick={task.onCancel}>{t('ביטול')}</button>}
    </>
  )
}

/**
 * The status strip, directly under the video (never over the picture): one line, one state, at most one button. Blur off is grey and quiet; "protected"
 * (cyan) only when blur is on and everything found is covered; what needs a look or would show a face stays until it is dealt with.
 *
 * It is also where every background task shows (lib/tasks.ts): loading the detection engine, face detection, speech, translation, speakers, the background,
 * a model download, the sound. One line: the animated icon, the big percent, what it does, "+N" when others run too, Cancel. The face detection leads (it
 * blocks the export); the other tasks are listed under "+N", each with its own Cancel. A warning (check, blocked) is never hidden by a task: it stays in its own line.
 */
export function StatusStrip({ status, onOn, onCancel, onFix, low, busy, hideStatus }: { status: BlurStatus; onOn: () => void; onCancel: () => void; onFix: () => void; low?: boolean; /** A blur is being tracked: the buttons wait (as the Faces panel's Detect does). */ busy?: boolean; /** The state's own line is shown elsewhere (the phone's alert strip): only the tasks show here. */ hideStatus?: boolean }) {
  const [open, setOpen] = useState(false)
  const k = status.kind
  const list = sortedTasks(tasks.value)
  const detect: Task | null = k === 'detecting'
    ? { id: 'detect', kind: status.preparing ? 'engine' : 'faces', label: status.preparing ? t('טוען את מנוע הזיהוי…') : status.grouping ? t('משווה פנים…') : t('מזהה פנים…'), progress: status.progress, onCancel }
    : null
  const lead = detect ?? list[0] ?? null
  const rest = detect ? list : list.slice(1)
  // The state's own line: kept whenever it has something to say (a warning), left out of the way when a task shows and it is only "off" or "protected".
  const shown = open && rest.length > 0
  const stripRef = useRef<HTMLDivElement>(null)
  const listRef = useRef<HTMLDivElement>(null)
  // (Placed again when the screen changes under it: a resize, a task coming or going.)
  useLayoutEffect(() => {
    if (!shown) return
    // (No band tall enough: the list closes instead of covering a privacy element; the strip's "+N" can be tapped again when there is room.)
    const go = () => { if (listRef.current && stripRef.current && !placeList(listRef.current, stripRef.current)) setOpen(false) }
    go()
    addEventListener('resize', go)
    const id = setInterval(go, 400)
    return () => { removeEventListener('resize', go); clearInterval(id) }
  }, [shown, rest.length])
  // The list closes by itself when nothing is left to list, with a tap outside it and with Escape (so it does not come back with the next two tasks).
  useEffect(() => { if (rest.length === 0) setOpen(false) }, [rest.length])
  useEffect(() => {
    if (!shown) return
    const away = (e: Event) => { const el = e.target as Element | null; if (!el?.closest?.('.task-list, .ss-more')) setOpen(false) }
    const esc = (e: KeyboardEvent) => { if (e.key === 'Escape') setOpen(false) }
    document.addEventListener('pointerdown', away, true)
    document.addEventListener('keydown', esc)
    return () => { document.removeEventListener('pointerdown', away, true); document.removeEventListener('keydown', esc) }
  }, [shown])
  const statusLine = !hideStatus && k !== 'detecting' && !(lead && (k === 'off' || k === 'ok'))
  return (
    <>
      {lead && (
        <div ref={stripRef} class={'status-strip ' + (detect ? 'detecting' : 'task')} role="status" data-state={detect ? 'detecting' : 'task'} data-task={lead.kind} data-g={TASK_GROUP[lead.kind]} data-more={rest.length || undefined}>
          <TaskLine task={lead} extra={rest.length} open={open && rest.length > 0} onToggle={() => setOpen(!open)} />
          {shown && (
            <div ref={listRef} class="task-list" role="list">
              {rest.map((x) => (
                <div class="task-row" role="listitem" data-task={x.kind} data-g={TASK_GROUP[x.kind]}>
                  <TaskLine task={x} extra={0} />
                </div>
              ))}
            </div>
          )}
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
