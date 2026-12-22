// Settings > Models, as the app's (ModelsUi.kt): every model pack the web can use (Hebrew subtitles, the multilingual Whisper sizes),
// each with its state (not downloaded with its size / queued / downloading N% with Cancel / checking / waiting for Wi-Fi or a
// network / failed with Try again / on device / in use), Download, Delete after a question and its licence; "Download all for
// offline"; the storage totals; the rule for mobile data; "Ready offline" once the app and the packs for subtitles are kept;
// Delete all. A model a job is using is not deleted. The downloads are lib/modeldl.ts's (the pipeline a subtitles job opens).
import { useEffect, useLayoutEffect, useState } from 'preact/hooks'
import { addEnglish, t } from '../i18n'
import { IDENTITY_BYTES, identityWanted, setIdentityChoice } from '../lib/identity'
import { deleteAllStoredModels, deleteStoredModel, listStoredModels, modelSize, siteStorage, type StoredModel } from '../lib/modelstore'
import { busyRepos, device, MODELS, modelName, modelsVersion, offlineModels, packPlan, PACK_MODELS, type ModelKey } from '../lib/speech'
import {
  acceptConsent, answer, cancel, cancelShell, canTellMetered, consentAsk, declineConsent, dismissQuestion, dismissToast, downloadNow, groupsNow, jobs, keepStorage, net, online, packLabel, PACK_TERMS, retryShell, shellOffer, shellOfferLater, shellOfferNow, shellOfferWifi,
  persisted, question, readPersisted, readyPacks, refreshReady, request, RULE_CHOICES_MB, rule, setKeepApp, shellDownloadNow, shellNeedBytes, shellWaiting, toast, updateRule, type Fail, type Job, type Rule,
} from '../lib/modeldl'
import { sizeKnown } from '../lib/netrule'
import { clearSnooze } from '../lib/hebrewoffer'
import { extraGroups, ivritChoice, keepApp, offlineSupported, refreshShell, rememberGroups, rememberIvrit, shell, watchShell } from '../lib/offline'
import { loadEntries, type LicenceEntry } from '../lib/licences'
import { BackIcon, CheckIcon, DeleteIcon, InfoIcon } from './icons'
import { Detail } from './LicenceDetail'

