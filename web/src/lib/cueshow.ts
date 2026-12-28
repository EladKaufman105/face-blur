// When subtitles show (the app's `CueShow` in edit/CueShow.kt; vectors: shared/vectors/subs/timing.json): all of them moved earlier or
// later, and with no gaps between them. Display only: cues, words and bleeps keep the stored times, so nothing that decides what is
// bleeped, masked or cut reads anything made here. Times are set by hand only with no shift ([handTimesAllowed]). The shift and the gaps are counted in the cut video's time (what the viewer watches), so
// a cut never eats a shift and a gap across a cut is as short as it looks. With no shift and gaps allowed, everything is the stored time.
import { CUE_LAST_MIN_MS, CUE_MIN_WORD_MS, CUE_NO_GAP_MS, CUE_SHIFT_MAX_MS, CUE_SHIFT_STEP_MS } from '../gen/cues.ts'
import type { Range } from './cutmap'

/** The project's two display settings: every subtitle moved by [shift] seconds (negative: earlier), and no gaps between them. */
export interface SubTiming { shift: number; noGaps: boolean }
export const NO_TIMING: SubTiming = { shift: 0, noGaps: false }

/** A shift in range and on the slider's steps (seconds). */
export function snapShift(seconds: number): number {
  const ms = Math.round((Number.isFinite(seconds) ? seconds * 1000 : 0) / CUE_SHIFT_STEP_MS) * CUE_SHIFT_STEP_MS
  return Math.max(-CUE_SHIFT_MAX_MS, Math.min(CUE_SHIFT_MAX_MS, ms)) / 1000 || 0
}

/** A saved project's timing (older ones have none). */
export function timingOf(t: Partial<SubTiming> | undefined): SubTiming {
  return { shift: snapShift(t?.shift ?? 0), noGaps: t?.noGaps === true }
}

/**
 * Whether a subtitle's times may be set by hand: only while nothing is shifted, so that what is on screen is what is stored. With "no gaps"
 * alone a line only stays up longer; the playhead and the stored times are the same.
 */
export const handTimesAllowed = (timing: SubTiming) => timing.shift === 0

declare module './subtitles' {
  interface Cue {
    /** On a copy made to be shown or exported: its times are the shown ones, with these. Never saved. */
    shown?: { sayEnd: number; words: number[] | null }
  }
}

/** When a subtitle shows; [sayEnd]: where it would leave without "no gaps" (the effects spread its words up to there). Seconds. */
export interface Shown { start: number; end: number; sayEnd: number }

// Counted in whole microseconds: a time at a cut's edge must land exactly on it, which sums of fractions don't.
const toUs = (s: number) => Math.round(s * 1e6)

export function cueShow(cuts: Range[], timing: SubTiming, videoEnd: number) {
  const gone = cuts.filter(([a, b]) => b > a).map(([a, b]) => [toUs(a), toUs(b)]).sort((x, y) => x[0] - y[0])
  const shift = toUs(timing.shift)
  /** [t] in the cut video (a time inside a cut: where the cut was). */
  const kept = (t: number) => {
    let out = t
    for (const [a, b] of gone) {
      if (t <= a) break
      out -= Math.min(t, b) - a
    }
    return out
  }
  /** The source time of [k] in the cut video; at a cut's place: after it ([after]) or before it. */
  const source = (k: number, after: boolean) => {
    let t = k
    for (const [a, b] of gone) {
      if (after ? t >= a : t > a) t += b - a
      else break
    }
    return t
  }
  /** Where the sound of stored time [t] shows. */
  const point = (t: number) => (shift === 0 ? t : source(Math.max(0, kept(toUs(t)) + shift), true) / 1e6)
  return {
    point,
    /** The stored time that shows at [t] (the playhead): where "split at the playhead" cuts a line. */
    stored: (t: number) => (shift === 0 ? t : source(Math.max(0, kept(toUs(t)) - shift), true) / 1e6),
    /**
     * The shown times of subtitles with the stored [list] (in order of start). One cut out of the video entirely stays as stored (it shows
     * nowhere). A shift never takes one before the video's start or past its end so far that it is gone, or over its neighbor.
     */
    times(list: { start: number; end: number }[]): Shown[] {
      const out: Shown[] = list.map((c) => ({ start: c.start, end: c.end, sayEnd: c.end }))
      if (shift === 0 && !timing.noGaps) return out
      const live = list.map((_, i) => i).filter((i) => kept(toUs(list[i].end)) > kept(toUs(list[i].start)))
      const n = live.length
      const a = live.map((i) => kept(toUs(list[i].start))), b = live.map((i) => kept(toUs(list[i].end)))
      const x = a.map((v) => v + shift), y = b.map((v) => v + shift)
      const keep = a.map((v, i) => Math.min(b[i] - v, CUE_LAST_MIN_MS * 1000))
      for (let i = 0; i < n; i++) {
        if (x[i] < 0) x[i] = 0
        if (i > 0 && a[i] >= b[i - 1] && x[i] < y[i - 1]) x[i] = y[i - 1]
        y[i] = Math.max(y[i], x[i] + keep[i])
      }
      if (shift > 0) {
        const last = Math.max(kept(toUs(videoEnd)), ...b, 0)
        // (One that ends past the video, a line made by hand near the end, still starts inside it.)
        const edge = videoEnd > 0 ? kept(toUs(videoEnd)) : last
        for (let i = n - 1; i >= 0; i--) {
          x[i] = Math.min(x[i], Math.max(a[i], edge - keep[i]))
          y[i] = Math.min(y[i], last)
          if (i + 1 < n && b[i] <= a[i + 1] && y[i] > x[i + 1]) {
            y[i] = x[i + 1]
            x[i] = Math.max(0, Math.min(x[i], y[i] - keep[i]))
          }
        }
      }
      for (let i = 0; i < n; i++) {
        // No gaps: until the next one appears, unless there was a real silence between them.
        const end = timing.noGaps && i + 1 < n && a[i + 1] - b[i] < CUE_NO_GAP_MS * 1000 ? Math.max(y[i], x[i + 1]) : y[i]
        const c = list[live[i]]
        out[live[i]] = {
          start: x[i] === a[i] ? c.start : source(x[i], true) / 1e6,
          end: end === b[i] ? c.end : source(end, false) / 1e6,
          sayEnd: y[i] === b[i] ? c.end : source(y[i], false) / 1e6,
        }
      }
      return out
    },
    /**
     * A subtitle's word times, from their stored reveal times: moved with the shift and kept inside it, in order. The first one shows with
     * the subtitle, also when a shift pushed against an end of the video pulled its start earlier than the shifted word.
     */
    words(times: number[], s: Shown): number[] {
      if (shift === 0) return times
      const n = times.length
      const show = Math.min(CUE_MIN_WORD_MS / 1000, Math.max(0, s.end - s.start) / Math.max(1, n))
      const out = times.map((t) => Math.max(s.start, point(t)))
      for (let i = n - 1, top = s.sayEnd - show; i > 0; i--, top = out[i + 1] - show) out[i] = Math.max(s.start, Math.min(out[i], top))
      if (n > 0) out[0] = s.start
      return out
    },
  }
}
