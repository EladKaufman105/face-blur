import type { ComponentChildren } from 'preact'
import { Column } from './panels'
import { AskSheet } from './AskSheet'
import { useEffect, useMemo, useRef, useState } from 'preact/hooks'
import type { SubTiming } from '../lib/cueshow'
import { ShiftControls } from './SubTimingControls'
import { nameOf as splitName, SplitLength } from './SplitLength'
import { storageKey } from '../lib/channel'
import { lastLogo, readLogo, saveLogo } from '../lib/logostore'
import { t, duration } from '../i18n'
import { decodeSound, forgetSfx, MAX_IMPORT_SEC, previewSfx, sfxName, SFX_GROUPS, USER_SFX, type SfxClip } from '../lib/sfx'
import { NO_WATERMARK, normalizeWatermark, POSITIONS, type Watermark, type WatermarkLook } from '../lib/watermark'
import { fontFamily, SUB_COLORS, SUB_FONTS } from '../lib/substyle'
import { FontAxes } from './FontAxes'
import { AddIcon, CloseIcon, DeleteIcon, PlayIcon, WaveformIcon, EditIcon, RefreshIcon, TranslateIcon, UploadIcon, SaveIcon, SearchIcon, TuneIcon } from './icons'
import { ActionItem, PanelActions, PanelPair, PanelPrimary } from './PanelButtons'
import { deleteSound, listSounds, saveSound } from '../lib/projects'
import { maskGate, worseThan } from '../lib/retranslate'
import { LANGUAGES, isNoise, maskCue, maskWarning, mergeCues, newCueId, orphansOf, parseSrt, bleepSpan, repairWordTimes, withCovered, handWords, splitCue, toSrt, typedTr, wordsToCues, type Cue, type SubShow, type SubStyle, type Word } from '../lib/subtitles'
import { hiddenKind } from '../lib/linetranslate'
import { TranslateIconButton, TrHidden, type LineTranslate } from './LineTranslate'
import { SubStyleCard } from './SubStyleCard'
import { LineRow, WordPicker } from './LineEdit'
import { cutTotal, type Range } from '../lib/cutmap'
import { canTranslate, guessLang, LANG_NAMES, translatableFrom, translateAll } from '../lib/translate'
import { savedTarget, saveTarget } from '../lib/translatepref'
import { MAX_SPEAKERS } from '../lib/speakers'
import { SpeakerDot, SpeakersCard } from './Speakers'
import { VOICES, type VoiceFx } from '../lib/voice'
import { dropDetector } from '../lib/templaterun'
import { autoLabel, currentPlan, grantSpeech, offlineModelText, langChoice, mbLabel, probeDevice, setLangChoice, SpeechAborted, speechEnvelope, transcribeFile, type SpeechStatus } from '../lib/speech'
import { HebrewOfferCard, QualityChoice, useSpeechPlan, useSpeechTask } from './SpeechUi'
import { TaskPointer } from './StatusStrip'
import { useTask } from '../lib/tasks'
import { online } from '../lib/modeldl'
import type { Cleanup } from '../lib/cleanup'
import { AmountRow, fitSeg, SwitchRow } from './controls'

/**
 * Cleaning up the sound, as in the app: background noise lowered (light, medium, strong), the
 * voice made clearer, the loudness that social networks expect.
 */
export function CleanupCard({ clean, onClean, loud, loudBusy, onLoud }: { clean: Cleanup; onClean: (c: Cleanup) => void; loud: { on: boolean; gainDb: number | null }; loudBusy: boolean; onLoud: (on: boolean) => void }) {
  const gain = loud.gainDb ?? 0
  return (
    <section class="card cleanup">
      <h3 class="section-title">{t('ניקוי קול')}</h3>
      <div class="mcard">
      <div class="mblock">
      <strong class="small-title">{t('הסרת רעשי רקע')}</strong>
      <div class="small muted">{t('מזגן, רוח, תנועה, זמזום. נשמע בנגן אחרי עיבוד קצר.')}</div>
      <div ref={fitSeg} class="seg seg4 denoise" role="radiogroup">
        {[t('כבוי'), t('קל'), t('בינוני'), t('חזק')].map((label, k) => (
          <button class={clean.denoise === k ? 'on' : ''} role="radio" aria-checked={clean.denoise === k} onClick={() => onClean({ ...clean, denoise: k })}>{label}</button>
        ))}
      </div>
      </div>
      <div class="mblock">
      <SwitchRow cls="enhance" title={t('שיפור קול')} text={t('קול ברור ואחיד: בלי רעמים נמוכים, מילים חדות יותר, עוצמה מאוזנת')} on={clean.enhance} onChange={(on) => onClean({ ...clean, enhance: on })} />
      </div>
      <div class="mblock">
      <SwitchRow
        cls="loud"
        title={t('עוצמה לרשתות')}
        text={loudBusy ? t('מודד את העוצמה…') : loud.on ? t('מיושר לעוצמה של הרשתות (%s), בלי עיוות', `\u2066${gain >= 0 ? '+' : ''}${gain.toFixed(1)} dB\u2069`) : t('כמו שטיקטוק, אינסטגרם ויוטיוב מצפים')}
        on={loud.on}
        disabled={loudBusy}
        onChange={onLoud}
      />
      </div>
      </div>
    </section>
  )
}

let nextClip = 1

/** New sounds get ids after [clips]' (a project opened again). */
export function reserveClipIds(clips: SfxClip[]) {
  for (const c of clips) nextClip = Math.max(nextClip, c.id + 1)
}

