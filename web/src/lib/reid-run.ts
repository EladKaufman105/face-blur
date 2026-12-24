// Face re-identification after tracking, in the analysis worker (docs/face-reid.md): the frames a few crops of each track come from are
// decoded once in time order (as the face thumbnails are), each crop is embedded on the device (lib/reid-embed.ts), and the tracks
// whose faces match are labelled as one person (lib/reid.ts). It only ever adds `Track.person`: any failure, or no model, leaves the
// tracks as they were, and a grouping never changes a frame a blur covers. It is part of the detection, so it can be stopped (the
// `stop` signal: the person skipping it, a time budget): the tracks then come back ungrouped.
import { CanvasSink, type InputVideoTrack } from 'mediabunny'
import { FaceEmbedder, SFACE_MODEL } from './reid-embed'
import { assignPeople, groupTracks, keepPick, pickSamples, type Sample } from './reid'
import { trackLast, type Det, type Track } from './types'
import { REID_MAX_TRACKS } from '../gen/reid'

const bytes = (url: string, signal?: AbortSignal) => fetch(url, { signal }).then(async (r) => (r.ok ? new Uint8Array(await r.arrayBuffer()) : null)).catch(() => null)

export interface ReidResult { tracks: Track[]; groups: number[][]; ms: number; embedded: number; tried: number; line: string }

/** One crop to take: track [id], video frame [frame], the face at [box] (cx, cy, w, h, fractions of the frame). */
export interface ReidPick { id: number; frame: number; box: [number, number, number, number] }

/** What the grouping needs of a track. */
export type ReidTrack = { id: number; first: number; last: number; piece?: boolean; /** Its boxes now (cx, cy, w, h each): a crop of the plan is used only where the track still has that face. */ boxes?: ArrayLike<number> }

/** The longest REID_MAX_TRACKS tracks, and as many of the pieces (their own count, so a piece never pushes a track out): the ones grouped. */
const longest = <T extends { piece?: boolean }>(tracks: readonly T[], length: (t: T) => number): T[] =>
  [false, true].flatMap((piece) => tracks.filter((t) => !!t.piece === piece).sort((a, b) => length(b) - length(a)).slice(0, REID_MAX_TRACKS))
const chosenOf = <T extends { id: number; first: number; last: number; piece?: boolean }>(tracks: readonly T[]): T[] => longest(tracks, (t) => t.last - t.first)

/**
 * The crops to take (a few detected frames of each of the longest tracks; no model needed), so the grouping can run later, in a worker
 * of its own, from the same frames the app uses.
 */
export function planOf(tracks: Track[], dets: Map<number, Det[]>, width: number, height: number): ReidPick[] {
  const dw = Math.round(width * Math.min(1, 1280 / Math.max(width, height)))
  const out: ReidPick[] = []
  for (const t of longest(tracks, (x) => x.boxes.length)) {
    for (const s of pickSamples(t, dets, dw) as Sample[]) out.push({ id: t.id, frame: s.frame, box: s.box as [number, number, number, number] })
  }
  return out.sort((a, b) => a.frame - b.frame)
}

/**
 * The groups of tracks that are one person ([tracks]: the ones to group; [plan]: [planOf]'s crops). [times]: each frame's time (s). [base]:
 * the app's base URL. [progress] gets crops done and wanted. Needs the face model file; null when it (or YuNet) is not there.
 */
