// The batch's time estimate knows how fast this device runs each detection mode: Extended's tiles make its analysis several times slower than Normal's (measured about 6x on 2 cores),
// Fast and Selfie differ too. Pure (tests/batchspeed.cjs imports it).

export type DetMode = 'normal' | 'extended' | 'fast' | 'selfie'
/** What a mode has learned: analysis time per video time, and render time per analysis time. */
export type ModeSpeed = { analysis: number; render: number }
/** Learned speeds of this device: analysis time per video time, render time per analysis time, speech recognition time per audio time; and the first two for each mode that has run. */
export type Speeds = { analysis: number; render: number; subs: number; byMode?: Partial<Record<DetMode, ModeSpeed>> }

const ok = (v: number | undefined): v is number => typeof v === 'number' && v > 0 && Number.isFinite(v)

/** The detection mode a batch runs in (as template.ts reads it: Extended wins over Fast, over Selfie). */
export const detModeOf = (s: { sensitive: boolean; fast: boolean; selfie: boolean }): DetMode => (s.sensitive ? 'extended' : s.fast ? 'fast' : s.selfie ? 'selfie' : 'normal')

/** The speeds to estimate a video of [mode] with: that mode's own once it has run on this device, else the general ones (all modes together, as before). */
export function speedsFor(sp: Speeds, mode: DetMode): ModeSpeed {
  const m = sp.byMode?.[mode]
  return { analysis: ok(m?.analysis) ? m!.analysis : sp.analysis, render: ok(m?.render) ? m!.render : sp.render }
}

/**
 * The speeds after a video of [mode] was measured ([patch]; a field that is not a good number is left out). Each measure moves a learned value halfway (a video's own oddities
 * don't take over); a mode's first measure is taken as it is (there is no guess to average with: the general speed is of other modes).
 */
export function learnSpeeds(sp: Speeds, patch: Partial<Speeds>, mode: DetMode): Speeds {
  const next: Speeds = { ...sp }
  for (const k of ['analysis', 'render', 'subs'] as const) {
    const v = patch[k]
    if (ok(v)) next[k] = (sp[k] + v) / 2
  }
  const mine = { ...sp.byMode?.[mode] } as Partial<ModeSpeed>
  for (const k of ['analysis', 'render'] as const) {
    const v = patch[k]
    if (ok(v)) mine[k] = ok(mine[k]) ? (mine[k]! + v) / 2 : v
  }
  if (mine.analysis !== undefined || mine.render !== undefined) next.byMode = { ...sp.byMode, [mode]: { analysis: mine.analysis ?? sp.byMode?.[mode]?.analysis ?? next.analysis, render: mine.render ?? sp.byMode?.[mode]?.render ?? next.render } }
  return next
}
