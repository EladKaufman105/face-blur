import { DetectControls } from './DetectControls'
import { modeOf } from '../lib/sensitivity'
import { useEffect, useMemo, useRef, useState } from 'preact/hooks'
import { lang, t } from '../i18n'
import { type BlurMode } from '../lib/types'
import { LANGUAGES } from '../lib/subtitles'
import { autoTarget, canTranslate, LANG_NAMES, NO_TARGET, targetLang } from '../lib/translate'
import { savedTarget, saveTarget } from '../lib/translatepref'
import { VOICES, type VoiceFx } from '../lib/voice'
import { NO_WATERMARK } from '../lib/watermark'
import { DEFAULT_EXPORT, type ExportCodec } from '../lib/exportopts'
import { QUALITIES, QualityNote } from './ExportSheet'
import { DEFAULT_SUB_STYLE } from '../lib/substyle'
import {
  applyTemplate, blankTemplate, builtIn, categoriesOf, CATEGORIES, copyOf, currentSettings, languageCode, only, templateToJson, type SubLang, type Template, type TemplateCategory,
} from '../lib/template'
import { deleteTemplate, duplicateTemplate, isEdited, newTemplateId, restoreTemplate, saveTemplate, storeFailed, userTemplates, lookTemplates } from '../lib/templatestore'
import { CloseIcon, DeleteIcon, EditIcon } from './icons'
import { SubStyleCard } from './SubStyleCard'
import { SplitLength } from './SplitLength'
import { BackgroundCard, FrameCard, StabilizeCard } from './PictureTab'
import { CleanupCard, WatermarkTab } from './EditorTabs'
import { TemplatePreview, lastFrame } from './TemplatePreview'
import { templateLabel } from './TemplatePicker'
import './templates-en'
import './home-en'
import { AmountRow, fitSeg, SwitchRow } from './controls'

const TITLES: Record<TemplateCategory, string> = {
  blur: 'טשטוש פנים', subs: 'כתוביות', voice: 'קול', cuts: 'חיתוכים', background: 'רקע', stabilize: 'ייצוב', export: 'ייצוא וסימן מים',
}
const SUBTITLES: Record<TemplateCategory, string> = {
  blur: 'סגנון, עוצמה וגודל האזור', subs: 'עיצוב, שפה וחלוקה', voice: 'שינוי קול וניקוי סאונד', cuts: 'שתיקות ומילות מילוי', background: 'מה מאחורי האנשים', stabilize: 'סרטון פחות רועד', export: 'צורה, איכות וסימן מים',
}

// The app's choices (its template editor). A value a template already holds from before (2160, 50 fps, a 2 s pause) stays listed, so it still shows as chosen.
const SIZES = [0, 1080, 720, 480]
const RATES = [0, 60, 30, 24]
const PAUSES = [500, 800, 1200]
const withValue = (list: number[], v: number | undefined, ascending = false) => (v === undefined || list.includes(v) ? list : [...list, v].sort((a, b) => (a === 0 ? -1 : b === 0 ? 1 : ascending ? a - b : b - a)))

/** Asks before the user's changes to a built-in look are thrown away (the app's "Restore the original template?"). */
function RestoreAsk({ name, onYes, onNo }: { name: string; onYes: () => void; onNo: () => void }) {
  return (
    <div class="confirm tpl-restore-ask" role="alertdialog" aria-label={t('לשחזר את התבנית המקורית?')}>
      <strong class="small">{t('לשחזר את התבנית המקורית?')}</strong>
      <span class="small">{t('השינויים שעשית ב"%s" יימחקו, והתבנית תחזור למה שהגיע עם האפליקציה.', name)}</span>
      <div class="row" style="flex-wrap:wrap">
        <button class="btn small-btn danger-btn tpl-restore-yes" onClick={onYes}>{t('שחזר')}</button>
        <button class="btn ghost small-btn tpl-restore-no" onClick={onNo}>{t('ביטול')}</button>
      </div>
    </div>
  )
}

/** The categories at their neutral values (what a switched-on category starts as). */
const defaults = (): Template => blankTemplate('blank', '')

function sameJson(a: Template, b: Template) {
  return JSON.stringify(templateToJson(only({ ...a, name: '', id: '' }, new Set(categoriesOf(a))))) === JSON.stringify(templateToJson(only({ ...b, name: '', id: '' }, new Set(categoriesOf(b)))))
}

