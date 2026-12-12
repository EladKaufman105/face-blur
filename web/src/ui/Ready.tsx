import { useEffect, useMemo, useRef, useState } from 'preact/hooks'
import { duration, t } from '../i18n'
import { loadLook, saveLook, type BlurMode, type Look } from '../lib/types'
import { loadExportOptions, saveExportOptions, type ExportOptions } from '../lib/exportopts'
import type { FollowMessage, FollowRequest } from '../workers/follow.worker'
import { ExportSheet } from './ExportSheet'
import { BackIcon, FaceIcon } from './icons'
import { TemplatePicker, templateLabel } from './TemplatePicker'
import { useFrame } from './TemplatePreview'
import { releaseMedia } from '../lib/mediarelease'
import { loadWatermark } from './EditorTabs'
import { lang } from '../i18n'
import { applyTemplate, currentSettings, exportOptionsOf, withExportOptions, type TemplateSettings } from '../lib/template'
import { findTemplate, loadTemplates } from '../lib/templatestore'
import { prepareTranslation } from '../lib/translate'
import { DetectionNotice } from './DetectionNotice'
import { DetectControls, detectSummary, type DetectChoice } from './DetectControls'
import { modeOf } from '../lib/sensitivity'

type Props = {
  file: File
  /** The detection mode and sensitivity chosen. */
  detect: DetectChoice
  onDetect: (v: DetectChoice) => void
  /** Find the faces, then open the editor to check them ([template]: the settings of the template chosen, to apply there). */
  onBlur: (look: Look, template: TemplateSettings | null) => void
  /** Find the faces and save straight away, with these export choices ([template]: the template chosen). */
  onBlurAndSave: (look: Look, options: ExportOptions, template: TemplateSettings | null, templateName: string) => void
  onReplace: (f: File) => void
  onBack: () => void
}

/**
 * A video was picked, as the app's ready screen: the video, one big button, and saving straight
 * away as the other way. The blur's look and wider detection are folded away (the look can
 * change in the editor too); wider detection is the one choice to make before detection runs.
 */