addEnglish({
  'מודלים': 'Models',
  'מודלי הדיבור: הורדה, גם לשימוש בלי חיבור, ומחיקה כדי לפנות מקום.': 'The speech models: download them, also for working offline, and delete them to free space.',
  'המודלים בדפדפן: %s': 'Models in this browser: %s',
  'האתר שומר בסך הכל %s מתוך %s': 'This site stores %s of %s in all',
  'כתוביות בעברית': 'Hebrew subtitles',
  'כתוביות בכל שפה': 'Subtitles in any language',
  'בשימוש עכשיו': 'In use now',
  'למחוק את "%s"?': 'Delete "%s"?',
  'יתפנו %s. כדי להשתמש בכלי שוב צריך להוריד את המודל מחדש.': 'Frees %s. To use the feature again you download the model again.',
  'נמחק: %s': 'Deleted: %s',
  'המודל בשימוש עכשיו. אפשר למחוק אותו כשהעבודה תסתיים.': 'The model is in use right now. You can delete it when the work is done.',
  'מחק הכל': 'Delete all',
  'למחוק את כל המודלים?': 'Delete all the models?',
  'יתפנו %s. מודל שנמחק יורד שוב בפעם הבאה שצריך אותו.': 'Frees %s. A deleted model downloads again the next time it is needed.',
  'יתפנו %s (המודל שבשימוש יישאר). מודל שנמחק יורד שוב בפעם הבאה שצריך אותו.': 'Frees %s (the model in use is kept). A deleted model downloads again the next time it is needed.',
  'נמחקו כל המודלים': 'All the models were deleted',
  'נמחקו המודלים שלא בשימוש. את האחרים אפשר למחוק כשהעבודה תסתיים.': 'The models that are not in use were deleted. You can delete the others when the work is done.',
  'אין מודלים בדפדפן': 'No models in this browser',
  'מודל יורד בפעם הראשונה שצריך אותו (למשל לכתוביות), ויופיע כאן.': 'A model downloads the first time it is needed (for subtitles, for example) and then shows here.',
  'מודלי הזיהוי (פנים, סלפי, אנשים, דוברים) באים עם האתר עצמו ואין מה למחוק.': 'The detection models (faces, selfie, people, speakers) come with the site itself, so there is nothing to delete.',
  'המודלים משותפים לגרסה הרגילה ולגרסת הבטא של האתר, ומחיקה כאן מוחקת גם משם.': 'The models are shared by the site’s regular and beta versions, so deleting here deletes for both.',
  'לא הצלחתי לקרוא את המודלים שבדפדפן.': 'Couldn’t read the models in this browser.',
  'מחק את %s': 'Delete %s',
  // The packs and their states, as the app's ModelsUi.kt words them.
  'Whisper של ivrit.ai, כותב גם דיבור באנגלית': 'ivrit.ai\'s Whisper; also writes English speech',
  'Whisper רב-לשוני': 'Multilingual Whisper',
  'מאפשר: תמלול על המכשיר': 'Enables: transcription on the device',
  'מאפשר: תמלול בשפות נוספות': 'Enables: transcription in more languages',
  'לא הורד': 'Not downloaded',
  'בתור': 'Queued',
  'מוריד %d%': 'Downloading %d%',
  'בודק…': 'Checking…',
  'ממתין ל-Wi-Fi': 'Waiting for Wi-Fi',
  'ממתין לרשת': 'Waiting for network',
  'ההורדה נכשלה': 'Download failed',
  'הורדת המודל נכשלה: %s': 'Model download failed: %s',
  'המודל מוכן: %s': 'Model ready: %s',
  'הורד עכשיו': 'Download now',
  '%s מתוך %s': '%s of %s',
  'אין חיבור לאינטרנט': 'No internet connection',
  'אין חיבור. ההורדה תתחיל כשתהיה רשת.': 'No connection. The download starts when you\'re online.',
  'ההורדה תתחיל כשתתחבר ל-Wi-Fi.': 'The download starts when you connect to Wi-Fi.',
  'אין חיבור לאינטרנט. ההורדה תתחיל כשתהיה רשת.': 'No internet connection. The download starts when you\'re online.',
  'בשימוש: %s': 'Used: %s',
  'פנוי באחסון הדפדפן: %s': 'Free in browser storage: %s',
  'רישיון': 'Licence',
  'אין מספיק מקום פנוי במכשיר.': 'Not enough free space on the device.',
  'החיבור נקטע. אפשר לנסות שוב, וההורדה תמשיך מאיפה שעצרה.': 'The connection dropped. Try again: the download goes on from where it stopped.',
  'השרת לא מסר את הקובץ. נסה שוב מאוחר יותר.': 'The server didn\'t send the file. Try again later.',
  'אין מספיק זיכרון בדפדפן כדי לסיים את ההורדה. אפשר לנסות שוב.': 'The browser has not enough memory to finish the download. You can try again.',
  // The question before mobile data, the rule, the licence consent (the app's).
  'להוריד בחבילת הגלישה?': 'Download on mobile data?',
  'הגודל עוד לא ידוע. ברשת סלולרית זה עלול לעלות כסף.': 'The size isn\'t known yet. On mobile data it may cost you.',
  'ההורדה היא %s. ברשת סלולרית זה עלול לעלות כסף.': 'This is %s. On mobile data it may cost you.',
  'חכה ל-Wi-Fi': 'Wait for Wi-Fi',
  'הורדות ברשת סלולרית': 'Downloads on mobile data',
  'רק Wi-Fi': 'Wi-Fi only',
  'גם בסלולרי': 'Mobile data too',
  'כל הורדה מחכה ל-Wi-Fi.': 'Every download waits for Wi-Fi.',
  'בסלולרי: שואל לפני כל הורדה.': 'On mobile data: asks before every download.',
  'בסלולרי: מוריד עד %s בלי לשאול, ושואל לפני קובץ גדול יותר.': 'On mobile data: downloads up to %s without asking, and asks before anything larger.',
  'הדפדפן הזה לא יודע אם החיבור סלולרי, ולכן כל חיבור נחשב Wi-Fi.': 'This browser can\'t tell whether the connection is mobile, so every connection counts as Wi-Fi.',
  'רישיון מודל: %s': 'Model licence: %s',
  'רישיונות מודלים': 'Model licences',
  'אשר והורד': 'Accept & download',
  'מודל של צד שלישי, ברישיון %s. הוא רץ על המכשיר שלך, ומסופק כמות שהוא, בלי אחריות מכל סוג.': 'A third-party model, licensed under %s. It runs on your device and is provided as is, without warranty of any kind.',
  'מודלים של צד שלישי, כל אחד ברישיון משלו. הם רצים על המכשיר שלך, ומסופקים כמות שהם, בלי אחריות מכל סוג.': 'Third-party models, each under its own licence. They run on your device and are provided as is, without warranty of any kind.',
  // For offline use.
  'הורד הכל לשימוש בלי חיבור · %s': 'Download all for offline · %s',
  'כל מה שצריך לשימוש בלי חיבור כבר במכשיר.': 'Everything needed to work offline is already on this device.',
  'מוכן לשימוש בלי חיבור': 'Ready offline',
  'שמור את האפליקציה לשימוש בלי חיבור': 'Keep the app for offline',
  'שימוש בלי חיבור דורש Chrome או Edge במכשיר הזה.': 'Offline use needs Chrome or Edge on this device.',
  'בגודל הזה גם האפליקציה עצמה, כדי שתעבוד בלי חיבור.': 'This includes the app itself, so it works offline.',
  'שומר את האפליקציה… %d%': 'Saving the app… %d%',
  'האפליקציה שמורה, אפשר להשתמש בה בלי חיבור.': 'The app is saved: you can use it with no connection.',
  'העותק לשימוש בלי חיבור הוא מגרסה ישנה יותר, מתעדכן…': 'The offline copy is from an older version, updating…',
  'שמירת האפליקציה נכשלה. אפשר לנסות שוב.': 'Saving the app failed. You can try again.',
  'מושהה, יימשך מעצמו': 'Paused, will continue',
  'קובץ גדול לא הסתיים בזמן: צריך חיבור מהיר יותר.': 'A large file did not finish in time: it needs a faster connection.',
  'אחר כך': 'Later',
  'גרסה חדשה של האפליקציה מחכה להישמר לשימוש בלי חיבור (%s ברשת סלולרית).': 'A new version of the app is waiting to be kept for offline use (%s on mobile data).',
  'הסרת רקע': 'Remove background',
  'זיהוי דוברים': 'Find speakers',
  'מצב סלפי': 'Selfie mode',
  'גם כתוביות בעברית (ivrit.ai) · %s': 'Also Hebrew subtitles (ivrit.ai) · %s',
  'שמור גם את המודלים של:': 'Also keep the models of:',
  'האפליקציה ומודלי הכתוביות במכשיר: אפשר להשתמש בה בלי אינטרנט.': 'The app and the subtitles models are on this device: you can use it with no internet.',
  'האפליקציה עוד לא נשמרה לשימוש בלי חיבור. אפשר להפעיל את "שמור את האפליקציה לשימוש בלי חיבור".': 'The app is not saved for offline use yet. You can turn on "Keep the app for offline".',
  'כדי לעבוד בלי חיבור צריך עוד להוריד את המודלים שמסומנים למעלה. ההורדה ממשיכה כל עוד הדף פתוח.': 'To work offline you still need to download the models marked above. Downloads go on while this page stays open.',
  'האחסון נשמר': 'Storage kept',
  'הדפדפן עלול למחוק את המודלים כשנגמר המקום.': 'The browser may clear the models when space is low.',
})

