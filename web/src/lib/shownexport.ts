// The subtitles of an export (and its .srt file) at their shown times (lib/cueshow.ts), with their words' times moved along.
import { cueShow, type SubTiming } from './cueshow'
import type { Range } from './cutmap'
import { cueWordTimes } from './subrender'
import type { Cue, Word } from './subtitles'

/**
 * [out]: the subtitles as they are to be written (masked, cut words taken out, times still the stored ones). [cues]: all of them, stored,
 * which decide when each shows. What is hidden was decided before this: only the times change.
 */
export function atShownTimes(out: Cue[], cues: Cue[], words: Word[], cuts: Range[], timing: SubTiming, videoEnd: number): Cue[] {
  if (timing.shift === 0 && !timing.noGaps) return out
  const view = cueShow(cuts, timing, videoEnd)
  const sorted = [...cues].sort((a, b) => a.start - b.start)
  const times = view.times(sorted)
  const byId = new Map(sorted.map((c, i) => [c.id, times[i]]))
  return out.map((c) => {
    const at = byId.get(c.id)
    if (!at) return c
    // (The words are placed by the stored times: a subtitle with words cut out of it keeps those of the words left.)
    const said = cueWordTimes(c.text.split('\n')[0], c.wi, words, c.start, c.end)
    return { ...c, start: at.start, end: at.end, shown: { sayEnd: at.sayEnd, words: said && view.words(said, at) } }
  })
}
