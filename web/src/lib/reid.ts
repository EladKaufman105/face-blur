// Face re-identification, the pure parts (docs/face-reid.md): which tracks are one person.
//  1. After tracking, a few face crops of each track are embedded (lib/reid-embed.ts: SFace, on the device).
//  2. Tracks are grouped by the cosine of their mean embeddings, never when they share a frame.
//  3. The group is only a label on the tracks (`Track.person`): no track gains or loses a frame, so
//     a person's blur covers exactly what its tracks covered before. Nothing is un-blurred by a grouping.
// The same rules and numbers as the app's analysis/FaceReid.kt (shared/detect/reid.json,
// shared/vectors/reid/*.json: tests/reid.cjs and the app's FaceReidTest read the same vectors).
// With the extensions: tests/reid.cjs runs this file in Node as it is.
import type { Det, Track } from './types'
import {
  REID_LINK, REID_MERGE, REID_MIN_FACE_PX, REID_MIN_SAMPLES, REID_MIN_SCORE, REID_SAMPLES, REID_YAW_MAX,
  REID_TPL_X0, REID_TPL_Y0, REID_TPL_X1, REID_TPL_Y1, REID_TPL_X2, REID_TPL_Y2, REID_TPL_X3, REID_TPL_Y3, REID_TPL_X4, REID_TPL_Y4,
} from '../gen/reid.ts'

/** The last frame of [t] (as types.ts trackLast, which a Node test can't import: it reads the browser's storage). */
const trackLast = (t: Track): number => t.first + t.boxes.length / 4 - 1

/** SFace's template: where the five landmarks (right eye, left eye, nose, right and left mouth corner) go in the 112 x 112 crop. */
export const TEMPLATE: readonly number[] = [REID_TPL_X0, REID_TPL_Y0, REID_TPL_X1, REID_TPL_Y1, REID_TPL_X2, REID_TPL_Y2, REID_TPL_X3, REID_TPL_Y3, REID_TPL_X4, REID_TPL_Y4]

/**
 * The similarity transform (scale, rotation, shift; no reflection) that takes [kps] (5 points, x y x y ...) onto [TEMPLATE] in the
 * least-squares sense, as [a, b, c, d, e, f] for a canvas (x' = a x + c y + e, y' = b x + d y + f). Equal to OpenCV's
 * FaceRecognizerSF.alignCrop (mean pixel difference 0.0001 on a test face).
 */
export function alignTransform(kps: ArrayLike<number>, dst: ArrayLike<number> = TEMPLATE): [number, number, number, number, number, number] {
  const n = 5
  let msx = 0, msy = 0, mdx = 0, mdy = 0
  for (let i = 0; i < n; i++) { msx += kps[2 * i]; msy += kps[2 * i + 1]; mdx += dst[2 * i]; mdy += dst[2 * i + 1] }
  msx /= n; msy /= n; mdx /= n; mdy /= n
  let re = 0, im = 0, norm = 0
  for (let i = 0; i < n; i++) {
    const sx = kps[2 * i] - msx, sy = kps[2 * i + 1] - msy, dx = dst[2 * i] - mdx, dy = dst[2 * i + 1] - mdy
    re += sx * dx + sy * dy
    im += sx * dy - sy * dx
    norm += sx * sx + sy * sy
  }
  const ar = re / norm, ai = im / norm
  return [ar, ai, -ai, ar, mdx - (ar * msx - ai * msy), mdy - (ai * msx + ar * msy)]
}

/** How far the nose is from the middle of the eyes, in eye distances: 0 facing the camera, from about 0.5 a profile. */
export function yawOf(kps: ArrayLike<number>): number {
  const ied = Math.hypot(kps[2] - kps[0], kps[3] - kps[1])
  return Math.abs(kps[4] - (kps[0] + kps[2]) / 2) / Math.max(ied, 1e-6)
}

/** A face the crops may come from: sure, big enough, facing the camera. */
export function usable(score: number, widthPx: number, kps: ArrayLike<number> | null): boolean {
  return score >= REID_MIN_SCORE && widthPx >= REID_MIN_FACE_PX && (kps === null || yawOf(kps) <= REID_YAW_MAX)
}

