// The speech model's parts of the screen: the choice (faster / better quality, with the size
// before anything downloads), the progress of a job, and the question before a template downloads.
import { useEffect, useState } from 'preact/hooks'
import { t } from '../i18n'
import { failText } from './Models'
import { modelSize } from '../lib/modelstore'
import { giveUpHebrew, hebrewBytes, showOffer, snoozedUntil, snoozeOffer, readyKnown, useHebrewModel, wantHebrew } from '../lib/hebrewoffer'
import { jobs, readyPacks, refreshReady, question } from '../lib/modeldl'
import { answerSpeechAsk, packPlan, setHebrewModel, device, gpuFailed, hebrew, spokenLanguage, mbOf, planCached, planFor, modelsVersion, probeDevice, qualityChoice, setQuality, speechAsk, defaultQuality, type Quality, type SpeechPlan, type SpeechStatus } from '../lib/speech'

/** The plan now (the device's graphics processor is asked once, then the plan may change), and whether its files are already here. */
export function useSpeechPlan(language: string | null = null): { plan: SpeechPlan; cached: boolean | null } {
  const d = device.value
  const q = qualityChoice.value
  const l = spokenLanguage(language)
  const plan = planFor(q ?? defaultQuality(d, l), d, gpuFailed.value, l)
  const [cached, setCached] = useState<boolean | null>(null)
  useEffect(() => { probeDevice() }, [])
  useEffect(() => {
    let live = true
    setCached(null)
    planCached(plan).then((c) => { if (live) setCached(c) })
    return () => { live = false }
  }, [plan.repo, plan.dtype, modelsVersion.value])
  return { plan, cached }
}

/** "Faster" and "Better quality", each with its download size; the choice is kept. */
export function QualityChoice({ cls, language = null }: { cls?: string; language?: string | null }) {
  const d = device.value
  const { plan } = useSpeechPlan(language)
  const options: [Quality, string][] = [['fast', 'מהיר'], ['better', 'איכות טובה יותר']]
  // On a phone or another weak device the Hebrew model (ivrit.ai) is its own choice, named, with a warning:
  // it needs a lot of memory, so "better quality" there stays the small multilingual model.
  const hebrewChoice = d.weak && hebrew(spokenLanguage(language))
  if (hebrewChoice) options.push(['hebrew', 'מודל עברית'])
  const sizes = options.map(([q]) => planFor(q, d, gpuFailed.value, spokenLanguage(language), false))
  const [have, setHave] = useState<boolean[]>([false, false, false])
  // The Hebrew model (large-v3-turbo) on a phone or another weak device, or on the CPU with one thread (a page
  // without threads, no big graphics processor): minutes for each 30 s of speech.
  const slow = d.probed && plan.model === 'ivrit' && (d.weak || (plan.device === 'wasm' && plan.threads <= 1))
  useEffect(() => {
    let live = true
    Promise.all(sizes.map(planCached)).then((h) => { if (live) setHave(h) })
    return () => { live = false }
  }, [sizes.map((s) => s.repo + s.dtype).join(), modelsVersion.value])
  return (
    <div class={'chips eq speech-quality ' + (cls ?? '')} role="radiogroup" aria-label={t('איכות הזיהוי')}>
      {options.map(([q, label], k) => (
        <button role="radio" aria-checked={plan.quality === q} data-q={q} class={'chip' + (plan.quality === q ? ' on' : '')} onClick={() => { setQuality(q); if (hebrew(spokenLanguage(language))) setHebrewModel(q === 'hebrew') }}>
          {t(label)} · <span dir="ltr">{have[k] ? t('במכשיר') : `${mbOf(sizes[k])} MB`}</span>
        </button>
      ))}
      {hebrewChoice && plan.quality === 'hebrew' && <p class="small speech-memory" style="flex-basis:100%;margin:6px 0 0;color:var(--primary)">{t('מודל העברית (ivrit.ai) גדול וצריך הרבה זיכרון. אם הדף נסגר או נתקע, בחרו "מהיר".')}</p>}
      {slow && <p class="small speech-slow" style="flex-basis:100%;margin:6px 0 0;color:var(--primary)">{t('במכשיר הזה מודל העברית איטי: כמה דקות לכל חצי דקה של דיבור. "מהיר" מסיים הרבה יותר מהר.')}</p>}
    </div>
  )
}

/** What a job says, and how far (null: no percent exists for it). */
export function speechLine(s: SpeechStatus): { text: string; progress: number | null } {
  switch (s.stage) {
    case 'audio': return { text: t('מכין את הקול…'), progress: s.progress > 0 ? s.progress : null }
    case 'download': return { text: t('מוריד את המודל…'), progress: s.progress }
    case 'load': return { text: t('טוען את המודל למכשיר…'), progress: null }
    case 'fallback': return { text: s.same ? t('המעבד הגרפי לא הגיב. ממשיך על המעבד עם אותו מודל…') : t('המעבד הגרפי לא הגיב. ממשיך על המעבד עם מודל קטן יותר…'), progress: null }
    case 'recognize': return { text: t('מזהה דיבור…'), progress: s.progress }
  }
}

