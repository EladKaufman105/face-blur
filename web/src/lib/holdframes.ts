/**
 * When a frame that stays on screen for long (a frozen stretch: the source has no frame there) is given again, so the subtitles drawn on
 * it can change in the middle. The same rule as the app's HoldFrames (effects/HoldEffect.kt). Pure; times in seconds.
 */
const LONG = 0.1
const STEP = 1 / 30

/** The times at which a frame shown from [start] for [duration] is drawn: once, or in steps when it is long and a subtitle of [cues] is in that time. */
export function holdTimes(start: number, duration: number, cues: { start: number; end: number }[]): number[] {
  const end = start + duration
  const out = [start]
  if (!(duration > LONG) || !cues.some((c) => c.start < end && c.end > start)) return out
  for (let k = 1; start + k * STEP <= end - STEP / 2; k++) out.push(start + k * STEP)
  return out
}