const iouBox = (a: ArrayLike<number>, b: ArrayLike<number>): number => {
  const iw = Math.min(a[0] + a[2] / 2, b[0] + b[2] / 2) - Math.max(a[0] - a[2] / 2, b[0] - b[2] / 2)
  const ih = Math.min(a[1] + a[3] / 2, b[1] + b[3] / 2) - Math.max(a[1] - a[3] / 2, b[1] - b[3] / 2)
  if (iw <= 0 || ih <= 0) return 0
  const inter = iw * ih
  return inter / (a[2] * a[3] + b[2] * b[3] - inter)
}

/** A frame to take a crop from and the face's box there (cx, cy, w, h as fractions of the frame). */
export interface Sample { frame: number; box: [number, number, number, number] }

/**
 * The frames to embed [t] from: at most [REID_SAMPLES], spread evenly over the frames where a detection of the track's face (a box
 * overlapping the track's by more than half, [REID_MIN_SCORE] sure, [REID_MIN_FACE_PX] wide in a frame [frameW] px wide) was made;
 * the interpolated and held frames have no detection, so they are never sampled. Frames in time order.
 */
export function pickSamples(t: Track, dets: ReadonlyMap<number, Det[]>, frameW: number, max = REID_SAMPLES): Sample[] {
  const found: Sample[] = []
  const last = trackLast(t)
  for (const [frame, ds] of [...dets.entries()].sort((a, b) => a[0] - b[0])) {
    if (frame < t.first || frame > last) continue
    const k = (frame - t.first) * 4
    const tb = [t.boxes[k], t.boxes[k + 1], t.boxes[k + 2], t.boxes[k + 3]]
    let best: Det | null = null, bi = 0.5
    for (const d of ds) {
      const v = iouBox([d.cx, d.cy, d.w, d.h], tb)
      if (v > bi) { bi = v; best = d }
    }
    if (best && best.score >= REID_MIN_SCORE && best.w * frameW >= REID_MIN_FACE_PX) found.push({ frame, box: [best.cx, best.cy, best.w, best.h] })
  }
  if (found.length <= max) return found
  const out: Sample[] = []
  for (let i = 0; i < max; i++) out.push(found[Math.round((i * (found.length - 1)) / (max - 1))])
  return out
}

/** The track's embedding: the normalized mean of its normalized crop embeddings (null: fewer than [REID_MIN_SAMPLES], or no direction). */
export function trackEmbedding(samples: ArrayLike<number>[], minSamples = REID_MIN_SAMPLES): Float64Array | null {
  if (samples.length < minSamples || samples.length === 0) return null
  const dim = samples[0].length
  const mean = new Float64Array(dim)
  for (const s of samples) {
    let n = 0
    for (let i = 0; i < dim; i++) n += s[i] * s[i]
    n = Math.sqrt(n)
    if (!(n > 0)) continue
    for (let i = 0; i < dim; i++) mean[i] += s[i] / n
  }
  let n = 0
  for (let i = 0; i < dim; i++) n += mean[i] * mean[i]
  n = Math.sqrt(n)
  if (!(n > 1e-9)) return null
  for (let i = 0; i < dim; i++) mean[i] /= n
  return mean
}

export function cosine(a: ArrayLike<number>, b: ArrayLike<number>): number {
  let s = 0
  for (let i = 0; i < a.length; i++) s += a[i] * b[i]
  return s
}

/** What the grouping needs of a track: its frames and the embeddings of its crops. */
export interface ReidItem { id: number; first: number; last: number; samples: ArrayLike<number>[]; /** A short piece the extra coverage added ([Track.piece]): grouped after the others, never changing who they are. */ piece?: boolean }

/** Two frame ranges [a0, a1] and [b0, b1] (inclusive) share a frame: both faces are on screen together, so they are two people. */
export const overlaps = (a0: number, a1: number, b0: number, b1: number): boolean => !(a1 < b0 || b1 < a0)