/** Settings: one row, "Models", that opens the list. */
export function ModelsRow() {
  const [open, setOpen] = useState(false)
  return (
    <>
      <button class="settings-row models-row" onClick={() => setOpen(true)} aria-haspopup="dialog">
        <span class="grow">
          <strong>{t('מודלים')}</strong>
          <span class="small muted">{t('מודלי הדיבור: הורדה, גם לשימוש בלי חיבור, ומחיקה כדי לפנות מקום.')}</span>
        </span>
        <span class="muted flip" aria-hidden="true">›</span>
      </button>
      {open && <ModelsSheet onClose={() => setOpen(false)} />}
    </>
  )
}

const ltr = (s: string) => `⁦${s}⁩`

/** A pack's name and what it is, as the app's packName / packDesc / packEnables (the group of rows below it). */
const GROUPS: { id: 'he' | 'any'; models: ModelKey[]; name: () => string; desc: () => string; enables: () => string }[] = [
  { id: 'he', models: ['ivrit'], name: () => t('כתוביות בעברית'), desc: () => t('Whisper של ivrit.ai, כותב גם דיבור באנגלית'), enables: () => t('מאפשר: תמלול על המכשיר') },
  { id: 'any', models: ['base', 'small', 'large'], name: () => t('כתוביות בכל שפה'), desc: () => t('Whisper רב-לשוני'), enables: () => t('מאפשר: תמלול בשפות נוספות') },
]

function nameOf(repo: string) {
  const n = modelName(repo)
  return { title: n?.label ?? repo, desc: n ? t(n.hebrew ? 'כתוביות בעברית' : 'כתוביות בכל שפה') : '' }
}

export const failText = (r: Fail) => t(r === 'space' ? 'אין מספיק מקום פנוי במכשיר.' : r === 'server' ? 'השרת לא מסר את הקובץ. נסה שוב מאוחר יותר.' : r === 'memory' ? 'אין מספיק זיכרון בדפדפן כדי לסיים את ההורדה. אפשר לנסות שוב.' : 'החיבור נקטע. אפשר לנסות שוב, וההורדה תמשיך מאיפה שעצרה.')

/** The chip of a pack, as the app's ModelChip: its job, else whether it is on the device. */
function chipText(j: Job | undefined, ready: boolean, used: boolean): string {
  if (j) {
    switch (j.kind) {
      case 'queued': return t('בתור')
      case 'downloading': return t('מוריד %d%', j.total > 0 ? Math.min(99, Math.floor((j.loaded / j.total) * 100)) : 0)
      case 'checking': return t('בודק…')
      case 'waiting': return j.wifi ? t('ממתין ל-Wi-Fi') : t('ממתין לרשת')
      case 'failed': return t('ההורדה נכשלה')
    }
  }
  return ready ? (used ? t('בשימוש עכשיו') : t('במכשיר')) : t('לא הורד')
}

/** A bar under a pack that downloads (determinate) or is checked or queued (indeterminate). */
function JobBar({ j }: { j: Job | undefined }) {
  if (!j || (j.kind !== 'downloading' && j.kind !== 'checking' && j.kind !== 'queued')) return null
  const det = j.kind === 'downloading' && j.total > 0
  return (
    <div class={'progress model-bar' + (det ? '' : ' indet')} role="progressbar" aria-valuemin={0} aria-valuemax={100} aria-valuenow={det ? Math.floor((j.loaded / j.total) * 100) : undefined}>
      <div style={det ? { width: `${Math.max(2, Math.min(100, (j.loaded / j.total) * 100))}%` } : undefined} />
    </div>
  )
}

