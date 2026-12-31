import '../lib/exportparity-en'
import { useEffect, useLayoutEffect, useState } from 'preact/hooks'
import { t } from '../i18n'
import { chooseCodec, fpsChoices, outputFps, outputSize, qualityEstimates, resolutionChoices, sizeText, wantedCodec, type ExportCodec, type ExportOptions, type ExportQuality } from '../lib/exportopts'
import { qualityNoteText, sameText, type TextInput } from '../lib/exporttext'
import { ASPECT_RATIO, cropFraction } from '../lib/camera'
import { ChevronRightIcon, CloseIcon, FaceIcon, SaveIcon, TuneIcon } from './icons'
import type { ExportFaces } from '../lib/exportfaces'

import { noticeText, noticeTitle, type NoticeKind } from './DetectionNotice'
import { fitSeg, SwitchRow, WarnBox } from './controls'

type Props = {
  width: number
  height: number
  /** The source's frame rate (null until it's known). */
  fps: number | null
  /** The source's codec ('hevc' or another). */
  sourceHevc: boolean
  /** The source's bitrate (bits per second; 0 when unknown, null until it's known) and the result's length (seconds, less the cuts): the size estimate. */
  srcBitrate?: number | null
  duration?: number
  /** Parts are cut out (the result is shorter than the source). */
  cut?: boolean
  /** The source's sound bitrate (0: no sound). */
  audioBitrate?: number
  hasCues: boolean
  /** Every blur is off or there are none: faces would show (the app's `noBlur`). */
  noBlur?: boolean
  /** The detection was lighter (reduced, fast or selfie): faces may be missed, so the footer says so once more before exporting, closed card or not. */
  lighter?: NoticeKind[]
  /** Why the detection was reduced, when it was (the footer gives the same reason as the card). */
  reducedBy?: import('../lib/reducedby').ReducedBy
  /** Faces were never searched for to the end (cancelled, failed, not finished, or never run): only the blurs added by hand are applied. */
  unsearched?: boolean
  /** The source is HDR (the export is in standard colours). null until it's known. */
  hdr?: boolean | null
  /** The subtitles have a translation: the burned-in language has four choices (the app's `SubLang`). */
  hasTranslation?: boolean
  /** Which language the video burns in (with a translation), and its change. */
  burnLang?: 'src' | 'tr' | 'both'
  onBurnLang?: (s: 'src' | 'tr' | 'both') => void
  /** Bleeped words the subtitles no longer have (they would be heard): said before exporting. */
  lostBleeps?: number
  /** Bleeped words, whether the subtitles hide them, and the link to the bleep settings (the Subtitles text tool, the fold open). */
  bleepN?: number
  bleepShown?: boolean
  onOpenBleeps?: () => void
  /** The faces in the exported video (lib/exportfaces.ts) and the way to their list; undefined: no line about them. */
  faces?: ExportFaces & { holes: number }
  onOpenFaces?: () => void
  /** Subtitles that may show a bleeped word (its text was edited): exporting asks first. */
  maskWarn?: number
  options: ExportOptions
  onChange: (o: ExportOptions) => void
  onGo: () => void
  onClose: () => void
  /** What the button says (when it isn't "export"). */
  action?: string
}

export const QUALITIES: [ExportQuality, string][] = [['original', 'כמו המקור'], ['high', 'מאוזנת'], ['saver', 'חיסכון']]

/** What a quality does, said in the template editor (no video, so no numbers). As the app's `QualityNote`. */
export function QualityNote({ quality, scaled = false }: { quality: ExportQuality; scaled?: boolean }) {
  return <p class="small muted quality-note" style="margin:0">{qualityNoteText(t, quality, scaled)}</p>
}

/** On how many faces the blur is on, on how many off and how many places are to check: whether it is on, never that a face is covered. */
function FacesRow({ faces, onClick }: { faces: ExportFaces & { holes: number }; onClick?: () => void }) {
  // With every face partly off there is no "on" to say: what is off comes first.
  const on = faces.on === 0 ? null : faces.on === 1 ? t('טשטוש פעיל על פנים אחת') : t('טשטוש פעיל על %d פנים', faces.on)
  const off = faces.off === 0 ? null : on ? t('כבוי על %d', faces.off) : faces.off === 1 ? t('טשטוש כבוי על פנים אחת') : t('טשטוש כבוי על %d פנים', faces.off)
  const holes = faces.holes === 0 ? null : faces.holes === 1 ? t('מקום אחד לבדיקה') : t('%d מקומות לבדיקה', faces.holes)
  return (
    <button class="export-faces" onClick={onClick}>
      <FaceIcon size={20} />
      <span class="grow">
        {on}
        {[off, holes].filter(Boolean).map((part, k) => <>{(on || k > 0) && ' · '}<strong>{part}</strong></>)}
      </span>
      <span class="flip"><ChevronRightIcon size={20} /></span>
    </button>
  )
}

