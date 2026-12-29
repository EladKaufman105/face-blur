// The home screen, "thumb" layout, kept calm: on a phone the main action sits in a dock at the bottom (the pick button across the width, "several videos" as a small text button), the projects scroll above it (the newest one first as
// "continue", each with its status as an icon and a word); on a wide screen the same parts are a start column beside the projects.
import { useEffect, useRef, useState } from 'preact/hooks'
import { lang, t } from '../i18n'
import { AddIcon, BatchLineIcon, SubsLineIcon } from './icons'
import { ProjectsSection } from './Projects'
import { current as batchNow, running as batchRunning, doneCount } from '../lib/batch'
import { ErrorDetails } from './ErrorReport'
import { cancel, jobs, readyPacks, request } from '../lib/modeldl'
import { hebrewBytes, readyKnown, showOffer, snoozedUntil, snoozeOffer } from '../lib/hebrewoffer'
import { device } from '../lib/speech'
import './home-en'

/** A size in megabytes ("574 MB"), as one left-to-right run inside Hebrew text. */
const mbText = (bytes: number) => `\u2066${Math.max(1, Math.round(bytes / 1e6))} MB\u2069`

/** The first-launch card: Hebrew subtitles need a model; a small card in the empty state (never over the main action), "Not now" hides it for 14 days. */
function FirstModelCard() {
  const d = device.value
  const job = jobs.value.ivrit
  const have = readyPacks.value.includes('ivrit')
  const running = !!job && job.kind !== 'failed'
  // Hebrew only, and only where the Hebrew model runs well (a phone is offered it from the subtitles, with its warning). The device is judged by the quick guess: the graphics processor is not probed on the home screen.
  if (lang.value !== 'he' || d.weak || !readyKnown.value || have) return null
  if (!running && !showOffer({ hebrew: true, downloaded: false, selected: false, inProgress: false, snoozedUntil: snoozedUntil.value, now: Date.now() })) return null
  const mb = mbText(hebrewBytes())
  const pct = job?.kind === 'downloading' && job.total > 0 ? Math.min(99, Math.floor((job.loaded / job.total) * 100)) : null
  return (
    <div class="home-model card">
      {running ? (
        <>
          <div class="small" role="status">{t('מוריד את מודל העברית…')}{pct !== null && <> <bdi dir="ltr">{pct}%</bdi></>}</div>
          {pct !== null && <div class="progress" role="progressbar" aria-label={t('מוריד את מודל העברית…')} aria-valuemin={0} aria-valuemax={100} aria-valuenow={pct}><div style={{ width: `${Math.max(2, pct)}%` }} /></div>}
          <div class="row"><button class="btn ghost small-btn home-model-cancel" onClick={() => cancel('ivrit')}>{t('ביטול')}</button></div>
        </>
      ) : (
        <>
          <div class="row" style="align-items:flex-start;gap:12px">
            <span class="home-model-ic" aria-hidden="true"><SubsLineIcon size={24} /></span>
            <div class="grow">{t('כדי ליצור כתוביות בעברית צריך להוריד מודל (%s). אפשר גם אחר כך.', mb)}</div>
          </div>
          <div class="row" style="gap:8px">
            <button class="btn sec home-model-download" style="flex:1" onClick={() => request(['ivrit'])}>{t('הורד')}</button>
            <button class="btn ghost home-model-later" onClick={() => snoozeOffer()}>{t('לא עכשיו')}</button>
          </div>
        </>
      )}
    </div>
  )
}

export function Home({ onPick, onProject, onBatch, onQueue, error, details }: { onPick: (f: File) => void; onProject: (id: string) => void; onBatch: () => void; onQueue: () => void; error?: string; details?: string }) {
  const input = useRef<HTMLInputElement>(null)
  const [dragging, setDragging] = useState(false)
  useEffect(() => {
    // A video dropped anywhere on the page.
    const over = (e: DragEvent) => { e.preventDefault(); setDragging(true) }
    const leave = () => setDragging(false)
    const drop = (e: DragEvent) => {
      e.preventDefault()
      setDragging(false)
      const f = e.dataTransfer?.files?.[0]
      if (f) onPick(f)
    }
    window.addEventListener('dragover', over)
    window.addEventListener('dragleave', leave)
    window.addEventListener('drop', drop)
    return () => {
      window.removeEventListener('dragover', over)
      window.removeEventListener('dragleave', leave)
      window.removeEventListener('drop', drop)
    }
  }, [onPick])
  const b = batchNow.value
  const done = b ? (b.finished ? b.items.filter((i) => !!i.output).length : Math.min(b.items.length, doneCount(b) + 1)) : 0
  const pct = b && b.items.length ? Math.round(((b.finished ? b.items.length : doneCount(b)) / b.items.length) * 100) : 0
  return (
    <main class="home-grid">
      <div class="home-main">
        {error && (
          <div class="card error" role="alert">
            <strong>{t('משהו השתבש')}</strong>
            <p class="small" style="margin:6px 0 0">{error}</p>
            {details && <ErrorDetails details={details} />}
          </div>
        )}
        {b && (
          <section class="card batch-banner">
            <div class="row">
              <div class="grow">
                <strong>{b.finished ? t('תוצאות העיבוד האחרון') : t('עיבוד סרטונים')}</strong>
                <div class="small muted">{b.finished ? t('נשמרו %d מתוך %d', done, b.items.length) : t('מעבד סרטונים · %d מתוך %d', done, b.items.length)}</div>
              </div>
              <button class="btn tonal small-btn batch-open" onClick={onQueue}>{b.finished ? t('הצג') : t('הצג את התור')}</button>
            </div>
            {!b.finished && <div class="progress" role="progressbar" aria-label={t('עיבוד סרטונים')} aria-valuemin={0} aria-valuemax={100} aria-valuenow={pct}><div style={{ width: `${Math.max(2, pct)}%` }} /></div>}
          </section>
        )}
        <ProjectsSection onOpen={onProject} emptyExtra={<FirstModelCard />} />
      </div>
      <div class="home-start">
        <section class={'hero' + (dragging ? ' dragging' : '')}>
          <h2>{t('עורך וידאו פרטי')}</h2>
          <p>{t('הסרטונים שלך מעובדים על המכשיר ולא עולים לרשת.')}</p>
          <button class="btn primary pick" onClick={() => input.current?.click()}>
            <AddIcon /> {t('בחר סרטון')}
          </button>
          <div class="drop-hint">{t('או גרור סרטון לכאן')}</div>
          <input
            ref={input}
            type="file"
            accept="video/*"
            hidden
            onChange={(e) => {
              const f = (e.currentTarget as HTMLInputElement).files?.[0]
              if (f) onPick(f)
              ;(e.currentTarget as HTMLInputElement).value = ''
            }}
          />
        </section>
        {!batchRunning() && (
          <section class="batch-entry">
            <button class="btn ghost several" onClick={onBatch}>
              <span class="several-ic" aria-hidden="true"><BatchLineIcon size={20} /></span>
              <span class="several-long">{t('בחירת סרטונים ותבנית')}</span>
              <span class="several-short">{t('כמה סרטונים')}</span>
            </button>
          </section>
        )}
      </div>
    </main>
  )
}