export function Ready({ file, detect, onDetect, onBlur, onBlurAndSave, onReplace, onBack }: Props) {
  const asSettings = (d: DetectChoice) => ({ sensitive: d.mode === 'extended', fast: d.mode === 'fast', selfie: d.mode === 'selfie', sensitivity: d.sensitivity })
  const choiceOf = (s: { sensitive: boolean; fast: boolean; selfie: boolean; sensitivity: number }): DetectChoice => ({ mode: modeOf(s.sensitive, s.fast, s.selfie), sensitivity: s.sensitivity })
  const url = useMemo(() => URL.createObjectURL(file), [file])
  useEffect(() => () => URL.revokeObjectURL(url), [url])
  // The preview's player is let go of when this screen goes (to the analysis, which decodes the same video): see lib/mediarelease.ts.
  // (The element is kept here when the ref is cleared on the way out, so the cleanup still has it.)
  const player = useRef<HTMLVideoElement | null>(null)
  useEffect(() => () => releaseMedia(player.current), [])
  const [meta, setMeta] = useState<{ w: number; h: number; dur: number } | null>(null)
  const [src, setSrc] = useState<{ fps: number; codec: string; bitrate: number; duration: number; hdr: boolean } | null>(null)
  const [look, setLook] = useState<Look>(loadLook)
  const [open, setOpen] = useState(false)
  const [sheet, setSheet] = useState(false)
  const [options, setOptions] = useState<ExportOptions>(() => ({ ...loadExportOptions(), aspect: 'original' }))
  const replace = useRef<HTMLInputElement>(null)
  useEffect(() => saveLook(look), [look])

  // Templates: one chosen fills in the settings (and brings its processing: subtitles, voice, ...).
  const frame = useFrame(file)
  useEffect(() => { loadTemplates() }, [])
  const baseline = useMemo(() => currentSettings({ ...asSettings(detect), hebrewUi: lang.value === 'he', watermark: loadWatermark(), options }), [])
  const [tplId, setTplId] = useState<string | null>(null)
  const [tpl, setTpl] = useState<TemplateSettings | null>(null)
  /** The look, detection and export choices as they were before a template was chosen. */
  const before = useRef<{ look: Look; detect: DetectChoice; options: ExportOptions } | null>(null)
  const pick = (id: string | null) => {
    setTplId(id)
    const t0 = findTemplate(id)
    if (!t0) {
      // No template: the settings go back to what they were.
      if (before.current) { setLook(before.current.look); onDetect(before.current.detect); setOptions(before.current.options) }
      before.current = null
      setTpl(null)
      return
    }
    before.current ??= { look, detect, options }
    const b = before.current
    const s = applyTemplate(t0, withExportOptions({ ...baseline, look: b.look, ...asSettings(b.detect) }, b.options))
    setLook(s.look)
    onDetect(choiceOf(s))
    setOptions(exportOptionsOf(s, options))
    setTpl(s)
  }
  /** The template's settings with the changes made here since. */
  const current = (): TemplateSettings | null => (tpl ? withExportOptions({ ...tpl, look, ...asSettings(detect) }, options) : null)

  // The frame rate and codec (from the packets, no decoding), for the details and the export's choices.
  useEffect(() => {
    setSrc(null)
    const w = new Worker(new URL('../workers/follow.worker.ts', import.meta.url), { type: 'module' })
    w.onmessage = (e: MessageEvent<FollowMessage>) => {
      w.terminate()
      if (e.data.type === 'times') setSrc({ fps: e.data.fps, codec: e.data.codec, bitrate: e.data.bitrate, duration: e.data.duration, hdr: e.data.hdr })
    }
    w.onerror = () => w.terminate()
    w.postMessage({ type: 'times', file } satisfies FollowRequest)
    return () => w.terminate()
  }, [file])

  const modeLabel = (m: BlurMode) => (m === 'blur' ? t('טשטוש') : m === 'pixelate' ? t('פיקסלים') : t('כיסוי'))
  const summary = modeLabel(look.mode) + ' · ' + detectSummary(detect)

  return (
    <main class="ready">
      <div class="ready-top">
        <button class="btn ghost ready-back" onClick={onBack}><span class="flip"><BackIcon /></span> {t('חזרה')}</button>
      </div>
      <section class="card video-card">
        <div class="ready-frame">
          <video
            ref={(el) => { if (el) player.current = el }}
            src={url + '#t=0.1'}
            muted
            playsInline
            preload="metadata"
            style={meta ? { aspectRatio: `${meta.w} / ${meta.h}` } : undefined}
            onLoadedMetadata={(e) => {
              const v = e.currentTarget as HTMLVideoElement
              setMeta({ w: v.videoWidth, h: v.videoHeight, dur: v.duration })
            }}
          />
        </div>
        <div class="row">
          <div class="grow">
            <strong class="ready-name">{file.name}</strong>
            <div class="chips info-chips">
              {meta && <span class="info-chip" dir="ltr">{meta.w}×{meta.h}</span>}
              {meta && Number.isFinite(meta.dur) && <span class="info-chip" dir="ltr">{duration(meta.dur)}</span>}
              {src && <span class="info-chip" dir="ltr">{Math.round(src.fps)} fps</span>}
            </div>
          </div>
          <button class="btn ghost replace" onClick={() => replace.current?.click()}>{t('החלף')}</button>
          <input ref={replace} type="file" accept="video/*" hidden onChange={(e) => {
            const f = (e.currentTarget as HTMLInputElement).files?.[0]
            ;(e.currentTarget as HTMLInputElement).value = ''
            if (f) onReplace(f)
          }} />
        </div>
      </section>

      <div class="ready-side">
        <TemplatePicker
          frame={frame}
          base={baseline}
          current={tplId}
          onPick={pick}
          settings={tpl ?? baseline}
          onSettings={(s) => setTpl(s)}
          onEdited={pick}
        />
        <section class="ready-actions">
          <button class="btn primary blur-faces" onClick={() => { const c = current(); if (c) prepareTranslation(c); onBlur(look, c) }}><FaceIcon /> {tpl?.blurOff ? t('פתח בעורך') : t('טשטש פנים')}</button>
          <p class="small muted">{tpl?.blurOff ? t('בלי טשטוש פנים: ייפתח העורך, והתבנית תחול על הסרטון.') : t('הפנים יזוהו ויטושטשו, ואז ייפתח העורך לבדיקה ולתיקון לפני השמירה.')}</p>
          <button class="btn ghost blur-save" disabled={!meta} onClick={() => setSheet(true)}>{tpl?.blurOff ? t('או: שמור ישר, בלי עורך') : t('או: טשטש ושמור ישר, בלי עורך')}</button>
          {tpl?.blurOff && <p class="small batch-noblur ready-noblur" role="alert" style="margin:0;color:var(--danger-text);font-weight:700">{t('הפנים לא יטושטשו בסרטון הזה: בתבנית הזו אין טשטוש פנים.')}</p>}
        </section>

        {!tpl?.blurOff && <section class="card fold">
          <button class="fold-head blur-settings" aria-expanded={open} onClick={() => setOpen(!open)}>
            <span class="grow">
              <span class="section-title">{t('הגדרות טשטוש')}</span>
              <span class="small muted fold-summary">{summary}</span>
            </span>
            <span class={'chevron' + (open ? ' up' : '')} aria-hidden="true">⌄</span>
          </button>
          {/* Fast detection's warning stays in view with the settings folded (open, it is under the choice). */}
          {!open && detect.mode === 'fast' && <p class="small fast-warning fast-warning-folded" role="note">{t('זיהוי מהיר מפספס פחות פנים מבעבר, אבל עלול לטשטש גם כמה דברים שאינם פנים. בקהל כדאי לבדוק את התוצאה בעורך לפני ששומרים או משתפים.')}</p>}
          {!open && detect.mode === 'selfie' && <p class="small fast-warning fast-warning-folded selfie-warning selfie-warning-folded" role="note">{t('מצב סלפי מהיר מאוד, אבל מיועד לאדם אחד קרוב למצלמה. פנים קטנות או רחוקות ברקע עלולות לא להיטשטש. צפו בתוצאה לפני שמשתפים.')}</p>}
          {open && (
            <div class="fold-body">
              <p class="small muted" style="margin:0">{t('אפשר לשנות את המראה גם אחר כך, בעורך.')}</p>
              <h4 class="caption">{t('סגנון')}</h4>
              <div class="seg look-seg" role="radiogroup">
                {(['blur', 'pixelate', 'solid'] as BlurMode[]).map((m) => (
                  <button class={look.mode === m ? 'on' : ''} role="radio" aria-checked={look.mode === m} onClick={() => setLook({ ...look, mode: m })}>{modeLabel(m)}</button>
                ))}
              </div>
              {look.mode !== 'solid' && (
                <div class="slider-row">
                  <label>{t('עוצמה')}</label>
                  <input type="range" class="strength" min={0} max={1} step={0.01} value={look.strength} onInput={(e) => setLook({ ...look, strength: Number((e.currentTarget as HTMLInputElement).value) })} />
                  <div class="range-ends small muted"><span>{t('עדין')}</span><span>{t('חזק')}</span></div>
                </div>
              )}
              <div class="slider-row">
                <label>{t('גודל האזור סביב הפנים')}</label>
                <input type="range" class="padding" min={1.2} max={2} step={0.01} value={look.padding} onInput={(e) => setLook({ ...look, padding: Number((e.currentTarget as HTMLInputElement).value) })} />
                <div class="range-ends small muted"><span>{t('צמוד')}</span><span>{t('רחב')}</span></div>
              </div>
              <DetectControls value={detect} onChange={onDetect} />
            </div>
          )}
        </section>}
      </div>

      {sheet && meta && (
        <ExportSheet
          width={meta.w}
          height={meta.h}
          fps={src?.fps ?? null}
          sourceHevc={src?.codec === 'hevc'}
          srcBitrate={src?.bitrate ?? null}
          duration={Number.isFinite(meta.dur) && meta.dur > 0 ? meta.dur : src?.duration ?? 0}
          hasCues={false}
          noBlur={!!tpl?.blurOff}
          hdr={src?.hdr ?? null}
          options={options}
          onChange={setOptions}
          onClose={() => setSheet(false)}
          action={tpl?.blurOff ? t('שמור ישר') : t('טשטש ושמור')}
          onGo={() => {
            setSheet(false)
            saveExportOptions(options)
            onBlurAndSave(look, options, current(), tplId ? templateLabel(findTemplate(tplId)!) : '')
          }}
        />
      )}
    </main>
  )
}

