import { useEffect, useMemo, useRef, useState } from 'preact/hooks'
import { t, duration as clock } from '../i18n'
import { sfxName, type SfxClip } from '../lib/sfx'
import { trackLast, type Track } from '../lib/types'
import { peopleOf } from '../lib/reid'
import type { Cue } from '../lib/subtitles'
import type { Range } from '../lib/cutmap'
import type { ThumbsMessage, ThumbsRequest } from '../workers/thumbs.worker'
import { bgBegin, bgEnd, heavyJobs, lowMemory, onQuiet } from '../lib/lowmem'

/**
 * The timeline, as in the app: a fixed playhead in the middle and lanes under it (the video's
 * frames, the faces, the subtitles, the sound effects). Drag it (or swipe) to move through the
 * video, pinch (touch) or Ctrl/⌘ + wheel, or the keyboard's −/+, to zoom; drag a sound to move it, tap one to select it, tap a blur to
 * select it (and drag its ends to shorten or lengthen it), tap a subtitle to select it (and drag its
 * ends to retime it) and move to it. The cut
 * stretches are shaded. Runs left to right in any language.
 */
type Props = {
  file: File
  duration: number
  time: number
  /** The editor's clock: the playhead follows every frame through it, straight on the scroller, while [time] (state) is told a few times a second. */
  /** Playing: the frames move the playhead (follow), the slower `time` must not step it back. */
  playing?: boolean
  follow?: { follow: ((t: number) => void) | null }
  times: Float64Array
  tracks: Track[]
  off: Set<number>
  cues: Cue[]
  sfx: SfxClip[]
  sfxLength: Map<string, number>
  selectedSfx: number | null
  /** The selected subtitle (its edges have handles), and the way to select one and to move its edges (one undo step per drag). */
  selectedCue?: number | null
  onSelectCue?: (id: number) => void
  /** The subtitles that may show a bleeped word. */
  maskWarn?: Set<number>
  onTrimCueStart?: () => void
  onTrimCue?: (id: number, start: boolean, at: number) => void
  /** The bleeped stretches of the sound (a mark above the subtitles, as the app's). */
  bleeps?: { start: number; end: number }[]
  /** A speaker's color (a bar under its subtitles); none when the subtitles have no speakers found. */
  speakerColor?: (speaker: number) => string
  onScrub: (t: number) => void
  onScrubStart: () => void
  /** A press that did not move (the mini timeline's tap moves the tool sheet). */
  onTap?: () => void
  /** A tap on no clip, sound, subtitle, handle or cut (the ruler, the filmstrip, an empty lane, beside the clips): the selection is cleared. */
  onEmptyTap?: () => void
  selectedTrack: number | null
  onSelectTrack: (id: number) => void
  /** Dragging a blur's end: one undo step per drag. */
  onTrimStart: () => void
  onTrim: (id: number, start: boolean, at: number) => void
  cuts: Range[]
  /** A tap on a cut stretch selects it (its bar offers to bring it back); the selected one is outlined. */
  selectedCut?: Range | null
  onSelectCut?: (r: Range) => void
  /** Where a cut by hand starts, while one is being marked. */
  cutStart: number | null
  onSelectSfx: (id: number | null) => void
  onMoveSfx: (id: number, at: number) => void
  /** Filled with the timeline's zoom, for the keyboard (− and +). */
  controls?: { zoom?: (factor: number) => void }
}

const MIN_PPS = 8
const MAX_PPS = 600
/** A frame's length on the timeline (a blur's last frame shows until then). */
export const FRAME = 1 / 30

/** A stretch of a blur on the lanes: its track, its times (s), and its person's number (1.., by first appearance; stretches of one person share it). */
export type FaceBlockInfo = { track: Track; a: number; b: number; no: number; multi: boolean }

/**
 * The faces' lanes: first fit over the people in order of their first frame, a person's stretches all in one row when they fit there (the
 * same face grouped by lib/reid.ts, so a row is one person where it can be), any block filling the gaps of the rows; overlapping ones
 * never share a row, so they don't hide each other (at most 6 rows are shown). If that would hide more blurs than packing the blurs one by
 * one (as before people), that packing is used. Also what the sheet sizes the timeline by.
 */