/** Seconds since [key] last changed (a counter proves a phase without a percent is alive). */
function useElapsed(key: string): number {
  const [n, setN] = useState(0)
  useEffect(() => {
    const t0 = Date.now()
    setN(0)
    const id = setInterval(() => setN(Math.floor((Date.now() - t0) / 1000)), 1000)
    return () => clearInterval(id)
  }, [key])
  return n
}

/** A job's progress: its phase, a percent or (when there is none) a moving bar and the seconds so far, and Cancel. */
export function SpeechProgress({ status, onCancel }: { status: SpeechStatus; onCancel?: () => void }) {
  const line = speechLine(status)
  const secs = useElapsed(status.stage)
  const pct = line.progress === null ? null : Math.floor(line.progress * 100)
  return (
    <div class="speech-progress" style="display:grid;gap:10px">
      <div class="row">
        <strong class="grow">{line.text}</strong>
        <span class="muted small" dir="ltr">
          {status.stage === 'download' && status.total ? `${(status.loaded / 1e6).toFixed(0)} / ${(status.total / 1e6).toFixed(0)} MB` : pct !== null ? `${pct}%` : secs > 2 ? `${secs}s` : ''}
        </span>
      </div>
      <div class={'progress' + (line.progress === null ? ' indet' : '')}><div style={line.progress === null ? undefined : { width: `${Math.max(2, (line.progress ?? 0) * 100)}%` }} /></div>
      {'audio' in status && status.audio !== undefined && <span class="muted small speech-audio" dir="auto">{t('מכין את הקול…')} {Math.floor(status.audio * 100)}%</span>}
      {status.stage === 'recognize' && status.win && status.win.n > 1 && <span class="muted small speech-win" dir="auto">{t('קטע %d מתוך %d (30 שניות כל אחד)', status.win.i, status.win.n)}</span>}
      {onCancel && <button class="btn tonal speech-cancel" onClick={onCancel}>{t('ביטול')}</button>}
    </div>
  )
}

/** The question before a template's subtitles download a model (shown over any screen). */
export function SpeechAsk() {
  const ask = speechAsk.value
  const { plan } = useSpeechPlan(ask?.language ?? null)
  useEffect(() => {
    if (!ask) return
    const onKey = (e: KeyboardEvent) => { if (e.key === 'Escape') answerSpeechAsk(null) }
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  }, [ask?.id])
  if (!ask) return null
  const d = device.value
  return (
    <div class="sheet-back speech-ask">
      <div class="sheet" role="dialog" aria-modal="true" aria-label={t('מודל זיהוי דיבור')}>
        <h3 class="sheet-title">{t('להוריד את מודל זיהוי הדיבור?')}</h3>
        <div class="sheet-body">
          <p style="margin:0">{t('כדי ליצור כתוביות צריך מודל זיהוי דיבור. הוא יורד פעם אחת (כ-%d MB) ונשמר בדפדפן. מומלץ להיות ב-Wi-Fi.', mbOf(plan))}</p>
          <p class="small muted" style="margin:0">{d.weak ? t('בטלפון "מהיר" קטן יותר, חם פחות ומסיים מהר יותר.') : t('"איכות טובה יותר" מדויק יותר, אבל גדול ואיטי יותר.')}</p>
          <QualityChoice language={ask.language} />
        </div>
        <div class="actions">
          <button class="btn primary speech-go" onClick={() => answerSpeechAsk(plan.quality)}>{t('הורד והמשך')}</button>
          <button class="btn ghost speech-skip" onClick={() => answerSpeechAsk(null)}>{t('בלי כתוביות')}</button>
        </div>
      </div>
    </div>
  )
}

/**
 * The offer of the Hebrew model in Subtitles > Create: shown when the speech is Hebrew and the model that would run is not
 * the Hebrew one (and it is not on the device). One line (the size from what the pack really downloads) with "Use" and
 * "Not now", the details (why, Wi-Fi, on the device, offline, the memory and speed warnings) in an expand. "Use" downloads
 * it (progress, Cancel) and chooses it for Hebrew. A failed download says why and the current model stays: creating
 * subtitles is never blocked. On a phone it sits after "Create subtitles", so the button and the language chips stay on the first screen.
 */