type Props = { template: Template; onClose: () => void; /** Saved (or restored to the original): the screen using the template takes it again. */ onSaved?: (id: string) => void }

/**
 * A template's editor: its name, a live preview, and each category's properties with its switch
 * ("include in template") - with the web app's own controls. A built-in look is edited here too
 * (and can be restored); the other templates can be renamed.
 */
/** The blur area's size as shown: a stored value from outside this slider's range reads as its end (and is not changed). */
const areaPercent = (padding: number) => Math.min(100, Math.max(0, Math.round((padding - 1.2) / 0.8 * 100)))

export function TemplateEditor({ template, onClose, onSaved }: Props) {
  const [draft, setDraft] = useState<Template>(template)
  const [name, setName] = useState(template.name)
  const [busy, setBusy] = useState(false)
  const edited = template.builtIn && isEdited(template.id)
  // What a category held when it was switched off, to bring it back as it was.
  const stash = useRef<Partial<Template>>({})
  const base = useMemo(() => currentSettings({ sensitive: false, hebrewUi: lang.value === 'he', watermark: NO_WATERMARK, options: { ...DEFAULT_EXPORT } }), [])
  // Leaving with changes that were not saved asks first (as the app's "Save changes?"): Esc, the backdrop and the X.
  const [askLeave, setAskLeave] = useState(false)
  const [askRestore, setAskRestore] = useState(false)
  const [splitByChars, setSplitByChars] = useState<boolean | null>(null)
  const dirty = name !== template.name || !sameJson(draft, template)
  // The template's translation: what it says, or what the old automatic meant for one saved before the language was chosen.
  // A translation with no language chosen yet, or into the speech's own language, isn't saved (and Save says why).
  const speech = targetLang(draft.subs?.language)
  const translateTo = draft.subs?.translateTo ?? autoTarget(speech ?? 'he')
  const translating = !!draft.subs?.create && !!draft.subs?.translate
  const untargeted = translating && (draft.subs?.translateTo === NO_TARGET || (speech !== undefined && draft.subs?.translateTo === speech))
  const saveWhy = untargeted && <p class="small tpl-save-why" role="status" style="margin:0;color:var(--primary)">{draft.subs?.translateTo === NO_TARGET ? t('בחר לאיזו שפה לתרגם.') : t('צריך לבחור שפה אחרת משפת הדיבור.')}</p>
  const leave = useRef<() => void>(() => {})
  leave.current = () => { if (askRestore) setAskRestore(false); else if (askLeave) setAskLeave(false); else if (dirty) setAskLeave(true); else onClose() }
  useEffect(() => {
    // In the capture phase: this sheet closes alone (the settings under it stay). (An open unit menu closes first: ui/SplitLength.tsx.)
    const key = (e: KeyboardEvent) => { if (e.key === 'Escape' && !document.querySelector('.unit-menu')) { e.stopPropagation(); leave.current() } }
    addEventListener('keydown', key, true)
    return () => removeEventListener('keydown', key, true)
  }, [])

  const toggle = (c: TemplateCategory, on: boolean) => {
    setDraft((d) => {
      const n: Template = { ...d }
      if (on) (n as any)[c] = (stash.current as any)[c] ?? (c === 'export' ? { ...defaults().export!, watermark: undefined } : (defaults() as any)[c])
      else { (stash.current as any)[c] = (d as any)[c]; delete n[c] }
      return n
    })
  }
  const patch = <C extends 'blur' | 'subs' | 'cuts' | 'export'>(c: C, p: Partial<NonNullable<Template[C]>>) => setDraft((d) => ({ ...d, [c]: { ...(d[c] as object), ...p } }))
  const s = applyTemplate(draft, base)
  const subsShown = !!draft.subs

  const save = async () => {
    setBusy(true)
    const out: Template = { ...draft, name: template.builtIn ? template.name : name.trim() || template.name }
    if (template.builtIn && sameJson(out, builtIn(template.id)!)) await restoreTemplate(template.id)
    else await saveTemplate(out)
    onSaved?.(template.id)
    onClose()
  }

  const blur = draft.blur
  const subs = draft.subs
  const voice = draft.voice
  const cuts = draft.cuts
  const exp = draft.export

  const head = (c: TemplateCategory) => (
    <label class="row tpl-cat-head">
      <div class="grow">
        <strong class="small-title">{t(TITLES[c])}</strong>
        <div class="small muted">{t(SUBTITLES[c])}</div>
      </div>
      <span class="switch"><input type="checkbox" class={'tpl-inc tpl-inc-' + c} checked={draft[c] !== undefined} onChange={(e) => toggle(c, (e.currentTarget as HTMLInputElement).checked)} /><span /></span>
    </label>
  )
  const cat = (c: TemplateCategory, body: any) => (
    <section class={'card tpl-cat' + (draft[c] !== undefined ? ' on' : '')} data-cat={c}>
      {head(c)}
      {draft[c] !== undefined && <div class="tpl-cat-body">{body}</div>}
    </section>
  )
  const modeLabel = (m: BlurMode) => (m === 'blur' ? t('טשטוש') : m === 'pixelate' ? t('פיקסלים') : t('כיסוי'))
  const chip = (on: boolean, label: string, onClick: () => void) => <button class={'chip' + (on ? ' on' : '')} onClick={onClick}>{label}</button>

  return (
    <div class="sheet-back tpl-back" onClick={(e) => { if (e.target === e.currentTarget) leave.current() }}>
      <div class="sheet tpl-sheet" role="dialog" aria-modal="true" aria-label={t('עריכת תבנית')}>
        <div class="row">
          <h3 class="section-title grow" style="margin:0">{t('עריכת תבנית')}</h3>
          <button class="icon-btn tpl-x" aria-label={t('סגור')} onClick={() => leave.current()}><CloseIcon size={20} /></button>
        </div>
        <div class="sheet-body tpl-body">
          <div class="tpl-side">
            <div class="tpl-live">
              <TemplatePreview s={s} frame={lastFrame.canvas} subs={subsShown} height={260} animate />
            </div>
            {template.builtIn ? (
              <strong class="tpl-title"><bdi>{templateLabel(template)}</bdi></strong>
            ) : (
              <input class="text-in tpl-name-in" dir="auto" value={name} maxLength={60} aria-label={t('שם התבנית')} placeholder={t('שם התבנית')} onInput={(e) => setName((e.currentTarget as HTMLInputElement).value)} />
            )}
            <p class="small muted" style="margin:0">{t('קטגוריה שכבויה לא משנה כלום: ההגדרות הנוכחיות נשארות.')}</p>
          </div>
          <div class="tpl-cats">
            {cat('blur', blur && (
              <>
                <SwitchRow cls="tpl-blur-none" title={t('בלי טשטוש פנים')} text={t('הסרטון נשאר כמו שהוא; אפשר להוסיף כתוביות, קול ועוד')} on={!!blur.none} onChange={(on) => patch('blur', { none: on })} />
                {!blur.none && (
                  <>
                    <h4 class="caption">{t('סגנון')}</h4>
                    <div ref={fitSeg} class="seg tpl-mode" role="radiogroup">
                      {(['blur', 'pixelate', 'solid'] as BlurMode[]).map((m) => (
                        <button class={blur.mode === m ? 'on' : ''} role="radio" aria-checked={blur.mode === m} onClick={() => patch('blur', { mode: m })}>{modeLabel(m)}</button>
                      ))}
                    </div>
                    {blur.mode !== 'solid' && (
                      <AmountRow label={t('עוצמה')} value={<bdi dir="ltr">{Math.round((blur.strength ?? 0.6) * 100)}%</bdi>}>
                        <input type="range" class="tpl-strength" min={0} max={1} step={0.01} value={blur.strength ?? 0.6} aria-label={t('עוצמה')} onInput={(e) => patch('blur', { strength: Number((e.currentTarget as HTMLInputElement).value) })} />
                      </AmountRow>
                    )}
                    <AmountRow label={t('גודל האזור סביב הפנים')} value={<bdi dir="ltr">{areaPercent(blur.padding ?? 1.6)}%</bdi>}>
                      <input type="range" min={1.2} max={2} step={0.01} value={blur.padding ?? 1.6} aria-label={t('גודל האזור סביב הפנים')} onInput={(e) => patch('blur', { padding: Number((e.currentTarget as HTMLInputElement).value) })} />
                    </AmountRow>
                    <DetectControls cls="tpl-detect" value={{ mode: modeOf(!!blur.sensitive, !!blur.fast, !!blur.selfie), sensitivity: blur.sensitivity ?? 0 }} onChange={(d) => d.mode !== modeOf(!!blur.sensitive, !!blur.fast, !!blur.selfie)
                      // selfie is written only when on (as the app's template files): undefined clears it.
                      ? patch('blur', { sensitive: d.mode === 'extended', fast: d.mode === 'fast', selfie: d.mode === 'selfie' ? true : undefined })
                      : patch('blur', { sensitivity: d.sensitivity })} />
                  </>
                )}
              </>
            ))}
            {cat('subs', subs && (
              <>
                <SwitchRow cls="tpl-create" title={t('ליצור כתוביות אוטומטית')} text={t('זיהוי הדיבור במכשיר, לכל סרטון')} on={!!subs.create} onChange={(on) => patch('subs', { create: on })} />
                {subs.create && <SwitchRow cls="tpl-translate" title={t('הוסף תרגום')} text={canTranslate() ? t('עברית, אנגלית, ערבית ורוסית, במכשיר') : t('הדפדפן הזה לא מתרגם על המכשיר (כרום ואדג׳ במחשב כן).')} on={!!subs.translate} onChange={(on) => patch('subs', { translate: on, translateTo: on ? savedTarget() ?? NO_TARGET : undefined, burn: !on && (subs.burn === 'TRANSLATED' || subs.burn === 'BOTH') ? 'ORIGINAL' : subs.burn })} />}
                {subs.create && subs.translate && (
                  <>
                    <h4 class="caption">{t('תרגום ל…')}</h4>
                    <div ref={fitSeg} class="seg tpl-translate-to" role="radiogroup" aria-label={t('תרגום ל…')} style={{ gridTemplateColumns: `repeat(${LANG_NAMES.filter(([code]) => code !== speech).length}, 1fr)` }}>
                      {LANG_NAMES.filter(([code]) => code !== speech).map(([code, label]) => (
                        <button class={translateTo === code ? 'on' : ''} role="radio" aria-checked={translateTo === code} onClick={() => { saveTarget(code); patch('subs', { translateTo: code }) }}>{t(label)}</button>
                      ))}
                    </div>
                  </>
                )}
                <h4 class="caption">{t('שפת הדיבור')}</h4>
                <div class="chips">
                  {chip(subs.language === undefined, t('השפה שבחרתי'), () => setDraft((d) => ({ ...d, subs: { ...d.subs, language: undefined } })))}
                  {LANGUAGES.map(([code, label]) => chip(subs.language === languageCode(code), t(label), () => patch('subs', { language: languageCode(code) })))}
                </div>
                <div class="tpl-subs-live"><TemplatePreview class="tpl-subs-preview" s={s} frame={lastFrame.canvas} subs height={150} animate /></div>
                <SubStyleCard style={subs.style ?? DEFAULT_SUB_STYLE} onStyle={(st) => patch('subs', { style: st })} />
                <SplitLength split={{ words: subs.splitWords ?? 0, chars: subs.splitWords ? 0 : subs.splitChars ?? 0 }} onPick={(r) => patch('subs', { splitWords: r.words, splitChars: r.chars })}
                  byChars={splitByChars ?? (!subs.splitWords && !!subs.splitChars)} onByChars={setSplitByChars} />
                <SwitchRow cls="tpl-no-gaps" title={t('בלי רווחים בין כתוביות')} text={t('חוץ משקט של שנייה')} on={!!subs.noGaps} onChange={(on) => patch('subs', { noGaps: on })} />
                <h4 class="caption">{t('כתוביות בסרטון המיוצא')}</h4>
                {subs.create && subs.translate ? (
                  // With a translation, as the app's: what the video shows of it.
                  <div ref={fitSeg} class="seg tpl-burn" role="radiogroup" style="grid-template-columns:repeat(4,1fr)">
                    {([['ORIGINAL', 'כמו שנאמר'], ['TRANSLATED', 'תרגום'], ['BOTH', 'שתיהן'], ['NONE', 'בלי']] as [SubLang, string][]).map(([v, label]) => {
                      const on = (subs.burn ?? 'ORIGINAL') === v
                      return <button class={on ? 'on' : ''} role="radio" aria-checked={on} data-burn={v} onClick={() => patch('subs', { burn: v })}>{t(label)}</button>
                    })}
                  </div>
                ) : (
                  <div ref={fitSeg} class="seg seg2 tpl-burn" role="radiogroup">
                    <button class={subs.burn !== 'NONE' ? 'on' : ''} role="radio" aria-checked={subs.burn !== 'NONE'} onClick={() => patch('subs', { burn: 'ORIGINAL' })}>{t('עם כתוביות')}</button>
                    <button class={subs.burn === 'NONE' ? 'on' : ''} role="radio" aria-checked={subs.burn === 'NONE'} onClick={() => patch('subs', { burn: 'NONE' })}>{t('בלי')}</button>
                  </div>
                )}
                <SwitchRow title={t('שמור גם קובץ כתוביות SRT')} text={t('לפלטפורמות שמציגות כתוביות בעצמן.')} on={!!subs.saveSrt} onChange={(on) => patch('subs', { saveSrt: on })} />
              </>
            ))}
            {cat('voice', voice && (
              <>
                <h4 class="caption">{t('שינוי קול')}</h4>
                <div class="chips tpl-voice">
                  {VOICES.map((v) => chip(voice.voice === v.id, t(v.label), () => setDraft((d) => ({ ...d, voice: { ...d.voice!, voice: v.id as VoiceFx } }))))}
                </div>
                <CleanupCard
                  clean={{ denoise: voice.denoise, enhance: voice.enhance, loud: voice.loud }}
                  onClean={(c) => setDraft((d) => ({ ...d, voice: { ...d.voice!, denoise: c.denoise, enhance: c.enhance } }))}
                  loud={{ on: voice.loud, gainDb: null }}
                  loudBusy={false}
                  onLoud={(on) => setDraft((d) => ({ ...d, voice: { ...d.voice!, loud: on } }))}
                />
              </>
            ))}
            {cat('cuts', cuts && (
              <>
                <SwitchRow cls="tpl-silences" title={t('חיתוך שתיקות')} text={t('חותך הפסקות ארוכות בדיבור')} on={cuts.silences} onChange={(on) => patch('cuts', { silences: on })} />
                {cuts.silences && (
                  <div class="chips">
                    {withValue(PAUSES, cuts.minPauseMs, true).map((ms) => chip(cuts.minPauseMs === ms, t('הפסקה מעל %s שנ׳', `⁦${ms / 1000}⁩`), () => patch('cuts', { minPauseMs: ms })))}
                  </div>
                )}
                <SwitchRow cls="tpl-fillers" title={t('חיתוך מילות מילוי')} text={t('דורש כתוביות עם זמני מילים')} on={cuts.fillers} onChange={(on) => patch('cuts', { fillers: on })} />
              </>
            ))}
            {cat('background', draft.background && (
              <BackgroundCard bg={draft.background} onChange={(b) => setDraft((d) => ({ ...d, background: b }))} masksReady={false} busy={null} onFindPeople={() => {}} onCancel={() => {}} template />
            ))}
            {cat('stabilize', draft.stabilize !== undefined && (
              <StabilizeCard level={draft.stabilize} onLevel={(l) => setDraft((d) => ({ ...d, stabilize: l }))} busy={null} zoom={null} onCancel={() => {}} />
            ))}
            {cat('export', exp && (
              <>
                <FrameCard aspect={exp.aspect ?? 'original'} onChange={(a) => patch('export', { aspect: a })} hasFaces />
                <h4 class="caption">{t('רזולוציה')}</h4>
                <div class="chips tpl-size">
                  {withValue(SIZES, exp.shortSide).map((v) => chip((exp.shortSide ?? 0) === v, v ? `${v}p` : t('מקור'), () => patch('export', { shortSide: v })))}
                </div>
                <h4 class="caption">{t('קצב פריימים')}</h4>
                <div class="chips tpl-fps">
                  {withValue(RATES, exp.fps).map((v) => chip((exp.fps ?? 0) === v, v ? `⁦${v} fps⁩` : t('מקור'), () => patch('export', { fps: v })))}
                </div>
                <h4 class="caption">{t('איכות וגודל קובץ')}</h4>
                <div ref={fitSeg} class="seg" role="radiogroup">
                  {QUALITIES.map(([q, label]) => (
                    <button class={(exp.quality ?? 'original') === q ? 'on' : ''} role="radio" aria-checked={(exp.quality ?? 'original') === q} onClick={() => patch('export', { quality: q })}>{t(label)}</button>
                  ))}
                </div>
                <QualityNote quality={exp.quality ?? 'original'} kind={(exp.quality ?? 'original') === 'original' && ((exp.shortSide ?? 0) > 0 || (exp.fps ?? 0) > 0 || (exp.aspect ?? 'original') !== 'original') ? 'scaled' : 'plain'} />
                <h4 class="caption">{t('קידוד')}</h4>
                <div ref={fitSeg} class="seg" role="radiogroup">
                  {([['same', t('כמו המקור')], ['avc', 'H.264'], ['hevc', 'HEVC']] as [ExportCodec, string][]).map(([c, label]) => (
                    <button class={(exp.codec ?? 'same') === c ? 'on' : ''} role="radio" aria-checked={(exp.codec ?? 'same') === c} onClick={() => patch('export', { codec: c })}>{label}</button>
                  ))}
                </div>
                <SwitchRow cls="tpl-wm" title={t('סימן מים')} text={t('כבוי: סימן המים נשאר כמו שהוא')} on={exp.watermark !== undefined} onChange={(on) => setDraft((d) => ({ ...d, export: { ...d.export!, watermark: on ? { ...NO_WATERMARK } : undefined } }))} />
                {exp.watermark && <WatermarkTab mark={exp.watermark} onChange={(w) => patch('export', { watermark: w })} template />}
              </>
            ))}
          </div>
        </div>
        {storeFailed.value && <p class="small tpl-store-error" role="alert" style="margin:0;color:#e5484d">{t('לא ניתן לשמור בדפדפן (אין מקום פנוי?). השינוי יישמר עד שהדף ייסגר.')}</p>}
        {saveWhy}
        <div class="tpl-foot">
          {edited && <button class="btn tonal tpl-restore" onClick={() => setAskRestore(true)}>{t('שחזר מקור')}</button>}
          <span class="grow" />
          <button class="btn ghost" onClick={() => leave.current()}>{t('ביטול')}</button>
          <button class="btn primary tpl-save" disabled={busy || untargeted || (!template.builtIn && !name.trim())} onClick={save}>{t('שמור')}</button>
        </div>
        {askRestore && <RestoreAsk name={templateLabel(template)} onNo={() => setAskRestore(false)} onYes={async () => { await restoreTemplate(template.id); onSaved?.(template.id); onClose() }} />}
        {askLeave && (
          <div class="confirm tpl-leave" role="alertdialog" aria-label={t('לשמור את השינויים?')}>
            <strong class="small">{t('לשמור את השינויים?')}</strong>
            <span class="small">{t('עשית שינויים בתבנית שלא נשמרו.')}</span>
            {saveWhy}
            <div class="row" style="flex-wrap:wrap">
              <button class="btn small-btn primary tpl-leave-save" disabled={busy || untargeted || (!template.builtIn && !name.trim())} onClick={save}>{t('שמור')}</button>
              <button class="btn ghost small-btn tpl-leave-keep" onClick={() => setAskLeave(false)}>{t('המשך לערוך')}</button>
              <button class="btn small-btn danger-btn tpl-leave-discard" onClick={onClose}>{t('בטל שינויים')}</button>
            </div>
          </div>
        )}
      </div>
    </div>
  )
}