/** The sound effects: pick a group, ▶ to hear, tap to add at the playhead; the added ones below. */
export function SoundTab({ clips, time, onChange, onSeek, voice, onVoice, voiceBusy, part, columns }: { part?: 'voice' | 'sfx'; /** A computer: voice and effects are columns of their own. */ columns?: boolean; clips: SfxClip[]; time: number; onChange: (c: SfxClip[]) => void; onSeek: (at: number) => void; voice: VoiceFx; onVoice: (v: VoiceFx) => void; voiceBusy: boolean }) {
  const [group, setGroup] = useState(0)
  // The sounds imported from the device ("mine", the last group), kept in the browser.
  const MINE = SFX_GROUPS.length
  const [mine, setMine] = useState<string[] | null>(null)
  const [importing, setImporting] = useState(false)
  const [importNote, setImportNote] = useState<string | null>(null)
  const importer = useRef<HTMLInputElement>(null)
  useEffect(() => { listSounds().then(setMine) }, [])
  const importSound = async (f: File) => {
    setImporting(true)
    setImportNote(null)
    try {
      const bytes = await f.arrayBuffer()
      await decodeSound(bytes.slice(0))
      const base = f.name.replace(/\.[^.]+$/, '') || t('צליל')
      const taken = new Set(mine ?? [])
      let name = base
      for (let k = 2; taken.has(name); k++) name = `${base} (${k})`
      await saveSound(name, bytes)
      setMine([...(mine ?? []), name].sort())
    } catch {
      setImportNote(t('לא הצלחתי לקרוא את הקובץ'))
    }
    setImporting(false)
  }
  const add = (sound: string) => onChange([...clips, { id: nextClip++, sound, at: time, gain: 1 }].sort((a, b) => a.at - b.at))
  const update = (id: number, patch: Partial<SfxClip>) => onChange(clips.map((c) => (c.id === id ? { ...c, ...patch } : c)).sort((a, b) => a.at - b.at))
  const sec = (id: string, title: string, body: ComponentChildren) => <Column key={id} id={id} title={t(title)} region={!!columns} lone={!!part}>{body}</Column>
  return (
    <>
      {sec('voice', 'קול', <>
      {(!part || part === 'voice') && <section class="card">
        <h3 class="section-title">{t('שינוי קול')}</h3>
        <div class="mcard"><div class="mblock">
        <div class="chips wrap">
          {VOICES.map((v) => (
            <button class={'chip' + (voice === v.id ? ' on' : '')} aria-pressed={!!(voice === v.id)} onClick={() => onVoice(v.id)}>{t(v.label)}</button>
          ))}
        </div>
        <p class="small muted" style="margin:10px 0 0">{voiceBusy ? t('מעבד את הקול…') : t('שינוי קול מקשה לזהות את הדובר, אבל לא מבטיח אנונימיות מלאה.')}</p>
        </div></div>
      </section>}
      </>)}
      {sec('sfx', 'אפקטים', <>
      {(!part || part === 'sfx') && <section class="card">
        <h3 class="section-title">{t('אפקטים קוליים')}</h3>
        <div class="mcard"><div class="mblock">
        <div class="chips wrap">
          {SFX_GROUPS.map((g, k) => (
            <button class={'chip' + (k === group ? ' on' : '')} aria-pressed={!!(k === group)} onClick={() => setGroup(k)}>{t(g.label)}</button>
          ))}
          <button class={'chip mine-chip' + (group === MINE ? ' on' : '')} aria-pressed={!!(group === MINE)} onClick={() => setGroup(MINE)}>{t('שלי')}</button>
        </div>
        </div></div>
        <div class="mcard"><div class="mblock">
        <p class="small muted">
          {group === MINE && mine?.length === 0 ? t('כאן יופיעו צלילים שתייבא מהמכשיר (עד %d שניות כל אחד).', MAX_IMPORT_SEC) : t('הקש על צליל כדי להוסיף אותו במיקום הנוכחי. ▶ כדי לשמוע.')}
        </p>
        <div class="sounds">
          {group < MINE && SFX_GROUPS[group].sounds.map((s) => (
            <div class="sound">
              <button class="play" aria-label={t('השמע')} onClick={() => previewSfx(s.id)}><PlayIcon size={18} /></button>
              <button class="name" onClick={() => add(s.id)}>{t(s.name)}</button>
            </div>
          ))}
          {group === MINE && (mine ?? []).map((name) => (
            <div class="sound mine">
              <button class="play" aria-label={t('השמע')} onClick={() => previewSfx(USER_SFX + name)}><PlayIcon size={18} /></button>
              <button class="name" onClick={() => add(USER_SFX + name)}>{name}</button>
              <button class="icon-btn small-icon" aria-label={t('מחק')} onClick={async () => { await deleteSound(name); forgetSfx(USER_SFX + name); setMine((mine ?? []).filter((x) => x !== name)) }}><CloseIcon size={14} /></button>
            </div>
          ))}
          {group === MINE && (
            <button class="sound import-sound" disabled={importing} onClick={() => importer.current?.click()}>
              <AddIcon size={18} /> {importing ? t('מייבא…') : t('ייבוא צליל')}
            </button>
          )}
        </div>
        {importNote && <p class="small" style="margin:8px 0 0;color:var(--primary)">{importNote}</p>}
        <input ref={importer} type="file" accept="audio/*" hidden onChange={(e) => {
          const f = (e.currentTarget as HTMLInputElement).files?.[0]
          ;(e.currentTarget as HTMLInputElement).value = ''
          if (f) importSound(f)
        }} />
        </div></div>
      </section>}
      {(!part || part === 'sfx') && clips.length > 0 && (
        <section class="card">
          <h3 class="section-title">{t('בסרטון')}</h3>
          <div class="clips">
            {clips.map((c) => (
              <div class="clip">
                <div class="row">
                  <button class="time-btn" onClick={() => onSeek(c.at)} dir="ltr">{duration(c.at)}.{Math.floor((c.at % 1) * 10)}</button>
                  <strong class="grow">{sfxName(c.sound)}</strong>
                  <button class="btn tonal small-btn" onClick={() => update(c.id, { at: time })}>{t('העבר לכאן')}</button>
                  <button class="icon-btn" aria-label={t('מחק')} onClick={() => onChange(clips.filter((x) => x.id !== c.id))}><CloseIcon size={18} /></button>
                </div>
                <AmountRow label={t('עוצמה')} value={<bdi dir="ltr">{Math.round(c.gain * 100)}%</bdi>}>
                  <input type="range" min={0} max={2} step={0.05} value={c.gain} aria-label={t('עוצמה')} onInput={(e) => update(c.id, { gain: Number((e.currentTarget as HTMLInputElement).value) })} />
                </AmountRow>
              </div>
            ))}
          </div>
        </section>
      )}
      </>)}
    </>
  )
}

/**
 * Translating the subtitles on the device (the browser's own translator), and what the video
 * shows: the text, the translation or both.
 */
/** The language most of the translations are in, of those offered and never [from]; null: there is none. */
function translationLang(cues: Cue[], from: string): string | null {
  const n = new Map<string, number>()
  for (const c of cues) {
    const lang = c.tr?.trim() ? guessLang(c.tr) : null
    if (lang && lang !== from && LANG_NAMES.some(([code]) => code === lang)) n.set(lang, (n.get(lang) ?? 0) + 1)
  }
  return [...n].sort((a, b) => b[1] - a[1])[0]?.[0] ?? null
}

function TranslateCard({ cues, words, bleeped, maskOn, onCues, show, onShow, onBusy, onAttention }: { cues: Cue[]; words: Word[]; bleeped: Set<number>; maskOn: boolean; onCues: (c: Cue[], step?: boolean) => void; show: SubShow; onShow: (s: SubShow) => void; onBusy?: (b: boolean) => void; onAttention?: () => void }) {
  const latest = useRef(cues)
  latest.current = cues
  const from = guessLang(cues.map((c) => c.text).join(' '))
  // What the person picked, last time or now; the spoken language isn't offered. With none picked yet, a video that has
  // translations goes on in their language (as the app); shown, not remembered.
  // (Read on every draw: it is also picked in the question one line's "Translate" asks.)
  const picked = savedTarget()
  const [, redraw] = useState(0)
  const to = picked === null ? translationLang(cues, from) : picked !== from ? picked : null
  const setTo = (code: string) => { saveTarget(code); redraw((n) => n + 1) }
  const [run, setRun] = useState<{ stage: 'download' | 'translate'; p: number } | null>(null)
  useTask('translate', run ? { kind: 'translate', label: run.stage === 'download' ? t('מוריד את חבילת השפה…') : t('מתרגם…'), progress: run.p } : null)
  useEffect(() => { onBusy?.(run !== null) }, [run !== null])
  // The card going away (the subtitles were deleted, or an undo took them): no busy mark left behind, and the answer is not applied.
  const alive = useRef(true)
  useEffect(() => () => { alive.current = false; onBusy?.(false) }, [])
  const shown = useRef(show)
  shown.current = show
  const [error, setError] = useState<string | null>(null)
  const translated = cues.some((c) => c.tr !== undefined)
  const go = async () => {
    if (!to) return
    setError(null)
    setRun({ stage: 'translate', p: 0 })
    try {
      const ordered = [...cues].sort((a, b) => a.start - b.start)
      const at = new Map(latest.current.map((c) => [c.id, c]))
      // What is translated is what the video shows (the bleeped words masked), so the translation can't give one away.
      const orph = orphansOf(latest.current, bleeped, words)
      const sent = ordered.map((c) => (maskOn ? maskCue(c, words, bleeped, orph) : c.text))
      const out = await translateAll(sent, from, to, (stage, p) => setRun({ stage, p }))
      if (!alive.current) return
      const byId = new Map(ordered.map((c, k) => [c.id, [out[k], sent[k]] as [string, string]]))
      onCues(latest.current.map((c) => { const r = byId.get(c.id), was = at.get(c.id); return r && was && (c.tr ?? '') === (was.tr ?? '') && c.text === was.text ? { ...c, tr: r[0], trs: r[1], trm: undefined, ok: undefined, pend: undefined, kept: undefined } : c }), true)
      if (shown.current === 'src') onShow('both')
    } catch (e) {
      onAttention?.()
      setError(String((e as Error)?.message) === 'unavailable' ? t('הדפדפן לא מתרגם בין השפות האלה.') : t('התרגום נכשל: %s', String((e as Error)?.message ?? e)))
    } finally {
      setRun(null)
    }
  }
  return (
    <section class="card translate">
      <div class="mcard">
      <div class="mblock">
      {!translatableFrom(from) ? (
        <p class="small muted translate-unsupported" style="margin:0">{t('אין תרגום מפרסית. אפשר לכתוב את התרגום כאן ביד.')}</p>
      ) : !canTranslate() ? (
        <p class="small muted translate-unsupported" style="margin:0">{t('תרגום על המכשיר זמין בכרום ובאדג׳ במחשב. בטלפון ובטאבלט אפשר לתרגם באפליקציה לאנדרואיד, או לכתוב את התרגום כאן ביד.')}</p>
      ) : (
        <>
          <strong class="small-title">{t('תרגום ל…')}</strong>
          <div ref={fitSeg} class="seg translate-to" role="radiogroup" aria-label={t('תרגום ל…')} style={{ gridTemplateColumns: `repeat(${LANG_NAMES.filter(([code]) => code !== from).length}, 1fr)` }}>
            {LANG_NAMES.filter(([code]) => code !== from).map(([code, label]) => (
              <button class={to === code ? 'on' : ''} role="radio" aria-checked={to === code} onClick={() => setTo(code)}>{t(label)}</button>
            ))}
          </div>
          {run && <TaskPointer cls="translate-pointer" />}
          {!run && <button type="button" class="btn tonal p-wide translate-go" disabled={!to} onClick={go}><TranslateIcon size={20} /> {translated ? t('תרגם שוב') : t('תרגם')}</button>}
          {error && <p class="small" style="margin:0;color:var(--primary)">{error}</p>}
        </>
      )}
      </div>
      {!translated && (
        <PanelActions>
          <ActionItem cls="translate-manual" icon={<EditIcon size={22} />} label={t('הוסף תרגום ביד')} onClick={() => onCues(cues.map((c) => ({ ...c, tr: c.tr ?? '' })), true)} />
        </PanelActions>
      )}
      {translated && (
        <>
          <div class="mblock">
          <h4 class="caption">{t('בסרטון')}</h4>
          <div ref={fitSeg} class="seg sub-show" role="radiogroup">
            {([['src', 'המקור'], ['tr', 'התרגום'], ['both', 'שניהם']] as [SubShow, string][]).map(([v, label]) => (
              <button class={show === v ? 'on' : ''} role="radio" aria-checked={show === v} onClick={() => onShow(v)}>{t(label)}</button>
            ))}
          </div>
          </div>
          <PanelActions>
            <ActionItem danger icon={<DeleteIcon size={22} />} label={t('מחק את התרגום')} onClick={() => { onCues(cues.map(({ tr, trs, trm, ok, pend, kept, ...c }) => c), true); onShow('src') }} />
          </PanelActions>
        </>
      )}
      </div>
    </section>
  )
}

