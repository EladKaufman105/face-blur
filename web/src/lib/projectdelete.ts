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
/** This window (several can be open on the same storage: side by side, or a split screen). */
const OWNER = `${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 8)}`
/** A waiting delete this long after it was asked for is finished by any window (its owner is gone, or would have done it by now). */
const DUE_MS = UNDO_MS + 5000

type Tomb = { id: string; at: number; owner: string }
type Pending = { meta: ProjectMeta; timer: ReturnType<typeof setTimeout> }
const pending = new Map<string, Pending>()
/** Another window's waiting deletes (hidden here too, so its Undo is not met by a project deleted from under it). */
let foreign: string[] = []
const settleTimers = new Map<string, ReturnType<typeof setTimeout>>()
/** The project whose delete can be undone now (the toast), and the ids hidden from the list. */
export const undoable = signal<ProjectMeta | null>(null)
export const hiddenIds = signal<ReadonlySet<string>>(new Set())
/** Bumped when a delete is finished or cancelled by another window, so the list reloads. */
export const committed = signal(0)

const readTombs = (): Tomb[] => {
  try {
    const v = JSON.parse(localStorage.getItem(KEY()) || '[]')
    if (!Array.isArray(v)) return []
    // (An entry of an earlier build is a bare id: due at once.)
    return v.map((x) => (typeof x === 'string' ? { id: x, at: 0, owner: '' } : x)).filter((x) => x && typeof x.id === 'string' && typeof x.at === 'number')
  } catch { return [] }
}
const writeTombs = (list: Tomb[]) => {
  try { if (list.length) localStorage.setItem(KEY(), JSON.stringify(list)); else localStorage.removeItem(KEY()) } catch {}
}
const hasTomb = (id: string) => readTombs().some((x) => x.id === id)
const dropTomb = (id: string) => writeTombs(readTombs().filter((x) => x.id !== id))
const syncHidden = () => { hiddenIds.value = new Set([...pending.keys(), ...foreign]) }

async function commit(id: string) {
  const p = pending.get(id)
  if (!p) return
  clearTimeout(p.timer)
  // Its entry is gone: another window (or an open of the project) cancelled the delete.
  if (!hasTomb(id)) { cancelLocal(id); return }
  try {
    await deleteProject(id)
  } catch {
    // Kept as a tombstone: tried again on the next load.
    return
  }
  pending.delete(id)
  dropTomb(id)
  if (undoable.value?.id === id) undoable.value = null
  syncHidden()
  committed.value++
}

function cancelLocal(id: string) {
  const p = pending.get(id)
  if (!p) return
  clearTimeout(p.timer)
  pending.delete(id)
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
  writeTombs([...readTombs().filter((x) => x.id !== meta.id), { id: meta.id, at: Date.now(), owner: OWNER }])
  undoable.value = meta
  syncHidden()
}

/** Brings the project back (its records were never touched). The entry is removed, so no other window finishes the delete. */
export function undoDelete(id: string) {
  const p = pending.get(id)
  if (!p) return
  clearTimeout(p.timer)
  pending.delete(id)
  dropTomb(id)
  if (undoable.value?.id === id) undoable.value = null
  syncHidden()
}

/**
 * Called before a project is opened (the editor saves into it): a delete waiting for it, from this window or another, is cancelled, so the
 * records the editor saves to are not deleted from under it.
 */
export function cancelDeleteFor(id: string) {
  if (pending.has(id)) undoDelete(id)
  else if (hasTomb(id)) dropTomb(id)
  foreign = foreign.filter((x) => x !== id)
  syncHidden()
}

/** Finishes every delete waiting (the page is hidden or closing). */
export function commitAll() {
  for (const id of [...pending.keys()]) void commit(id)
}

async function settle(id: string) {
  settleTimers.delete(id)
  const t = readTombs().find((x) => x.id === id)
  if (!t || pending.has(id) || Date.now() - t.at < DUE_MS - 200) { refreshForeign(); return }
  try { await deleteProject(id) } catch { return }
  dropTomb(id)
  refreshForeign()
  committed.value++
}

function refreshForeign() {
  foreign = readTombs().filter((x) => !pending.has(x.id)).map((x) => x.id)
  syncHidden()
}

/**
 * Finishes what an earlier page left waiting, once it is due (not what this window or another live one holds for an Undo: those are only hidden,
 * and finished here too if their window never does it). Call before listing the projects.
 */
export async function finishLeftovers() {
  for (const t of readTombs()) {
    if (pending.has(t.id) || settleTimers.has(t.id)) continue
    const wait = t.at + DUE_MS - Date.now()
    if (wait <= 0) await settle(t.id)
    else settleTimers.set(t.id, setTimeout(() => void settle(t.id), wait + 50))
  }
  refreshForeign()
}

if (typeof addEventListener === 'function') {
  addEventListener('pagehide', commitAll)
  addEventListener('visibilitychange', () => { if (document.visibilityState === 'hidden') commitAll() })
  // Another window's change to the waiting deletes: its Undo (the project shows again), its commit (the list is read again), or a project opened there
  // (a delete waiting here for it is cancelled).
  addEventListener('storage', (e: StorageEvent) => {
    if (e.key !== KEY() && e.key !== null) return
    for (const id of [...pending.keys()]) if (!hasTomb(id)) cancelLocal(id)
    void finishLeftovers().then(() => { committed.value++ })
  })
}
