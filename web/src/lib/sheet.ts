// The phone editor's tool sheet: a pinned stage (top bar, video, transport, timeline, alert strip) and, under it, a tool sheet
// with three snaps (peek, half, full). The numbers are in one place, and the same as the app's (EditorSheet.kt, docs/parity.md).
//
// The flag: the beta has the new editor on, the release has it off; Settings has a switch (stored per channel). For tests and
// demos `?sheet=1` or `?sheet=0` in the address wins for the page's life (it is not stored).

import { BETA, storageKey } from './channel'

export type SheetSnap = 'peek' | 'half' | 'full'
export type Density = 'full' | 'compact' | 'mini'

const KEY = storageKey('sheet')
const QUERY: boolean | null = (() => {
  try {
    const q = new URLSearchParams(location.search).get('sheet')
    return q === '1' ? true : q === '0' ? false : null
  } catch { return null }
})()

/** Whether the phone editor is the new one: the address's `?sheet=`, else the Settings switch, else the channel (the beta on, the release off). */
export function sheetFlag(): boolean {
  if (QUERY !== null) return QUERY
  try {
    const v = localStorage.getItem(KEY)
    if (v === '1') return true
    if (v === '0') return false
  } catch {}
  return BETA
}

/** The Settings switch. Takes effect when the editor is next opened. */
export function setSheetFlag(on: boolean): void {
  try { localStorage.setItem(KEY, on ? '1' : '0') } catch {}
}

/** The fixed sizes, in px (dp in the app). */
export const SHEET = {
  top: 56,
  transport: 44,
  /** The status strip under the video: one line (blur off, finding faces, protected, to check). */
  strip: 40,
  /** The one-time hint about where the tools are (a phone, before any group is opened). */
  hint: 48,
  gap: 4,
  /** The handle row: the grip and the Bigger / Smaller buttons, each a 44 px touch target. */
  handle: 44,
  groups: 60,
  peek: 104,
  /** The most the full timeline takes by default: it is as tall as its rows need ([timelineFull]: the ruler, the filmstrip, a lane each for the subtitles and the sounds, a row for each face lane), and it is cut only between rows. */
  tlFull: 150,
  tlCompact: 98,
  tlMini: 48,
  /** Below this height (after the keyboard) there is no half snap. */
  shortH: 600,
  margin: 6,
  /** With the keyboard up the sheet keeps this much (a field and its header) as long as the strip and the video's minimum leave it. */
  kbSheetMin: 120,
  /** With the keyboard up the sheet keeps at least this much (the focused field), ahead of the video's keyboard minimum. */
  kbSheetFloor: 56,
  /** The video's smallest height at the full snap, with the keyboard down. */
  videoMin: (H: number) => Math.max(140, 0.2 * H),
  /** With the keyboard up: clamp(72, 22% of what is left, 120). */
  videoKb: (H: number) => Math.min(120, Math.max(72, 0.22 * H)),
}

/** The full timeline's parts (px): the frame, ruler and filmstrip with no lane; a lane for the subtitles; one for the sounds; one row of faces. As the app's `SheetSpec.TL_*` (`timelineFull`). */
const TLP = { base: 76, subs: 30, sfx: 30, row: 16 }
const tlFixed = (hasSubs: boolean, hasSfx: boolean) => TLP.base + (hasSubs ? TLP.subs : 0) + (hasSfx ? TLP.sfx : 0)
/** How many rows of faces the full timeline shows whole: as many as there are, as many as fit under [SHEET.tlFull] (the rest scroll), and never fewer than 2 (where there are 2). */
export const timelineRows = (hasSubs: boolean, hasSfx: boolean, rows: number): number =>
  Math.min(rows, Math.max(2, Math.floor((SHEET.tlFull - tlFixed(hasSubs, hasSfx)) / TLP.row)))
/** The full timeline's height for these lanes: whole rows only, so no row is ever cut in half. */
export const timelineFull = (hasSubs: boolean, hasSfx: boolean, rows: number): number => tlFixed(hasSubs, hasSfx) + timelineRows(hasSubs, hasSfx, rows) * TLP.row

export const TL_H: Record<Density, number> = { full: SHEET.tlFull, compact: SHEET.tlCompact, mini: SHEET.tlMini }

/** A density's height in a layout: the mini one is smaller when the strip and the video's minimum leave no more room. */
export const tlHeight = (l: SheetLayout, d: Density): number => (d === 'mini' ? l.miniH : d === 'full' ? l.tlFull : TL_H[d])

export interface SheetLayout {
  /** The sheet's height at each snap (half is null on a short screen, or where it would be the same as peek or full). */
  peek: number
  half: number | null
  full: number
  videoMin: number
  /** The room the stage's fixed parts take: the top bar, the transport, the alert strip and the gaps between them. */
  fixed: number
  /** The mini timeline's height: SHEET.tlMini, or less when nothing more is left (the timeline gives way last). */
  miniH: number
  /** The full timeline's height here ([timelineFull]). */
  tlFull: number
}

/**
 * H: the editor's height (between the system bars, the keyboard already out of it). extra: the room the stage's other parts take, with
 * their gaps: the alert strip (0 with none) and a selected blur's bar. They take their own room, and the snaps shrink to fit them.
 * The strip and the sheet's peek (the groups row) win, then the video's minimum. What is left is for the sheet and the timeline: the sheet gives way first (its full snap is
 * what is left, down to its peek), then the timeline (the mini one shrinks to what remains, down to nothing).
 */