export function packFaceRows(tracks: Track[], times: ArrayLike<number>): FaceBlockInfo[][] {
  const people = peopleOf(tracks)
  const info = (tr: Track, no: number, multi: boolean): FaceBlockInfo => {
    const a = times[tr.first] ?? 0
    return { track: tr, a, b: (times[trackLast(tr)] ?? a) + FRAME, no, multi }
  }
  const fits = (row: FaceBlockInfo[], bs: FaceBlockInfo[]) => bs.every((n) => row.every((o) => o.b + 0.05 < n.a || n.b + 0.05 < o.a))
  const rows: FaceBlockInfo[][] = []
  const place = (bs: FaceBlockInfo[]) => {
    const row = rows.find((r) => fits(r, bs))
    if (row) row.push(...bs)
    else rows.push([...bs])
  }
  people.forEach((p, k) => {
    const bs = p.tracks.map((tr) => info(tr, k + 1, p.tracks.length > 1))
    if (bs.length > 1 && !rows.some((r) => fits(r, bs))) {
      // No row holds them all: each stretch goes where it fits (and the rest in a new row), greedily.
      for (const b of bs) place([b])
    } else place(bs)
  })
  // The blurs one by one, as before people: the most that can be shown in the same rows.
  const flat: FaceBlockInfo[][] = []
  for (const bs of people.flatMap((p, k) => p.tracks.map((tr) => info(tr, k + 1, p.tracks.length > 1))).sort((x, y) => x.a - y.a)) {
    const row = flat.find((r) => r[r.length - 1].b + 0.05 < bs.a)
    if (row) row.push(bs)
    else flat.push([bs])
  }
  const hidden = (rs: FaceBlockInfo[][]) => rs.slice(6).reduce((n, r) => n + r.length, 0)
  return (hidden(rows) > hidden(flat) ? flat : rows).slice(0, 6).map((r) => [...r].sort((x, y) => x.a - y.a))
}

