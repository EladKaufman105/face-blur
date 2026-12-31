import '../lib/exportparity-en'
import { useEffect, useState } from 'preact/hooks'
import { t } from '../i18n'
import { chooseCodec, fpsChoices, outputSize, qualityEstimates, resolutionChoices, sizeText, wantedCodec, type ExportCodec, type ExportOptions, type ExportQuality } from '../lib/exportopts'
import { qualityCase, qualityLine, qualityNoteText, sameText, type QualityCase, type TextInput } from '../lib/exporttext'
import { ASPECT_RATIO, cropFraction, type Aspect } from '../lib/camera'
import { CloseIcon, SaveIcon } from './icons'

import { noticeText, noticeTitle, type NoticeKind } from './DetectionNotice'
import { fitSeg, WarnBox } from './controls'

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
  /** Subtitles that may show a bleeped word (its text was edited): exporting asks first. */
  maskWarn?: number
  options: ExportOptions
  onChange: (o: ExportOptions) => void
  onGo: () => void
  onClose: () => void
  /** What the button says (when it isn't "export"). */
  action?: string
}

export const QUALITIES: [ExportQuality, string][] = [['original', 'כמו המקור'], ['high', 'גבוהה'], ['saver', 'חיסכון']]

/** What a quality does, in words that are true for the video at hand (the template editor shows the same, with no numbers). As the app's `QualityNote`. */
export function QualityNote({ quality, kind = 'plain', same = false }: { quality: ExportQuality; kind?: QualityCase; same?: boolean }) {
  return <p class="small muted quality-note" style="margin:0">{qualityNoteText(t, quality, kind, same)}</p>
}

/**
 * Before exporting, as the app's export sheet: a video or only the sound (MP3), the video's
 * resolution, frame rate, quality and codec. (The subtitles as an SRT file are not a choice here: the done screen and the subtitles panel offer them whenever there are subtitles.)
 */