/** The user's rule for mobile data, as the app's NetworkRuleControl. */
function NetworkRuleControl() {
  const r = rule.value
  const set = (x: Partial<Rule>) => updateRule({ ...r, ...x })
  return (
    <div class="model-rule">
      <strong class="small">{t('הורדות ברשת סלולרית')}</strong>
      <div class="chips" role="radiogroup" aria-label={t('הורדות ברשת סלולרית')}>
        <button role="radio" aria-checked={r.wifiOnly} class={'chip rule-wifi' + (r.wifiOnly ? ' on' : '')} onClick={() => set({ wifiOnly: true })}>{t('רק Wi-Fi')}</button>
        <button role="radio" aria-checked={!r.wifiOnly} class={'chip rule-mobile' + (!r.wifiOnly ? ' on' : '')} onClick={() => set({ wifiOnly: false })}>{t('גם בסלולרי')}</button>
      </div>
      <span class="small muted rule-text">
        {r.wifiOnly ? t('כל הורדה מחכה ל-Wi-Fi.') : r.askOverMb === 0 ? t('בסלולרי: שואל לפני כל הורדה.') : t('בסלולרי: מוריד עד %s בלי לשאול, ושואל לפני קובץ גדול יותר.', ltr(`${r.askOverMb} MB`))}
      </span>
      {!r.wifiOnly && (
        <div class="chips">
          {RULE_CHOICES_MB.map((mb) => <button class={'chip rule-mb' + (r.askOverMb === mb ? ' on' : '')} data-mb={mb} aria-pressed={r.askOverMb === mb} onClick={() => set({ askOverMb: mb })}>{ltr(`${mb} MB`)}</button>)}
        </div>
      )}
      {!canTellMetered() && <span class="small muted">{t('הדפדפן הזה לא יודע אם החיבור סלולרי, ולכן כל חיבור נחשב Wi-Fi.')}</span>}
    </div>
  )
}

/** The questions a download asks, over any screen (the app's ModelQuestionHost): mobile data, and the licence terms. */
export function ModelDialogs() {
  const q = question.value
  const c = consentAsk.value
  // The licence terms of the packs asked about, with their full text a tap away (the app's expandable licence block).
  const [licences, setLicences] = useState<Partial<Record<ModelKey, LicenceEntry>>>({})
  useEffect(() => {
    if (!c) return
    loadEntries().then((es) => setLicences(Object.fromEntries(c.need.map((k) => [k, es.find((e) => e.id === (k === 'ivrit' ? 'web-ivrit' : 'web-whisper'))]))), () => {})
  }, [c?.need.join()])
  useLayoutEffect(() => {
    if (!q && !c) return
    const key = (e: KeyboardEvent) => { if (e.key === 'Escape') { e.stopPropagation(); if (c) declineConsent(); else dismissQuestion() } }
    addEventListener('keydown', key, true)
    return () => removeEventListener('keydown', key, true)
  }, [!!q, !!c])
  if (c) {
    const names = [...new Set(c.need.map((k) => PACK_TERMS[k].licence))].join(', ')
    return (
      <div class="sheet-back model-consent-back">
        <div class="sheet model-consent" role="dialog" aria-modal="true" aria-label={c.need.length === 1 ? t('רישיון מודל: %s', ltr(packLabel(c.need[0]))) : t('רישיונות מודלים')}>
          <h3 class="sheet-title">{c.need.length === 1 ? t('רישיון מודל: %s', ltr(packLabel(c.need[0]))) : t('רישיונות מודלים')}</h3>
          <div class="sheet-body">
            <p style="margin:0">{c.need.length === 1 ? t('מודל של צד שלישי, ברישיון %s. הוא רץ על המכשיר שלך, ומסופק כמות שהוא, בלי אחריות מכל סוג.', ltr(names)) : t('מודלים של צד שלישי, כל אחד ברישיון משלו. הם רצים על המכשיר שלך, ומסופקים כמות שהם, בלי אחריות מכל סוג.')}</p>
            {c.need.map((k) => (
              <div class="model-consent-terms">
                {c.need.length > 1 && <strong>{ltr(packLabel(k))}</strong>}
                {licences[k] ? <Detail e={licences[k]!} /> : <p class="small" style="margin:0"><bdi dir="ltr">{PACK_TERMS[k].licence}</bdi></p>}
              </div>
            ))}
          </div>
          <div class="actions">
            <button class="btn primary model-accept" onClick={() => { if (acceptConsent() === 'wait-net') toast.value = { id: Date.now(), text: t('אין חיבור. ההורדה תתחיל כשתהיה רשת.') } }}>{t('אשר והורד')}</button>
            <button class="btn ghost model-decline" onClick={declineConsent}>{t('ביטול')}</button>
          </div>
        </div>
      </div>
    )
  }
  if (!q) return null
  return (
    <div class="sheet-back model-question-back">
      <div class="sheet model-question" role="dialog" aria-modal="true" aria-label={t('להוריד בחבילת הגלישה?')}>
        <h3 class="sheet-title">{t('להוריד בחבילת הגלישה?')}</h3>
        <div class="sheet-body">
          <p class="model-question-text" style="margin:0">{sizeKnown(q.bytes) ? t('ההורדה היא %s. ברשת סלולרית זה עלול לעלות כסף.', ltr(modelSize(q.bytes))) : t('הגודל עוד לא ידוע. ברשת סלולרית זה עלול לעלות כסף.')}</p>
          {q.shell && <p class="small muted" style="margin:0">{t('בגודל הזה גם האפליקציה עצמה, כדי שתעבוד בלי חיבור.')}</p>}
        </div>
        <div class="actions">
          <button class="btn primary model-now" onClick={() => answer(true)}>{t('הורד עכשיו')}</button>
          <button class="btn ghost model-wifi" onClick={() => answer(false)}>{t('חכה ל-Wi-Fi')}</button>
        </div>
      </div>
    </div>
  )
}

