// Extended detection's tiled fine pass: small, distant faces (15 to 30 px in a 1080 px wide frame) are lost when the whole frame is shrunk to
// the fine pass's side (960 px on the CPU, 1280 on the GPU: a 1080 x 1920 frame at half size makes a 24 px face 12 px, under RetinaFace's
// smallest anchor of 16 px; YuNet, at 640 px at most, sees it at a third). The tiles are cut from the frame at its own size (never shrunk), each at
// most TILE_SIDE (YuNet's input: both detectors see every face at the frame's own scale), with some overlap so a face on a seam is whole in one of
// them. Pure (no browser): tests/tiles.cjs imports it.
import type { Det } from './types'
// With the extension: tests/tiles.cjs runs it in Node as it is.
import { iou } from './fusion.ts'

/** A tile's longest side (px): YuNet's input side, so that it too runs on a tile at its own size. */
export const TILE_SIDE = 640
/** The share of a tile that the next one overlaps. */
export const TILE_OVERLAP = 0.15
/** The frames Extended detection decodes at most this long (px): the tiles' size is the frame's own, as near as that goes (a 4K frame is tiled at half size). */
export const TILE_DECODE_SIDE = 1920
/** The most tile faces a frame gets the crop re-check on (the likeliest first; the default's cap, MAX_EXTRA_CHECKS, is per batch of crops: a crowd has more). */
export const MAX_TILE_CHECKS = 36
/** A tile whose brightest and darkest luma are this close (0 to 255) is flat (letterbox bars, padding, a plain wall): no face in it. */
export const FLAT_RANGE = 8

/** A tile: its top left and size in the frame (px). [w] and [h] are multiples of 32 (the model's), a tile at an edge may reach past it (the canvas is black there). */
export interface Tile { x: number; y: number; w: number; h: number }

const up32 = (v: number) => Math.ceil(v / 32) * 32

/** One axis [len] px long in tiles of at most [side] px: [from, size]; one tile if the axis already fits. */
function axis(len: number, side: number, overlap: number): [number, number][] {
  if (len <= side) return [[0, len]]
  for (let n = 2; ; n++) {
    const size = Math.ceil(len / (n - (n - 1) * overlap))
    if (up32(size) <= side || n >= 16) {
      const t = Math.min(size, len)
      return Array.from({ length: n }, (_, i) => [Math.round((i * (len - t)) / (n - 1)), t] as [number, number])
    }
  }
}

/**
 * The tiles of a [w] x [h] frame for a fine pass of [fine] px, or none when the frame fits the fine pass (it is run at its own size
 * already: tiles would add nothing). Row by row.
 */
export function tilePlan(w: number, h: number, fine: number, side = TILE_SIDE, overlap = TILE_OVERLAP): Tile[] {
  if (Math.max(w, h) <= fine * 1.05) return []
  const xs = axis(w, side, overlap), ys = axis(h, side, overlap)
  const out: Tile[] = []
  for (const [y, th] of ys) for (const [x, tw] of xs) out.push({ x, y, w: up32(tw), h: up32(th) })
  return out
}

/** Whether a tile's luma [lo]..[hi] (0 to 255) says the tile is flat (over all its pixels). */
export const isFlat = (lo: number, hi: number) => hi - lo < FLAT_RANGE

/**
 * A tile's faces ([dets], fractions of the tile's canvas) as fractions of the frame ([fw] x [fh] px). A box that touches a seam (a tile side
 * that isn't the frame's edge) is half a face, or a face the next tile has whole: dropped. [real] is the tile's own size (the canvas may be wider).
 */
export function tileDets(dets: Det[], t: Tile, real: { w: number; h: number }, fw: number, fh: number): Det[] {
  const m = 3 // px
  const out: Det[] = []
  for (const d of dets) {
    const x0 = (d.cx - d.w / 2) * t.w, x1 = (d.cx + d.w / 2) * t.w, y0 = (d.cy - d.h / 2) * t.h, y1 = (d.cy + d.h / 2) * t.h
    const seam = (t.x > 0 && x0 < m) || (t.x + real.w < fw && x1 > real.w - m) || (t.y > 0 && y0 < m) || (t.y + real.h < fh && y1 > real.h - m)
    if (seam) continue
    out.push({ cx: (t.x + d.cx * t.w) / fw, cy: (t.y + d.cy * t.h) / fh, w: (d.w * t.w) / fw, h: (d.h * t.h) / fh, score: d.score, verify: d.verify })
  }
  return out
}

/**
 * The tiles' faces that are extra: from [cut] up, and not a face the default detection has ([kept]) or an earlier extra ([seen]) that is as sure of it: an
 * overlapping face (IoU over [same], as sensitivity.ts' extras) of a lower score doesn't hide a tile's stronger one (a weak 12 px detection from the shrunk frame must not
 * keep out the same face found at its own size), which is added as an extra beside it. Tiles only add: [kept] and [seen] are not changed.
 */
export const tileExtras = (kept: Det[], seen: Det[], found: Det[], cut: number, same: number): Det[] => {
  const out: Det[] = []
  for (const d of [...found].sort((a, b) => b.score - a.score)) {
    if (d.score < cut) continue
    if (kept.some((k) => k.score >= d.score && iou(k, d) > same) || seen.some((k) => k.score >= d.score && iou(k, d) > same) || out.some((k) => iou(k, d) > same)) continue
    out.push(d)
  }
  return out
}

/**
 * How much of the tiles' time [tileStart] to the pass's end the default detection would have spent anyway: its wait for YuNet's worker on the whole frame
 * ([ynDoneAt]: when that answer came, 0 if it had not), which the tiles now hide. The rest of the tiles' time is extra work, kept out of the pace; this part stays in it,
 * so the pace's inputs are the ones of a run without tiles.
 */
export const tileHiddenWait = (tileStart: number, ynDoneAt: number) => (ynDoneAt > tileStart ? ynDoneAt - tileStart : 0)

/** Whether the pace's new settings are lighter than the current ones: the tiles then end for the clip (a device that can't keep up with the default detection can't afford them). */
export const paceLowersDetection = (p: { reduced: boolean; side: number; rate: number }, side: number, rate: number) => p.reduced || p.side < side || p.rate < rate