export function loadWatermark(): Watermark {
  try {
    const w = JSON.parse(localStorage.getItem(storageKey('watermark')) ?? 'null')
    // The logo's picture is kept apart (lib/logostore.ts): the choices say whether it is the one in use.
    if (w && typeof w.text === 'string') return { ...normalizeWatermark(w), image: w.logo === true ? lastLogo() : null }
  } catch {}
  return NO_WATERMARK
}

const LOOKS: [WatermarkLook, string][] = [['plain', 'רגיל'], ['shadow', 'צל'], ['outline', 'קו מתאר'], ['box', 'רקע']]
const ARROWS: Record<string, string> = { tl: '↖', tc: '↑', tr: '↗', cl: '←', c: '•', cr: '→', bl: '↙', bc: '↓', br: '↘' }

/** A line of text or a logo, where and how it shows. */
export function WatermarkTab({ mark, onChange, template }: { mark: Watermark; onChange: (w: Watermark) => void; /** In a template: not kept as the last used one, and a logo kept whole (a data URL). */ template?: boolean }) {
  const file = useRef<HTMLInputElement>(null)
  const set = (patch: Partial<Watermark>) => {
    const w = { ...mark, ...patch }
    onChange(w)
    if (!template) {
      // The picture goes to the browser's storage (IndexedDB), the rest of the choices to localStorage.
      if (w.image && w.image !== lastLogo()) void saveLogo(w.image)
      try { localStorage.setItem(storageKey('watermark'), JSON.stringify({ ...w, image: null, logo: !!w.image })) } catch {}
    }
  }
  return (
    <section class="card">
      <h3 class="section-title">{t('סימן מים')}</h3>
      <div class="mcard">
        <div class="mblock">
      <div ref={fitSeg} class="seg mark-seg" style="grid-template-columns:1fr 1fr">
        <button class={!mark.image ? 'on' : ''} onClick={() => set({ image: null })}>{t('טקסט')}</button>
        <button class={mark.image ? 'on' : ''} onClick={() => { const last = lastLogo(); if (last && !mark.image) set({ image: last }); else file.current?.click() }}>{t('לוגו')}</button>
      </div>
          <input
            ref={file}
            type="file"
            accept="image/*"
            hidden
            onChange={(e) => {
              const f = (e.currentTarget as HTMLInputElement).files?.[0]
              // A data URL, not an object URL: it is kept with the project and the template, and comes back when the page is opened again.
              if (f) readLogo(f).then((image) => set({ image })).catch(() => {})
              ;(e.currentTarget as HTMLInputElement).value = ''
            }}
          />
          {!mark.image && <input class="text-in" type="text" dir="auto" placeholder={t('למשל @שם_הערוץ')} value={mark.text} onInput={(e) => set({ text: (e.currentTarget as HTMLInputElement).value })} />}
        </div>
        {mark.image && (
          <PanelActions>
            <ActionItem cls="mark-replace" icon={<img class="bg-thumb mark-thumb" src={mark.image} alt="" />} label={t('החלף תמונה')} onClick={() => file.current?.click()} />
          </PanelActions>
        )}
        <div class="mblock mark-place">
          <div class="grow">
            <AmountRow label={t('גודל')} value={<bdi dir="ltr">{Math.round(mark.size * 100)}%</bdi>}>
              <input type="range" class="mark-size" min={0.5} max={3} step={0.05} value={mark.size} aria-label={t('גודל')} onInput={(e) => set({ size: Number((e.currentTarget as HTMLInputElement).value) })} />
            </AmountRow>
            {/* Shown as transparency (100% would be fully see-through); kept as opacity, never under 20% of it. */}
            <AmountRow label={t('שקיפות')} value={<bdi dir="ltr">{Math.round((1 - mark.opacity) * 100)}%</bdi>}>
              <input type="range" class="mark-transparency" min={0} max={0.8} step={0.05} value={Math.round((1 - mark.opacity) * 100) / 100} aria-label={t('שקיפות')} aria-valuetext={Math.round((1 - mark.opacity) * 100) + '%'} onInput={(e) => set({ opacity: Math.round((1 - Number((e.currentTarget as HTMLInputElement).value)) * 100) / 100 })} />
            </AmountRow>
          </div>
          <div class="mark-grid-place">
            <div class="caption">{t('מיקום')}</div>
            <div class="positions" dir="ltr">
              {POSITIONS.map((p) => (
                <button class={mark.position === p ? 'on' : ''} aria-label={p} onClick={() => set({ position: p })}>{ARROWS[p]}</button>
              ))}
            </div>
          </div>
        </div>
      </div>
      {!mark.image && (
        <div class="mcard"><div class="mblock">
          <h4 class="caption">{t('גופן')}</h4>
          <div class="chips mark-fonts">
            {SUB_FONTS.map((f) => (
              <button class={'chip' + (mark.font === f.id ? ' on' : '')} aria-pressed={!!(mark.font === f.id)} style={{ fontFamily: fontFamily({ font: f.id, weight: 0 }) }} onClick={() => set({ font: f.id, weight: 0, round: undefined })}>
                {f.id === 'system' ? t('של המכשיר') : f.label}
              </button>
            ))}
          </div>
          <FontAxes choice={mark} onChange={(weight, round) => set({ weight, round })} />
          <div class="chips">
            {LOOKS.map(([l, label]) => (
              <button class={'chip' + (mark.look === l ? ' on' : '')} aria-pressed={!!(mark.look === l)} onClick={() => set({ look: l })}>{t(label)}</button>
            ))}
          </div>
          <div class="swatches">
            {SUB_COLORS.map((c) => (
              <button class={'swatch' + (mark.color === c ? ' on' : '')} style={{ background: c }} aria-label={c} onClick={() => set({ color: c })} />
            ))}
          </div>
        </div></div>
      )}
    </section>
  )
}


const FIELD_SIZING = typeof CSS !== 'undefined' && CSS.supports?.('field-sizing', 'content')
/** A subtitle's field shows all its text (CSS does it where it can; elsewhere its height follows the text). */
function fitText(el: HTMLTextAreaElement | null) {
  if (!el || FIELD_SIZING || el.dataset.fit === el.value) return
  el.dataset.fit = el.value
  el.style.height = 'auto'
  el.style.height = el.scrollHeight + 2 + 'px'
}