export async function groupFromPlan(video: InputVideoTrack, tracks: readonly ReidTrack[], plan: readonly ReidPick[], times: ArrayLike<number>, width: number, height: number, base: string, progress?: (done: number, total: number) => void, stop?: AbortSignal): Promise<{ groups: number[][]; line: string; embedded: number; tried: number } | null> {
  const t0 = performance.now()
  const chosen = chosenOf(tracks)
  const byId = new Map(chosen.map((t) => [t.id, t]))
  const byFrame = new Map<number, ReidPick[]>()
  // A plan made at detection time is checked against the tracks as they are now: the track exists, covers the frame and has that face.
  for (const p of plan) if (byId.has(p.id) && (!byId.get(p.id)!.boxes || keepPick({ first: byId.get(p.id)!.first, boxes: byId.get(p.id)!.boxes! }, p.frame, p.box))) { const l = byFrame.get(p.frame); if (l) l.push(p); else byFrame.set(p.frame, [p]) }
  const frames = [...byFrame.keys()].sort((a, b) => a - b)
  if (!frames.length) return { groups: [], line: 'reid skipped: no usable faces', embedded: 0, tried: 0 }
  const sface = await bytes(base + 'models/' + SFACE_MODEL, stop)
  if (!sface) return null
  const dyn = await bytes(base + 'models/yunet_full.onnx', stop)
  const yunet = dyn ?? (await bytes(base + 'models/yunet.onnx', stop))
  if (!yunet || stop?.aborted) return null
  const dw = Math.round(width * Math.min(1, 1280 / Math.max(width, height)))
  const embedder = await FaceEmbedder.create(sface, yunet, !dyn)
  const samples = new Map<number, Float32Array[]>(chosen.map((t) => [t.id, []]))
  try {
    const sink = new CanvasSink(video, { poolSize: 1, width: dw })
    let k = 0
    for await (const wc of sink.canvasesAtTimestamps(frames.map((f) => times[f]))) {
      // Stopped (the person skipped the grouping, or it took too long): no groups, the blurs stay as they are.
      if (stop?.aborted) return null
      const f = frames[k++]
      progress?.(k, frames.length)
      if (!wc) continue
      for (const p of byFrame.get(f)!) {
        const e = await embedder.embed(wc.canvas as OffscreenCanvas, p.box)
        if (e) samples.get(p.id)!.push(e)
      }
    }
  } finally {
    embedder.release()
  }
  const items = chosen.map((t) => ({ id: t.id, first: t.first, last: t.last, piece: t.piece, samples: samples.get(t.id)! }))
  const groups = groupTracks(items)
  const st = embedder.stats
  const ms = performance.now() - t0
  const line = `reid ${tracks.length} tracks -> ${tracks.length - groups.reduce((a, g) => a + g.length - 1, 0)} people, groups ${JSON.stringify(groups)}, crops ${st.embedded}/${st.tried} [${items.map((i) => `${i.id}:${i.samples.length}`).join(' ')}], frames ${frames.length}, yunet ${st.yunetMs.toFixed(0)} ms, sface ${st.sfaceMs.toFixed(0)} ms, total ${ms.toFixed(0)} ms`
  return { groups, line, embedded: st.embedded, tried: st.tried }
}

/**
 * [tracks] with the people found: `person` set on every track (shared by the tracks of one person). [dets]: the detections the tracks
 * were made from (scores and boxes of the frames the crops come from). [times]: each frame's time (s). [base]: the app's base URL.
 */
export async function reidentify(video: InputVideoTrack, tracks: Track[], dets: Map<number, Det[]>, times: number[], width: number, height: number, base: string, progress?: (done: number, total: number) => void, stop?: AbortSignal): Promise<ReidResult> {
  const t0 = performance.now()
  const none = (why: string): ReidResult => ({ tracks, groups: [], ms: performance.now() - t0, embedded: 0, tried: 0, line: `reid skipped: ${why}` })
  if (tracks.length < 2) return none('under two tracks')
  const plan = planOf(tracks, dets, width, height)
  if (!plan.length) return none('no usable faces')
  const r = await groupFromPlan(video, tracks.map((t) => ({ id: t.id, first: t.first, last: trackLast(t), piece: t.piece })), plan, times, width, height, base, progress, stop)
  if (!r) return none(stop?.aborted ? 'stopped' : 'no face model')
  return { tracks: assignPeople(tracks, r.groups), groups: r.groups, ms: performance.now() - t0, embedded: r.embedded, tried: r.tried, line: r.line }
}
