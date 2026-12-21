import { useEffect, useRef, useState } from 'preact/hooks'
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

/**
 * What the expanded list may not do: run the old phone layout's video column into the tool panel (0 when it fits; the tool-sheet layout is laid out from measured
 * heights, so it never crowds there), or squeeze the editor's alert strip so that an alert is cut (the strip scrolls inside itself when it is too tall: a cut shows as
 * more content than room). Both are read from the editor that holds this strip, not from the first one in the page.
 */
function crowd(from: Element | null): { overlap: number; cut: boolean } {
  const ed = from?.closest('.editor') ?? null
  if (!ed) return { overlap: 0, cut: false }
  const al = ed.querySelector(':scope > .alert-strip') as HTMLElement | null
  const cut = !!al && al.clientHeight > 0 && al.scrollHeight > al.clientHeight + 1
  if (ed.classList.contains('tsheet')) return { overlap: 0, cut }
  const side = ed.querySelector(':scope > .side') as HTMLElement | null
  const player = ed.querySelector('.player') as HTMLElement | null
  if (!side || !player) return { overlap: 0, cut }
  const s = side.getBoundingClientRect(), pr = player.getBoundingClientRect()
  if (!(s.left < pr.right && s.right > pr.left)) return { overlap: 0, cut }
  const kids = [...player.children].filter((c) => getComputedStyle(c).position !== 'absolute' && (c as HTMLElement).offsetHeight > 0)
  const bottom = Math.max(0, ...kids.map((c) => c.getBoundingClientRect().bottom))
  return { overlap: Math.max(0, bottom - s.top) + Math.max(0, document.documentElement.scrollHeight - innerHeight), cut }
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
  // A low-memory device runs faces and speech one after the other (lib/lowmem.ts): while the detection waits for the speech, the strip says that, not "loading the engine".
  const waitsForSpeech = list.some((x) => x.id === 'wait-faces')
  const detect: Task | null = k === 'detecting'
    ? { id: 'detect', kind: status.preparing ? 'engine' : 'faces', label: status.preparing ? (waitsForSpeech ? t('מחכה לסיום זיהוי הדיבור…') : status.step ? t('טוען את מנוע הזיהוי… %d/2', status.step) : t('טוען את מנוע הזיהוי…')) : status.grouping ? t('משווה פנים…') : t('מזהה פנים…'), progress: status.preparing ? null : status.progress, onCancel }
    : null
  const sayingWait = waitsForSpeech && status.kind === 'detecting' && !!status.preparing
  const lead = detect ?? list[0] ?? null
  // (The wait is said by the detect line itself: its own task is not listed again under "+N".)
  const rest = detect ? list.filter((x) => !(sayingWait && x.id === 'wait-faces')) : list.slice(1)
  // The state's own line: kept whenever it has something to say (a warning), left out of the way when a task shows and it is only "off" or "protected".
  const shown = open && rest.length > 0
  // On a short phone in the old layout the rows may not fit under a caveat, a warning and the panel: they would run into the panel (privacy lines out of view), so the list closes again instead (the same screen had no room before it opened).
  const before = useRef(0)
  const stripRef = useRef<HTMLDivElement>(null)
  // (Watched while it is open, not once: an alert or a caveat coming up under an open list closes it as well.)
  useEffect(() => {
    if (!shown) return
    const check = () => { const c = crowd(stripRef.current); if (c.cut || c.overlap > before.current + 1) setOpen(false) }
    const id = setInterval(check, 250)
    const first = setTimeout(check, 120)
    addEventListener('resize', check)
    return () => { clearInterval(id); clearTimeout(first); removeEventListener('resize', check) }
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
          <TaskLine task={lead} extra={rest.length} open={open && rest.length > 0} onToggle={() => { before.current = crowd(stripRef.current).overlap; setOpen(!open) }} />
        </div>
      )}
      {/* The other tasks, stacked in the flow right under the main strip (never floating: they push what is below down and cover nothing). */}
      {lead && shown && (
        <div class="task-list" role="list">
          {rest.map((x) => (
            <div class="task-row" role="listitem" data-task={x.kind} data-g={TASK_GROUP[x.kind]}>
              <TaskLine task={x} extra={0} />
            </div>
          ))}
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
