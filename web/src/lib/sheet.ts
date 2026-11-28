// DEMO of the phone editor's tool sheet (option A of the layout redesign): a pinned stage (top bar, video, transport,
// timeline) and, under it, a tool sheet with three snaps. Behind a flag that is off by default: `?sheet=1` in the
// address (`?sheet=0` turns it off again) or localStorage `onit.sheet` = "1". The app's matching flag is debug-only.
// The numbers are in one place, the same as the app's (EditorSheet.kt): see the PR's table.

import type { Track } from './types'

export type SheetSnap = 'peek' | 'half' | 'full'
export type Density = 'full' | 'compact' | 'mini'

function readFlag(): boolean {
  try {
    const q = new URLSearchParams(location.search).get('sheet')
    if (q === '1') { localStorage.setItem('onit.sheet', '1'); return true }
    if (q === '0') { localStorage.removeItem('onit.sheet'); return false }
    return localStorage.getItem('onit.sheet') === '1'
  } catch { return false }
}

/** Read once when the page loads (the address may be cleaned later, as when a shared video arrives). */
const ON = readFlag()
export const sheetFlag = () => ON

// With the flag on the keyboard shrinks the layout viewport (Android Chrome), as the sheet's arithmetic counts it; the viewport meta is changed only here.
if (ON) {
  try {
    const m = document.querySelector('meta[name=viewport]')
    const c = m?.getAttribute('content') ?? ''
    if (m && !/interactive-widget/.test(c)) m.setAttribute('content', c + ', interactive-widget=resizes-content')
  } catch {}
}

/** The fixed sizes, in px (dp in the app). */
export const SHEET = {
  top: 56,
  transport: 44,
  gap: 4,
  handle: 22,
  groups: 60,
  peek: 82,
  tlFull: 190,
  tlCompact: 98,
  tlMini: 48,
  videoMin: (H: number) => Math.max(140, 0.2 * H),
  /** With the keyboard up the video keeps this much. */
  videoKb: 72,
  /** Below this height (after the keyboard) there is no half snap. */
  shortH: 600,
  margin: 6,
}

export interface SheetLayout {
  /** The sheet's height at each snap (half is null on a short screen). */
  peek: number
  half: number | null
  full: number
  /** What the timeline's height is at each density. */
  tl: Record<Density, number>
  videoMin: number
}

/**
 * H: the editor's height (between the system bars, the keyboard already out of it). alert: the alert strip's height (0 with none).
 * The strip takes its own room, and the snaps shrink to fit it.
 */
export function sheetLayout(H: number, alert: number): SheetLayout {
  const items = alert > 0 ? 6 : 5
  const gaps = SHEET.gap * (items - 1)
  const vmin = SHEET.videoMin(H)
  const fixed = SHEET.top + SHEET.transport + gaps + alert
  const peek = SHEET.peek
  const full = Math.max(peek, Math.round(H - fixed - vmin - SHEET.tlMini - SHEET.margin))
  const halfWanted = Math.min(380, Math.max(260, 0.42 * H))
  const halfRoom = H - fixed - vmin - SHEET.tlCompact
  const half = H < SHEET.shortH ? null : Math.round(Math.min(halfWanted, halfRoom))
  return {
    peek,
    half: half !== null && half > peek + 24 && half < full - 24 ? half : null,
    full,
    tl: { full: SHEET.tlFull, compact: SHEET.tlCompact, mini: SHEET.tlMini },
    videoMin: vmin,
  }
}

/** With the keyboard up: the sheet is full, the groups and the transport are gone, the timeline is mini, the video keeps 72. */
export function keyboardSheet(H: number, alert: number): number {
  // top bar, video, timeline, (alert), sheet: no transport, no groups
  const items = alert > 0 ? 5 : 4
  return Math.max(120, Math.round(H - SHEET.top - SHEET.videoKb - SHEET.tlMini - alert - SHEET.gap * (items - 1)))
}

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

export const densityOf = (s: SheetSnap): Density => (s === 'peek' ? 'full' : s === 'half' ? 'compact' : 'mini')

/** For the screenshots only (`?sheet=1&demo=1`): a video with no detected faces gets these blurs, placed over the synthetic clip's cartoon faces, so the timeline and the Privacy tab have something to show. */
const DEMO = (() => { try { return ON && new URLSearchParams(location.search).get('demo') === '1' } catch { return false } })()
export const sheetDemo = () => DEMO

export function demoTracks(times: Float64Array): Track[] {
  const spans: [number, number, number, number, number, number][] = [
    // from, to (s), cx, cy, w, h (fractions of the frame)
    [0, 13, 0.32, 0.38, 0.4, 0.23],
    [4, 19.5, 0.68, 0.56, 0.35, 0.2],
    [9, 16, 0.5, 0.78, 0.28, 0.16],
    [1, 3, 0.8, 0.2, 0.2, 0.12],
    [14, 19.5, 0.25, 0.7, 0.24, 0.14],
  ]
  return spans.map(([a, b, cx, cy, w, h], id) => {
    const first = Math.max(0, times.findIndex((x) => x >= a))
    let last = times.length - 1
    for (let i = first; i < times.length; i++) if (times[i] > b) { last = i - 1; break }
    const n = Math.max(1, last - first + 1)
    const boxes = new Float32Array(n * 4)
    for (let k = 0; k < n; k++) {
      const t = times[first + k] ?? 0
      boxes.set([cx + 0.03 * Math.sin(t * 0.6 + id), cy + 0.01 * Math.cos(t * 0.9 + id), w, h], k * 4)
    }
    return { id, first, boxes, best: first + (n >> 1) }
  })
}

/** A flat cartoon face for a demo blur's thumbnail (drawn here: no picture of anybody). */
export function demoThumb(id: number): string | null {
  try {
    const c = document.createElement('canvas')
    c.width = c.height = 96
    const g = c.getContext('2d')!
    g.fillStyle = ['#3a2f6b', '#2f4a6b', '#2f6b57', '#6b4a2f', '#6b2f4f'][id % 5]
    g.fillRect(0, 0, 96, 96)
    g.fillStyle = ['#ffcd46', '#ffaa5a', '#bee178', '#ffcd46', '#ffaa5a'][id % 5]
    g.beginPath(); g.arc(48, 48, 34, 0, Math.PI * 2); g.fill()
    g.fillStyle = '#281e14'
    g.beginPath(); g.arc(37, 42, 4, 0, Math.PI * 2); g.arc(59, 42, 4, 0, Math.PI * 2); g.fill()
    g.strokeStyle = '#5a2814'; g.lineWidth = 3
    g.beginPath(); g.arc(48, 52, 14, 0.2 * Math.PI, 0.8 * Math.PI); g.stroke()
    return c.toDataURL('image/png')
  } catch { return null }
}
