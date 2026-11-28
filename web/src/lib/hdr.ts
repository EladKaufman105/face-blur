// HDR input: the export draws the picture in standard colours, so it says so (no i18n here: the follow worker imports it).

/**
 * Whether a video track's colours are HDR: a PQ or HLG transfer, or BT.2020 primaries (what the app's `canKeepHdr`
 * keeps in HEVC). [flag] is the container's own "high dynamic range" answer.
 */
export function isHdrColor(cs: { transfer?: string | null; primaries?: string | null } | null | undefined, flag = false): boolean {
  return flag || cs?.transfer === 'pq' || cs?.transfer === 'hlg' || cs?.primaries === 'bt2020'
}