type SubsRun = SpeechStatus | { stage: 'error'; message: string } | null

/** What the model costs: its size the first time (before anything downloads), or that it is already here. */
function SpeechNote() {
  const { plan, cached } = useSpeechPlan()
  return (
    <p class="small muted speech-note" style="margin:10px 0 0">
      {t('הזיהוי רץ על המכשיר עם Whisper, והקול לא עוזב אותו.')}{' '}
      {plan.model === 'ivrit' && <>{t('מודל העברית של ivrit.ai, כמו באפליקציה.')}{' '}</>}
      {cached ? t('המודל כבר במכשיר.') : t('בפעם הראשונה יורד מודל של כ-%s (נשמר בדפדפן לפעמים הבאות).', mbLabel(plan))}
      {/* No connection and the model isn't here: say so now, not after a tap that would wait for a network that isn't there. */}
      {cached === false && !online.value && <strong class="speech-offline" role="alert" style="display:block;margin-top:6px;color:var(--danger-text)">{offlineModelText()}</strong>}
    </p>
  )
}

/** Subtitles: made on the device from the speech, then edited, styled and saved as SRT too. */
/** When subtitles show (lib/cueshow.ts): [at] a subtitle with its shown times, [point] where a stored time shows. */
export interface Showing { at: (c: Cue) => Cue; point: (t: number) => number }

/** Bleeped words that the new subtitles had no word for, with the words and bleeps they were found for (a later change makes them stale). */
export type LostBleeps = { n: number; words: Word[]; bleeped: Set<number> }