export function sheetLayout(H: number, extra: number, tlFull: number = SHEET.tlFull): SheetLayout {
  // The top bar, the video, the transport, the timeline and the sheet: four gaps.
  const fixed = SHEET.top + SHEET.transport + SHEET.gap * 4 + extra
  // The groups row (the peek) comes before the video's minimum: the video gives way to it, so an opened alert or a capped strip never takes the sheet under its peek.
  const vmin = Math.min(SHEET.videoMin(H), Math.max(0, H - fixed - SHEET.peek))
  const room = Math.max(0, H - fixed - vmin)
  const wantFull = room - SHEET.tlMini - SHEET.margin
  let full: number
  let miniH: number
  if (wantFull >= SHEET.peek) {
    full = Math.round(wantFull)
    miniH = SHEET.tlMini
  } else {
    full = Math.min(SHEET.peek, room)
    miniH = Math.max(0, Math.min(SHEET.tlMini, room - full - SHEET.margin))
  }
  const peek = Math.min(SHEET.peek, full)
  const wanted = Math.min(380, Math.max(260, 0.42 * H))
  const halfRoom = room - SHEET.tlCompact
  const half = H < SHEET.shortH ? null : Math.round(Math.min(wanted, halfRoom))
  return { peek, half: half !== null && half > peek + 24 && half < full - 24 ? half : null, full, videoMin: vmin, fixed, miniH, tlFull }
}

/**
 * With the keyboard up: the sheet is full (its header, the groups and the transport are gone), the timeline is mini. What gives way, last to
 * first: the alert strip (it scrolls as a whole when it alone is too tall: [alertMax]), the sheet's floor (SHEET.kbSheetFloor: the focused
 * field), the video's keyboard minimum, the top bar (dropped whole, never part of it), then what is left goes to the sheet (up to SHEET.kbSheetMin, then the mini timeline).
 * `top` is the top bar's height (it gives way only after the video has), `videoMin` the video's (it gives way before the top bar).
 */
export function keyboardLayout(H: number, extra: number): { sheet: number; videoMin: number; timeline: number; top: number } {
  // The top bar, the video, the timeline and the sheet: three gaps.
  let left = Math.max(0, H - extra - SHEET.gap * 3 - SHEET.kbSheetFloor)
  const video = Math.min(SHEET.videoKb(H), left)
  left -= video
  // The top bar goes whole or stays whole (never a part of it).
  const top = left >= SHEET.top ? SHEET.top : 0
  left -= top
  const more = Math.max(Math.min(left, SHEET.kbSheetMin - SHEET.kbSheetFloor), left - SHEET.tlMini)
  left -= more
  const timeline = Math.min(SHEET.tlMini, left)
  return { sheet: Math.round(SHEET.kbSheetFloor + more), videoMin: video, timeline, top }
}

/**
 * The most room the alert strip may take before it scrolls as a whole: with the keyboard up all but the sheet's floor; else all but the top bar, the transport and the sheet's peek.
 * The selected clip's bar (`ctx`, its height, 0 when it is not shown) and its gap come out of it first: the sheet never drops under its peek.
 */
export const alertMax = (H: number, kb: boolean, ctx = 0): number => Math.max(0, (kb ? H - SHEET.kbSheetFloor - SHEET.gap * 4 : H - SHEET.top - SHEET.transport - SHEET.gap * 5 - SHEET.peek) - (ctx > 0 ? ctx + SHEET.gap : 0))

export const snapHeight = (l: SheetLayout, s: SheetSnap): number => (s === 'peek' ? l.peek : s === 'half' ? l.half ?? l.full : l.full)

/** The snaps there are, from the smallest. */
export const snapsOf = (l: SheetLayout): SheetSnap[] => (l.half === null ? ['peek', 'full'] : ['peek', 'half', 'full'])

/** The snap nearest a height (a drag's end, projected by the fling). */
export function nearest(l: SheetLayout, h: number): SheetSnap {
  let best: SheetSnap = 'peek'
  let d = Infinity
  for (const s of snapsOf(l)) {
    const e = Math.abs(snapHeight(l, s) - h)
    if (e < d) { d = e; best = s }
  }
  return best
}

/**
 * The timeline's density at a snap: peek the full one, half the compact one, full the mini one. When the video would be left
 * under its minimum (an alert strip with several lines, a short screen) the timeline gives way to the next one down.
 */
export function densityFor(l: SheetLayout, H: number, sheetH: number, snap: SheetSnap): Density {
  const order: Density[] = snap === 'peek' ? ['full', 'compact', 'mini'] : snap === 'half' ? ['compact', 'mini'] : ['mini']
  for (const d of order) if (H - l.fixed - sheetH - tlHeight(l, d) >= l.videoMin - 1) return d
  return 'mini'
}

/**
 * The snap a tool opens at: the one kept for the session (half to begin with; an open snap is only ever half or full, so a tool,
 * the lists of subtitles, speakers and bleep words among them, opens at half at least); a short screen has no half.
 */
let kept: SheetSnap = 'half'
export function keptSnap(l: SheetLayout | null): SheetSnap {
  return kept === 'half' && l && l.half === null ? 'full' : kept
}
/** A snap the person chose (a drag, the buttons, the handle) while a tool was open: kept for the session. */
export function keepSnap(s: SheetSnap): void {
  if (s !== 'peek') kept = s
}

/** The snap names, for the handle's label. */
export const SNAP_NAME: Record<SheetSnap, string> = { peek: 'מכווץ', half: 'חצי', full: 'מלא' }