export function Timeline(p: Props) {
  const tap = useRef<{ x: number; y: number; at: number } | null>(null)
  const scroller = useRef<HTMLDivElement>(null)
  const [viewW, setViewW] = useState(600)
  const [pps, setPps] = useState(0)
  const [thumbs, setThumbs] = useState<{ t: number; url: string }[]>([])
  const lastSet = useRef(-1)
  const userUntil = useRef(0)
  const pointers = useRef(new Map<number, number>())
  const pinch = useRef<{ dist: number; pps: number } | null>(null)
  const dur = Math.max(0.1, p.duration)
  const step = Math.max(0.5, dur / 120)

  // About ten seconds across at first.
  useEffect(() => {
    const el = scroller.current
    if (!el) return
    const ro = new ResizeObserver(() => setViewW(el.clientWidth))
    ro.observe(el)
    setViewW(el.clientWidth)
    return () => ro.disconnect()
  }, [])
  useEffect(() => {
    if (pps === 0 && viewW > 0 && p.duration > 0) setPps(clamp(viewW / Math.min(dur, 10), MIN_PPS, MAX_PPS))
  }, [viewW, p.duration])

  // The filmstrip, decoded once in a worker.
  // (On a low-memory device it is a second decoder of the whole video: it waits while a face detection or a speech recognition runs, is ended when one starts, and starts again
  // from the first frame when they are done. A strip that was made whole stays.)
  const [quiet, setQuiet] = useState(() => !lowMemory() || heavyJobs() === 0)
  useEffect(() => {
    if (!lowMemory()) return
    const sync = () => setQuiet(heavyJobs() === 0)
    sync()
    return onQuiet(sync)
  }, [])
  const stripDone = useRef('')
  const stripUrls = useRef<string[]>([])
  // The strip is for this file's metadata and step (a File object made again for the same file is the same strip).
  const stripKey = `${p.file.name}|${p.file.size}|${p.file.lastModified}|${step}`
  const fileNow = useRef(p.file)
  fileNow.current = p.file
  const revokeStrip = () => { stripUrls.current.forEach((u) => URL.revokeObjectURL(u)); stripUrls.current = [] }
  // The frames' addresses are given back when the file or the step changes and when the timeline goes (a strip that was made whole keeps them until then).
  useEffect(() => () => { revokeStrip(); stripDone.current = '' }, [stripKey])
  useEffect(() => {
    if (!quiet || stripDone.current === stripKey) return
    const low = lowMemory()
    // (The state may be a render behind a heavy job that has just begun: that job's own workers come first.)
    if (low && heavyJobs() > 0) return
    setThumbs([])
    revokeStrip()
    const w = new Worker(new URL('../workers/thumbs.worker.ts', import.meta.url), { type: 'module' })
    if (low) bgBegin('thumbs')
    // (Ended at once, in the same tick a heavy job starts: the re-render that follows comes too late to be ahead of that job's own workers.)
    const off = low ? onQuiet(() => { if (heavyJobs() > 0) w.terminate() }) : null
    const end = (done: boolean) => { if (done) stripDone.current = stripKey; off?.(); w.terminate(); if (low) bgEnd('thumbs') }
    w.onmessage = (e: MessageEvent<ThumbsMessage>) => {
      if (e.data.type !== 'thumb') { end(true); return }
      const url = URL.createObjectURL(e.data.blob)
      stripUrls.current.push(url)
      const item = { t: e.data.t, url }
      setThumbs((list) => [...list, item])
    }
    // (A worker that fails leaves the strip as it is, and the other background work free to go on. A failed strip counts as finished: it is not tried again for this file and step.)
    w.onerror = () => end(true)
    const req: ThumbsRequest = { file: fileNow.current, step, height: 64, ...(low ? { keyframes: true } : {}) }
    w.postMessage(req)
    return () => {
      end(false)
      // A strip that was stopped half way is shown no more (its frames' addresses are given back, the next run makes it again).
      if (stripDone.current !== stripKey) { revokeStrip(); setThumbs([]) }
    }
  }, [stripKey, quiet])

  // Follow the video, unless the user is moving the timeline.
  const followTo = (t: number) => {
    const el = scroller.current
    if (!el || pps === 0 || performance.now() < userUntil.current) return
    const x = t * pps
    // (A scroller with no width, hidden, cannot scroll: it follows again when it has one.)
    if (Math.abs(el.scrollLeft - x) > 0.5) {
      lastSet.current = Math.round(x)
      el.scrollLeft = x
    }
  }
  useEffect(() => { if (!p.playing) followTo(p.time) }, [p.time, pps, viewW, p.playing])
  // A playing video moves the playhead every frame without a render of the editor (the frames' time arrives here directly).
  if (p.follow) p.follow.follow = followTo

  const onScroll = () => {
    const el = scroller.current
    // Not a user's scroll: the scroller is hidden (no width), or its width has just come back and the follow has not run yet.
    if (!el || pps === 0 || el.clientWidth === 0 || el.clientWidth !== viewW) return
    if (Math.abs(el.scrollLeft - lastSet.current) <= 1) return
    userUntil.current = performance.now() + 400
    p.onScrub(clamp(el.scrollLeft / pps, 0, dur))
  }

  const zoom = (factor: number) => {
    const next = clamp(pps * factor, MIN_PPS, MAX_PPS)
    if (next === pps) return
    setPps(next)
    // Keep the playhead's time in the middle.
    requestAnimationFrame(() => {
      const el = scroller.current
      if (!el) return
      lastSet.current = Math.round(p.time * next)
      el.scrollLeft = p.time * next
    })
  }
  if (p.controls) p.controls.zoom = zoom

  // Two fingers pinch; a mouse zooms with Ctrl (or ⌘) and the wheel.
  // A mouse drags the timeline like a finger does: the playhead stays in the middle and the strip moves under it, so a press on the ruler, the filmstrip or an
  // empty lane and a drag scrub (the scroll position is the time); a press with no drag seeks to the time under the pointer. (A finger scrolls the strip by itself;
  // a mouse has no such drag, which is why it did nothing.) A bar, a handle or a button under the pointer keeps its own drag.
  const mouseDrag = useRef<{ id: number; x: number; scroll: number; moved: boolean } | null>(null)
  const [dragging, setDragging] = useState(false)
  const onPointerDown = (e: PointerEvent) => {
    if (e.pointerType === 'mouse' && e.button === 0 && pps > 0 && !(e.target as Element).closest?.('.tl-handle, .tl-cue, .tl-sound, .tl-face, .tl-cut.hit, button, input, a')) {
      const el = scroller.current
      if (el) {
        mouseDrag.current = { id: e.pointerId, x: e.clientX, scroll: el.scrollLeft, moved: false }
        try { el.setPointerCapture(e.pointerId) } catch {}
        e.preventDefault()
      }
    }
    pointers.current.set(e.pointerId, e.clientX)
    userUntil.current = performance.now() + 400
    p.onScrubStart()
    if (pointers.current.size === 2) {
      const [a, b] = [...pointers.current.values()]
      pinch.current = { dist: Math.max(10, Math.abs(a - b)), pps }
    }
  }
  const onPointerMove = (e: PointerEvent) => {
    const md = mouseDrag.current
    if (md && md.id === e.pointerId) {
      const el = scroller.current
      if (el && (md.moved || Math.abs(e.clientX - md.x) > 3)) {
        if (!md.moved) setDragging(true)
        md.moved = true
        e.preventDefault()
        el.scrollLeft = md.scroll - (e.clientX - md.x)
      }
    }
    if (!pointers.current.has(e.pointerId)) return
    pointers.current.set(e.pointerId, e.clientX)
    userUntil.current = performance.now() + 400
    if (pinch.current && pointers.current.size === 2) {
      const [a, b] = [...pointers.current.values()]
      const next = clamp(pinch.current.pps * Math.max(10, Math.abs(a - b)) / pinch.current.dist, MIN_PPS, MAX_PPS)
      setPps(next)
      const el = scroller.current
      if (el) { lastSet.current = Math.round(p.time * next); el.scrollLeft = p.time * next }
    }
  }
  const onPointerUp = (e: PointerEvent) => {
    const md = mouseDrag.current
    if (md && md.id === e.pointerId) {
      mouseDrag.current = null
      setDragging(false)
      const el = scroller.current
      // A click (no drag): seeks to the time under the pointer.
      if (el && !md.moved && e.type === 'pointerup') {
        const r = el.getBoundingClientRect()
        const sec = (el.scrollLeft + e.clientX - r.left - viewW / 2) / pps
        userUntil.current = 0
        p.onScrub(clamp(sec, 0, dur))
      }
    }
    pointers.current.delete(e.pointerId)
    if (pointers.current.size < 2) pinch.current = null
  }
  const onWheel = (e: WheelEvent) => {
    if (!e.ctrlKey && !e.metaKey) return
    e.preventDefault()
    zoom(e.deltaY < 0 ? 1.15 : 1 / 1.15)
  }

  // A tap on a cut stretch: a clip, subtitle or sound under the finger wins (it gets the tap, as if the cut were not over it); the cut's bar opens on the
  // filmstrip, an empty lane, or within a few px of the cut's edge.
  const cutTap = (e: MouseEvent, a: number, b: number) => {
    const el = e.currentTarget as HTMLElement
    const r = el.getBoundingClientRect()
    const edge = Math.min(Math.abs(e.clientX - r.left), Math.abs(e.clientX - r.right)) <= 8
    const under = edge ? undefined : document.elementsFromPoint(e.clientX, e.clientY).find((n) => n !== el && n.closest('.tl-face, .tl-cue, .tl-sound'))
    const target = under?.closest('.tl-face, .tl-cue, .tl-sound') as HTMLElement | null | undefined
    if (target) {
      const init = { bubbles: true, cancelable: true, clientX: e.clientX, clientY: e.clientY, pointerId: 1, isPrimary: true, pointerType: 'mouse', button: 0 }
      target.dispatchEvent(new PointerEvent('pointerdown', init))
      target.dispatchEvent(new PointerEvent('pointerup', init))
      target.click()
      return
    }
    p.onSelectCut?.([a, b])
  }

  // Faces in rows, so overlapping ones don't hide each other.
  const faceRows = useMemo(() => packFaceRows(p.tracks, p.times), [p.tracks, p.times])

  // Ruler marks at least 70 px apart.
  const tick = [0.5, 1, 2, 5, 10, 15, 30, 60, 120].find((s) => s * pps >= 70) ?? 300
  const ticks: number[] = []
  if (pps > 0) for (let s = 0; s <= dur; s += tick) ticks.push(s)

  const inner = pps > 0 ? dur * pps + viewW : viewW
  const pad = viewW / 2
  const x = (sec: number) => pad + sec * pps

  return (
    <div class="tl" dir="ltr" onPointerDown={(e) => { tap.current = { x: e.clientX, y: e.clientY, at: e.timeStamp } }} onPointerUp={(e) => {
      const d = tap.current
      tap.current = null
      if (!d || Math.hypot(e.clientX - d.x, e.clientY - d.y) >= 6 || e.timeStamp - d.at >= 400) return
      const on = e.target as Element
      if (on.closest?.('.tl-cut.hit')) return
      p.onTap?.()
      // (A mouse press on the filmstrip is captured by the scroller: what is under the finger is what was pressed.)
      if (!on.closest?.('.tl-face, .tl-cue, .tl-sound, .tl-handle, button, input, a')) p.onEmptyTap?.()
    }}>
      <div
        class={'tl-scroll' + (dragging ? ' dragging' : '')}
        ref={scroller}
        onScroll={onScroll}
        onPointerDown={onPointerDown}
        onPointerMove={onPointerMove}
        onPointerUp={onPointerUp}
        onPointerCancel={onPointerUp}
        onWheel={onWheel}
      >
        <div class="tl-inner" style={{ width: `${inner}px` }}>
          <div class="tl-ruler">
            {ticks.map((s) => (
              <span class="tl-tick" style={{ left: `${x(s)}px` }}>{clock(s)}{tick < 1 && s % 1 ? '.5' : ''}</span>
            ))}
          </div>
          <div class="tl-lane tl-strip">
            {/* The last tile is cropped at the video's end (the tracks' end and the end line): the strip never runs on past the duration. */}
            {thumbs.filter((th) => th.t < dur).map((th) => (
              <div class="tl-thumb" style={{ left: `${x(th.t)}px`, width: `${Math.max(1, Math.min(step * pps + 1, (dur - th.t) * pps))}px`, backgroundImage: `url(${th.url})` }} />
            ))}
          </div>
          {p.cues.length > 0 && (
            <div class="tl-lane tl-subs">
              {(p.bleeps ?? []).map((b) => (
                <span class="tl-bleep" style={{ left: `${x(b.start)}px`, width: `${Math.max(2, (b.end - b.start) * pps)}px` }} />
              ))}
              {p.cues.map((c) => (
                <CueBlock
                  warn={p.maskWarn?.has(c.id) ?? false}
                  cue={c}
                  left={x(c.start)}
                  width={Math.max(6, (c.end - c.start) * pps)}
                  pps={pps}
                  selected={p.selectedCue === c.id}
                  bar={c.speaker && c.speaker > 0 && p.speakerColor ? p.speakerColor(c.speaker) : null}
                  onSelect={() => { p.onSelectCue?.(c.id); p.onScrub(c.start + 0.01) }}
                  onTrimStart={() => p.onTrimCueStart?.()}
                  onTrim={(start, at) => p.onTrimCue?.(c.id, start, clamp(at, 0, dur))}
                />
              ))}
            </div>
          )}
          {p.sfx.length > 0 && (
            <div class="tl-lane tl-sfx">
              {p.sfx.map((c) => (
                <SfxBlock clip={c} left={x(c.at)} width={Math.max(18, (p.sfxLength.get(c.sound) ?? 0.5) * pps)} pps={pps} selected={p.selectedSfx === c.id} onSelect={() => p.onSelectSfx(c.id)} onMove={(at) => p.onMoveSfx(c.id, clamp(at, 0, dur))} />
              ))}
            </div>
          )}
          {faceRows.map((row) => (
            <div class="tl-lane tl-faces">
              {row.map(({ track, a, b, no, multi }, i) => (
                <>
                {multi && i > 0 && row[i - 1].no === no && <div class="tl-link" style={{ left: `${x(row[i - 1].b)}px`, width: `${Math.max(0, (a - row[i - 1].b) * pps)}px` }} />}
                <FaceBlock
                  track={track}
                  no={no}
                  multi={multi}
                  left={x(a)}
                  width={Math.max(6, (b - a) * pps)}
                  a={a}
                  b={b}
                  pps={pps}
                  off={p.off.has(track.id)}
                  selected={p.selectedTrack === track.id}
                  onSelect={() => p.onSelectTrack(track.id)}
                  onTrimStart={p.onTrimStart}
                  onTrim={(start, at) => p.onTrim(track.id, start, clamp(at, 0, dur))}
                />
                </>
              ))}
            </div>
          ))}
          {p.cuts.map(([a, b]) => (
            <div
              class={'tl-cut' + (p.onSelectCut ? ' hit' : '') + (p.selectedCut && p.selectedCut[0] === a && p.selectedCut[1] === b ? ' sel' : '')}
              data-a={a}
              style={{ left: `${x(a)}px`, width: `${Math.max(2, (b - a) * pps)}px` }}
              onClick={p.onSelectCut ? (e) => { e.stopPropagation(); cutTap(e, a, b) } : undefined}
            />
          ))}
          {p.cutStart !== null && (
            <div class="tl-cut pending" style={{ left: `${x(Math.min(p.cutStart, p.time))}px`, width: `${Math.max(2, Math.abs(p.time - p.cutStart) * pps)}px` }} />
          )}
        </div>
      </div>
      <div class="tl-playhead" />
    </div>
  )
}

