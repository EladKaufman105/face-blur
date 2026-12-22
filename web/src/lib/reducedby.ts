// Why a detection ran lighter, kept on the analysis (pure: tests import it).
/** Why a detection ran lighter: the browser closed the page for memory (level 2: a smaller pass, no tiles), the device was slow (the pace), or both. Kept on the analysis. */
export type ReducedBy = 'memory' | 'slow' | 'both'
export function reducedBy(memory: boolean, slow: boolean): ReducedBy | undefined {
  return memory && slow ? 'both' : memory ? 'memory' : slow ? 'slow' : undefined
}
/** Two runs' reasons joined (a re-run that adds to the first): never fewer reasons. */
export function joinReducedBy(a?: ReducedBy, b?: ReducedBy): ReducedBy | undefined {
  return reducedBy(a === 'memory' || a === 'both' || b === 'memory' || b === 'both', a === 'slow' || a === 'both' || b === 'slow' || b === 'both')
}