/**
 * No faces were found, as the app's: small, distant or partly hidden faces may need wider
 * detection, or a blur marked by hand (when there's an editor to open).
 */
export function NoFaces({ file, canEdit, sensitive, reduced, fast, selfie, onEdit, onRetry, onBack }: { file: File; canEdit: boolean; sensitive: boolean; reduced?: boolean; fast?: boolean; selfie?: boolean; onEdit: () => void; onRetry: () => void; onBack: () => void }) {
  // One object URL for the screen (a new one on every render was never revoked), and the player let go of when it goes.
  const url = useMemo(() => URL.createObjectURL(file), [file])
  useEffect(() => () => URL.revokeObjectURL(url), [url])
  const player = useRef<HTMLVideoElement | null>(null)
  useEffect(() => () => releaseMedia(player.current), [])
  return (
    <main class="ready no-faces">
      <section class="card video-card">
        <div class="ready-frame"><video ref={(el) => { if (el) player.current = el }} src={url + '#t=0.1'} muted playsInline preload="metadata" /></div>
        <strong class="ready-name">{file.name}</strong>
      </section>
      <section class="card message-card">
        <div class="row">
          <div class="face-icon"><FaceIcon /></div>
          <strong class="grow">{t('לא זוהו פנים בסרטון')}</strong>
        </div>
        {reduced && <DetectionNotice />}
        {fast && <DetectionNotice fast />}
        {selfie && <DetectionNotice selfie />}
        <p class="small muted" style="margin:0">{t('אם יש בסרטון פנים קטנות, רחוקות או מוסתרות חלקית, נסה שוב עם זיהוי מורחב, או סמן אותן ידנית.')}</p>
        <div class="actions">
          {canEdit && <button class="btn primary mark-by-hand" onClick={onEdit}>{t('סמן טשטוש ידנית')}</button>}
          {!sensitive && <button class={'btn retry-wide ' + (canEdit ? 'tonal' : 'primary')} onClick={onRetry}>{t('נסה עם זיהוי מורחב')}</button>}
          <button class="btn ghost" onClick={onBack}>{t('חזרה')}</button>
        </div>
      </section>
    </main>
  )
}

/**
 * "Blur and save straight" found faces that are to be checked (detection ran lighter than the
 * app's on this device, or some face has no clear detection behind it): nothing is saved until the
 * user says so. The editor is the primary way on.
 */
export function CheckFaces({ reduced, fast, selfie, onEdit, onSave, onBack }: { reduced: boolean; fast?: boolean; selfie?: boolean; onEdit: () => void; onSave: () => void; onBack: () => void }) {
  return (
    <main class="ready check-faces">
      <section class="card message-card">
        <div class="row">
          <div class="face-icon"><FaceIcon /></div>
          <strong class="grow">{t('זיהוי לא בטוח')}</strong>
        </div>
        {reduced && <DetectionNotice />}
        {fast && <DetectionNotice fast />}
        {selfie && <DetectionNotice selfie />}
        <p class="small muted" style="margin:0">{t('כדאי לבדוק את הפנים בעורך.')}</p>
        <div class="actions">
          <button class="btn primary check-edit" onClick={onEdit}>{t('פתח בעורך')}</button>
          <button class="btn tonal check-save" onClick={onSave}>{t('שמור בכל זאת')}</button>
          <button class="btn ghost" onClick={onBack}>{t('חזרה')}</button>
        </div>
      </section>
    </main>
  )
}