/** The app's toast: "Model ready: ..." and "Model download failed: ...", over any screen for a few seconds. */
export function ModelToast() {
  const m = toast.value
  if (!m) return null
  return <div class="toast model-toast" role="status" onClick={dismissToast}>{m.text}</div>
}

/** One model's row: its name, size and state, and what can be done with it (a component of its own: a row keeps its focus while the sheet redraws). */
function ModelRow(p: {
  repo: string; title: string; desc?: string; k?: ModelKey; bytes: number; stored: StoredModel | undefined; job: Job | undefined; ready: boolean; inUse: boolean; recommended: boolean; off: boolean
  asking: string | 'all' | null; setAsking: (v: string | 'all' | null) => void; onDelete: () => void; onLicence: () => void; onGo: () => void
}) {
  const { repo, title, k, stored: st, job: j, ready: isReady, inUse, asking, setAsking } = p
  const running = !!j && j.kind !== 'failed'
  return (
    <div class="model-item" data-repo={repo} data-state={j ? j.kind : isReady ? (inUse ? 'inuse' : 'ready') : 'missing'}>
      <div class="model-line">
        <span class="grow model-text">
          <strong class="model-name">{title}{p.recommended && <span class="model-rec small"> · {t('מומלץ')}</span>}</strong>
          {p.desc && <span class="small muted">{p.desc}</span>}
          <span class="small"><bdi dir="ltr" class="model-size">{modelSize(p.bytes)}</bdi> · <span class={'model-state' + (inUse ? ' used' : '')}>{chipText(j, isReady, inUse)}</span></span>
        </span>
        {k && <button class="icon-btn model-licence" aria-label={`${t('רישיון')}: ${title}`} title={t('רישיון')} onClick={p.onLicence}><InfoIcon size={20} /></button>}
        {st && !running && <button class="icon-btn danger model-delete" aria-label={t('מחק את %s', title)} title={t('מחק')} aria-expanded={asking === repo} onClick={() => setAsking(asking === repo ? null : repo)}><DeleteIcon size={20} /></button>}
      </div>
      {j && <JobBar j={j} />}
      {j?.kind === 'downloading' && <span class="small muted model-progress" dir="auto">{t('%s מתוך %s', ltr(modelSize(j.loaded)), ltr(modelSize(j.total)))}</span>}
      {j?.kind === 'waiting' && <span class="small muted">{j.wifi ? t('ההורדה תתחיל כשתתחבר ל-Wi-Fi.') : t('אין חיבור לאינטרנט. ההורדה תתחיל כשתהיה רשת.')}</span>}
      {j?.kind === 'failed' && <span class="small model-fail" role="alert">{failText(j.reason)}</span>}
      {k && (
        <div class="row model-actions" style="gap:8px;flex-wrap:wrap">
          {(j?.kind === 'queued' || j?.kind === 'downloading' || j?.kind === 'checking' || j?.kind === 'waiting') && <button class="btn ghost small-btn model-cancel" onClick={() => cancel(k)}>{t('ביטול')}</button>}
          {j?.kind === 'waiting' && j.wifi && <button class="btn tonal small-btn model-now" onClick={() => downloadNow(k)}>{t('הורד עכשיו')}</button>}
          {!isReady && (!j || j.kind === 'failed') && <button class="btn tonal small-btn model-download" disabled={p.off} onClick={p.onGo}>{j?.kind === 'failed' ? t('נסה שוב') : t('הורד')}</button>}
        </div>
      )}
      {asking === repo && (
        <div class="confirm model-confirm" role="group" aria-label={t('למחוק את "%s"?', ltr(title))}>
          <strong>{t('למחוק את "%s"?', ltr(title))}</strong>
          <span class="small muted">{inUse ? t('המודל בשימוש עכשיו. אפשר למחוק אותו כשהעבודה תסתיים.') : t('יתפנו %s. כדי להשתמש בכלי שוב צריך להוריד את המודל מחדש.', ltr(modelSize(st?.bytes ?? 0)))}</span>
          <div class="row" style="gap:8px">
            <button class="btn danger-btn small-btn model-confirm-yes" disabled={inUse} onClick={p.onDelete}>{t('מחק')}</button>
            <button class="btn ghost small-btn" onClick={() => setAsking(null)}>{t('ביטול')}</button>
          </div>
        </div>
      )}
    </div>
  )
}

/**
 * Grouping the faces of one person automatically, as part of face detection (on by default; the face model, fetched once, only while this
 * is on, under the mobile-data rule below): off fetches nothing and the detection groups nothing (the faces tab can still ask by hand).
 */
function IdentitySwitch() {
  const [on, setOn] = useState(identityWanted())
  return (
    <label class="row identity-switch" style="gap:10px;align-items:center">
      <input type="checkbox" class="identity-switch-box" checked={on} onChange={(e) => { const v = (e.target as HTMLInputElement).checked; setIdentityChoice(v ? 'on' : 'off'); setOn(v) }} />
      <span class="grow"><strong>{t('איחוד אוטומטי של פנים של אותו אדם')}</strong> <bdi dir="ltr" class="small muted">· {modelSize(IDENTITY_BYTES)}</bdi><span class="small muted" style="display:block">{t('חלק מזיהוי הפנים. מודל להורדה חד-פעמית. ההשוואה נעשית על המכשיר, והפנים מטושטשות גם בלי האיחוד.')}</span></span>
    </label>
  )
}