/**
 * The tracks that are one person, as lists of track ids (only groups of two or more; each in time order, the groups in order of their
 * first track's start). Average-linkage clustering of the tracks' mean embeddings, joining the closest two groups while
 *  - their average cosine is at least [merge];
 *  - every pair of tracks across them is at least [link] alike (no chain of look-alikes);
 *  - no track of one shares a frame with a track of the other (two faces on screen together are never one person).
 * The pieces ([ReidItem.piece]) come second, so that the others' groups are the ones there would be without them: each joins the group
 * (or the lone track) it is most like, by the same two thresholds against its tracks that are not pieces and sharing a frame with none
 * of it; the pieces that join none are grouped among themselves. A track with fewer than [minSamples] crops is never grouped. Deterministic: the same embeddings give the same groups on every
 * platform (the arithmetic is double, in the same order as the app's FaceReid.groupTracks).
 */
export function groupTracks(items: ReidItem[], merge = REID_MERGE, link = REID_LINK, minSamples = REID_MIN_SAMPLES): number[][] {
  const base = items.filter((it) => !it.piece)
  const groups = cluster(base, merge, link, minSamples)
  if (base.length === items.length) return groups
  const byTime = (a: ReidItem, b: ReidItem) => a.first - b.first || a.id - b.id
  const by = new Map(items.map((it) => [it.id, it]))
  const emb = new Map(items.map((it) => [it.id, trackEmbedding(it.samples, minSamples)]))
  const grouped = new Set(groups.flat())
  // Every group and every lone track with an embedding, in time order: [known] the tracks a piece is compared with, [ids] all of it.
  const sets = [...groups, ...base.filter((it) => !grouped.has(it.id) && emb.get(it.id)).map((it) => [it.id])]
    .map((ids) => ({ known: ids, ids: [...ids] }))
    .sort((a, b) => byTime(by.get(a.ids[0])!, by.get(b.ids[0])!))
  const left: ReidItem[] = []
  for (const p of items.filter((it) => it.piece).sort(byTime)) {
    const e = emb.get(p.id)
    let best: { ids: number[] } | null = null, bs = -Infinity
    for (const s of e ? sets : []) {
      if (s.ids.some((id) => overlaps(p.first, p.last, by.get(id)!.first, by.get(id)!.last))) continue
      let sum = 0, ok = true
      for (const id of s.known) {
        const v = cosine(e!, emb.get(id)!)
        if (v < link) { ok = false; break }
        sum += v
      }
      const avg = sum / s.known.length
      if (ok && avg >= merge && avg > bs) { bs = avg; best = s }
    }
    if (best) best.ids.push(p.id)
    else left.push(p)
  }
  return [...sets.filter((s) => s.ids.length > 1).map((s) => s.ids), ...cluster(left, merge, link, minSamples)]
    .sort((a, b) => a[0] - b[0])
}

function cluster(items: ReidItem[], merge: number, link: number, minSamples: number): number[][] {
  const order = [...items].sort((a, b) => a.first - b.first || a.id - b.id)
  const emb: (Float64Array | null)[] = order.map((it) => trackEmbedding(it.samples, minSamples))
  const idx: number[] = []
  emb.forEach((e, i) => { if (e) idx.push(i) })
  const sim: number[][] = idx.map((i) => idx.map((j) => cosine(emb[i]!, emb[j]!)))
  const clash: boolean[][] = idx.map((i) => idx.map((j) => overlaps(order[i].first, order[i].last, order[j].first, order[j].last)))
  let clusters: number[][] = idx.map((_, k) => [k])
  for (;;) {
    let bi = -1, bj = -1, bs = -Infinity
    for (let x = 0; x < clusters.length; x++) {
      for (let y = x + 1; y < clusters.length; y++) {
        let sum = 0, ok = true
        for (const p of clusters[x]) {
          for (const q of clusters[y]) {
            if (clash[p][q] || sim[p][q] < link) { ok = false; break }
            sum += sim[p][q]
          }
          if (!ok) break
        }
        if (!ok) continue
        const avg = sum / (clusters[x].length * clusters[y].length)
        if (avg >= merge && avg > bs) { bs = avg; bi = x; bj = y }
      }
    }
    if (bi < 0) break
    clusters[bi] = [...clusters[bi], ...clusters[bj]].sort((a, b) => a - b)
    clusters = clusters.filter((_, k) => k !== bj)
  }
  return clusters.filter((c) => c.length > 1).map((c) => c.map((k) => order[idx[k]].id)).sort((a, b) => a[0] - b[0])
}

