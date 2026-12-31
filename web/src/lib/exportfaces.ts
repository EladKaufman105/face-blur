// The export sheet's line about the faces: on how many of the faces list's people the blur is on, and on how many it is off
// (the app's `EditModel.exportFaces`). It says nothing of how much of a face a blur covers.
import type { CutMap } from './cutmap'
import type { Person } from './reid'
import { trackLast } from './boxes.ts'

export type ExportFaces = { on: number; off: number }

/**
 * [people] are the faces list's own (a blur added by hand is one of its own). A person is "on" with every stretch of theirs that
 * is in the exported video on, "off" with any of those off. A stretch wholly cut out of the video doesn't count, nor a person
 * with no other.
 */
export function exportFaces(people: readonly Person[], off: ReadonlySet<number>, times: ArrayLike<number>, cuts: Pick<CutMap, 'isCut'>): ExportFaces {
  const inVideo = (t: Person['tracks'][number]) => {
    for (let i = t.first; i <= trackLast(t); i++) if (i >= times.length || !cuts.isCut(times[i])) return true
    return false
  }
  const out = { on: 0, off: 0 }
  for (const p of people) {
    const there = p.tracks.filter(inVideo)
    if (there.length === 0) continue
    if (there.some((t) => off.has(t.id))) out.off++
    else out.on++
  }
  return out
}
