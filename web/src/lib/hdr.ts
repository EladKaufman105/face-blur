// HDR input: the export draws the picture in standard colours, so it says so (no i18n here: the follow worker imports it).

/** Whether a video track's colours are HDR: a PQ or HLG transfer, as the app's VideoInfo. */
export function isHdrColor(cs: { transfer?: string | null } | null | undefined): boolean {
  return cs?.transfer === 'pq' || cs?.transfer === 'hlg'
}
