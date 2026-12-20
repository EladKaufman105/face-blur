// Deleting a project with an undo: the project is hidden at once and its records are really deleted only after UNDO_MS,
// or when the page is hidden or closed, or when another project is deleted. The ids waiting are also kept in localStorage
// (a "tombstone"), so a page the browser killed finishes the delete on its next load: never a half-deleted project that
// stays in the list. Lives outside the home screen's component, so opening a project meanwhile loses nothing.
import { signal } from '@preact/signals'
import { deleteProject, type ProjectMeta } from './projects'
import { storageKey } from './channel'

/** How long "Undo" is offered. */
export const UNDO_MS = 6000
const KEY = () => storageKey('pending-delete')

type Pending = { meta: ProjectMeta; timer: ReturnType<typeof setTimeout> }
const pending = new Map<string, Pending>()
/** The project whose delete can be undone now (the toast), and the ids hidden from the list. */
export const undoable = signal<ProjectMeta | null>(null)
export const hiddenIds = signal<ReadonlySet<string>>(new Set())
/** Bumped when a delete is finished, so the list reloads. */
export const committed = signal(0)

const readTombs = (): string[] => {
  try { const v = JSON.parse(localStorage.getItem(KEY()) || '[]'); return Array.isArray(v) ? v.filter((x) => typeof x === 'string') : [] } catch { return [] }
}
const writeTombs = (ids: string[]) => {
  try { if (ids.length) localStorage.setItem(KEY(), JSON.stringify(ids)); else localStorage.removeItem(KEY()) } catch {}
}
const syncHidden = () => { hiddenIds.value = new Set(pending.keys()) }

async function commit(id: string) {
  const p = pending.get(id)
  if (!p) return
  clearTimeout(p.timer)
  try {
    await deleteProject(id)
  } catch {
    // Kept as a tombstone: tried again on the next load.
    return
  }
  pending.delete(id)
  writeTombs(readTombs().filter((x) => x !== id))
  if (undoable.value?.id === id) undoable.value = null
  syncHidden()
  committed.value++
}

/** Hides [meta] and deletes it for good after UNDO_MS unless [undoDelete] is called. An earlier pending delete is finished now. */
export function scheduleDelete(meta: ProjectMeta) {
  for (const id of [...pending.keys()]) if (id !== meta.id) void commit(id)
  const old = pending.get(meta.id)
  if (old) clearTimeout(old.timer)
  pending.set(meta.id, { meta, timer: setTimeout(() => void commit(meta.id), UNDO_MS) })
  writeTombs([...new Set([...readTombs(), meta.id])])
  undoable.value = meta
  syncHidden()
}

/** Brings the project back (its records were never touched). */
export function undoDelete(id: string) {
  const p = pending.get(id)
  if (!p) return
  clearTimeout(p.timer)
  pending.delete(id)
  writeTombs(readTombs().filter((x) => x !== id))
  if (undoable.value?.id === id) undoable.value = null
  syncHidden()
}

/** Finishes every delete waiting (the page is hidden or closing). */
export function commitAll() {
  for (const id of [...pending.keys()]) void commit(id)
}

/** Deletes what an earlier page left waiting (not what this page still holds for an undo). Call before listing the projects. */
export async function finishLeftovers() {
  for (const id of readTombs()) {
    if (pending.has(id)) continue
    try { await deleteProject(id) } catch { continue }
    writeTombs(readTombs().filter((x) => x !== id))
  }
}

if (typeof addEventListener === 'function') {
  addEventListener('pagehide', commitAll)
  addEventListener('visibilitychange', () => { if (document.visibilityState === 'hidden') commitAll() })
}