/**
 * Before exporting, as the app's export sheet: the resolution and the quality with its sizes, the subtitles (where there are any),
 * and a closed "advanced" fold (frame rate, codec, only the sound as MP3). The frame's shape and the watermark are the Picture
 * group's, "save as a template" the template sheet's. (The subtitles as an SRT file are not a choice here: the done screen and the
 * subtitles panel offer them whenever there are subtitles.)
 */
export function ExportSheet(p: Props) {
  const o = p.options
  const set = (patch: Partial<ExportOptions>) => p.onChange({ ...o, ...patch })
  const mp3 = o.format === 'mp3'
  // The sheet always opens on the video, the fold closed: an MP3 chosen last time must not be saved by surprise.
  useLayoutEffect(() => { if (mp3) set({ format: 'mp4' }) }, [])
  const [more, setMore] = useState(false)
  // The sizes of the frame's shape (a 9:16 frame of a wide video is narrower).
  const [cw, ch] = cropFraction(p.width, p.height, ASPECT_RATIO[o.aspect])
  // What "as the source" gives in the frame's shape: what its chip says.
  const short = Math.min(...outputSize(p.width, p.height, 0, o.aspect))
  const sizes = resolutionChoices(p.width * cw, p.height * ch)
  const rates = p.fps ? fpsChoices(p.fps) : []
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => { if (e.key === 'Escape') p.onClose() }
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  }, [])
  // A subtitle that may show a bleeped word blocks the video's export until it is fixed or the person says to go on.
  const [maskOk, setMaskOk] = useState(false)
  // (The video carries the subtitles when they are burned in; the SRT file the done screen offers carries them always.)
  const carries = o.format === 'mp4'
  const blocked = (p.maskWarn ?? 0) > 0 && carries && !maskOk
  // The codec this browser will really write at the size asked for (the worker's own check).
  const [outW, outH] = outputSize(p.width, p.height, o.shortSide, o.aspect)
  const wanted = wantedCodec(o.codec, p.sourceHevc)
  const codecKey = `${wanted} ${outW}x${outH}`
  const [made, setMade] = useState<{ key: string; codec: 'avc' | 'hevc' | null } | null>(null)
  useEffect(() => {
    let live = true
    import('mediabunny')
      .then((m) => chooseCodec(o.codec, p.sourceHevc, outW, outH, (c, size) => m.canEncodeVideo(c, size)))
      .catch(() => null)
      .then((codec) => { if (live) setMade({ key: codecKey, codec }) })
    return () => { live = false }
  }, [codecKey])
  const codec = made?.key === codecKey ? made.codec ?? wanted : null
  // The three qualities' real numbers, once the source's frame rate and bitrate and the codec are known.
  const hevc = (codec ?? wanted) === 'hevc'
  const known = codec && p.fps && p.srcBitrate != null && (p.duration ?? 0) > 0
  const estimates = known ? qualityEstimates(o, p.width, p.height, p.fps!, p.srcBitrate!, hevc, p.duration!, p.audioBitrate) : null
  const chosen = estimates?.find((e) => e.quality === o.quality)
  const text: TextInput | null = known ? { o, srcW: p.width, srcH: p.height, srcFps: p.fps!, srcBitrate: p.srcBitrate!, sourceHevc: p.sourceHevc, hevc, cut: !!p.cut } : null
  const codecName = (c: 'avc' | 'hevc') => (c === 'hevc' ? 'HEVC' : 'H.264')
  // What the export will have, on the fold's row: the frame rate, and the codec when it isn't the source's.
  const value = [p.fps ? `\u2066${Math.round(outputFps(p.fps, o.fps))} fps\u2069` : null, o.codec === 'same' ? null : codecName(codec ?? wanted)].filter(Boolean).join(' · ')
  const chip = (on: boolean, label: string, onClick: () => void) => <button class={'chip' + (on ? ' on' : '')} aria-pressed={!!(on)} onClick={onClick}>{label}</button>
  return (
    <div class="sheet-back" onClick={(e) => { if (e.target === e.currentTarget) p.onClose() }}>
      <div class="sheet export-sheet" role="dialog" aria-modal="true" aria-label={t('ייצוא')}>
        <div class="row">
          <h3 class="section-title grow" style="margin:0">{t('ייצוא')}</h3>
          <button class="icon-btn" aria-label={t('סגור')} onClick={p.onClose}><CloseIcon size={20} /></button>
        </div>
        <div class="sheet-body">
          {!mp3 && (
            <div class="mcard">
              <div class="mblock">
                <h4 class="caption">{t('רזולוציה')}</h4>
                <div class="chips eq export-size">
                  {chip(!sizes.includes(o.shortSide), t('מקור (%s)', `${short}p`), () => set({ shortSide: 0 }))}
                  {sizes.map((s) => chip(o.shortSide === s, `${s}p`, () => set({ shortSide: s })))}
                </div>
              </div>
              <div class="mblock">
                <h4 class="caption">{t('איכות וגודל קובץ')}</h4>
                <div ref={fitSeg} class="seg export-quality" role="radiogroup">
                  {QUALITIES.map(([q, label]) => {
                    const e = estimates?.find((x) => x.quality === q)
                    return (
                      <button class={o.quality === q ? 'on' : ''} role="radio" aria-checked={o.quality === q} data-quality={q} onClick={() => set({ quality: q })}>
                        <span class="seg-name">{t(label)}</span>
                        {e && <span class="seg-under"><bdi dir="ltr">~{sizeText(e.bytes)}</bdi></span>}
                      </button>
                    )
                  })}
                </div>
                {/* Only what changes the result, in view with the fold closed. */}
                {chosen?.sameAsOriginal && <p class="small muted export-same" role="status" style="margin:0">{sameText(t, text!)}</p>}
                {p.hdr && <p class="small hdr-note" role="note" style="margin:0;font-weight:600">{t('סרטון HDR יומר לצבעים רגילים.')}</p>}
                {codec && codec !== wanted && <p class="small codec-note" role="note" style="margin:0;font-weight:600">{t('%s לא זמין בדפדפן הזה, הסרטון ייוצא ב-%s.', codecName(wanted), codecName(codec))}</p>}
              </div>
            </div>
          )}
          {p.hasCues && !mp3 && (
            <div class="mcard"><div class="mblock">
              <h4 class="caption">{t('כתוביות בסרטון')}</h4>
              {p.hasTranslation && p.onBurnLang ? (
                <div ref={fitSeg} class="seg seg4 burn-seg burn-lang" role="radiogroup">
                  {([['src', t('כמו שנאמר')], ['tr', t('תרגום')], ['both', t('שתיהן')], ['none', t('בלי')]] as [string, string][]).map(([v, label]) => {
                    const on = v === 'none' ? o.burn === false : o.burn !== false && (p.burnLang ?? 'src') === v
                    return <button class={on ? 'on' : ''} role="radio" aria-checked={on} data-burn={v} onClick={() => { if (v === 'none') set({ burn: false }); else { set({ burn: true }); p.onBurnLang!(v as 'src' | 'tr' | 'both') } }}>{label}</button>
                  })}
                </div>
              ) : (
                <div ref={fitSeg} class="seg seg2 burn-seg" role="radiogroup">
                  <button class={o.burn !== false ? 'on' : ''} role="radio" aria-checked={o.burn !== false} onClick={() => set({ burn: true })}>{t('עם כתוביות')}</button>
                  <button class={o.burn === false ? 'on' : ''} role="radio" aria-checked={o.burn === false} onClick={() => set({ burn: false })}>{t('בלי')}</button>
                </div>
              )}
            </div></div>
          )}
          {/* Held open with MP3 on: the switch that says only the sound is saved is never folded away. */}
          <details class="card more look-fold export-more" open={more || mp3}>
            <summary aria-disabled={mp3 ? 'true' : undefined} onClick={(e) => { e.preventDefault(); if (!mp3) setMore(!more) }}>
              <TuneIcon size={20} /><span class="more-title">{t('מתקדם')}</span>{!mp3 && <span class="more-val">{value}</span>}
            </summary>
            <div class="export-rows">
              {!mp3 && (
                <>
                  <div class="mblock">
                    <h4 class="caption">{t('קצב פריימים')}</h4>
                    {p.fps ? (
                      <div class="chips eq export-fps">
                        {chip(!rates.includes(o.fps), t('מקור (%s)', `\u2066${Math.round(p.fps)} fps\u2069`), () => set({ fps: 0 }))}
                        {rates.map((f) => chip(o.fps === f, `\u2066${f} fps\u2069`, () => set({ fps: f })))}
                      </div>
                    ) : (
                      <p class="small muted" style="margin:0">{t('בודק את הסרטון…')}</p>
                    )}
                  </div>
                  <div class="mblock">
                    <h4 class="caption">{t('קידוד')}</h4>
                    <div ref={fitSeg} class="seg export-codec" role="radiogroup">
                      {([['same', t('כמו המקור')], ['avc', 'H.264'], ['hevc', 'HEVC']] as [ExportCodec, string][]).map(([c, label]) => (
                        <button class={o.codec === c ? 'on' : ''} role="radio" aria-checked={o.codec === c} onClick={() => set({ codec: c })}>{label}</button>
                      ))}
                    </div>
                  </div>
                </>
              )}
              <div class="mblock">
                <SwitchRow cls="export-mp3" title={t('סאונד בלבד (MP3)')} text={mp3 ? t('הסרטון לא יישמר, רק הסאונד שלו.') : undefined} on={mp3} onChange={(on) => { setMore(true); set({ format: on ? 'mp3' : 'mp4' }) }} />
              </div>
            </div>
          </details>
        </div>
        {/* The footer never scrolls (its warnings and gates can't be scrolled away): what the export must say first, then the button. */}
        <div class="export-foot">
          {((p.bleepN ?? 0) > 0 || (p.lostBleeps ?? 0) > 0) && p.onOpenBleeps && (
            <div class="row export-bleeps" style="gap:8px;align-items:center">
              <span class="small grow">{(p.bleepN ?? 0) === 0 ? '' : p.bleepN === 1 ? t('מילה אחת מצופצפת') : t('%d מילים מצופצפות', p.bleepN ?? 0)}{p.bleepShown && (p.bleepN ?? 0) > 0 ? <strong style="color:var(--primary)"> · {t('מוצגות בכתוביות')}</strong> : null}</span>
              <button class="btn tonal small-btn export-bleeps-open" onClick={p.onOpenBleeps}>{t('הגדרות צפצוף')}</button>
            </div>
          )}
          {(p.lostBleeps ?? 0) > 0 && <p class="small lost-note" role="note" style="margin:0;color:var(--primary)">{p.lostBleeps === 1 ? t('מילה מצופצפת אחת לא נמצאה בכתוביות החדשות ולא תצופצף') : t('%d מילים מצופצפות לא נמצאו בכתוביות החדשות ולא יצופצפו', p.lostBleeps ?? 0)}</p>}
          {(p.maskWarn ?? 0) > 0 && carries && (
            <label class="small mask-warn-note confirm" role="alert" style="margin:0;display:flex;gap:8px;align-items:flex-start">
              <input type="checkbox" class="mask-warn-ok" checked={maskOk} onChange={(e) => setMaskOk((e.currentTarget as HTMLInputElement).checked)} />
              <span>{p.maskWarn === 1 ? t('בכתובית אחת מופיעה מילה שאולי היא המילה המצופצפת, ולכן היא עלולה להיראות. בדוק אותה, וסמן כדי לייצא בכל זאת.') : t('ב-%d כתוביות מופיעה מילה שאולי היא המילה המצופצפת, ולכן היא עלולה להיראות. בדוק אותן, וסמן כדי לייצא בכל זאת.', p.maskWarn ?? 0)}</span>
            </label>
          )}
          {p.noBlur && o.format !== 'mp3' && <p class="small no-blur-warning" role="alert" style="margin:0;color:var(--danger-text);font-weight:700">{t('אין טשטוש פעיל: הפנים בסרטון לא יטושטשו.')}</p>}
          {p.unsearched && !p.noBlur && o.format !== 'mp3' && <p class="small unsearched-warning" role="alert" style="margin:0;color:var(--danger-text);font-weight:700">{t('הפנים בסרטון לא נסרקו: רק הטשטושים שהוספת יטושטשו.')}</p>}
          {!p.noBlur && !p.unsearched && o.format !== 'mp3' && (p.lighter ?? []).map((k) => <WarnBox cls={'small export-detect-note detect-' + k}>{noticeTitle(k)}: {noticeText(k, p.reducedBy)}</WarnBox>)}
          {/* Neutral, under the warnings: it says what is on, and replaces none of them. */}
          {p.faces && !p.noBlur && !p.unsearched && o.format !== 'mp3' && <FacesRow faces={p.faces} onClick={p.onOpenFaces} />}
          <button class="btn primary export-go" disabled={blocked} onClick={p.onGo}><SaveIcon /> {mp3 ? t('שמור MP3') : p.action ?? t('ייצא')}</button>
        </div>
      </div>
    </div>
  )
}