/**
 * A blur on the timeline: tap to select it; the selected one has handles at its ends, dragged to
 * set where it starts and ends.
 */
function FaceBlock(p: { track: Track; no: number; multi: boolean; left: number; width: number; a: number; b: number; pps: number; off: boolean; selected: boolean; onSelect: () => void; onTrimStart: () => void; onTrim: (start: boolean, at: number) => void }) {
  const drag = useRef<{ x: number; at: number; start: boolean } | null>(null)
  const handle = (start: boolean) => ({
    onPointerDown: (e: PointerEvent) => {
      e.stopPropagation()
      ;(e.currentTarget as HTMLElement).setPointerCapture(e.pointerId)
      drag.current = { x: e.clientX, at: start ? p.a : p.b, start }
      p.onTrimStart()
    },
    onPointerMove: (e: PointerEvent) => {
      const d = drag.current
      if (!d) return
      e.stopPropagation()
      p.onTrim(d.start, d.at + (e.clientX - d.x) / p.pps)
    },
    onPointerUp: () => { drag.current = null },
    onPointerCancel: () => { drag.current = null },
  })
  const cls = 'tl-face' + (p.off ? ' off' : '') + (p.track.manual ? ' manual' : '') + (p.selected ? ' on' : '') + (p.multi ? ' multi' : '')
  return (
    <div
      class={cls}
      role="button"
      tabIndex={0}
      aria-pressed={p.selected}
      data-a={p.a.toFixed(3)}
      data-person={p.no}
      data-b={p.b.toFixed(3)}
      style={{ left: `${p.left}px`, width: `${p.width}px` }}
      onClick={p.onSelect}
      onKeyDown={(e) => { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); e.stopPropagation(); p.onSelect() } }}
      title={p.off ? t('גלוי') : t('מטושטש')}
    >
      #{p.no}
      {p.selected && (
        <>
          <span class="tl-handle start" aria-label={t('התחלה')} {...handle(true)} />
          <span class="tl-handle end" aria-label={t('סוף')} {...handle(false)} />
        </>
      )}
    </div>
  )
}

