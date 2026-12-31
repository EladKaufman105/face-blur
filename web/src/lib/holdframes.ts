/**
 * When a frame that stays on screen for long (a frozen stretch: the source has no frame there) is given again, so the subtitles drawn on
 * it can change in the middle: when one appears or leaves and, with an effect that moves, in steps while one is on. The same rule as the
 * app's HoldFrames (effects/HoldEffect.kt). Pure; times in seconds.
 */
const LONG = 0.1
const STEP = 1 / 30
type Stretch = readonly [number, number] | number[]
/** No step this close to another frame. */
const NEAR = 0.005

/**
 * The times at which a frame shown from [start] for [duration] is drawn: at its start, and at every change after it. [cuts]: the stretches
 * taken out later (start, end): what changed inside one shows where it ends. (Times inside a cut are dropped there.)
 */
export function holdTimes(start: number, duration: number, cues: { start: number; end: number }[], animated: boolean, step = STEP, cuts: Stretch[] = []): number[] {
  const end = start + duration
  if (!(duration > LONG)) return [start]
  const edges = new Set<number>()
  const steps: number[] = []
  for (const c of cues) {
    if (c.start >= end || c.end <= start) continue
    edges.add(c.start)
    edges.add(c.end)
    if (animated) {
      const from = Math.max(c.start, start), to = Math.min(c.end, end)
      for (let k = 1; from + k * step < to; k++) steps.push(from + k * step)
    }
  }
  if (edges.size) for (const c of cuts) edges.add(c[1])
  const out = [start]
  // The changes themselves always; a step only where it is not right beside another time.
  for (const t of [...edges, ...steps].sort((a, b) => a - b)) {
    const last = out[out.length - 1]
    if (t <= last || t >= end || (!edges.has(t) && (t - last < NEAR || end - t < NEAR))) continue
    out.push(t)
  }
  return out
}

/**
 * [holdTimes], but at most [most] pictures (they are all in memory until they are encoded): with more, the steps of a moving effect go
 * further apart, down to the changes alone. Those are never left out.
 */
export function holdTimesUpTo(most: number, start: number, duration: number, cues: { start: number; end: number }[], animated: boolean, cuts: Stretch[] = []): number[] {
  if (animated) {
    for (let step = STEP; step <= duration; step *= 2) {
      const at = holdTimes(start, duration, cues, true, step, cuts)
      if (at.length <= most) return at
    }
  }
  return holdTimes(start, duration, cues, false, STEP, cuts)
}