export function SubtitlesTab({ focusList = 0, openFold = 0, cuts, onCuts, srtCues, onSrtWait, onLost, onAttention, onBusy, hidden, part, onPart, columns, picked, onPick, file, cues, onCues, words, onReplace, bleeped, onBleeped, tone, onTone, style, onStyle, time, onSeek, onPlay, videoLength, timing, onTiming, showing, handTimes, line, onApprove }: {
  /** "Translate" for one subtitle, and approving a hidden translation (both kept by the editor). */
  line: LineTranslate; onApprove: (id: number) => void
  /** The shift of all the subtitles and "no gaps". */
  timing: SubTiming; onTiming: (x: SubTiming) => void
  /** When subtitles show: every time on screen (and in the SRT) is a shown one; [cues] keep the stored ones. */
  showing: Showing
  /** Asked before a subtitle's times are set by hand: false (the editor says why) while the subtitles are shifted. */
  handTimes: () => boolean
  /** The video's length (s), so the last subtitle never stays past it; 0 or left out: not known. */
  videoLength?: number
  /** The video's cuts: a line's words are cut from the video here too (one list to edit, cut and bleep subtitle words). */
  cuts: Range[]; onCuts: (r: Range[]) => void
  /** Counts up when the editor wants the list in view (Edit > By text opens it). */
  focusList?: number
  /** Counts up when the editor wants the bleep fold open (the export sheet's link). */
  openFold?: number
  /** On a phone: the sub-tool shown ('make', 'list' or 'style'; the bleep settings are a section of the list); on a wide screen all of them. */
  part?: 'make' | 'list' | 'style'; onPart?: (p: 'list') => void
  /** A computer: how many columns the tools show in, side by side; undefined: one tool at a time (or the wide page). */
  columns?: 2 | 3
  /** With columns: the subtitle selected on the timeline, opened in the list; opening another line there moves the selection. */
  picked?: number | null; onPick?: (id: number | null) => void
  /** [step]: a change of its own for undo (not merged with the typing around it). */
  file: File; cues: Cue[]; onCues: (c: Cue[], step?: boolean) => void; words: Word[]
  /** The subtitles, their words and the bleeped words replaced together, as one undo step. */
  onReplace: (c: Cue[], w: Word[], b: Set<number>) => void
  bleeped: Set<number>; onBleeped: (b: Set<number>) => void; tone: boolean; onTone: (t: boolean) => void
  style: SubStyle; onStyle: (s: SubStyle) => void; time: number; onSeek: (t: number) => void
  /** The open line's time: the video plays from there. */
  onPlay: (t: number) => void
  /** The subtitles as the export shows them (bleeped words hidden, times after the cuts): what "Save subtitles (SRT)" writes. */
  srtCues: () => Cue[]
  /** Set while translations are on their way after a bleep: a saved .srt waits for them. */
  onSrtWait?: (() => Promise<void>) | null
  /** Something here is running (speech, speakers, translation): the editor keeps this tab mounted while it does, and marks its group. */
  onBusy?: (b: boolean) => void
  /** Another group is open: the tab stays mounted for its jobs, and does not move the video. */
  hidden?: boolean
  /** Bleeped words the new subtitles did not have (the editor shows them in every group). */
  onLost: (l: LostBleeps | null) => void
  /** An error arrived while the tab is hidden: the editor marks the group and brings the make tool up. */
  onAttention?: () => void
}) {
  const attention = () => { if (isHidden.current) onAttention?.() }
  const isHidden = useRef(!!hidden)
  isHidden.current = !!hidden
  const styleNow = useRef(style)
  styleNow.current = style
  const [kids, setKids] = useState({ spk: false, tr: false })
  const setKid = (k: 'spk' | 'tr', b: boolean) => setKids((o) => (o[k] === b ? o : { ...o, [k]: b }))
  const show = (k: 'make' | 'list' | 'style') => !!columns || !part || part === k
  const [findOpen, setFindOpen] = useState(false)
  const [find, setFind] = useState('')
  const [repl, setRepl] = useState('')
  const [findResult, setFindResult] = useState<string | null>(null)
  const [listNote, setListNote] = useState<string | null>(null)
  // Where the cursor is in each subtitle's text (for splitting there).
  const caret = useRef(new Map<number, number>())
  const sorted = [...cues].sort((a, b) => a.start - b.start)
  // Bleeped words that no subtitle has any more (its subtitle was deleted): they stay bleeped in the sound until removed.
  const orphans = useMemo(() => orphansOf(cues, bleeped, words), [cues, bleeped, words])
  const covered = useMemo(() => withCovered(words, bleeped), [words, bleeped])
  const speakers = cues.reduce((m, c) => Math.max(m, c.speaker ?? 0), 0)
  const replaceAll = () => {
    let n = 0
    const esc = find.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')
    const re = new RegExp(esc, 'g')
    const next = cues.map((c) => {
      const m = c.text.match(re)
      if (!m) return c
      n += m.length
      return { ...c, text: c.text.replace(re, repl) }
    })
    if (n > 0) onCues(next, true)
    setFindResult(n === 0 ? t('לא נמצא') : t('הוחלפו %d', n))
  }
  const addHere = () => {
    if (!handTimes()) return
    if (cues.some((c) => time >= c.start && time < c.end)) { setListNote(t('אין כאן מקום לכתובית חדשה. אפשר לפצל כתובית קיימת.')); return }
    const next = sorted.find((c) => c.start > time)
    const end = Math.min(time + 2, next ? next.start : time + 2)
    if (end - time < 0.3) { setListNote(t('אין כאן מקום לכתובית חדשה. אפשר לפצל כתובית קיימת.')); return }
    setListNote(null)
    onCues([...cues, { id: newCueId(), start: time, end, text: '', wi: handWords(cues, words, time, end) }].sort((a, b) => a.start - b.start), true)
  }
  const splitAt = (c: Cue) => {
    const parts = splitCue(c, caret.current.get(c.id) ?? Math.floor(c.text.length / 2), words, bleeped, orphans)
    if (!parts) { setListNote(t('אי אפשר לפצל כאן: הכתובית קצרה מדי, יש בה מילה אחת, או שמילה מוסתרת לא תישאר מוסתרת')); return }
    setListNote(null)
    onCues(cues.flatMap((x) => (x.id === c.id ? parts : [x])), true)
  }
  const mergeNext = (c: Cue) => {
    const k = sorted.findIndex((x) => x.id === c.id)
    const n = sorted[k + 1]
    if (!n) return
    onCues(cues.filter((x) => x.id !== n.id).map((x) => (x.id === c.id ? mergeCues(x, n) : x)), true)
  }
  // How the subtitles are cut (as the app's): by spoken words or by characters, up to whole sentences.
  const [byChars, setByChars] = useState(false)
  const [split, setSplit] = useState<{ words: number; chars: number }>({ words: 0, chars: 0 })
  const regroup = (rule: { words: number; chars: number }) => {
    setSplit(rule)
    // The words stay the same, so the bleeped words stay bleeped.
    onReplace(wordsToCues(words, rule.words, rule.chars, videoLength, speechEnvelope(file)), words, bleeped)
  }
  const lang = langChoice.value
  const setLang = setLangChoice
  const [run, setRun] = useState<SubsRun>(null)
  const ctl = useRef<AbortController | null>(null)
  // The words and bleeps as they are now (undo or a tap may change them while the speech model runs).
  const live = useRef({ words, bleeped })
  live.current = { words, bleeped }
  // Bleeped words that the new subtitles had no word for are reported to the editor (onLost), which shows them in an alert
  // in every group and in the export sheet, while those subtitles and bleeps are the current ones, until dismissed.
  // The speech worker goes when the tab is left (it must not go on heating the device unseen).
  useEffect(() => () => ctl.current?.abort(), [])
  const start = async () => {
    ctl.current?.abort()
    setImportErr(null)
    setPendingImport(null)
    onLost(null)
    const c = new AbortController()
    ctl.current = c
    setRun({ stage: 'audio', progress: 0 })
    try {
      const d = await probeDevice()
      const plan = currentPlan(d, lang)
      // Pressing "create subtitles" is the go-ahead: the size was shown above the button.
      grantSpeech(plan)
      dropDetector() // a detector prepared ahead and waiting gives its memory back to the speech model
      const r = await transcribeFile(file, lang, { plan, onStatus: (s) => { if (ctl.current === c) setRun(s) }, signal: c.signal })
      if (ctl.current !== c) return
      const now = live.current
      // What each old bleep covered: the word's mended time and the time the recognizer gave it (see bleepSpan).
      const mended = repairWordTimes(now.words)
      const old = [...now.bleeped].map((i) => mended[i]).filter((w): w is Word => !!w).map((w) => ({ ...w, ...bleepSpan(w) }))
      const made = wordsToCues(r.words, 0, 0, videoLength, speechEnvelope(file))
      // Nothing recognized (or only noise): the old words and their bleeps stay as they are.
      if (!made.length) { setRun(null); return }
      // Bleeped words carry over to the new words at the same time: they must share at least half of the
      // shorter word (words touching at an edge do not count). A word with no length (start = end)
      // counts when it sits inside the other word, give or take a little.
      const eps = 0.05
      const shared = (a: Word, b: Word) => Math.max(0, Math.min(a.end, b.end) - Math.max(a.start, b.start))
      const hits = (o: Word, w: Word) => {
        const lo = Math.min(o.end - o.start, w.end - w.start)
        if (lo <= 0.001) return w.start <= o.end + eps && w.end >= o.start - eps
        return shared(o, w) >= lo / 2
      }
      const kept = new Set<number>()
      r.words.forEach((w, i) => { if (!isNoise(w.text) && old.some((o) => hits(o, w))) kept.add(i) })
      // An old bleep is lost when the new bleeped words cover less than half of its time (it would be
      // heard). Undo brings the old ones back, and the notice says so.
      const covered = (o: Word) => {
        const len = o.end - o.start
        const words = [...kept].map((i) => ({ ...r.words[i], ...bleepSpan(r.words[i]) }))
        if (len <= 0.001) return words.some((w) => hits(o, w))
        return words.reduce((sum, w) => sum + shared(o, w), 0) >= len / 2
      }
      const n = old.filter((o) => !covered(o)).length
      onReplace(made, r.words, kept)
      onLost(n ? { n, words: r.words, bleeped: kept } : null)
      if (made.length && !isHidden.current) onSeek(showing.point(Math.min(...made.map((c) => c.start))) + 0.01)
      setRun(null)
    } catch (e) {
      if (e instanceof SpeechAborted || ctl.current !== c) {
        // The wait task's own Cancel ended the queued run (not this panel's): back to idle.
        if (ctl.current === c && !c.signal.aborted) { ctl.current = null; setRun(null) }
        return
      }
      attention()
      setRun({ stage: 'error', message: (e as any)?.code === 'no-audio' ? t('לסרטון אין פס קול.') : String((e as Error)?.message ?? e) })
    }
  }
  /** Cancel ends the worker on the spot. */
  const cancel = () => { ctl.current?.abort(); ctl.current = null; setRun(null) }
  useSpeechTask(run !== null && run.stage !== 'error' ? run : null, cancel)
  const set = (patch: Partial<SubStyle>) => onStyle({ ...styleNow.current, ...patch })
  const edit = (id: number, patch: Partial<Cue>) => onCues(cues.map((c) => (c.id === id ? { ...c, ...patch } : c)))
  // The file has every word as typed: with bleeped words it asks first.
  const [srtAsk, setSrtAsk] = useState<false | 'edit' | 'shown' | 'mask'>(false)
  // What the file is made of and asked about, as it is when the wait is over (the editor stays open meanwhile).
  const latestSrt = useRef({ cues: srtCues, gate: () => maskGate(cues, { words, bleeped, orphans }, style.maskBleeped !== false) })
  latestSrt.current = { cues: srtCues, gate: () => maskGate(cues, { words, bleeped, orphans }, style.maskBleeped !== false) }
  /** The file as the export has it, after the translations on their way. */
  const saveExported = async () => {
    setSrtAsk(false)
    if (!onSrtWait) return saveSrt(srtCues())
    const asked = latestSrt.current.gate()
    await onSrtWait()
    const now = latestSrt.current.gate()
    // It may show more than was asked about: asked again, nothing is saved.
    if (worseThan(now, asked)) {
      setSrtAsk(now.warned.length > 0 ? 'mask' : 'shown')
      return
    }
    saveSrt(latestSrt.current.cues())
  }
  const saveSrt = (list: Cue[]) => {
    setSrtAsk(false)
    const a = document.createElement('a')
    a.href = URL.createObjectURL(new Blob([toSrt(list)], { type: 'application/x-subrip' }))
    a.download = file.name.replace(/\.[^.]+$/, '') + '.srt'
    a.click()
    setTimeout(() => URL.revokeObjectURL(a.href), 5000)
  }
  /** The main action: the file as the export has it, the bleeped words hidden. */
  /** Hiding the bleeped words is off: the file shows them, so it asks first (as the app's srtShowsBleeps). */
  const srtShowsBleeps = style.maskBleeped === false && bleeped.size > 0
  /** Subtitles that may show a bleeped word (edited so that it is in none of their words): the file asks first, as the export sheet does. */
  const maskWarnedN = style.maskBleeped !== false ? cues.filter((c) => maskWarning(c, words, bleeped, orphans)).length : 0
  const srtMasked = () => (maskWarnedN > 0 ? setSrtAsk('mask') : srtShowsBleeps ? setSrtAsk('shown') : saveExported())
  /** For editing: every word as typed (asks first when words are bleeped). */
  const srt = () => saveSrt(cues.map(showing.at))
  const busy = run !== null && run.stage !== 'error'
  const anyBusy = busy || kids.spk || kids.tr
  useEffect(() => { onBusy?.(anyBusy) }, [anyBusy])
  // The subtitle being edited (its actions show; the video shows it too).
  const [openId, setOpenId] = useState<number | null>(null)
  // The line is gone (deleted, undone): nothing stays open.
  useEffect(() => { if (openId !== null && !cues.some((c) => c.id === openId)) setOpenId(null) }, [openId, cues])
  // An opened line comes into view; one with the mask warning goes to the top of what scrolls, where its warning (stuck there) is whole.
  // (Only when a line opens: not again as its warning comes and goes while the text is typed, which would move the text box under the fingers.)
  const openCueNow = openId === null ? undefined : cues.find((c) => c.id === openId)
  const openWarned = !!openCueNow && style.maskBleeped !== false && maskWarning(openCueNow, words, bleeped, orphans)
  const warnAtOpen = useRef(false)
  warnAtOpen.current = openWarned
  useEffect(() => {
    if (openId === null) return
    const open = listRef.current?.querySelector('.clip.open')
    // (In a column the open line goes to the top, so the lines after it are read under it.)
    if (open) into(open, columns || warnAtOpen.current ? 'start' : 'nearest')
  }, [openId])
  const listRef = useRef<HTMLElement>(null)
  // The line picked on the timeline opens here; a line opened here while one is picked takes the selection with it.
  useEffect(() => {
    if (picked == null) return
    setOpenId(picked)
    const f = requestAnimationFrame(() => { const el = listRef.current?.querySelector('.clip.open'); if (el) into(el, 'start') })
    return () => cancelAnimationFrame(f)
  }, [picked])
  useEffect(() => { if (picked != null && openId !== picked) onPick?.(openId) }, [openId])
  /** Brings [el] into view. In a column only the column scrolls: scrollIntoView would also move the boxes around it (and the other columns). */
  const into = (el: Element, block: 'start' | 'nearest') => {
    const col = columns ? (el.closest('.tool-col') as HTMLElement | null) : null
    if (!col) { el.scrollIntoView({ block }); return }
    const e = el.getBoundingClientRect(), c = col.getBoundingClientRect()
    // (A title that stays at the top covers what is under it.)
    const title = col.querySelector(':scope > .tool-title') as HTMLElement | null
    const top = e.top - c.top - (title && getComputedStyle(title).position === 'sticky' ? title.offsetHeight : 0)
    const under = e.bottom - c.bottom
    col.scrollTop += block === 'start' || top < 0 ? top : under > 0 ? Math.min(top, under) : 0
  }
  useEffect(() => { if (focusList > 0 && listRef.current) into(listRef.current, 'start') }, [focusList])
  const [warnFull, setWarnFull] = useState(false)
  // A line that opens starts with its warning short (an expanded one is taller than a short body with the keyboard up).
  useEffect(() => { setWarnFull(false) }, [openId])
  // After Escape the focus goes back to the line's row, so the keyboard user is where they were.
  const refocusRow = useRef<number | null>(null)
  useEffect(() => {
    if (openId !== null || refocusRow.current === null) return
    const id = refocusRow.current
    refocusRow.current = null
    ;(listRef.current?.querySelector(`[data-cue="${id}"] .line-row`) as HTMLElement | null)?.focus()
  }, [openId])
  // An SRT replaces the subtitles: with some there (or bleeped words, which go with them) it asks first.
  const [pendingImport, setPendingImport] = useState<Cue[] | null>(null)
  const [importErr, setImportErr] = useState<string | null>(null)
  const applyImport = (list: Cue[]) => {
    setPendingImport(null)
    setOpenId(null)
    // The file's times are the ones on screen: taken as they are, with the shift back at 0.
    onReplace(list, [], new Set())
    onTiming({ ...timing, shift: 0 })
    onSeek(Math.min(...list.map((c) => c.start)) + 0.01)
    onPart?.('list')
  }
  // The subtitles as files, in "Create": saving (the main one is the file as exported, bleeped words hidden) and importing.
  const srtSave = cues.length > 0 && (
    <>
      <ActionItem cls="srt-save" icon={<SaveIcon size={22} />} label={srtShowsBleeps ? t('שמור כתוביות (SRT, בלי הסתרה)') : t('שמור כתוביות (SRT)')} title={srtShowsBleeps ? t('ההסתרה כבויה: הקובץ יכלול את המילים המצופצפות כפי שהן') : t('הקובץ כמו בייצוא: המילים המצופצפות מוסתרות')} onClick={srtMasked} />
      {bleeped.size > 0 && !srtShowsBleeps && <ActionItem cls="srt-download" icon={<SaveIcon size={22} />} label={t('שמור SRT לעריכה, בלי הסתרה')} title={t('הקובץ כולל את כל המילים, בלי הסתרה: לעריכה')} onClick={() => setSrtAsk('edit')} />}
    </>
  )
  const srtCard = (srtSave || !busy) && (
    <div class="srt-tools" style="display:grid;gap:8px">
      <PanelActions>
        {srtSave}
        {!busy && <ActionItem cls="srt-import" icon={<UploadIcon size={22} />} label={t('ייבוא קובץ SRT')} file={{
          accept: '.srt,text/plain,application/x-subrip',
          onFile: async (f) => {
            setImportErr(null)
            setPendingImport(null)
            const list = parseSrt(await f.text())
            if (!list.length) { setImportErr(t('לא נמצאו כתוביות בקובץ')); return }
            if (cues.length > 0 || bleeped.size > 0) setPendingImport(list)
            else applyImport(list)
          },
        }} />}
      </PanelActions>
      {srtAsk && (
        <AskSheet
          cls="srt-ask"
          title={srtAsk === 'mask' ? t('לשמור SRT שאולי חושף מילה מצופצפת?') : t('לשמור SRT בלי הסתרה?')}
          text={srtAsk === 'mask' ? (maskWarnedN === 1 ? t('בכתובית אחת מופיעה מילה שאולי היא המילה המצופצפת, ולכן היא עלולה להיראות גם בקובץ ה-SRT. בדוק אותה לפני ששומרים. אל תפרסם את הקובץ.') : t('ב-%d כתוביות מופיעה מילה שאולי היא המילה המצופצפת, ולכן היא עלולה להיראות גם בקובץ ה-SRT. בדוק אותן לפני ששומרים. אל תפרסם את הקובץ.', maskWarnedN)) : t('קובץ ה-SRT יכלול את המילים המצופצפות כפי שהן. אל תפרסם אותו.')}
          leave={{ text: t('ביטול'), cls: 'srt-ask-no', onClick: () => setSrtAsk(false) }}
          go={{ text: t('שמור'), cls: 'srt-ask-yes', onClick: srtAsk === 'shown' || srtAsk === 'mask' ? () => void saveExported() : srt }}
          danger
        />
      )}
      {!busy && importErr && <p class="small srt-error" role="alert" style="margin:0;color:var(--primary)">{importErr}</p>}
      {!busy && pendingImport && (
        <AskSheet
          cls="srt-confirm"
          title={t('להחליף את הכתוביות?')}
          text={bleeped.size > 0
            ? t('הכתוביות הקיימות יוחלפו בקובץ, והצפצופים (%d) יוסרו. אפשר לבטל את הפעולה.', bleeped.size)
            : t('הכתוביות הקיימות יוחלפו בקובץ. אפשר לבטל את הפעולה.')}
          leave={{ text: t('השאר את הקיימות'), cls: 'srt-confirm-no', onClick: () => setPendingImport(null) }}
          go={{ text: t('החלף'), cls: 'srt-confirm-yes', onClick: () => applyImport(pendingImport) }}
          danger
        />
      )}
    </div>
  )
  // The bleep settings: one small section at the top of the list (the list is the only place that lists the lines). Always there with subtitles
  // that have words; marked while words are bleeped; opened on its own when bleeped words have no subtitle left, so they are never out of view.
  const [bleepOpen, setBleepOpen] = useState(false)
  const foldRef = useRef<HTMLDetailsElement>(null)
  useEffect(() => { if (orphans.length > 0) setBleepOpen(true) }, [orphans.length > 0])
  useEffect(() => { if (openFold > 0) { setBleepOpen(true); setTimeout(() => foldRef.current && into(foldRef.current, 'start'), 50) } }, [openFold])
  const bleepCount = bleeped.size === 1 ? t('מילה אחת') : bleeped.size > 1 ? t('%d מילים', bleeped.size) : ''
  const bleepSet = (words.length > 0 || bleeped.size > 0) && (
    <details ref={foldRef} class={'bleep-set' + (bleeped.size > 0 ? ' has' : '')} open={bleepOpen} onToggle={(e) => setBleepOpen((e.currentTarget as HTMLDetailsElement).open)}>
      <summary>
        <WaveformIcon size={18} />
        <span class="bleep-title">{t('צפצוף\u200E')}</span>
        {bleepCount && <span class="bleep-count">{bleepCount}</span>}
        {style.maskBleeped === false && <span class="bleep-shown-badge" role="status">{t('מוצגות בכתוביות')}</span>}
        {orphans.length > 0 && <span class="bleep-orph-badge" role="status">{t('%d בלי כתובית', orphans.length)}</span>}
      </summary>
      <div class="bleep-body">
        <p class="small muted" style="margin:0">{t('כדי לצפצף מילה: הקש על שורה בטקסט, ואז על המילה. היא תוחלף בצפצוף או בשקט.')}</p>
        <h4 class="caption" style="margin:0">{t('במקום המילה')}</h4>
        <div ref={fitSeg} class="seg bleep-tone" style="grid-template-columns:1fr 1fr">
          <button class={tone ? 'on' : ''} onClick={() => onTone(true)}>{t('צפצוף')}</button>
          <button class={!tone ? 'on' : ''} onClick={() => onTone(false)}>{t('שקט')}</button>
        </div>
        <SwitchRow cls="mask-subs" title={t('הסתר אותן גם בכתוביות')} text="****" on={style.maskBleeped !== false} onChange={(on) => onStyle({ ...style, maskBleeped: on })} />
        {orphans.length > 0 && (
          <div class="small orphan-bleeps" style="display:grid;gap:8px">
            <span>{orphans.length === 1 ? t('מילה מצופצפת אחת היא בלי כתובית, והיא נשארת מצופצפת בסאונד.') : t('%d מילים מצופצפות הן בלי כתובית, והן נשארות מצופצפות בסאונד.', orphans.length)}</span>
            <div class="chips orphan-words">
              {orphans.map((k) => (
                <button key={k} class="chip orphan-word" title={t('החזר את המילה')} aria-label={t('החזר את המילה') + ': ' + (words[k]?.text ?? '')} onClick={() => onBleeped(new Set([...bleeped].filter((x) => x !== k)))}>
                  <bdi>{words[k]?.text ?? ''}</bdi> <bdi dir="ltr" class="muted">{duration(words[k]?.start ?? 0)}</bdi> ✕
                </button>
              ))}
            </div>
          </div>
        )}
        {bleeped.size > 0 && (
          <PanelActions>
            {orphans.length > 0 && <ActionItem cls="orphan-clear" icon={<DeleteIcon size={22} />} label={t('הסר את הצפצופים האלה')} onClick={() => onBleeped(new Set([...bleeped].filter((k) => !orphans.includes(k))))} />}
            <ActionItem cls="bleep-clear" icon={<DeleteIcon size={22} />} label={t('הסר את כל הצפצופים')} onClick={() => onBleeped(new Set())} />
          </PanelActions>
        )}
      </div>
    </details>
  )
  // "Splitting and timing": how the subtitles are cut and when they show, one fold above the lines, closed until wanted.
  const [splitOpen, setSplitOpen] = useState(false)
  const splitFold = (
    <details class="split-set sub-timing" open={splitOpen} onToggle={(e) => setSplitOpen((e.currentTarget as HTMLDetailsElement).open)}>
      <summary>
        <TuneIcon size={18} />
        <span class="split-head">
          <span class="split-title">{t('חלוקה ותזמון')}</span>
          <span class="split-value">{splitName(split)}</span>
        </span>
      </summary>
      <div class="split-body">
        {words.length > 0 && <SplitLength split={split} onPick={regroup} byChars={byChars} onByChars={setByChars} />}
        <SwitchRow cls="no-gaps" title={t('בלי רווחים בין כתוביות')} text={t('חוץ משקט של שנייה')} on={timing.noGaps} onChange={(noGaps) => onTiming({ ...timing, noGaps })} />
        <ShiftControls timing={timing} onTiming={onTiming} />
      </div>
    </details>
  )
  const addButton = <button type="button" class="btn tonal cue-add" onClick={addHere}><AddIcon size={20} /> {t('הוסף כתובית כאן')}</button>
  const findButton = <button type="button" class={'btn tonal find-open' + (findOpen ? ' on' : '')} aria-expanded={findOpen} aria-pressed={findOpen} onClick={() => { setFindOpen(!findOpen); setFindResult(null) }}><SearchIcon size={20} /> {t('חפש והחלף')}</button>
  const findRow = findOpen && (
    <div class="find-row">
      <input class="text-in find-in" dir="auto" placeholder={t('חפש')} value={find} onInput={(e) => { setFind((e.currentTarget as HTMLInputElement).value); setFindResult(null) }} />
      <input class="text-in repl-in" dir="auto" placeholder={t('החלף ב…')} value={repl} onInput={(e) => { setRepl((e.currentTarget as HTMLInputElement).value); setFindResult(null) }} />
      <button class="btn tonal p-wide replace-all" disabled={!find} onClick={replaceAll}>{t('החלף הכל')}</button>
      {findResult && <span class="small muted find-result">{findResult}</span>}
    </div>
  )
  const makeBlock = cues.length === 0 ? (!busy && (
    <>
      <p class="small muted" style="margin:0">{t('איכות הזיהוי')}</p>
      <QualityChoice />
      {srtCard}
    </>
  )) : (
    <>
      <TranslateCard cues={cues} words={words} bleeped={bleeped} maskOn={style.maskBleeped !== false} onCues={onCues} show={style.show ?? 'src'} onShow={(v) => set({ show: v })} onBusy={(b) => setKid('tr', b)} onAttention={attention} />
      <SpeakersCard file={file} cues={cues} onCues={onCues} color={style.color} chosen={style.speakerColors} onBusy={(b) => setKid('spk', b)} onAttention={attention} />
      {/* On a wide screen the files are a card of their own above the lines: saving is never folded away. */}
      {part && srtCard}
      <PanelActions>
        <ActionItem cls="subs-delete" danger icon={<DeleteIcon size={22} />} label={t('מחק כתוביות')} onClick={() => { onReplace([], words, bleeped); setOpenId(null); setPendingImport(null) }} />
      </PanelActions>
    </>
  )
  const more = part ? (
    <>
      {(columns || part === 'make') && cues.length === 0 && makeBlock && <section class="card subs-make-more">{makeBlock}</section>}
      {/* Kept (hidden) while another tool is open: a running translation or speaker search goes on. */}
      {cues.length > 0 && <div class="subs-make-more" hidden={!columns && part !== 'make'}>{makeBlock}</div>}
    </>
  ) : (cues.length > 0 || makeBlock) ? (
    <details class="card subs-more">
      <summary>{t('עוד אפשרויות')}</summary>
      <div class="subs-more-body">{makeBlock}</div>
    </details>
  ) : null
  const sec = (id: string, title: string, body: ComponentChildren) => <Column key={id} id={id} title={t(title)} region={!!columns} lone={!!part && !columns}>{body}</Column>
  const make = sec('make', 'יצירה', <>
      {show('make') && cues.length === 0 && (
        <section class="card subs-start">
          <h3 class="section-title">{t('כתוביות')}</h3>
          {!busy && (
            <>
              <div class="mcard speech-lang"><div class="mblock">
                <p class="small muted" style="margin:0">{t('שפת הדיבור')}</p>
                <div class="chips scroll-row lang-chips">
                  {LANGUAGES.map(([code, label]) => (
                    <button class={'chip' + (lang === code ? ' on' : '')} aria-pressed={!!(lang === code)} onClick={() => setLang(code)}>{code === null ? autoLabel(t) : t(label)}</button>
                  ))}
                </div>
              </div></div>
              {bleeped.size > 0 && (
                <div style="margin:12px 0 0;display:grid;gap:8px">
                  <p class="small" style="margin:0">{bleeped.size === 1 ? t('מילה אחת מצופצפת. בכתוביות חדשות יצופצפו המילים שבאותו זמן.') : t('%d מילים מצופצפות. בכתוביות חדשות יצופצפו המילים שבאותו זמן.', bleeped.size)}</p>
                  {/* Bleeps with no subtitles at all stay reachable: the same fold as the list's (the sound, restore or remove, clear). */}
                  {bleepSet}
                </div>
              )}
              <HebrewOfferCard />
              <PanelPrimary cls="subs-create" onClick={start}>{t('צור כתוביות')}</PanelPrimary>
              <SpeechNote />
            </>
          )}
          {busy && run && <TaskPointer cls="speech-pointer" />}
          {run?.stage === 'error' && (
            <div style="margin-top:10px">
              <p class="small subs-error" style="color:var(--primary);margin:0 0 8px">{t('משהו השתבש')}: {run.message}</p>
              <PanelActions><ActionItem cls="subs-retry" icon={<RefreshIcon size={22} />} label={t('נסה שוב')} onClick={start} /></PanelActions>
            </div>
          )}
        </section>
      )}
      {show('make') && cues.length > 0 && busy && run && <section class="card"><TaskPointer cls="speech-pointer" /></section>}
      {part && more}
  </>)
  const looks = sec('style', 'עיצוב', <>
      {/* The looks, with a sample of each, show at once (also before the subtitles are made). */}
      {show('style') && <SubStyleCard file={file} style={style} onStyle={onStyle} />}
  </>)
  const lines = cues.length > 0 && sec('list', 'טקסט', <>
      {show('list') && cues.length > 0 && (
        <section class="card cue-list" ref={listRef} data-cut={cutTotal(cuts).toFixed(3)}>
          <h3 class="section-title keep">{t('הטקסט')} <span class="small muted" style="font-weight:500;margin-inline-start:auto">{cues.length}</span></h3>
          <p class="small muted" style="margin:0">{t('הקש על שורה כדי לערוך אותה, לחתוך או לצפצף מילים.')}</p>
          <div class="list-folds">
            {bleepSet}
            {splitFold}
          </div>
          <PanelPair cls="list-tools">
            {addButton}
            {findButton}
          </PanelPair>
          {findRow}
          {listNote && <p class="small" style="margin:0;color:var(--primary)">{listNote}</p>}
          <div class="clips">
            {sorted.map((c) => {
              const isOpen = openId === c.id
              const maskOn = style.maskBleeped !== false
              const warn = maskOn && maskWarning(c, words, bleeped, orphans)
              const trHidden = hiddenKind(c, { cues, words, bleeped, maskOn, orphans })
              const at = showing.at(c)
              const now = time >= at.start && time < at.end
              // The mask warning stays visible whether the line is open or not (open: above the text, so a keyboard never hides it).
              const warnP = warn && (isOpen
                // Open line: a short one-line warning, stuck to the top of what scrolls, so no keyboard, tab bar or scroll ever hides it.
                ? <p class={'small cue-mask-warn open-warn' + (warnFull ? ' full' : '')} role="alert" tabIndex={0} aria-label={t('מופיעה מילה שאולי היא המילה המצופצפת, ולכן היא עלולה להיראות. בדוק אותה: תקן את הטקסט, או צפצף את המילה שוב.')} title={t('מופיעה מילה שאולי היא המילה המצופצפת, ולכן היא עלולה להיראות. בדוק אותה: תקן את הטקסט, או צפצף את המילה שוב.')} onClick={() => setWarnFull(!warnFull)}>{warnFull ? t('מופיעה מילה שאולי היא המילה המצופצפת, ולכן היא עלולה להיראות. בדוק אותה: תקן את הטקסט, או צפצף את המילה שוב.') : t('מילה מצופצפת עלולה להיראות. תקן את הטקסט או צפצף שוב.')}</p>
                : <p class="small cue-mask-warn" role="alert" style="margin:4px 0 0;color:var(--primary)">{t('מופיעה מילה שאולי היא המילה המצופצפת, ולכן היא עלולה להיראות. בדוק אותה: תקן את הטקסט, או צפצף את המילה שוב.')}</p>)
              const trP = !!trHidden && <TrHidden kind={trHidden} />
              if (!isOpen) {
                return (
                  <div key={c.id} data-cue={c.id} class={'clip closed' + (now ? ' now' : '')}>
                    <div class="line-wrap">
                      {speakers > 1 && <SpeakerDot speaker={c.speaker} color={style.color} chosen={style.speakerColors} max={Math.min(MAX_SPEAKERS, speakers + 1)} onChange={(sp) => onCues(cues.map((x) => (x.id === c.id ? { ...x, speaker: sp } : x)), true)} />}
                      <LineRow c={trHidden === 'translating' ? { ...c, tr: '' } : c} at={at.start} words={words} cuts={cuts} bleeped={bleeped} covered={covered} warn={!!warn} now={now} onOpen={() => { setOpenId(c.id); if (!now) onSeek(at.start + 0.01) }} />
                    </div>
                    {warnP}
                    {trP}
                  </div>
                )
              }
              return (
              <div key={c.id} class={'clip open' + (now ? ' now' : '')} role="group" aria-label={t('עריכת שורה')} onKeyDown={(e) => {
                // Escape closes the line (and the focus goes back to its row), unless it was for a popup inside the line, or already handled.
                if (e.key !== 'Escape' || e.defaultPrevented) return
                if ((e.target as Element).closest('[role=menu],[role=listbox],[role=dialog],[role=alertdialog],details[open]')) return
                e.preventDefault(); e.stopPropagation(); refocusRow.current = c.id; setOpenId(null)
              }}>
                {warnP}
                <div class="line-ed-head">
                  <button class="time-btn" title={t('נגן מכאן')} aria-label={t('נגן מכאן') + ' ' + duration(at.start)} onClick={() => onPlay(at.start + 0.01)} dir="ltr"><PlayIcon size={16} />{duration(at.start)}</button>
                  {speakers > 1 && <SpeakerDot speaker={c.speaker} color={style.color} chosen={style.speakerColors} max={Math.min(MAX_SPEAKERS, speakers + 1)} onChange={(sp) => onCues(cues.map((x) => (x.id === c.id ? { ...x, speaker: sp } : x)), true)} />}
                  <button class="btn tonal small-btn line-back" aria-expanded="true" onClick={() => setOpenId(null)}>{t('סיום')}</button>
                </div>
                <div class="line-box">
                  <textarea
                    class="cue-text line-input"
                    dir="auto"
                    rows={2}
                    aria-label={t('טקסט השורה')}
                    value={c.text}
                    onFocus={(e) => {
                      const g = e.currentTarget as HTMLTextAreaElement
                      // Room above the export bar and the keyboard (the warning stays stuck above the text, see .open-warn).
                      setTimeout(() => g.scrollIntoView({ block: 'nearest', behavior: 'smooth' }), 300)
                    }}
                    ref={fitText}
                    onInput={(e) => { const el = e.currentTarget as HTMLTextAreaElement; caret.current.set(c.id, el.selectionStart); fitText(el); edit(c.id, { text: el.value }) }}
                    onSelect={(e) => caret.current.set(c.id, (e.currentTarget as HTMLTextAreaElement).selectionStart)}
                    onClick={(e) => caret.current.set(c.id, (e.currentTarget as HTMLTextAreaElement).selectionStart)}
                    onKeyUp={(e) => caret.current.set(c.id, (e.currentTarget as HTMLTextAreaElement).selectionStart)}
                  />
                  {c.tr !== undefined && (
                    <div class="line-tr-row">
                      <textarea class="cue-text cue-tr" dir="auto" rows={2} aria-label={t('תרגום')} placeholder={t('תרגום')} value={c.tr} ref={fitText} onInput={(e) => { fitText(e.currentTarget as HTMLTextAreaElement); edit(c.id, typedTr((e.currentTarget as HTMLTextAreaElement).value)) }} />
                      <TranslateIconButton state={line.state(c)} onTranslate={() => line.run(c.id)} />
                    </div>
                  )}
                </div>
                {trHidden && <TrHidden boxed kind={trHidden} onApprove={() => onApprove(c.id)} />}
                <WordPicker c={c} words={words} cuts={cuts} onCuts={onCuts} bleeped={bleeped} onBleeped={onBleeped} covered={covered}
                  onSplit={() => splitAt(c)} onMerge={() => mergeNext(c)} onDelete={() => { setOpenId(null); onCues(cues.filter((x) => x.id !== c.id), true) }} />
              </div>
              )
            })}
          </div>
        </section>
      )}
  </>)
  // The keyboard and a screen reader meet the columns in the order they are seen (three: create, text, style; two: the text,
  // then style over create). One keyed list in every layout: a layout change moves a tool's box, it never makes it anew.
  const files = !columns && !part && cues.length > 0 && srtCard ? <section key="files" class="card subs-files">{srtCard}</section> : null
  // (Behind tabs, "make" comes last: it keeps the folded tools and their file inputs after what the other tabs show, as before.)
  const tools = columns === 3 ? [make, lines, looks] : columns === 2 && lines ? [lines, looks, make] : part ? [looks, files, lines, make] : [make, looks, files, lines]
  return (
    <>
      {tools}
      {!part && more}
    </>
  )
}
