// The export sheet's line about the faces: how many of the faces list's people stay blurred in the exported video, and how
// many are visible in it (the app's `EditModel.exportFaces`).
import type { CutMap } from './cutmap'
import type { Person } from './reid'
import { seenRange } from './tracks.ts'
import { trackLast } from './boxes.ts'

export type ExportFaces = { blurred: number; visible: number }

/**
 * [people] are the faces list's own (a blur added by hand is one of its own). It may say visible for one that is blurred,
 * never the other way round: a person is blurred only with every stretch on and every frame it was seen in, outside the
 * parts cut out, covered; a blur's start or end cut short leaves it visible, and so does a blur edited before its frames
 * were kept (`seenRange` is null). A person with a stretch off is visible, cut out or not. One with every frame of its
 * blurs cut out is not in the video, and is not counted.
 */
export function exportFaces(people: readonly Person[], off: ReadonlySet<number>, times: ArrayLike<number>, cuts: Pick<CutMap, 'isCut'>): ExportFaces {
  const kept = (i: number) => i >= times.length || !cuts.isCut(times[i])
  const any = (a: number, b: number, f: (i: number) => boolean) => { for (let i = a; i <= b; i++) if (f(i)) return true; return false }
  let blurred = 0, visible = 0
  for (const p of people) {
    const uncovered = p.tracks.some((t) => {
      const seen = seenRange(t)
      return !seen || any(seen[0], seen[1], (i) => (i < t.first || i > trackLast(t)) && kept(i))
    })
    if (uncovered || p.tracks.some((t) => off.has(t.id))) visible++
    else if (p.tracks.some((t) => any(t.first, trackLast(t), kept))) blurred++
  }
  return { blurred, visible }
}
