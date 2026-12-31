// Editing blurs (tracks): new ones by hand, start and end, split, size, the result of following.
// Tracks are never changed in place: undo keeps the old ones.
import { trackLast } from './boxes.ts'
import type { BoxRun, Track } from './types'

export type Box = [number, number, number, number]

/** The smallest and largest size a blur can be set to (the app's 0.4 to 3). */
export const MIN_SCALE = 0.4
export const MAX_SCALE = 3

export function nextTrackId(tracks: Track[]): number {
  return tracks.reduce((m, t) => Math.max(m, t.id), -1) + 1
}

/** The box at frame [i], or the nearest one when [i] is outside the track. */
export function boxNear(t: Track, i: number): Box {
  const n = t.boxes.length / 4
  const k = Math.min(n - 1, Math.max(0, i - t.first))
  return [t.boxes[k * 4], t.boxes[k * 4 + 1], t.boxes[k * 4 + 2], t.boxes[k * 4 + 3]]
}

/** A new blur on frame [i] only (following it fills the rest). */
export function newTrack(id: number, i: number, box: Box): Track {
  return { id, first: i, boxes: Float32Array.from(box), best: i, manual: true }
}

/**
 * The frames the face of [t] was seen in: its own until it is edited, then the ones kept at that edit. Null: not known (edited
 * before they were kept).
 */
export function seenRange(t: Track): [number, number] | null {
  return t.seen ?? (t.edited ? null : [t.first, trackLast(t)])
}

/** [t] with its seen frames kept, before an edit changes its own. */
function keepSeen(t: Track): Track {
  const seen = seenRange(t)
  return seen ? { ...t, seen } : t
}

/** Frames [a, b] of [t], holding its first or last box where it didn't reach. */
function span(t: Track, a: number, b: number): Track {
  const out = new Float32Array((b - a + 1) * 4)
  for (let i = a; i <= b; i++) out.set(boxNear(t, i), (i - a) * 4)
  return { ...keepSeen(t), first: a, boxes: out, best: Math.min(b, Math.max(a, t.best)), edited: true }
}

/** The guessed boxes within frames [a, b]; undefined when none are left. */
export function clipRuns(runs: BoxRun[] | undefined, a: number, b: number): BoxRun[] | undefined {
  const out: BoxRun[] = []
  for (const r of runs ?? []) {
    const from = Math.max(a, r.first), to = Math.min(b, r.first + r.boxes.length / 4 - 1)
    if (from <= to) out.push({ first: from, boxes: r.boxes.slice((from - r.first) * 4, (to - r.first + 1) * 4) })
  }
  return out.length ? out : undefined
}

/** [t] with only the guessed boxes of frames [a, b]. */
function withGuess(t: Track, a: number, b: number): Track {
  if (!t.guess) return t
  const { guess, ...rest } = t
  const kept = clipRuns(guess, a, b)
  return kept ? { ...rest, guess: kept } : rest
}

/** [t] without the guessed boxes of the frames [f] found the face on (following); the others stay. */
function followed(t: Track, f: { first: number; boxes: Float32Array }): Track {
  if (!t.guess) return t
  const { guess, ...rest } = t
  const kept = [...(clipRuns(guess, -Infinity, f.first - 1) ?? []), ...(clipRuns(guess, f.first + f.boxes.length / 4, Infinity) ?? [])]
  return kept.length ? { ...rest, guess: kept } : rest
}

/** [t] starting at frame [i] (shorter, or longer holding its first box). */
export function setStart(t: Track, i: number): Track {
  const last = trackLast(t)
  const a = Math.min(i, last)
  return withGuess(span(t, a, last), a, Infinity)
}

/** [t] ending at frame [i]. */
export function setEnd(t: Track, i: number): Track {
  const b = Math.max(i, t.first)
  return withGuess(span(t, t.first, b), -Infinity, b)
}

/** [t] in two at frame [i]: [first, i - 1] keeps its id, [i, last] gets [newId]. */
export function split(t: Track, i: number, newId: number): [Track, Track] | null {
  const last = trackLast(t)
  if (i <= t.first || i > last) return null
  // Each half answers for its own side of the frames that were seen.
  const seen = seenRange(t)
  const part = (h: Track, a: number, b: number): Track => (seen ? { ...h, seen: [Math.max(a, seen[0]), Math.min(b, seen[1])] } : h)
  return [
    part(withGuess(span(t, t.first, i - 1), -Infinity, i - 1), -Infinity, i - 1),
    part(withGuess({ ...span(t, i, last), id: newId }, i, Infinity), i, Infinity),
  ]
}

/** Every box of [t] moved by (dx, dy) (fractions of the frame). */
export function shift(t: Track, dx: number, dy: number): Track {
  const move = (boxes: Float32Array) => {
    const b = Float32Array.from(boxes)
    for (let k = 0; k < b.length; k += 4) { b[k] += dx; b[k + 1] += dy }
    return b
  }
  return { ...keepSeen(t), boxes: move(t.boxes), ...(t.guess ? { guess: t.guess.map((r) => ({ first: r.first, boxes: move(r.boxes) })) } : {}), edited: true }
}

/**
 * Where following took [t] from frame [from]: [dir] 0 replaces it, 1 replaces it from [from] on,
 * -1 up to [from]. [res] covers [from] (and its boxes are without the user's size).
 */
export function applyFollow(t: Track, from: number, res: { first: number; boxes: Float32Array }, dir: number): Track {
  // A following is a new look at the face: all of it, or the side it went to.
  if (dir === 0) return followed({ ...t, first: res.first, boxes: res.boxes, best: from, edited: true, seen: [res.first, trackLast(res)] }, res)
  const r: Track = { ...t, first: res.first, boxes: res.boxes }
  const rLast = trackLast(r)
  const a = dir > 0 ? Math.min(t.first, from) : res.first
  const b = dir > 0 ? rLast : Math.max(trackLast(t), from)
  const out = new Float32Array((b - a + 1) * 4)
  for (let i = a; i <= b; i++) {
    const fromResult = dir > 0 ? i >= from : i <= from
    out.set(boxNear(fromResult ? r : t, i), (i - a) * 4)
  }
  const was = seenRange(t)
  const seen: [number, number] | null = was && (dir > 0 ? [Math.min(was[0], from), trackLast(res)] : [res.first, Math.max(was[1], from)])
  return followed({ ...t, first: a, boxes: out, best: from, edited: true, ...(seen ? { seen } : {}) }, res)
}

/** A blur's frames moved to new frame times (faces found after blurs were added by hand). */
export function retime(t: Track, oldTimes: Float64Array, frameAt: (time: number) => number): Track {
  const at = (i: number) => frameAt(oldTimes[i] ?? 0)
  return { ...t, first: at(t.first), best: at(t.best), ...(t.seen ? { seen: [at(t.seen[0]), at(t.seen[1])] as [number, number] } : {}), ...(t.guess ? { guess: t.guess.map((r) => ({ first: at(r.first), boxes: r.boxes })) } : {}) }
}