// ---- People: tracks that share `Track.person`

/** A track's person: its `person`, or (a blur by hand, an old project) one of its own that no assigned person can equal. */
export const personOf = (t: Track): number => t.person ?? -(t.id + 1)

export interface Person {
  /** The key tracks share (`personOf`). */
  key: number
  /** Its tracks, in time order. */
  tracks: Track[]
  first: number
  last: number
}

/**
 * The tracks with every person that has two tracks on screen together taken apart (a safety net: grouping, a re-run or a hand edit must
 * never leave two simultaneous faces as one person, whose one tap would un-blur both). The tracks of such a person are dealt, in time
 * order, into the fewest lanes that never overlap; the first lane keeps the person, each other lane becomes a person of its own (a new
 * key). The same array when nothing needs it; only labels ever change.
 */
export function normalizePeople(tracks: readonly Track[]): readonly Track[] {
  const by = new Map<number, Track[]>()
  for (const t of tracks) {
    const k = personOf(t)
    const l = by.get(k)
    if (l) l.push(t)
    else by.set(k, [t])
  }
  let fresh = -1
  let out: Map<number, number> | null = null
  for (const [, ts] of by) {
    if (ts.length < 2) continue
    const sorted = [...ts].sort((a, b) => a.first - b.first || a.id - b.id)
    const lanes: Track[][] = []
    const ends: number[] = []
    for (const t of sorted) {
      const r = ends.findIndex((e) => e < t.first)
      if (r < 0) { lanes.push([t]); ends.push(trackLast(t)) } else { lanes[r].push(t); ends[r] = trackLast(t) }
    }
    if (lanes.length < 2) continue
    if (fresh < 0) fresh = nextPerson(tracks)
    out ??= new Map()
    for (let i = 1; i < lanes.length; i++) { const key = fresh++; for (const t of lanes[i]) out.set(t.id, key) }
  }
  if (!out) return tracks
  const m = out
  return tracks.map((t) => (m.has(t.id) ? { ...t, person: m.get(t.id)! } : t))
}

/** The people, in order of their first frame. A person with one track is one blur, as before. */
export function peopleOf(tracksIn: readonly Track[]): Person[] {
  const tracks = normalizePeople(tracksIn)
  const by = new Map<number, Track[]>()
  for (const t of tracks) {
    const k = personOf(t)
    const l = by.get(k)
    if (l) l.push(t)
    else by.set(k, [t])
  }
  const out: Person[] = []
  for (const [key, ts] of by) {
    ts.sort((a, b) => a.first - b.first || a.id - b.id)
    out.push({ key, tracks: ts, first: ts[0].first, last: Math.max(...ts.map(trackLast)) })
  }
  return out.sort((a, b) => a.first - b.first || a.tracks[0].id - b.tracks[0].id)
}

/** [tracks] with the people [groups] (lists of track ids) set: each group shares the person of its first track; the others have their own. */
export function assignPeople(tracks: readonly Track[], groups: readonly (readonly number[])[]): Track[] {
  const of = new Map<number, number>()
  for (const t of tracks) of.set(t.id, t.id)
  for (const g of groups) for (const id of g) of.set(id, g[0])
  return tracks.map((t) => ({ ...t, person: of.get(t.id)! }))
}

/** [tracks] (a run's own, its people keyed by its own ids) re-keyed to start at [base], so no key equals one of the tracks they join. */
export function rekeyPeople(tracks: readonly Track[], base: number): Track[] {
  const m = new Map<number, number>()
  return tracks.map((t) => {
    if (t.person === undefined) return t
    if (!m.has(t.person)) m.set(t.person, base + m.size)
    return { ...t, person: m.get(t.person)! }
  })
}