export function HebrewOfferCard() {
  const l = spokenLanguage(null)
  const { plan } = useSpeechPlan()
  // The browser's models are read once at the start (lib/hebrewoffer.ts) and kept by the downloads, so the card renders at once; a model deleted is read again.
  useEffect(() => { void refreshReady() }, [modelsVersion.value])
  const j = jobs.value.ivrit
  const mine = wantHebrew.value
  const base = {
    hebrew: hebrew(l), selected: plan.model === 'ivrit',
    // The card's own download only: one from Settings > Models (or its failure) does not bring back a snoozed card.
    inProgress: !!j && mine, snoozedUntil: snoozedUntil.value, now: Date.now(),
  }
  if (!readyKnown.value) return null
  if (!showOffer({ ...base, downloaded: readyPacks.value.includes('ivrit') })) return null
  const d = device.value
  const hp = packPlan('ivrit', d)
  const slow = d.probed && (d.weak || (hp.device === 'wasm' && hp.threads <= 1))
  const size = `\u2066${modelSize(hebrewBytes())}\u2069`
  const running = j && j.kind !== 'failed'
  const det = j?.kind === 'downloading' && j.total > 0
  return (
    <div class="hebrew-offer" role="group" aria-label={t('מודל העברית')}>
      {!running && j?.kind !== 'failed' && (
        <>
          <div class="hebrew-offer-row">
            <strong class="grow hebrew-offer-title">{t('מודל עברית מדויק')}</strong>
            <span class="hebrew-offer-btns">
            <button class="btn tonal small-btn hebrew-offer-use" aria-label={t('השתמש במודל העברית') + ' · ' + modelSize(hebrewBytes())} onClick={useHebrewModel}>{t('השתמש')} · <bdi class="hebrew-offer-sum" dir="ltr">{modelSize(hebrewBytes())}</bdi></button>
            <button class="btn ghost small-btn hebrew-offer-later" onClick={() => snoozeOffer()}>{t('לא עכשיו')}</button>
            </span>
          </div>
          <details class="hebrew-offer-more">
            <summary class="small muted">{t('פרטים')}</summary>
            <p class="small" style="margin:6px 0 0"><strong>{t('מודל העברית מדויק הרבה יותר בעברית')}</strong> {t('לכתוביות בעברית מומלץ מודל העברית של ivrit.ai. הוא מדויק הרבה יותר מהמודל הקטן שרץ עכשיו.')}</p>
            <p class="small muted hebrew-offer-size" style="margin:4px 0 0">{t('הורדה חד-פעמית של %s. מומלץ להוריד ב-Wi-Fi. המודל נשמר במכשיר ורץ בלי חיבור לאינטרנט.', size)}</p>
            {d.weak && <p class="small hebrew-offer-memory" style="margin:4px 0 0">{t('מודל העברית (ivrit.ai) גדול וצריך הרבה זיכרון. אם הדף נסגר או נתקע, בחרו "מהיר".')}</p>}
            {slow && <p class="small hebrew-offer-slow" style="margin:4px 0 0">{t('במכשיר הזה מודל העברית איטי: כמה דקות לכל חצי דקה של דיבור. "מהיר" מסיים הרבה יותר מהר.')}</p>}
          </details>
          {question.value?.keys.includes('ivrit') && <p class="small muted" style="margin:0">{t('בחרו אם להוריד ברשת סלולרית.')}</p>}
        </>
      )}
      {running && (
        <>
          <div class="row">
            <span class="grow hebrew-offer-state">{j.kind === 'waiting' ? (j.wifi ? t('ממתין ל-Wi-Fi') : t('ממתין לרשת')) : j.kind === 'checking' ? t('בודק את המודל…') : t('מוריד את מודל העברית…')}</span>
            {j.kind === 'downloading' && j.total > 0 && <span class="muted small hebrew-offer-bytes" dir="ltr">{modelSize(j.loaded)} / {modelSize(j.total)}</span>}
          </div>
          <div class={'progress' + (det ? '' : ' indet')} role="progressbar" aria-valuemin={0} aria-valuemax={100} aria-valuenow={det ? Math.floor((j.loaded / j.total) * 100) : undefined}>
            <div style={det ? { width: `${Math.max(2, Math.min(100, (j.loaded / j.total) * 100))}%` } : undefined} />
          </div>
          {mine && <p class="small muted" style="margin:0">{t('אפשר ליצור כתוביות כבר עכשיו עם המודל הנוכחי. כשההורדה תסתיים, מודל העברית ישמש בעברית.')}</p>}
          <div class="actions"><button class="btn tonal small-btn hebrew-offer-cancel" onClick={giveUpHebrew}>{t('ביטול')}</button></div>
        </>
      )}
      {j?.kind === 'failed' && (
        <>
          <p class="small hebrew-offer-fail" role="alert" style="margin:0;color:var(--danger-text)">{failText(j.reason)} {t('ממשיכים עם המודל הנוכחי.')}</p>
          <div class="actions">
            <button class="btn tonal small-btn hebrew-offer-retry" onClick={useHebrewModel}>{t('נסה שוב')}</button>
            <button class="btn ghost small-btn hebrew-offer-later" onClick={() => { giveUpHebrew(); snoozeOffer() }}>{t('לא עכשיו')}</button>
          </div>
        </>
      )}
    </div>
  )
}
