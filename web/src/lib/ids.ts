// Ids of blurs (tracks): never reused in a project, so a new blur can never inherit what a deleted one had (its crops for grouping, a
// person, a place in the off list). Pure (tests/reid.cjs).
const nextTrackId = (tracks: { id: number }[]): number => tracks.reduce((m, t) => Math.max(m, t.id), -1) + 1

/**
 * An id for a new blur: above every id there is and has been ([mark]: the highest there was, plus one), and never one still in [off]
 * (a deleted blur's id can linger there in an old project: the new blur would be born turned off, shown unblurred).
 */
export function freshTrackId(tracks: { id: number }[], mark: number, off: ReadonlySet<number>): number {
  let id = Math.max(nextTrackId(tracks), mark)
  while (off.has(id)) id++
  return id
}

/** The highest id a project has ever shown, plus one, from what it holds: its blurs, the crops' ids, and the off list. */
export function idMarkOf(tracks: { id: number }[], plan: readonly { id: number }[], off: Iterable<number>): number {
  let m = nextTrackId(tracks)
  for (const p of plan) m = Math.max(m, p.id + 1)
  for (const o of off) m = Math.max(m, o + 1)
  return m
}