export function ExportSheet(p: Props) {
  const o = p.options
  const set = (patch: Partial<ExportOptions>) => p.onChange({ ...o, ...patch })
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
  const chip = (on: boolean, label: string, onClick: () => void) => <button class={'chip' + (on ? ' on' : '')} aria-pressed={!!(on)} onClick={onClick}>{label}</button>
  return (
    <div class="sheet-back" onClick={(e) => { if (e.target === e.currentTarget) p.onClose() }}>
      <div class="sheet export-sheet" role="dialog" aria-modal="true" aria-label={t('ייצוא')}>
        <div class="row">
          <h3 class="section-title grow" style="margin:0">{t('ייצוא')}</h3>
          <button class="icon-btn" aria-label={t('סגור')} onClick={p.onClose}><CloseIcon size={20} /></button>
        </div>
        <div class="sheet-body">
          <div class="mcard"><div class="mblock">
          <h4 class="caption">{t('מה לשמור')}</h4>
          <div ref={fitSeg} class="seg seg2 export-format" role="radiogroup">
            <button class={o.format === 'mp4' ? 'on' : ''} role="radio" aria-checked={o.format === 'mp4'} onClick={() => set({ format: 'mp4' })}>{t('סרטון')}</button>
            <button class={o.format === 'mp3' ? 'on' : ''} role="radio" aria-checked={o.format === 'mp3'} onClick={() => set({ format: 'mp3' })}>{t('סאונד בלבד (MP3)')}</button>
          </div>
          {o.format === 'mp3' && <p class="small muted" style="margin:0">{t('רק הסאונד, עם כל מה שעשית בו: חיתוכים, ניקוי, שינוי קול ואפקטים.')}</p>}
          </div></div>
          {o.format !== 'mp3' && (
            <>
              <div class="mcard"><div class="mblock">
              <h4 class="caption">{t('פורמט')}</h4>
              <div ref={fitSeg} class="seg seg4 export-aspect" role="radiogroup">
                {([['original', t('מקור')], ['9:16', '9:16'], ['1:1', '1:1'], ['4:5', '4:5']] as [Aspect, string][]).map(([a, label]) => (
                  <button class={o.aspect === a ? 'on' : ''} role="radio" aria-checked={o.aspect === a} onClick={() => set({ aspect: a, shortSide: 0 })}><bdi dir="ltr">{label}</bdi></button>
                ))}
              </div>
              <h4 class="caption">{t('רזולוציה')}</h4>
              <div class="chips eq export-size">
                {chip(!sizes.includes(o.shortSide), t('מקור (%s)', `${short}p`), () => set({ shortSide: 0 }))}
                {sizes.map((s) => chip(o.shortSide === s, `${s}p`, () => set({ shortSide: s })))}
              </div>
              <h4 class="caption">{t('קצב פריימים')}</h4>
              {p.fps ? (
                <div class="chips eq export-fps">
                  {chip(!rates.includes(o.fps), t('מקור (%s)', `\u2066${Math.round(p.fps)} fps\u2069`), () => set({ fps: 0 }))}
                  {rates.map((f) => chip(o.fps === f, `\u2066${f} fps\u2069`, () => set({ fps: f })))}
                </div>
              ) : (
                <p class="small muted" style="margin:0">{t('בודק את הסרטון…')}</p>
              )}
              </div></div>
              <div class="mcard"><div class="mblock">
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
              {chosen && <p class="export-estimate" role="status" style="margin:0;font-weight:600">{qualityLine(t, text!, chosen)}</p>}
              {chosen?.sameAsOriginal && <p class="small muted export-same" style="margin:0">{sameText(t, text!)}</p>}
              <QualityNote quality={o.quality} kind={text ? qualityCase(text) : 'plain'} same={!!chosen?.sameAsOriginal} />
              {p.hdr && <p class="small hdr-note" role="note" style="margin:0;color:var(--primary);font-weight:600">{t('סרטון HDR: בדפדפן הוא יוצא ב-SDR (צבעים רגילים), והצבעים עלולים להשתנות. האפליקציה באנדרואיד שומרת HDR כשהקידוד הוא HEVC.')}</p>}
              </div></div>
              <div class="mcard"><div class="mblock">
              <h4 class="caption">{t('קידוד')}</h4>
              <div ref={fitSeg} class="seg" role="radiogroup">
                {([['same', t('כמו המקור')], ['avc', 'H.264'], ['hevc', 'HEVC']] as [ExportCodec, string][]).map(([c, label]) => (
                  <button class={o.codec === c ? 'on' : ''} role="radio" aria-checked={o.codec === c} onClick={() => set({ codec: c })}>{label}</button>
                ))}
              </div>
              <p class="small muted codec-note" style="margin:0">
                {codec && codec !== wanted ? t('%s לא זמין בדפדפן הזה, הסרטון ייוצא ב-%s.', codecName(wanted), codecName(codec)) : o.codec === 'same' ? t('אותו פורמט כמו הסרטון המקורי (%s).', p.sourceHevc ? 'HEVC' : 'H.264') : o.codec === 'avc' ? t('נפתח בכל מכשיר ואתר. סרטון HDR יומר לצבעים רגילים.') : t('קובץ קטן יותר באותה איכות. נתמך ברוב המכשירים החדשים.')}
              </p>
              </div></div>
            </>
          )}
          {p.hasCues && o.format !== 'mp3' && (
            <div class="mcard"><div class="mblock">
              <h4 class="caption">{t('כתוביות בסרטון המיוצא')}</h4>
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
              <p class="small muted" style="margin:0">{o.burn === false ? t('הכתוביות לא ייצרבו בסרטון.') : t('הכתוביות ייצרבו בתמונה ויופיעו בכל נגן.')}</p>
            </div></div>
          )}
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
          <button class="btn primary export-go" disabled={blocked} onClick={p.onGo}><SaveIcon /> {o.format === 'mp3' ? t('שמור MP3') : p.action ?? t('ייצא')}</button>
        </div>
      </div>
    </div>
  )
}
