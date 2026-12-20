/**
 * The "+N" task list's room (StatusStrip.tsx): the screen's vertical bands that no privacy element and no strip covers. The list is drawn in the tallest
 * band, and only when one is at least `MIN_BAND` high: with no such band (a phone on its side, the keyboard up) it is not opened at all, since any place
 * for it would cover a caveat, a warning or an alert.
 */
export type Band = [number, number]

/** The least height a list gets (about one row and its padding). */
export const MIN_BAND = 48

/** What is left of [lo, hi] when every `cuts` band is taken out, the tallest first. */
export function freeBands(lo: number, hi: number, cuts: Band[]): Band[] {
  let free: Band[] = [[lo, hi]]
  for (const [a, b] of cuts) {
    const next: Band[] = []
    for (const [x, y] of free) {
      if (b <= x || a >= y) { next.push([x, y]); continue }
      if (a > x) next.push([x, a])
      if (b < y) next.push([b, y])
    }
    free = next
  }
  return free.sort((p, q) => (q[1] - q[0]) - (p[1] - p[0]))
}

/** The band the list may use: the tallest one of at least `min`, or null when none is (the list must not open). */
export function listBand(lo: number, hi: number, cuts: Band[], min = MIN_BAND): Band | null {
  const [best] = freeBands(lo, hi, cuts)
  return best && best[1] - best[0] >= min ? best : null
}