/** The templates, as a list in the settings: edit, duplicate, rename and delete (a built-in look: edit, duplicate, restore). */
export function TemplatesManager({ headingId }: { headingId?: string } = {}) {
  const [editing, setEditing] = useState<Template | null>(null)
  const [renaming, setRenaming] = useState<{ id: string; name: string } | null>(null)
  const [deleting, setDeleting] = useState<string | null>(null)
  const [restoring, setRestoring] = useState<string | null>(null)
  const users = userTemplates.value
  const looks = lookTemplates.value
  const base = useMemo(() => currentSettings({ sensitive: false, hebrewUi: lang.value === 'he', watermark: NO_WATERMARK, options: { ...DEFAULT_EXPORT } }), [])
  const row = (tp: Template) => {
    const s = applyTemplate(tp, base)
    const edited = tp.builtIn && isEdited(tp.id)
    return (
      <div class="tpl-item" data-tpl={tp.id}>
        <div class="row">
          <TemplatePreview s={s} frame={lastFrame.canvas} subs={!!tp.subs} height={64} />
          <div class="grow tpl-item-info">
            {renaming?.id === tp.id ? (
              <div class="row">
                <input class="text-in tpl-rename-in" style="margin:0;padding:8px 10px" dir="auto" value={renaming.name} aria-label={t('שם התבנית')} onInput={(e) => setRenaming({ id: tp.id, name: (e.currentTarget as HTMLInputElement).value })} onKeyDown={(e) => { if (e.key === 'Escape') { e.stopPropagation(); setRenaming(null) } }} />
                <button class="btn tonal small-btn" disabled={!renaming.name.trim()} onClick={async () => { const x = userTemplates.value.find((u) => u.id === tp.id); if (x) await saveTemplate({ ...x, name: renaming.name.trim().slice(0, 60) }); setRenaming(null) }}>{t('שמור')}</button>
              </div>
            ) : (
              <strong class="tpl-item-name"><bdi>{templateLabel(tp)}</bdi></strong>
            )}
            <div class="small muted">{tp.builtIn ? (edited ? t('מובנית · נערכה') : t('מובנית')) : categoriesOf(tp).map((c) => t(TITLES[c])).join(' · ')}</div>
          </div>
          <div class="tpl-acts">
            <button class="icon-btn tpl-edit" aria-label={`${t('עריכה')}: ${templateLabel(tp)}`} title={t('עריכה')} onClick={() => setEditing(tp)}><EditIcon size={20} /></button>
            <button class="btn ghost small-btn tpl-dup" onClick={async () => { await duplicateTemplate(tp.id, `${templateLabel(tp)} ${t('(עותק)')}`) }}>{t('שכפל')}</button>
            {!tp.builtIn && <button class="btn ghost small-btn tpl-rename" onClick={() => setRenaming({ id: tp.id, name: tp.name })}>{t('שנה שם')}</button>}
            {edited && <button class="btn ghost small-btn tpl-restore-row" onClick={() => setRestoring(restoring === tp.id ? null : tp.id)}>{t('שחזר מקור')}</button>}
            {!tp.builtIn && <button class="icon-btn danger tpl-del" aria-label={`${t('מחק')}: ${tp.name}`} title={t('מחק')} onClick={() => setDeleting(deleting === tp.id ? null : tp.id)}><DeleteIcon size={20} /></button>}
          </div>
        </div>
        {restoring === tp.id && <RestoreAsk name={templateLabel(tp)} onNo={() => setRestoring(null)} onYes={async () => { await restoreTemplate(tp.id); setRestoring(null) }} />}
        {deleting === tp.id && (
          <div class="confirm">
            <span class="small">{t('התבנית "%s" תימחק. סרטונים שכבר עובדו לא ישתנו.', tp.name)}</span>
            <div class="row">
              <button class="btn small-btn danger-btn tpl-del-yes" onClick={async () => { await deleteTemplate(tp.id); setDeleting(null) }}>{t('מחק')}</button>
              <button class="btn ghost small-btn" onClick={() => setDeleting(null)}>{t('ביטול')}</button>
            </div>
          </div>
        )}
      </div>
    )
  }
  return (
    <>
      <div class="row set-sec-head">
        <h3 class="set-h grow" id={headingId}>{t('תבניות')}</h3>
        <button class="btn tonal small-btn tpl-new" onClick={() => setEditing({ ...copyOf(blankTemplateWithout(), newTemplateId(), t('תבנית חדשה')) })}>{t('תבנית חדשה')}</button>
      </div>
      <p class="small muted" style="margin:0">{t('עיצוב ועיבוד לסרטונים: כתוביות, טשטוש, קול, חיתוכים וייצוא. אפשר לבחור תבנית במסך הסרטון ובעיבוד כמה סרטונים.')}</p>
      {storeFailed.value && <p class="small tpl-store-error" role="alert" style="margin:0;color:#e5484d">{t('לא ניתן לשמור בדפדפן (אין מקום פנוי?). השינוי יישמר עד שהדף ייסגר.')}</p>}
      <h4 class="caption">{t('התבניות שלי')}</h4>
      {users.length === 0 ? <p class="small muted" style="margin:0">{t('עדיין אין תבניות. בעורך: ייצוא, ואז "שמור כתבנית".')}</p> : <div class="tpl-list">{users.map(row)}</div>}
      <h4 class="caption">{t('מובנות')}</h4>
      <div class="tpl-list">{looks.map(row)}</div>
      {editing && <TemplateEditor key={editing.id} template={editing} onClose={() => setEditing(null)} />}
    </>
  )
}

/** A new template: the blur look and the subtitle design, as a start (the others can be switched on). */
function blankTemplateWithout(): Template {
  const d = defaults()
  return only(d, new Set<TemplateCategory>(['blur', 'subs']))
}

export { CATEGORIES }
