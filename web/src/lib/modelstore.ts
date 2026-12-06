// The AI models this browser has downloaded, for Settings > Models (the app's models screen, which lists
// its packs with their size and Delete). The only place the web app keeps a downloaded model is Transformers.js's
// Cache Storage "transformers-cache": the speech models' files from Hugging Face (Whisper, ivrit.ai's). The face,
// selfie, people and speaker models are served with the site itself (the browser's HTTP cache, nothing of ours to
// delete), and the runtime and sounds are the site's own files: none of those are listed or deleted here.
// A deleted model downloads again the next time subtitles need it (Transformers.js puts it back in the cache).
import { busyRepos, forgetModel, markDeleting, whenModelUnused } from './speech'
import { forgetAcceptance } from './modeldl'

export const MODEL_CACHE = 'transformers-cache'
const HUB = /(^|\.)huggingface\.co$/

export type StoredModel = { repo: string; bytes: number; files: number }

/** The repo ("org/name") a cached file belongs to: `https://huggingface.co/<org>/<name>/resolve/<revision>/...`; null for anything else. */
export function repoOf(url: string): string | null {
  try {
    const u = new URL(url)
    if (!HUB.test(u.hostname)) return null
    const m = u.pathname.match(/^\/([^/]+\/[^/]+)\/resolve\//)
    return m ? decodeURIComponent(m[1]) : null
  } catch {
    return null
  }
}

/** Sizes read from the stored bytes (a file with no stored length), once per file: by its URL and its etag or date. */
const measured = new Map<string, number>()

/** A stored file's size: the length it was stored with, else the stored bytes, read once and remembered. */
async function sizeOf(url: string, res: Response): Promise<number> {
  const n = Number(res.headers.get('content-length'))
  if (Number.isFinite(n) && n > 0) return n
  const key = `${url}|${res.headers.get('etag') ?? res.headers.get('last-modified') ?? res.headers.get('date') ?? ''}`
  const known = measured.get(key)
  if (known !== undefined) return known
  try {
    const size = (await res.blob()).size
    measured.set(key, size)
    return size
  } catch { return 0 }
}

/** Every model in the browser, biggest first, with the bytes its files take. */
export async function listStoredModels(): Promise<StoredModel[]> {
  if (!('caches' in self) || !(await caches.has(MODEL_CACHE))) return []
  const cache = await caches.open(MODEL_CACHE)
  const byRepo = new Map<string, StoredModel>()
  for (const req of await cache.keys()) {
    const repo = repoOf(req.url)
    if (!repo) continue
    const res = await cache.match(req)
    const m = byRepo.get(repo) ?? { repo, bytes: 0, files: 0 }
    m.files++
    if (res) m.bytes += await sizeOf(req.url, res)
    byRepo.set(repo, m)
  }
  return [...byRepo.values()].sort((a, b) => b.bytes - a.bytes)
}

/** True when a job is using the model right now. */
export const inUse = (repo: string) => busyRepos.value.includes(repo)

/**
 * Deletes a model's files. A model a job is using is kept ('busy'): the person deletes it when the work is done.
 * Returns 'deleted' (also when there was nothing left of it) or 'busy'.
 */
export async function deleteStoredModel(repo: string): Promise<'deleted' | 'busy'> {
  if (inUse(repo)) return 'busy'
  // While the files go, the model counts as not downloaded (no run reads it as cached and skips the question).
  markDeleting(repo, true)
  try {
    const r = await whenModelUnused(repo, async () => {
      if ('caches' in self && (await caches.has(MODEL_CACHE))) {
        const cache = await caches.open(MODEL_CACHE)
        for (const req of await cache.keys()) if (repoOf(req.url) === repo) await cache.delete(req)
      }
      return 'deleted' as const
    })
    if (r === 'deleted') { forgetModel(repo); forgetAcceptance(repo) }
    return r
  } finally {
    markDeleting(repo, false)
  }
}

/** Deletes every model that no job is using. Returns the repos that were deleted and the ones kept because they are in use. */
export async function deleteAllStoredModels(): Promise<{ deleted: string[]; busy: string[] }> {
  const deleted: string[] = []
  const busy: string[] = []
  for (const m of await listStoredModels()) {
    if ((await deleteStoredModel(m.repo)) === 'busy') busy.push(m.repo); else deleted.push(m.repo)
  }
  return { deleted, busy }
}

/** What the browser says this site stores in all (models, projects, logos...) and its limit; null where it can't say. */
export async function siteStorage(): Promise<{ usage: number; quota: number } | null> {
  try {
    const e = await navigator.storage?.estimate?.()
    if (!e || !e.quota) return null
    return { usage: e.usage ?? 0, quota: e.quota }
  } catch {
    return null
  }
}

/** A size as the app writes it: "19.2 MB", "574 MB", "1.15 GB". */
export function modelSize(bytes: number): string {
  const mb = bytes / 1e6
  if (mb >= 1000) return `${(mb / 1000).toFixed(2)} GB`
  if (mb >= 100) return `${Math.round(mb)} MB`
  return `${mb.toFixed(1)} MB`.replace('.0 MB', ' MB')
}