/**
 * A subtitle on the timeline, as in the app: tap to select it (and go to it); the selected one has
 * handles at its ends, dragged to set when it shows and when it goes. Its text and its words stay.
 */
function CueBlock(p: { warn: boolean; cue: Cue; left: number; width: number; pps: number; selected: boolean; bar: string | null; onSelect: () => void; onTrimStart: () => void; onTrim: (start: boolean, at: number) => void }) {
  const drag = useRef<{ x: number; at: number; start: boolean; moved: boolean } | null>(null)
  // A drag of a handle ends with a click on the clip: it is no tap.
  const swallow = useRef(false)
  const handle = (start: boolean) => ({
    onPointerDown: (e: PointerEvent) => {
      e.stopPropagation()
      ;(e.currentTarget as HTMLElement).setPointerCapture(e.pointerId)
      drag.current = { x: e.clientX, at: start ? p.cue.start : p.cue.end, start, moved: false }
    },
    onPointerMove: (e: PointerEvent) => {
      const d = drag.current
      if (!d) return
      e.stopPropagation()
      if (!d.moved) { if (Math.abs(e.clientX - d.x) < 3) return; d.moved = true; p.onTrimStart() }
      p.onTrim(d.start, d.at + (e.clientX - d.x) / p.pps)
    },
    onPointerUp: () => { if (drag.current?.moved) { swallow.current = true; setTimeout(() => { swallow.current = false }, 0) } drag.current = null },
    onPointerCancel: () => { drag.current = null },
  })
  return (
    <div
      class={'tl-cue' + (p.selected ? ' on' : '') + (p.warn ? ' warn' : '')}
      role="button"
      tabIndex={0}
      aria-pressed={p.selected}
      data-id={p.cue.id}
      data-a={p.cue.start.toFixed(3)}
      data-b={p.cue.end.toFixed(3)}
      style={{ left: `${p.left}px`, width: `${p.width}px` }}
      onClick={() => { if (!swallow.current) p.onSelect() }}
      onKeyDown={(e) => { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); e.stopPropagation(); p.onSelect() } }}
      dir="auto"
    >
      <span class="tl-cue-text">{p.cue.text}</span>
      {p.bar && <span class="tl-cue-speaker" style={{ background: p.bar }} />}
      {p.selected && (
        <>
          <span class="tl-handle start" aria-label={t('התחלה')} {...handle(true)} />
          <span class="tl-handle end" aria-label={t('סוף')} {...handle(false)} />
        </>
      )}
    </div>
  )
}

