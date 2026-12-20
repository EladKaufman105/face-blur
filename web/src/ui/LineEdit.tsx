import { useEffect, useLayoutEffect, useRef, useState } from 'preact/hooks'
import { t, duration } from '../i18n'
import { addCut, CUT_JOIN, covers, uncut, type Range } from '../lib/cutmap'
import { cueWi, maskWarning, orphansOf, withCovered, wordSpan, type Cue, type Word } from '../lib/subtitles'
import { CutIcon } from './icons'

/** The recognized words a subtitle shows. */
export function cueWords(c: Cue, words: Word[]): Word[] {
  return cueWi(c).map((k) => words[k]).filter((w): w is Word => !!w)
}

/** A subtitle's stretch: from its first spoken word to the end of its last (the cue's own times when it has no words). */
export function cueSpan(c: Cue, words: Word[]): Range {
  const ws = cueWords(c, words)
  const a = ws.length ? ws[0].start : c.start
  return [a, Math.max(ws.length ? wordSpan(ws[ws.length - 1])[1] : c.end, a + 0.001)]
}

type Props = {
  cues: Cue[]
  words: Word[]
  cuts: Range[]
  onCuts: (r: Range[]) => void
  bleeped: Set<number>
  onBleeped: (b: Set<number>) => void
  /** A subtitle's text edited (the words and their bleeps stay as they are). */
  onCues: (c: Cue[], step?: boolean) => void
  /** Bleeped words are hidden in the subtitles: the mask check applies. */
  maskOn: boolean
  time: number
  onSeek: (at: number) => void
}

/**
 * The subtitles as a list of compact lines. A tap on a line opens it alone (its text to edit, its words to cut or bleep one by one, a
 * cut for the whole line); Back or Escape return to the list. Cutting and bleeping work on the spoken words (their times); editing the text
 * changes only what is written, never a word's time or its bleep (the mask check warns when a bleeped word may then show).
 */
export function LineEdit(p: Props) {
  const [openId, setOpenId] = useState<number | null>(null)
  const sorted = [...p.cues].sort((a, b) => a.start - b.start)
  const open = openId === null ? undefined : p.cues.find((c) => c.id === openId)
  // The line is gone (undo, or another edit): back to the list.
  useEffect(() => { if (openId !== null && !open) setOpenId(null) }, [openId, open])
  const orphans = orphansOf(p.cues, p.bleeped)
  const covered = withCovered(p.words, p.bleeped)
  if (open) {
    return <Line key={open.id} c={open} {...p} orphans={orphans} covered={covered} onClose={() => setOpenId(null)} />
  }
  return (
    <div class="line-list">
      <p class="small muted" style="margin:0">{t('הקש על שורה כדי לערוך אותה: לתקן את הטקסט, לחתוך או לצפצף מילה אחת, או לחתוך את כל השורה.')}</p>
      {sorted.map((c) => {
        const ws = cueWi(c)
        const cutN = ws.filter((k) => p.words[k] && covers(p.cuts, ...wordSpan(p.words[k]))).length
        const beepN = ws.filter((k) => p.bleeped.has(k) || covered.has(k)).length
        const warn = p.maskOn && maskWarning(c, p.words, p.bleeped, orphans)
        const whole = ws.length > 0 && cutN === ws.length
        return (
          <button class={'line-row' + (p.time >= c.start && p.time < c.end ? ' now' : '') + (whole ? ' gone' : '')} onClick={() => { setOpenId(c.id); p.onSeek(c.start + 0.01) }}>
            <span class="line-time" dir="ltr">{duration(c.start)}</span>
            <span class="line-text" dir="auto">{c.text.trim() || '…'}</span>
            <span class="line-marks">
              {cutN > 0 && <span class="mark cut" title={t('מילים שנחתכו')}><CutIcon size={14} /> {cutN}</span>}
              {beepN > 0 && <span class="mark beep" title={t('מילים מצופצפות')}>♪ {beepN}</span>}
              {warn && <span class="mark warn" title={t('בדוק את הכתובית')}>!</span>}
            </span>
          </button>
        )
      })}
    </div>
  )
}