/** A person key no track has. */
export function nextPerson(tracks: readonly Track[]): number {
  return tracks.reduce((m, t) => Math.max(m, t.id, t.person ?? 0), -1) + 1
}

/** Whether two sets of tracks share a frame (people that are on screen together are two). */
export function sameTime(a: readonly Track[], b: readonly Track[]): boolean {
  return a.some((x) => b.some((y) => overlaps(x.first, trackLast(x), y.first, trackLast(y))))
}

/**
 * Person [b] joined into person [a] by hand: every track of [b] takes [a]'s person (a real key, never a track's own one). Null if they
 * were on screen together (two people), or either has no track. Only labels change.
 */
export function mergePeople(tracksIn: readonly Track[], a: number, b: number): Track[] | null {
  const tracks = normalizePeople(tracksIn)
  if (a === b) return null
  const pa = tracks.filter((t) => personOf(t) === a), pb = tracks.filter((t) => personOf(t) === b)
  if (!pa.length || !pb.length || sameTime(pa, pb)) return null
  const key = a >= 0 ? a : b >= 0 ? b : nextPerson(tracks)
  return tracks.map((t) => (personOf(t) === a || personOf(t) === b ? { ...t, person: key } : t))
}

/** The tracks [ids] taken out of their person into a new one together (a wrongly grouped face). Null if none of them has company. */
export function splitOut(tracksIn: readonly Track[], ids: readonly number[]): Track[] | null {
  const tracks = normalizePeople(tracksIn)
  const want = new Set(ids)
  const key = nextPerson(tracks)
  const inGroup = tracks.some((t) => want.has(t.id) && tracks.some((o) => !want.has(o.id) && personOf(o) === personOf(t)))
  if (!inGroup) return null
  return tracks.map((t) => (want.has(t.id) ? { ...t, person: key } : t))
}

/** Every track of [person] on its own (the whole group was wrong): the first keeps the key, the others get new ones. */
export function unmerge(tracksIn: readonly Track[], person: number): Track[] {
  const tracks = normalizePeople(tracksIn)
  let key = nextPerson(tracks)
  let kept = false
  return tracks.map((t) => {
    if (personOf(t) !== person) return t
    if (!kept) { kept = true; return t }
    return { ...t, person: key++ }
  })
}

/**
 * Whether a crop of the detection's plan still belongs to [t]: the track covers that frame and its box there is the face the crop was
 * taken of (overlap of at least a half). A plan is made at detection time; a blur deleted since, a new one that took its id, a split or a
 * re-follow must never lend or inherit crops.
 */
export function keepPick(t: { first: number; boxes: ArrayLike<number> }, frame: number, box: readonly number[]): boolean {
  const k = frame - t.first
  if (k < 0 || (k + 1) * 4 > t.boxes.length) return false
  const b = [t.boxes[k * 4], t.boxes[k * 4 + 1], t.boxes[k * 4 + 2], t.boxes[k * 4 + 3]]
  const iw = Math.min(b[0] + b[2] / 2, box[0] + box[2] / 2) - Math.max(b[0] - b[2] / 2, box[0] - box[2] / 2)
  const ih = Math.min(b[1] + b[3] / 2, box[1] + box[3] / 2) - Math.max(b[1] - b[3] / 2, box[1] - box[3] / 2)
  if (iw <= 0 || ih <= 0) return false
  const inter = iw * ih
  return inter / (b[2] * b[3] + box[2] * box[3] - inter) >= 0.5
}

/**
 * [groups] (lists of track ids, found among the tracks) applied to [tracks] that may have people already (a first grouping, hand merges,
 * a re-run's new blurs): only blurs with no person yet are labelled, an existing person is never changed, never joined to another, and
 * never given a blur that shares a frame with one of its own, and (with [locked]: the blurs turned off) never one that has a stretch turned off. A group with one person already adds its free blurs to it; a group with none
 * (or with several) makes one new person of its free blurs that never share a frame. Only labels change.
 */
