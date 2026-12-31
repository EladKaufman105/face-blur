// The speech model's parts of the screen: the choice (faster / better quality, with the size
// before anything downloads), the progress of a job, and the question before a template downloads.
import { PanelPair } from './PanelButtons'
import { useEffect, useState } from 'preact/hooks'
import { t } from '../i18n'
import { useTask } from '../lib/tasks'
import { TaskPointer } from './StatusStrip'
import { failText } from './Models'
import { modelSize } from '../lib/modelstore'
import { iosDevice } from '../lib/lowmem'
import { giveUpHebrew, hebrewBytes, showOffer, snoozedUntil, snoozeOffer, readyKnown, useHebrewModel, wantHebrew } from '../lib/hebrewoffer'
import { jobs, readyPacks, refreshReady, question } from '../lib/modeldl'
import { answerSpeechAsk, packPlan, setHebrewModel, device, gpuFailed, hebrew, spokenLanguage, mbOf, mbLabel, planCached, planFor, modelsVersion, probeDevice, qualityChoice, setQuality, speechAsk, defaultQuality, type Quality, type SpeechPlan, type SpeechStatus } from '../lib/speech'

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
  // (Not on an iPhone or iPad: it never runs it, see lib/lowmem.ts.)
  const low = iosDevice()
  const hebrewChoice = d.weak && hebrew(spokenLanguage(language)) && !low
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
  const note = (q: Quality): string | null => (q === 'fast' ? 'קטן ומהיר, מתאים לרוב הסרטונים' : q === 'better' ? 'מדויק יותר, גדול ואיטי יותר' : 'הכי מדויק בעברית, צריך הרבה זיכרון')
  // One option a row (radio style): name and size on one line, a short line under it, and a warning in its own full-width line under the chosen option.
  return (
    <div class={'speech-quality qlist ' + (cls ?? '')} role="radiogroup" aria-label={t('איכות הזיהוי')}>
      {options.map(([q, label], k) => (
        <>
          <button role="radio" aria-checked={plan.quality === q} data-q={q} class={'chip qopt' + (plan.quality === q ? ' on' : '')} onClick={() => { setQuality(q); if (hebrew(spokenLanguage(language))) setHebrewModel(q === 'hebrew') }}>
            <span class="qr" aria-hidden="true" />
            <span class="qname">{t(label)}</span>
            <span class="qsize" dir="ltr">{have[k] ? t('במכשיר') : `${mbOf(sizes[k])} MB`}</span>
            <span class="qdesc">{t(note(q)!)}</span>
          </button>
          {plan.quality === q && hebrewChoice && q === 'hebrew' && <p class="small speech-memory qwarn">{t('מודל העברית (ivrit.ai) גדול וצריך הרבה זיכרון. אם הדף נסגר או נתקע, בחר "מהיר".')}</p>}
          {plan.quality === q && slow && <p class="small speech-slow qwarn">{t('במכשיר הזה מודל העברית איטי: כמה דקות לכל חצי דקה של דיבור. "מהיר" מסיים הרבה יותר מהר.')}</p>}
        </>
      ))}
      {slow && !options.some(([q]) => q === plan.quality) && <p class="small speech-slow qwarn">{t('במכשיר הזה מודל העברית איטי: כמה דקות לכל חצי דקה של דיבור. "מהיר" מסיים הרבה יותר מהר.')}</p>}
      {low && hebrew(spokenLanguage(language)) && <p class="small speech-lowmem qwarn" >{t('באייפון ובאייפד מודל העברית (ivrit.ai) גדול מדי לזיכרון של הדפדפן, והדף היה נסגר. הכתוביות רצות במודל הקטן, ובעברית יהיו בו יותר טעויות.')}</p>}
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

/** Seconds since [key] last changed (a counter proves a phase without a percent is alive); none counted while [key] is null. */
function useElapsed(key: string | null): number {
  const [n, setN] = useState(0)
  useEffect(() => {
    setN(0)
    if (key === null) return
    const t0 = Date.now()
    const id = setInterval(() => setN(Math.floor((Date.now() - t0) / 1000)), 1000)
    return () => clearInterval(id)
  }, [key])
  return n
}

/** What a job adds to its phase, short enough for the strip's line: the megabytes of a download, the part of the video being read, or (when there is no percent) the seconds so far. */
function speechHint(s: SpeechStatus, secs: number): string | undefined {
  if (s.stage === 'download' && s.total) return `\u2066${(s.loaded / 1e6).toFixed(0)} / ${(s.total / 1e6).toFixed(0)} MB\u2069`
  if ((s.stage === 'load' || s.stage === 'download') && s.audio !== undefined && s.audio < 1) return `${t('קול')} ${Math.floor(s.audio * 100)}%`
  if (s.stage === 'recognize' && s.win && s.win.n > 1) return t('קטע %d/%d', s.win.i, s.win.n)
  if (speechLine(s).progress === null && secs > 2) return `\u2066${secs}s\u2069`
  return undefined
}

/**
 * A speech job as a task of the strip under the video (lib/tasks.ts): its phase, its percent (none while the model loads: the icon goes on moving), a short
 * hint and Cancel. The subtitles' sheet only points there (<TaskPointer />).
 */
export function useSpeechTask(status: SpeechStatus | null, onCancel: () => void) {
  const secs = useElapsed(status ? status.stage : null)
  const line = status ? speechLine(status) : null
  useTask('speech', status && line ? { kind: 'speech', label: line.text, hint: speechHint(status, secs), progress: line.progress, onCancel } : null)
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
          <p style="margin:0">{t('כדי ליצור כתוביות צריך מודל זיהוי דיבור. הוא יורד פעם אחת (כ-%s) ונשמר בדפדפן. מומלץ להיות ב-Wi-Fi.', mbLabel(plan))}</p>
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
  if (!readyKnown.value || iosDevice()) return null
  if (!showOffer({ ...base, downloaded: readyPacks.value.includes('ivrit') })) return null
  const d = device.value
  const hp = packPlan('ivrit', d)
  const slow = d.probed && (d.weak || (hp.device === 'wasm' && hp.threads <= 1))
  const size = `\u2066${modelSize(hebrewBytes())}\u2069`
  const running = j && j.kind !== 'failed'
  return (
    <div class="hebrew-offer" role="group" aria-label={t('מודל העברית')}>
      {!running && j?.kind !== 'failed' && (
        <>
          <div class="hebrew-offer-row">
            <strong class="grow hebrew-offer-title">{t('מודל עברית מדויק')}</strong>
            <PanelPair cls="hebrew-offer-btns">
            <button class="btn tonal hebrew-offer-use" aria-label={t('השתמש במודל העברית') + ' · ' + modelSize(hebrewBytes())} onClick={useHebrewModel}><span>{t('השתמש')} · <bdi class="hebrew-offer-sum" dir="ltr">{modelSize(hebrewBytes())}</bdi></span></button>
            <button class="btn tonal hebrew-offer-later" onClick={() => snoozeOffer()}>{t('לא עכשיו')}</button>
            </PanelPair>
          </div>
          <details class="hebrew-offer-more">
            <summary class="small muted">{t('פרטים')}</summary>
            <p class="small" style="margin:6px 0 0"><strong>{t('מודל העברית מדויק הרבה יותר בעברית')}</strong> {t('לכתוביות בעברית מומלץ מודל העברית של ivrit.ai. הוא מדויק הרבה יותר מהמודל הקטן שרץ עכשיו.')}</p>
            <p class="small muted hebrew-offer-size" style="margin:4px 0 0">{t('הורדה חד-פעמית של %s. מומלץ להוריד ב-Wi-Fi. המודל נשמר במכשיר ורץ בלי חיבור לאינטרנט.', size)}</p>
            {d.weak && <p class="small hebrew-offer-memory" style="margin:4px 0 0">{t('מודל העברית (ivrit.ai) גדול וצריך הרבה זיכרון. אם הדף נסגר או נתקע, בחר "מהיר".')}</p>}
            {slow && <p class="small hebrew-offer-slow" style="margin:4px 0 0">{t('במכשיר הזה מודל העברית איטי: כמה דקות לכל חצי דקה של דיבור. "מהיר" מסיים הרבה יותר מהר.')}</p>}
          </details>
          {question.value?.keys.includes('ivrit') && <p class="small muted" style="margin:0">{t('בחר אם להוריד ברשת סלולרית.')}</p>}
        </>
      )}
      {running && (
        <>
          {j.kind === 'waiting' ? (
            <div class="row">
              <span class="grow hebrew-offer-state">{j.wifi ? t('ממתין ל-Wi-Fi') : t('ממתין לרשת')}</span>
              <button class="btn tonal small-btn hebrew-offer-cancel" onClick={giveUpHebrew}>{t('ביטול')}</button>
            </div>
          ) : <TaskPointer cls="hebrew-offer-state" />}
          {mine && <p class="small muted" style="margin:0">{t('אפשר ליצור כתוביות כבר עכשיו עם המודל הנוכחי. כשההורדה תסתיים, מודל העברית ישמש בעברית.')}</p>}
        </>
      )}
      {j?.kind === 'failed' && (
        <>
          <p class="small hebrew-offer-fail" role="alert" style="margin:0;color:var(--danger-text)">{failText(j.reason)} {t('ממשיכים עם המודל הנוכחי.')}</p>
          <PanelPair>
            <button class="btn tonal hebrew-offer-retry" onClick={useHebrewModel}>{t('נסה שוב')}</button>
            <button class="btn tonal hebrew-offer-later" onClick={() => { giveUpHebrew(); snoozeOffer() }}>{t('לא עכשיו')}</button>
          </PanelPair>
        </>
      )}
    </div>
  )
}