/** A sound on the timeline: drag to move it (the timeline doesn't scroll meanwhile). */
function SfxBlock({ clip, left, width, pps, selected, onSelect, onMove }: { clip: SfxClip; left: number; width: number; pps: number; selected: boolean; onSelect: () => void; onMove: (at: number) => void }) {
  const drag = useRef<{ x: number; at: number; moved: boolean } | null>(null)
  return (
    <div
      class={'tl-sound' + (selected ? ' on' : '')}
      style={{ left: `${left}px`, width: `${width}px` }}
      onPointerDown={(e) => {
        e.stopPropagation()
        ;(e.currentTarget as HTMLElement).setPointerCapture(e.pointerId)
        drag.current = { x: e.clientX, at: clip.at, moved: false }
        onSelect()
      }}
      onPointerMove={(e) => {
        const d = drag.current
        if (!d) return
        e.stopPropagation()
        const dx = e.clientX - d.x
        if (Math.abs(dx) > 3) d.moved = true
        if (d.moved) onMove(d.at + dx / pps)
      }}
      onPointerUp={() => { drag.current = null }}
      onPointerCancel={() => { drag.current = null }}
    >
      {sfxName(clip.sound)}
    </div>
  )
}

function clamp(v: number, a: number, b: number) {
  return Math.min(b, Math.max(a, v))
}