export function addPeopleTo(tracks: readonly Track[], groups: readonly (readonly number[])[], locked?: ReadonlySet<number>): Track[] {
  const label = new Map<number, number>()
  let fresh = nextPerson(tracks)
  const live = (id: number) => (label.has(id) ? label.get(id)! : tracks.find((t) => t.id === id)?.person)
  const members = (key: number) => tracks.filter((t) => live(t.id) === key)
  const clash = (t: Track, others: readonly Track[]) => others.some((o) => overlaps(t.first, trackLast(t), o.first, trackLast(o)))
  for (const g of groups) {
    const ts = g.map((id) => tracks.find((t) => t.id === id)).filter((t): t is Track => !!t && !t.manual)
    // (A blur that is turned off is never given a person here: it stays on its own, so an off and a blurred face are never one person by this grouping.)
    const free = ts.filter((t) => live(t.id) === undefined && !locked?.has(t.id))
    if (!free.length) continue
    const keys = [...new Set(ts.map((t) => live(t.id)).filter((k): k is number => k !== undefined))]
    // A person with a stretch turned off is not joined by a free blur (a wrong join would show as a face going unblurred with it): the free ones make a new person.
    let key = keys.length === 1 && !members(keys[0]).some((t) => locked?.has(t.id)) ? keys[0] : undefined
    const placed: Track[] = key === undefined ? [] : members(key)
    for (const t of [...free].sort((a, b) => a.first - b.first || a.id - b.id)) {
      if (clash(t, placed)) continue
      if (key === undefined) { if (placed.length === 0) { placed.push(t); continue } key = fresh++; for (const p of placed) label.set(p.id, key) }
      label.set(t.id, key)
      placed.push(t)
    }
  }
  return tracks.map((t) => (label.has(t.id) ? { ...t, person: label.get(t.id)! } : t))
}

/**
 * [tracks] where a person made only of the blurs [ids] (a re-run's new ones) holds both blurs turned off and blurs that are on: each of the
 * off ones is taken out into a person of its own (a wrong match must never let one tap unblur a face that is blurred). Labels only.
 */
export function separateOff(tracks: readonly Track[], off: ReadonlySet<number>, ids: ReadonlySet<number>): Track[] {
  let fresh = nextPerson(tracks)
  const byPerson = new Map<number, Track[]>()
  for (const t of tracks) if (t.person !== undefined) byPerson.set(t.person, [...(byPerson.get(t.person) ?? []), t])
  const move = new Set<number>()
  for (const ms of byPerson.values()) {
    if (!ms.every((t) => ids.has(t.id)) || !ms.some((t) => off.has(t.id)) || !ms.some((t) => !off.has(t.id))) continue
    for (const t of ms) if (off.has(t.id)) move.add(t.id)
  }
  return tracks.map((t) => (move.has(t.id) ? { ...t, person: fresh++ } : t))
}

/**
 * The blurs [ids] that were compared and found alone (no person yet) are each given their own person, so they are not offered for grouping
 * again. The label `undefined` already means "its own person": nothing about which faces are blurred changes.
 */
export function settleAlone(tracks: readonly Track[], ids: ReadonlySet<number>): Track[] {
  let fresh = nextPerson(tracks)
  return tracks.map((t) => (ids.has(t.id) && !t.manual && t.person === undefined ? { ...t, person: fresh++ } : t))
}

/**
 * [groups] (found from blurs as they were when the grouping was sent: [sent], by id) reduced to the blurs that are still exactly that: the
 * same boxes (a split, a trim, a new follow or a move makes new ones) and the same first frame. A deleted or changed blur drops out of its
 * group and the rest of the group stays; a group left with under two blurs goes.
 */
export function unchangedGroups(groups: readonly (readonly number[])[], sent: ReadonlyMap<number, { boxes: unknown; first: number }>, now: ReadonlyMap<number, { boxes: unknown; first: number }>): number[][] {
  const same = (id: number) => { const a = sent.get(id), b = now.get(id); return !!a && !!b && a.boxes === b.boxes && a.first === b.first }
  return groups.map((g) => g.filter(same)).filter((g) => g.length > 1)
}
