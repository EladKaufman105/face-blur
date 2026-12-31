import type { ComponentChildren } from 'preact'
import { useEffect, useRef, useState } from 'preact/hooks'
import { t, duration } from '../i18n'
import { addCut, CUT_JOIN, covers, uncut, type Range } from '../lib/cutmap'
import { cueWi, wordSpan, type Cue, type Word } from '../lib/subtitles'
import { CutIcon, DeleteIcon, MergeIcon, SplitIcon } from './icons'
import { fitSeg } from './controls'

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

/** One action of the open line's bar: its icon over its name. */
function BarAction({ cls, icon, label, onClick, pressed, danger }: { cls: string; icon: ComponentChildren; label: string; onClick: () => void; pressed?: boolean; danger?: boolean }) {
  return (
    <button type="button" class={cls + (danger ? ' danger' : '')} aria-pressed={pressed} onClick={onClick}>
      <span class="bar-ic" aria-hidden="true">{icon}</span>
      <span class="bar-name">{label}</span>
    </button>
  )
}

/**
 * The spoken words of an open line as chips, and the line's one bar of actions: split, merge, cut and delete the line; while a word is
 * chosen (a tap, another tap lets it go) cut it from the video (or bring it back) or bleep it (or remove the bleep). The words' times and
 * bleeps never change with the text; cutting and bleeping work on the spoken words.
 */
export function WordPicker({ c, words, cuts, onCuts, bleeped, onBleeped, covered, onSplit, onMerge, onDelete }: {
  c: Cue; words: Word[]; cuts: Range[]; onCuts: (r: Range[]) => void; bleeped: Set<number>; onBleeped: (b: Set<number>) => void; covered: Set<number>
  onSplit: () => void; onMerge: () => void; onDelete: () => void
}) {
  const [sel, setSel] = useState<number | null>(null)
  const [note, setNote] = useState<string | null>(null)
  const root = useRef<HTMLDivElement>(null)
  const ws = cueWi(c)
  const k = sel !== null && ws.includes(sel) && words[sel] ? sel : null
  const w = k === null ? null : words[k]
  const isCut = w ? covers(cuts, ...wordSpan(w)) : false
  const isBeep = k !== null && bleeped.has(k)
  const span = cueSpan(c, words)
  const all = covers(cuts, span[0], span[1])
  // A tap into the line's text lets the chosen word go: the line's own actions ("split here") are there at once.
  useEffect(() => {
    const line = root.current?.closest('.clip')
    if (!line) return
    const letGo = (e: Event) => { if ((e.target as Element).matches('textarea, input[type=text], input:not([type])')) setSel(null) }
    line.addEventListener('focusin', letGo)
    line.addEventListener('click', letGo)
    return () => { line.removeEventListener('focusin', letGo); line.removeEventListener('click', letGo) }
  }, [])
  // The actions of a word just chosen are shown (the sheet is short).
  useEffect(() => { if (k !== null) root.current?.querySelector('.line-bar')?.scrollIntoView({ block: 'nearest' }) }, [k])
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
  return (
    <div class="word-pick" ref={root}>
      {ws.length === 0 ? <p class="small muted no-words" style="margin:0">{t('אין כאן מילים מזוהות. אפשר לחתוך את כל השורה.')}</p> : (
        <>
          <div class="word-chips" dir="auto">
            {ws.map((i) => (words[i] ? (
              <button class={'word' + (covers(cuts, ...wordSpan(words[i])) ? ' on' : '') + (bleeped.has(i) || covered.has(i) ? ' beep' : '') + (k === i ? ' sel' : '')} aria-pressed={k === i} data-k={i}
                onClick={() => { setNote(null); setSel(k === i ? null : i) }}>{words[i].text.trim()}</button>
            ) : null))}
          </div>
          {!w && <span class="small muted word-hint">{t('הקש על מילה כדי לחתוך או לצפצף')}</span>}
        </>
      )}
      {w ? (
        <div ref={fitSeg} data-fit="sum" class="line-bar word-acts" role="group" aria-label={w.text.trim()}>
          <BarAction cls="act-cut" icon={<CutIcon size={20} />} label={isCut ? t('החזר לסרטון') : t('חתוך מילה')} onClick={() => toggleCut(wordSpan(w))} />
          <BarAction cls="act-beep" icon="♪" label={isBeep ? t('בטל צפצוף') : t('צפצף')} pressed={isBeep} onClick={() => beep(k!)} />
        </div>
      ) : (
        <div ref={fitSeg} data-fit="sum" class="line-bar cue-acts" role="group" aria-label={t('עריכת שורה')}>
          <BarAction cls="cue-split" icon={<SplitIcon size={20} />} label={t('פצל כאן')} onClick={onSplit} />
          <BarAction cls="cue-merge" icon={<MergeIcon size={20} />} label={t('מזג עם הבאה')} onClick={onMerge} />
          <BarAction cls="line-cut-all" icon={<CutIcon size={20} />} label={all ? t('החזר שורה') : t('חתוך שורה')} pressed={all} onClick={() => onCuts(all ? uncut(cuts, span[0], span[1]) : addCut(cuts, span[0], span[1], CUT_JOIN))} />
          <BarAction cls="cue-delete" danger icon={<DeleteIcon size={20} />} label={t('מחק')} onClick={onDelete} />
        </div>
      )}
      {note && <p class="small" style="margin:0;color:var(--primary)" role="status">{note}</p>}
    </div>
  )
}