/** "Keep the app for offline": the switch, its size and state, and the optional models of features kept with it. */
function KeepApp() {
  const s = shell.value
  if (!offlineSupported()) return <p class="small muted models-offline-unsupported" style="margin:0">{t('שימוש בלי חיבור דורש Chrome או Edge במכשיר הזה.')}</p>
  if (!s || !s.supported) return null
  const on = keepApp.value
  const w = shellWaiting.value
  const want = groupsNow()
  const complete = s.current === 'complete' && want.every((g) => s.groups.includes(g))
  const pct = s.total > 0 ? Math.min(99, Math.floor((s.done / s.total) * 100)) : 0
  const core = s.sizes.core ?? 0
  const optional: [string, string][] = [['people', t('הסרת רקע')], ['speakers', t('זיהוי דוברים')], ['selfie', t('מצב סלפי')], ['identity', t('איחוד פנים של אותו אדם')]]
  return (
    <div class="keep-app">
      <label class="row keep-switch" style="gap:10px;align-items:center">
        <input type="checkbox" class="keep-app-switch" checked={on} onChange={(e) => setKeepApp((e.target as HTMLInputElement).checked)} />
        <span class="grow"><strong>{t('שמור את האפליקציה לשימוש בלי חיבור')}</strong> <bdi dir="ltr" class="small muted keep-size">· {modelSize(core)}</bdi></span>
      </label>
      {on && w && (
        <div class="row" style="gap:8px;flex-wrap:wrap;align-items:center">
          <span class="small muted keep-state">{w.wifi ? t('ממתין ל-Wi-Fi') : t('ממתין לרשת')}</span>
          {w.wifi && <button class="btn tonal small-btn keep-now" onClick={shellDownloadNow}>{t('הורד עכשיו')}</button>}
          <button class="btn ghost small-btn keep-cancel" onClick={cancelShell}>{t('ביטול')}</button>
        </div>
      )}
      {shellOffer.value && (
        <div class="confirm keep-offer" role="group">
          <span class="small">{t('גרסה חדשה של האפליקציה מחכה להישמר לשימוש בלי חיבור (%s ברשת סלולרית).', ltr(modelSize(shellOffer.value.bytes)))}</span>
          <div class="row" style="gap:8px;flex-wrap:wrap">
            <button class="btn tonal small-btn keep-offer-now" onClick={shellOfferNow}>{t('הורד עכשיו')}</button>
            <button class="btn ghost small-btn keep-offer-wifi" onClick={shellOfferWifi}>{t('חכה ל-Wi-Fi')}</button>
            <button class="btn ghost small-btn keep-offer-later" onClick={shellOfferLater}>{t('אחר כך')}</button>
          </div>
        </div>
      )}
      {on && !w && s.current === 'paused' && !shellOffer.value && <span class="small muted keep-state keep-paused">{t('מושהה, יימשך מעצמו')}</span>}
      {on && !w && s.current === 'filling' && (
        <>
          <div class="progress keep-bar" role="progressbar" aria-valuenow={pct}><div style={{ width: `${Math.max(2, pct)}%` }} /></div>
          <div class="row" style="gap:8px;align-items:center"><span class="small muted keep-state grow">{t('שומר את האפליקציה… %d%', pct)}</span><button class="btn ghost small-btn keep-cancel" onClick={cancelShell}>{t('ביטול')}</button></div>
        </>
      )}
      {on && !w && s.current !== 'filling' && s.error && (
        <div class="row" style="gap:8px;flex-wrap:wrap;align-items:center">
          <span class="small model-fail keep-state keep-error" role="alert">{s.error === 'space' ? failText('space') : s.error === 'slow' ? t('קובץ גדול לא הסתיים בזמן: צריך חיבור מהיר יותר.') : t('שמירת האפליקציה נכשלה. אפשר לנסות שוב.')}</span>
          <button class="btn tonal small-btn keep-retry" onClick={retryShell}>{t('נסה שוב')}</button>
        </div>
      )}
      {on && !complete && s.older && <span class="small muted keep-state keep-older">{t('העותק לשימוש בלי חיבור הוא מגרסה ישנה יותר, מתעדכן…')}</span>}
      {on && complete && <span class="small keep-state keep-done">{t('האפליקציה שמורה, אפשר להשתמש בה בלי חיבור.')}</span>}
      {on && <span class="small muted">{t('שמור גם את המודלים של:')}</span>}
      {on && (
        <div class="chips">
          {optional.map(([g, label]) => {
            const has = extraGroups.value.includes(g)
            return <button class={'chip keep-group' + (has ? ' on' : '')} data-group={g} aria-pressed={has} onClick={() => { rememberGroups(has ? extraGroups.value.filter((x) => x !== g) : [...extraGroups.value, g]); setKeepApp(true) }}>{label} · <bdi dir="ltr">{modelSize(s.sizes[g] ?? 0)}</bdi></button>
          })}
        </div>
      )}
    </div>
  )
}

