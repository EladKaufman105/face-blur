// The editor's background tasks, in one list, so one strip under the video (ui/StatusStrip.tsx) shows them all:
// loading the detection engine, face detection, speech recognition, translation, speaker detection, background removal,
// a model download, the sound being processed, a blur following a face, a template being applied.
// A screen that runs a task says so with useTask (it ends with the screen); the strip reads `tasks`.
import { signal } from '@preact/signals'
import { useEffect, useRef } from 'preact/hooks'

/** What a task is. The kind picks the animation and the color (the color of the feature it belongs to). */
export type TaskKind = 'engine' | 'faces' | 'follow' | 'speech' | 'translate' | 'speakers' | 'background' | 'motion' | 'sound' | 'download' | 'template'

/** The feature (the editor's group) each kind belongs to: the strip takes its color. */
export type TaskGroup = 'faces' | 'subs' | 'sound' | 'picture' | 'edit'
export const TASK_GROUP: Record<TaskKind, TaskGroup> = {
  engine: 'faces', faces: 'faces', follow: 'faces',
  speech: 'subs', translate: 'subs', speakers: 'subs', download: 'subs',
  sound: 'sound',
  background: 'picture', motion: 'picture',
  template: 'edit',
}
/** Which task leads when several run (first wins): what blocks the export or changes what is blurred, then what the person waits for. */
const ORDER: TaskKind[] = ['engine', 'faces', 'follow', 'template', 'background', 'motion', 'speech', 'translate', 'speakers', 'sound', 'download']

export type Task = {
  id: string
  kind: TaskKind
  /** One short line, ends in an ellipsis ("Recognizing speech…"). */
  label: string
  /** A second, smaller line when there is room (the strip's hint), never needed to understand the task. */
  hint?: string
  /** 0..1, or null when there is no percent (the strip shows no number and the icon keeps moving). */
  progress: number | null
  /** Waiting for another job to finish (low-memory devices run one heavy job at a time): never the lead line while another task runs, so that one's Cancel stays in view. */
  waiting?: boolean
  /** Stops the task. A task with no way to stop (the sound being processed) has none and shows no Cancel. */
  onCancel?: () => void
}

export const tasks = signal<Task[]>([])

/** The tasks, the leading one first. */
export function sortedTasks(list: Task[]): Task[] {
  return [...list].sort((a, b) => (a.waiting ? 1 : 0) - (b.waiting ? 1 : 0) || ORDER.indexOf(a.kind) - ORDER.indexOf(b.kind))
}

export function setTask(task: Task) {
  const cur = tasks.value
  const i = cur.findIndex((x) => x.id === task.id)
  if (i < 0) { tasks.value = [...cur, task]; return }
  const o = cur[i]
  if (o.kind === task.kind && o.label === task.label && o.hint === task.hint && o.progress === task.progress && o.onCancel === task.onCancel && o.waiting === task.waiting) return
  const next = cur.slice()
  next[i] = task
  tasks.value = next
}

export function endTask(id: string) {
  if (tasks.value.some((x) => x.id === id)) tasks.value = tasks.value.filter((x) => x.id !== id)
}

/**
 * Shows [task] in the strip while it is not null, and takes it away when it becomes null or the screen goes. The Cancel
 * is read when it is pressed (the latest one), so a changing callback never re-registers the task.
 */
export function useTask(id: string, task: Omit<Task, 'id'> | null) {
  const cancel = useRef<(() => void) | undefined>(undefined)
  cancel.current = task?.onCancel
  const has = !!task?.onCancel
  const stable = useRef<() => void>(() => cancel.current?.())
  const kind = task?.kind, label = task?.label, hint = task?.hint, progress = task ? task.progress : undefined
  useEffect(() => {
    if (!kind || label === undefined || progress === undefined) { endTask(id); return }
    setTask({ id, kind, label, hint, progress, onCancel: has ? stable.current : undefined })
  }, [id, kind, label, hint, progress, has])
  useEffect(() => () => endTask(id), [id])
}

// A test hook (?taskdemo in the address): the page's tests put tasks in the strip without running the work behind them.
if (typeof location !== 'undefined' && new URLSearchParams(location.search).has('taskdemo')) (window as unknown as { onitTasks: unknown }).onitTasks = { setTask, endTask }
