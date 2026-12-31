import { storageKey } from './channel'

/** A face found on one frame: center and size as fractions of the frame. */
export interface Det {
  cx: number
  cy: number
  w: number
  h: number
  score: number
  /** Score of the same face re-detected on a centered, upscaled crop (0 if not). */
  verify: number
}

/** Boxes of consecutive frames from [first]: 4 floats per frame (cx, cy, w, h), fractions of the frame. */
export interface BoxRun {
  first: number
  boxes: Float32Array
}

/** A face followed through the video: a box on each frame index it covers. */
export interface Track {
  id: number
  /** Frame indices, ascending, contiguous. */
  first: number
  /** 4 floats per frame (cx, cy, w, h), fractions of the frame. */
  boxes: Float32Array
  /** The best detection's frame (for the thumbnail). */
  best: number
  /** Placed by hand (and followed), not found by the detector. */
  manual?: boolean
  /** The blur's size relative to the face, set by the user (1 if not). */
  scale?: number
  /** An automatic blur the user changed (its start or end, a split, moved or followed again): "Run detection again" with Replace keeps it (lib/rerun.ts). */
  edited?: boolean
  /** The first and last frame the face was seen in, kept when a blur is first edited by hand (lib/tracks.ts `seenRange`): a start or an end cut short leaves frames of it uncovered. */
  seen?: [number, number]
  /** The person this face is: tracks with the same value are one person seen in several stretches (lib/reid.ts). Unset: its own person. Only a label: it never changes the frames a blur covers. */
  person?: number
  /**
   * Guessed coverage of a stretch in which the face was not seen (lib/cover.ts): more boxes, blurred and turned off with this
   * blur. They are no evidence of where the face was, so they are not part of the blur's own frames: grouping, joining and
   * thumbnails ignore them.
   */
  guess?: BoxRun[]
  /** A short piece the extra coverage added (lib/cover.ts): the grouping into people puts it with a person after the others are grouped. */
  piece?: boolean
}

export interface Analysis {
  /** Presentation time of each frame, seconds. */
  times: Float64Array
  width: number
  height: number
  fps: number
  tracks: Track[]
  /** First frames of the shots after the first (hard cuts). */
  cuts?: number[]
  /** Those of [cuts] after which the shapes are the same (lib/cuts.ts): the hole notice does not end a shot there. */
  softCuts?: number[]
  /** Automatic blurs with no clear detection behind them (a batch flags a video that has some). */
  lowConfidence?: number
  /** Detection ran lighter than the app's (a slow device: a smaller frame, fewer detections per second, or no YuNet): faces may be missed, so the video is to be checked. */
  reduced?: boolean
  /** Why it ran lighter: the browser closed the page for memory (a smaller pass, no tiles), the device was slow, or both (lib/lowmem.ts). */
  reducedBy?: import('./reducedby').ReducedBy
  /** Found with fast detection (the hybrid): a few things that are not faces may be blurred and a crowd is worth a look, so the video is to be checked. */
  fast?: boolean
  /** Found with selfie detection (BlazeFace, one close face): small or distant faces in the background may be missed, so the video is to be checked. */
  selfie?: boolean
  /** Found with extended detection (every frame, weaker evidence). */
  sensitive?: boolean
  /** The sensitivity it ran at (0..1, lib/sensitivity.ts). */
  sensitivity?: number
  /** The crops the faces can be grouped into people from, later (lib/reid-run.ts planOf): kept so grouping can be asked for after the detection. */
  reidPlan?: { id: number; frame: number; box: [number, number, number, number] }[]
}

export type BlurMode = 'blur' | 'pixelate' | 'solid'

export interface Look {
  mode: BlurMode
  /** 0..1 */
  strength: number
  /** Ellipse size relative to the face box. */
  padding: number
}

export const DEFAULT_LOOK: Look = { mode: 'blur', strength: 0.6, padding: 1.6 }

/** The look last chosen (the ready screen and the editor share it). */
export function loadLook(): Look {
  try {
    const l = JSON.parse(localStorage.getItem(storageKey('look')) ?? 'null')
    if (l && ['blur', 'pixelate', 'solid'].includes(l.mode)) return { ...DEFAULT_LOOK, ...l }
  } catch {}
  return DEFAULT_LOOK
}

export function saveLook(look: Look) {
  try { localStorage.setItem(storageKey('look'), JSON.stringify(look)) } catch {}
}

export function trackBox(t: Track, i: number): [number, number, number, number] | null {
  const k = i - t.first
  if (k < 0 || k * 4 >= t.boxes.length) return null
  return [t.boxes[k * 4], t.boxes[k * 4 + 1], t.boxes[k * 4 + 2], t.boxes[k * 4 + 3]]
}

export { trackLast } from './boxes'

/** The frame shown at [time] (seconds): the last one that starts at or before it. */
export function frameAt(times: Float64Array, time: number): number {
  let lo = 0, hi = times.length - 1
  if (hi < 0) return 0
  const t = time + 1e-4
  if (t < times[0]) return 0
  while (lo < hi) {
    const mid = (lo + hi + 1) >> 1
    if (times[mid] <= t) lo = mid
    else hi = mid - 1
  }
  return lo
}
