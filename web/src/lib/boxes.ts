import type { Track } from './types'

export function trackLast(t: Pick<Track, 'first' | 'boxes'>) {
  return t.first + t.boxes.length / 4 - 1
}

/** Every box [t] blurs on frame [i]: its own and its guessed ones. */
export function trackBoxes(t: Pick<Track, 'first' | 'boxes' | 'guess'>, i: number): [number, number, number, number][] {
  const out: [number, number, number, number][] = []
  for (const r of [t, ...(t.guess ?? [])]) {
    const k = i - r.first
    if (k >= 0 && k * 4 < r.boxes.length) out.push([r.boxes[k * 4], r.boxes[k * 4 + 1], r.boxes[k * 4 + 2], r.boxes[k * 4 + 3]])
  }
  return out
}
