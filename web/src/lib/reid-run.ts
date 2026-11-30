// Face re-identification after tracking, in the analysis worker (docs/face-reid.md): the frames a few crops of each track come from are
// decoded once in time order (as the face thumbnails are), each crop is embedded on the device (lib/reid-embed.ts), and the tracks
// whose faces match are labelled as one person (lib/reid.ts). It only ever adds `Track.person`: any failure, or no model, leaves the
// tracks as they were, and a grouping never changes a frame a blur covers.
import { CanvasSink, type InputVideoTrack } from 'mediabunny'
import { FaceEmbedder, SFACE_MODEL } from './reid-embed'
import { assignPeople, groupTracks, pickSamples, type Sample } from './reid'
import { trackLast, type Det, type Track } from './types'
import { REID_MAX_TRACKS } from '../gen/reid'

const bytes = (url: string) => fetch(url).then(async (r) => (r.ok ? new Uint8Array(await r.arrayBuffer()) : null)).catch(() => null)

export interface ReidResult { tracks: Track[]; groups: number[][]; ms: number; embedded: number; tried: number; line: string }

/**
 * [tracks] with the people found: `person` set on every track (shared by the tracks of one person). [dets]: the detections the tracks
 * were made from (scores and boxes of the frames the crops come from). [times]: each frame's time (s). [base]: the app's base URL.
 */
export async function reidentify(video: InputVideoTrack, tracks: Track[], dets: Map<number, Det[]>, times: number[], width: number, height: number, base: string): Promise<ReidResult> {
  const t0 = performance.now()
  const none = (why: string): ReidResult => ({ tracks, groups: [], ms: performance.now() - t0, embedded: 0, tried: 0, line: `reid skipped: ${why}` })
  if (tracks.length < 2) return none('under two tracks')
  const sface = await bytes(base + 'models/' + SFACE_MODEL)
  if (!sface) return none('no face model')
  const dyn = await bytes(base + 'models/yunet_full.onnx')
  const yunet = dyn ?? (await bytes(base + 'models/yunet.onnx'))
  if (!yunet) return none('no YuNet')
  const dw = Math.round(width * Math.min(1, 1280 / Math.max(width, height)))
  // The longest tracks first, at most REID_MAX_TRACKS of them.
  const chosen = [...tracks].sort((a, b) => b.boxes.length - a.boxes.length).slice(0, REID_MAX_TRACKS)
  const plan = new Map<number, { id: number; box: [number, number, number, number] }[]>()
  for (const t of chosen) {
    for (const s of pickSamples(t, dets, dw) as Sample[]) {
      const l = plan.get(s.frame)
      if (l) l.push({ id: t.id, box: s.box })
      else plan.set(s.frame, [{ id: t.id, box: s.box }])
    }
  }
  const frames = [...plan.keys()].sort((a, b) => a - b)
  if (!frames.length) return none('no usable faces')
  const embedder = await FaceEmbedder.create(sface, yunet, !dyn)
  const samples = new Map<number, Float32Array[]>(chosen.map((t) => [t.id, []]))
  try {
    const sink = new CanvasSink(video, { poolSize: 1, width: dw })
    let k = 0
    for await (const wc of sink.canvasesAtTimestamps(frames.map((f) => times[f]))) {
      const f = frames[k++]
      if (!wc) continue
      for (const p of plan.get(f)!) {
        const e = await embedder.embed(wc.canvas as OffscreenCanvas, p.box)
        if (e) samples.get(p.id)!.push(e)
      }
    }
  } finally {
    embedder.release()
  }
  const where = chosen.map((t) => { const sm = [...plan.entries()].find(([, l]) => l.some((x) => x.id === t.id)); const b = sm?.[1].find((x) => x.id === t.id)?.box; return `${t.id}:${t.first}-${trackLast(t)}${sm && b ? `@${sm[0]}(${b.map((v) => v.toFixed(3)).join(',')})` : ''}` }).join(' ')
  const items = chosen.map((t) => ({ id: t.id, first: t.first, last: trackLast(t), samples: samples.get(t.id)! }))
  const groups = groupTracks(items)
  const st = embedder.stats
  const ms = performance.now() - t0
  const line = `reid ${tracks.length} tracks -> ${tracks.length - groups.reduce((a, g) => a + g.length - 1, 0)} people, groups ${JSON.stringify(groups)}, crops ${st.embedded}/${st.tried} [${items.map((i) => `${i.id}:${i.samples.length}`).join(' ')}], frames ${frames.length}, yunet ${st.yunetMs.toFixed(0)} ms, sface ${st.sfaceMs.toFixed(0)} ms, total ${ms.toFixed(0)} ms; tracks ${where}`
  return { tracks: assignPeople(tracks, groups), groups, ms, embedded: st.embedded, tried: st.tried, line }
}