function ModelsSheet({ onClose }: { onClose: () => void }) {
  // Escape closes this sheet alone (the settings stay), as the licences' does. (A question of a download closes first.)
  useEffect(() => {
    const key = (e: KeyboardEvent) => {
      if (question.value || consentAsk.value) return
      if (e.key === 'Escape') { e.stopPropagation(); onClose() }
    }
    addEventListener('keydown', key, true)
    return () => removeEventListener('keydown', key, true)
  }, [])
  const [list, setList] = useState<StoredModel[] | null>(null)
  const [failed, setFailed] = useState(false)
  const [site, setSite] = useState<{ usage: number; quota: number } | null>(null)
  const [asking, setAsking] = useState<string | 'all' | null>(null)
  const [note, setNote] = useState('')
  const [licence, setLicence] = useState<{ key: ModelKey; entry: LicenceEntry | null } | null>(null)
  const refresh = () => listStoredModels().then((l) => { setList(l); setFailed(false) }, () => { setList([]); setFailed(true) }).then(() => refreshReady()).then(() => siteStorage().then(setSite))
  // A job starting or ending, or a model downloaded or deleted elsewhere, changes what can be deleted and what is there.
  const busy = busyRepos.value
  useEffect(() => { refresh() }, [modelsVersion.value, busy.join('|')])
  // Looking at the models here shows the Hebrew model's offer again ("Not now" ended).
  useEffect(() => { clearSnooze() }, [])
  useEffect(() => { void readPersisted(); void refreshShell().then((s) => { if (s?.current === 'filling') watchShell() }) }, [])
  const d = device.value
  const ready = readyPacks.value
  const js = jobs.value
  const off = !online.value || net.value === 'none'
  const stored = (repo: string) => (list ?? []).find((m) => m.repo === repo)
  const packs = PACK_MODELS.map((k) => ({ key: k, plan: packPlan(k, d) }))
  const planOf = (k: ModelKey) => packs.find((p) => p.key === k)!.plan
  const knownRepos = new Set(packs.map((p) => p.plan.repo))
  const others = (list ?? []).filter((m) => !knownRepos.has(m.repo))
  const used = (list ?? []).reduce((n, m) => n + m.bytes, 0)
  const all = packs.reduce((n, p) => n + p.plan.bytes, 0)
  const free = site ? Math.max(0, site.quota - site.usage) : null
  // What "Download all for offline" gets: the Whisper this device runs, Hebrew's pack when chosen (a phone: its own choice), and the app itself.
  const withIvrit = ivritChoice.value ?? !d.weak
  const need = offlineModels(d, withIvrit)
  const needMissing = need.filter((k) => !ready.includes(k) && (!js[k] || js[k]!.kind === 'failed'))
  const shellBytes = Number.isFinite(shellNeedBytes()) ? shellNeedBytes() : 0
  const needBytes = needMissing.reduce((n, k) => n + planOf(k).bytes, 0) + shellBytes
  const s = shell.value
  const shellReadyNow = !!s && s.supported && keepApp.value && s.current === 'complete' && groupsNow().every((g) => s.groups.includes(g))
  const offlineReady = shellReadyNow && need.every((k) => ready.includes(k))
  // What Delete all frees: the listed models no job is using.
  const freed = (list ?? []).filter((m) => !busy.includes(m.repo)).reduce((n, m) => n + m.bytes, 0)
  const keptBusy = (list ?? []).some((m) => busy.includes(m.repo))

  const go = (keys: ModelKey[], shellToo = false) => {
    setNote('')
    if (request(keys, { shell: shellToo }) === 'wait-net') setNote(t('אין חיבור. ההורדה תתחיל כשתהיה רשת.'))
  }
  const del = async (repo: string, title: string) => {
    setAsking(null)
    const r = await deleteStoredModel(repo)
    setNote(r === 'busy' ? t('המודל בשימוש עכשיו. אפשר למחוק אותו כשהעבודה תסתיים.') : t('נמחק: %s', ltr(title)))
    refresh()
  }
  const delAll = async () => {
    setAsking(null)
    const r = await deleteAllStoredModels()
    setNote(r.busy.length ? t('נמחקו המודלים שלא בשימוש. את האחרים אפשר למחוק כשהעבודה תסתיים.') : t('נמחקו כל המודלים'))
    refresh()
  }
  const showLicence = (key: ModelKey) => {
    setLicence({ key, entry: null })
    loadEntries().then((es) => setLicence({ key, entry: es.find((e) => e.id === (key === 'ivrit' ? 'web-ivrit' : 'web-whisper')) ?? null }), () => setLicence({ key, entry: null }))
  }
  const row = (repo: string, title: string, desc?: string, k?: ModelKey) => {
    const st = stored(repo)
    const j = k ? js[k] : undefined
    const isReady = k ? ready.includes(k) : !!st
    const running = !!j && j.kind !== 'failed'
    return (
      <ModelRow key={repo} repo={repo} title={title} desc={desc} k={k} bytes={st && st.bytes > 0 ? st.bytes : k ? planOf(k).bytes : 0} stored={st} job={j} ready={isReady}
        inUse={busy.includes(repo) && !j} recommended={!!k && need.includes(k) && !isReady && !running} off={off} asking={asking} setAsking={setAsking}
        onDelete={() => del(repo, title)} onLicence={() => k && showLicence(k)} onGo={() => k && go([k])} />
    )
  }

  const lic = licence
  return (
    <div class="page-back models-back" onClick={(e) => { if (e.target === e.currentTarget) onClose() }}>
      <div class="page models-sheet" role="dialog" aria-modal="true" aria-label={t('מודלים')}>
        <div class="page-bar">
          <button class="icon-btn models-close" aria-label={t('חזרה')} title={t('חזרה')} onClick={() => (lic ? setLicence(null) : onClose())}><span class="flip"><BackIcon /></span></button>
          <h2 class="grow sheet-title">{lic ? t('רישיון מודל: %s', ltr(packLabel(lic.key))) : t('מודלים')}</h2>
        </div>
        {lic ? (
          <div class="page-body sheet-body">{lic.entry ? <Detail e={lic.entry} /> : <p class="small muted">{t('נוסח הרישיון לא נמצא באתר.')}</p>}</div>
        ) : (
          <div class="page-body sheet-body">
            <div class="models-usage">
              <div class="row" style="gap:8px">
                <strong class="grow models-total">{t('בשימוש: %s', ltr(modelSize(used)))}</strong>
                {free !== null && <span class="small muted models-free">{t('פנוי באחסון הדפדפן: %s', ltr(modelSize(free)))}</span>}
              </div>
              <div class="progress models-usebar" aria-hidden="true"><div style={{ width: `${all > 0 ? Math.min(100, (used / all) * 100) : 0}%` }} /></div>
              <button class="btn tonal models-download-all" disabled={needMissing.length === 0 && shellBytes === 0 || off} onClick={() => { go(needMissing, true); void keepStorage() }}>
                {needMissing.length === 0 && shellBytes === 0 ? t('כל מה שצריך לשימוש בלי חיבור כבר במכשיר.') : t('הורד הכל לשימוש בלי חיבור · %s', ltr(modelSize(needBytes)))}
              </button>
              <label class="row" style="gap:10px;align-items:center">
                <input type="checkbox" class="offline-ivrit" checked={withIvrit} onChange={(e) => rememberIvrit((e.target as HTMLInputElement).checked)} />
                <span class="small">{t('גם כתוביות בעברית (ivrit.ai) · %s', ltr(modelSize(planOf('ivrit').bytes)))}</span>
              </label>
              {off && <span class="small models-offline" role="status" style="color:var(--danger-text)">{t('אין חיבור לאינטרנט')}</span>}
              {persisted.value !== null && <span class="small models-persist" role="status">{persisted.value ? t('האחסון נשמר') : t('הדפדפן עלול למחוק את המודלים כשנגמר המקום.')}</span>}
              {offlineReady
                ? <span class="models-ready small" role="status"><CheckIcon size={16} /> <strong>{t('מוכן לשימוש בלי חיבור')}</strong> · {t('האפליקציה ומודלי הכתוביות במכשיר: אפשר להשתמש בה בלי אינטרנט.')}</span>
                : !shellReadyNow
                  ? <span class="small muted models-shell-pending">{t('האפליקציה עוד לא נשמרה לשימוש בלי חיבור. אפשר להפעיל את "שמור את האפליקציה לשימוש בלי חיבור".')}</span>
                  : <span class="small muted models-need-more">{t('כדי לעבוד בלי חיבור צריך עוד להוריד את המודלים שמסומנים למעלה. ההורדה ממשיכה כל עוד הדף פתוח.')}</span>}
              <KeepApp />
              <IdentitySwitch />
            </div>
            <NetworkRuleControl />
            {list === null ? null : GROUPS.map((g) => (
              <div class="model-group" data-group={g.id}>
                <div class="model-group-head">
                  <strong>{g.name()}</strong>
                  <span class="small muted">{g.desc()}</span>
                  <span class="small muted">{g.enables()}</span>
                </div>
                {g.models.map((k) => row(planOf(k).repo, MODELS[k].label, undefined, k))}
              </div>
            ))}
            {others.map((m) => row(m.repo, nameOf(m.repo).title, nameOf(m.repo).desc))}
            {asking === 'all' && (
              <div class="confirm model-confirm model-confirm-all" role="group" aria-label={t('למחוק את כל המודלים?')}>
                <strong>{t('למחוק את כל המודלים?')}</strong>
                <span class="small muted">{keptBusy ? t('יתפנו %s (המודל שבשימוש יישאר). מודל שנמחק יורד שוב בפעם הבאה שצריך אותו.', ltr(modelSize(freed))) : t('יתפנו %s. מודל שנמחק יורד שוב בפעם הבאה שצריך אותו.', ltr(modelSize(freed)))}</span>
                <div class="row" style="gap:8px">
                  <button class="btn danger-btn small-btn model-confirm-yes" onClick={delAll}>{t('מחק הכל')}</button>
                  <button class="btn ghost small-btn" onClick={() => setAsking(null)}>{t('ביטול')}</button>
                </div>
              </div>
            )}
            {failed && <p class="small muted" style="margin:0">{t('לא הצלחתי לקרוא את המודלים שבדפדפן.')}</p>}
            {note && <p class="small models-note" role="status">{note}</p>}
            {site && <p class="small muted models-site" style="margin:0">{t('האתר שומר בסך הכל %s מתוך %s', ltr(modelSize(site.usage)), ltr(modelSize(site.quota)))}</p>}
            <p class="small muted" style="margin:0">{t('מודלי הזיהוי (פנים, סלפי, אנשים, דוברים) באים עם האתר עצמו ואין מה למחוק.')}</p>
            <p class="small muted" style="margin:0">{t('המודלים משותפים לגרסה הרגילה ולגרסת הבטא של האתר, ומחיקה כאן מוחקת גם משם.')}</p>
            {list && list.length > 0 && (
              <div class="actions"><button class="btn ghost models-delete-all" onClick={() => setAsking(asking === 'all' ? null : 'all')}>{t('מחק הכל')}</button></div>
            )}
          </div>
        )}
      </div>
    </div>
  )
}