function Line({ c, words, cuts, onCuts, bleeped, onBleeped, cues, onCues, maskOn, onSeek, orphans, covered, onClose }: Props & { c: Cue; orphans: number[]; covered: Set<number>; onClose: () => void }) {
  const [sel, setSel] = useState<number | null>(null)
  const [note, setNote] = useState<string | null>(null)
  const root = useRef<HTMLDivElement>(null)
  const pushed = useRef(false)
  const closing = useRef(false)
  const close = () => {
    if (closing.current) return
    closing.current = true
    if (pushed.current) { pushed.current = false; try { history.back() } catch {} }
    onClose()
  }
  // (Before the first paint, so a Back at once finds its entry.)
  useLayoutEffect(() => {
    try { history.pushState({ onitLine: 1 }, ''); pushed.current = true } catch {}
    const pop = () => { pushed.current = false; close() }
    const key = (e: KeyboardEvent) => { if (e.key === 'Escape') { e.stopPropagation(); e.preventDefault(); close() } }
    addEventListener('popstate', pop)
    addEventListener('keydown', key, true)
    root.current?.scrollIntoView({ block: 'nearest' })
    return () => { removeEventListener('popstate', pop); removeEventListener('keydown', key, true) }
  }, [])
  const ws = cueWi(c)
  const span = cueSpan(c, words)
  const toggle = ([a, b]: Range) => onCuts(covers(cuts, a, b) ? uncut(cuts, a, b) : addCut(cuts, a, b, CUT_JOIN))
  const all = covers(cuts, span[0], span[1])
  const warn = maskOn && maskWarning(c, words, bleeped, orphans)
  const k = sel !== null && ws.includes(sel) && words[sel] ? sel : null
  const w = k === null ? null : words[k]
  const isCut = w ? covers(cuts, ...wordSpan(w)) : false
  const isBeep = k !== null && bleeped.has(k)
  const byNeighbour = k !== null && !isBeep && covered.has(k)
  // The actions of a word just chosen are shown (the sheet is short).
  useEffect(() => { if (k !== null) root.current?.querySelector('.word-acts')?.scrollIntoView({ block: 'nearest' }) }, [k])
  const beep = () => {
    if (k === null) return
    if (byNeighbour) { setNote(t('המילה מצופצפת כי הצפצוף של מילה סמוכה מכסה אותה.')); return }
    setNote(null)
    const n = new Set(bleeped)
    if (n.has(k)) n.delete(k)
    else n.add(k)
    onBleeped(n)
  }
  return (
    <div class="line-ed" ref={root} role="group" aria-label={t('עריכת שורה')}>
      <div class="line-ed-head">
        <button class="btn ghost small-btn line-back" onClick={close}>{t('חזרה לרשימה')}</button>
        <button class="time-btn" dir="ltr" onClick={() => onSeek(c.start + 0.01)}>{duration(c.start)}</button>
        <button class={'btn small-btn line-cut-all ' + (all ? 'danger-btn' : 'tonal')} aria-pressed={all} onClick={() => toggle(span)}><CutIcon size={18} /> {all ? t('החזר את כל השורה') : t('חתוך את כל השורה')}</button>
      </div>
      <textarea
        class="cue-text line-input"
        dir="auto"
        rows={2}
        aria-label={t('טקסט השורה')}
        value={c.text}
        onFocus={(e) => { const el = e.currentTarget as HTMLTextAreaElement; setTimeout(() => el.scrollIntoView({ block: 'center', behavior: 'smooth' }), 300) }}
        onInput={(e) => onCues(cues.map((x) => (x.id === c.id ? { ...x, text: (e.currentTarget as HTMLTextAreaElement).value } : x)))}
      />
      {warn && <p class="small cue-mask-warn" role="alert" style="margin:0;color:var(--primary)">{t('מופיעה מילה שאולי היא המילה המצופצפת, ולכן היא עלולה להיראות. בדוק אותה: תקן את הטקסט, או צפצף את המילה שוב.')}</p>}
      {ws.length > 0 ? (
        <>
          <p class="small muted" style="margin:0">{t('בחר מילה כדי לחתוך אותה מהסרטון או לצפצף אותה. עריכת הטקסט לא משנה את המילים ולא את הצפצופים.')}</p>
          <div class="word-chips" dir="auto">
            {ws.map((i) => (words[i] ? (
              <button class={'word' + (covers(cuts, ...wordSpan(words[i])) ? ' on' : '') + (bleeped.has(i) || covered.has(i) ? ' beep' : '') + (k === i ? ' sel' : '')} aria-pressed={k === i} data-k={i} onClick={() => { setNote(null); setSel(k === i ? null : i) }}>{words[i].text.trim()}</button>
            ) : null))}
          </div>
          {w && (
            <div class="word-acts" role="group" aria-label={w.text.trim()}>
              <button class={'btn small-btn act-cut ' + (isCut ? 'danger-btn' : 'tonal')} onClick={() => toggle(wordSpan(w))}><CutIcon size={18} /> {isCut ? t('החזר לסרטון') : t('חתוך מהסרטון')}</button>
              <button class={'btn small-btn act-beep ' + (isBeep ? 'primary' : 'tonal')} aria-pressed={isBeep} onClick={beep}>♪ {isBeep ? t('בטל צפצוף') : t('צפצף')}</button>
            </div>
          )}
          {note && <p class="small" style="margin:0;color:var(--primary)">{note}</p>}
        </>
      ) : <p class="small muted" style="margin:0">{t('אין כאן מילים מזוהות. אפשר לחתוך את כל השורה.')}</p>}
    </div>
  )
}
