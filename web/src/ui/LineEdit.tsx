import { useEffect, useRef, useState } from 'preact/hooks'
import { t, duration } from '../i18n'
import { addCut, CUT_JOIN, covers, uncut, type Range } from '../lib/cutmap'
import { cueWi, wordSpan, type Cue, type Word } from '../lib/subtitles'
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

/** The whole line is cut out (a line with no recognized words: its own stretch). */
export function lineGone(c: Cue, words: Word[], cuts: Range[]): boolean {
  const ws = cueWords(c, words)
  if (ws.length > 0) return ws.every((w) => covers(cuts, ...wordSpan(w)))
  return covers(cuts, ...cueSpan(c, words))
}

/**
 * A subtitle as one compact row of the list: its time, its text (two lines at most), and marks for the words cut or bleeped in it and for
 * the mask warning. No words, no text box: a tap opens the line (see [WordPicker] and the subtitles list).
 */
export function LineRow({ c, at = c.start, words, cuts, bleeped, covered, warn, now, onOpen }: {
  /** When it shows (the time on the row): [c] itself holds the stored times. */
  at?: number
  c: Cue; words: Word[]; cuts: Range[]; bleeped: Set<number>; covered: Set<number>; warn: boolean; now: boolean; onOpen: () => void
}) {
  const ws = cueWi(c)
  const cutN = ws.filter((k) => words[k] && covers(cuts, ...wordSpan(words[k]))).length
  const beepN = ws.filter((k) => bleeped.has(k) || covered.has(k)).length
  return (
    <button class={'line-row' + (now ? ' now' : '') + (lineGone(c, words, cuts) ? ' gone' : '')} aria-expanded="false" onClick={onOpen}>
      <span class="line-time" dir="ltr">{duration(at)}</span>
      <span class="line-body">
        <span class="line-text" dir="auto">{c.text.trim() || '…'}</span>
        {c.tr ? <span class="line-tr" dir="auto">{c.tr}</span> : null}
      </span>
      <span class="line-marks">
        {cutN > 0 && <span class="mark cut" role="img" aria-label={cutN === 1 ? t('מילה אחת נחתכה') : t('%d מילים נחתכו', cutN)}><CutIcon size={14} /> {cutN}</span>}
        {beepN > 0 && <span class="mark beep" role="img" aria-label={beepN === 1 ? t('מילה אחת מצופצפת') : t('%d מילים מצופצפות', beepN)}>♪ {beepN}</span>}
        {warn && <span class="mark warn" role="img" aria-label={t('בדוק את הכתובית')}>!</span>}
      </span>
    </button>
  )
}

/** The cut for a whole line (or its bringing back). */
export function CutAllButton({ c, words, cuts, onCuts }: { c: Cue; words: Word[]; cuts: Range[]; onCuts: (r: Range[]) => void }) {
  const span = cueSpan(c, words)
  const all = covers(cuts, span[0], span[1])
  return (
    <button class={'btn small-btn line-cut-all ' + (all ? 'danger-btn' : 'tonal')} aria-pressed={all} onClick={() => onCuts(all ? uncut(cuts, span[0], span[1]) : addCut(cuts, span[0], span[1], CUT_JOIN))}>
      <CutIcon size={18} /> {all ? t('החזר את כל השורה') : t('חתוך את כל השורה')}
    </button>
  )
}

/**
 * The spoken words of an open line as chips: a tap on one chooses it, then it is cut from the video (or brought back) or bleeped (or the
 * bleep removed). "Quick bleep" turns every tap into a bleep, to hide several words fast. The words' times and bleeps never change
 * with the text; cutting and bleeping work on the spoken words.
 */
export function WordPicker({ c, words, cuts, onCuts, bleeped, onBleeped, covered, quick, onQuick }: {
  /** Quick bleep is kept by the list, so it stays on from one line to the next. */
  quick: boolean; onQuick: (b: boolean) => void
  c: Cue; words: Word[]; cuts: Range[]; onCuts: (r: Range[]) => void; bleeped: Set<number>; onBleeped: (b: Set<number>) => void; covered: Set<number>
}) {
  const [sel, setSel] = useState<number | null>(null)
  const [note, setNote] = useState<string | null>(null)
  const root = useRef<HTMLDivElement>(null)
  const ws = cueWi(c)
  const k = sel !== null && ws.includes(sel) && words[sel] ? sel : null
  const w = k === null ? null : words[k]
  const isCut = w ? covers(cuts, ...wordSpan(w)) : false
  const isBeep = k !== null && bleeped.has(k)
  // The actions of a word just chosen are shown (the sheet is short).
  useEffect(() => { if (k !== null) root.current?.querySelector('.word-acts')?.scrollIntoView({ block: 'nearest' }) }, [k])
  const toggleCut = ([a, b]: Range) => onCuts(covers(cuts, a, b) ? uncut(cuts, a, b) : addCut(cuts, a, b, CUT_JOIN))
  /** Bleeps the word, or takes its bleep off. A word on only because a neighbour's bleep covers it is not added (nor can it be taken off). */
  const beep = (i: number) => {
    if (!bleeped.has(i) && covered.has(i)) { setNote(t('המילה מצופצפת כי הצפצוף של מילה סמוכה מכסה אותה.')); return }
    setNote(null)
    const n = new Set(bleeped)
    if (n.has(i)) n.delete(i)
    else n.add(i)
    onBleeped(n)
  }
  if (ws.length === 0) return <p class="small muted" style="margin:0">{t('אין כאן מילים מזוהות. אפשר לחתוך את כל השורה.')}</p>
  return (
    <div class="word-pick" ref={root}>
      <div class="word-pick-head">
        <span class="small muted grow">{quick ? t('צפצוף מהיר: כל נגיעה במילה מצפצפת אותה או מבטלת את הצפצוף.') : t('בחר מילה כדי לחתוך אותה מהסרטון או לצפצף אותה. עריכת הטקסט לא משנה את המילים ולא את הצפצופים.')}</span>
        <button class={'chip quick-beep' + (quick ? ' on' : '')} aria-pressed={quick} onClick={() => { onQuick(!quick); setSel(null); setNote(null) }}>♪ {t('צפצוף מהיר')}</button>
      </div>
      <div class="word-chips" dir="auto">
        {ws.map((i) => (words[i] ? (
          <button class={'word' + (covers(cuts, ...wordSpan(words[i])) ? ' on' : '') + (bleeped.has(i) || covered.has(i) ? ' beep' : '') + (k === i ? ' sel' : '')} aria-pressed={k === i} data-k={i}
            onClick={() => { if (quick) { beep(i); return } setNote(null); setSel(k === i ? null : i) }}>{words[i].text.trim()}</button>
        ) : null))}
      </div>
      {w && !quick && (
        <div class="word-acts p-pair" role="group" aria-label={w.text.trim()}>
          <button class={'btn act-cut ' + (isCut ? 'danger-btn' : 'tonal')} onClick={() => toggleCut(wordSpan(w))}><CutIcon size={18} /> {isCut ? t('החזר לסרטון') : t('חתוך מהסרטון')}</button>
          <button class={'btn act-beep ' + (isBeep ? 'primary' : 'tonal')} aria-pressed={isBeep} onClick={() => beep(k!)}>♪ {isBeep ? t('בטל צפצוף') : t('צפצף')}</button>
        </div>
      )}
      {note && <p class="small" style="margin:0;color:var(--primary)" role="status">{note}</p>}
    </div>
  )
}
