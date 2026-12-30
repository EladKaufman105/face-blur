import { peopleOf } from '../lib/reid'
import '../lib/exportparity-en'
import { useEffect, useMemo, useRef, useState } from 'preact/hooks'
import { t, duration } from '../i18n'
import { useWakeLock } from '../lib/wakelock'
import type { ExportMessage } from '../workers/export.worker'
import type { FollowMessage, FollowRequest } from '../workers/follow.worker'
import { exportRequest, type ExportJob } from '../lib/exportjob'
import { BackIcon, CheckIcon, SaveIcon, ShareIcon, SubtitlesIcon, WarnLineIcon } from './icons'
import { CutMap } from '../lib/cutmap'
import { DEFAULT_EXPORT } from '../lib/exportopts'
import { cutCues, toSrt } from '../lib/subtitles'
import { releaseSpeechForExport } from '../lib/speech'
import { dropDetector } from '../lib/templaterun'
import { friendlyExport, technical } from '../lib/errors'
import { ErrorDetails } from './ErrorReport'
import { ExportHistory, type ExportStats } from '../lib/export-stats'
import { ExportStatsPanel } from './ExportStatsPanel'

export type { ExportJob }

export function Exporting({ job, onBack, onNew, onEdit }: { job: ExportJob; onBack: () => void; onNew: () => void; /** Open the editor on what was saved straight away. */ onEdit?: () => void }) {
  const [progress, setProgress] = useState(0)
  const [result, setResult] = useState<{ blob: Blob; ms: number } | null>(null)
  const [error, setError] = useState<{ message: string; details: string } | null>(null)
  const started = useMemo(() => performance.now(), [job])
  // The export as it's made: a small picture now and then.
  const live = useRef<HTMLCanvasElement>(null)
  const [seen, setSeen] = useState(false)
  // The source is HDR: the video is made in standard colours, and the done screen says so.
  const [hdr, setHdr] = useState(false)
  // Tap the percentage to open the stats panel (how the export is going; ?debug shows it from the start).
  const [debug, setDebug] = useState(() => new URLSearchParams(location.search).has('debug'))
  const [stats, setStats] = useState<ExportStats | null>(null)
  useWakeLock(!result && !error)

  useEffect(() => {
    releaseSpeechForExport()
    dropDetector() // a detector prepared ahead and never used gives its memory back before the export
    const worker = new Worker(new URL('../workers/export.worker.ts', import.meta.url), { type: 'module' })
    // The stats' last minute: new for each export.
    let history: ExportHistory | null = null
    setStats(null)
    setHdr(false)
    // HDR in the source (read from its colours, no frames): the picture is made in standard colours, and the done screen says so.
    const probe = job.options?.format === 'mp3' ? null : new Worker(new URL('../workers/follow.worker.ts', import.meta.url), { type: 'module' })
    if (probe) {
      probe.onmessage = (e: MessageEvent<FollowMessage>) => { if (e.data.type === 'hdr') setHdr(e.data.hdr); probe.terminate() }
      probe.onerror = () => probe.terminate()
      probe.postMessage({ type: 'hdr', file: job.file } satisfies FollowRequest)
    }
    worker.onmessage = (e: MessageEvent<ExportMessage>) => {
      const m = e.data
      if (m.type === 'progress') setProgress(m.progress)
      else if (m.type === 'facts') history = new ExportHistory(m.facts)
      else if (m.type === 'stats') { if (history) setStats(history.add(m.snap)) }
      else if (m.type === 'frame') {
        const c = live.current
        if (c) {
          if (c.width !== m.bitmap.width || c.height !== m.bitmap.height) { c.width = m.bitmap.width; c.height = m.bitmap.height }
          c.getContext('2d')!.drawImage(m.bitmap, 0, 0)
          setSeen(true)
        }
        m.bitmap.close()
      } else if (m.type === 'done') { setResult({ blob: m.blob, ms: m.ms }); worker.terminate() }
      else if (m.type === 'error') { setError({ message: friendlyExport(m.code, m.message), details: technical('export', m.message, m.code) }); worker.terminate() }
    }
    worker.onerror = (e) => { setError({ message: friendlyExport('failed', e.message || ''), details: technical('export worker', e.message || 'error') }); worker.terminate() }
    let cancelled = false
    ;(async () => {
      const { req, transfer } = await exportRequest(job)
      if (cancelled) return
      worker.postMessage(req, transfer)
    })().catch((e) => setError({ message: friendlyExport('failed', String(e?.message ?? e)), details: technical('export request', e) }))
    return () => { cancelled = true; worker.terminate(); probe?.terminate() }
  }, [job])

  const opts = job.options ?? DEFAULT_EXPORT
  const mp3 = opts.format === 'mp3'
  const base = job.file.name.replace(/\.[^.]+$/, '') + '-onit'
  const name = base + (mp3 ? '.mp3' : '.mp4')
  const url = useMemo(() => (result ? URL.createObjectURL(result.blob) : null), [result])
  useEffect(() => () => { if (url) URL.revokeObjectURL(url) }, [url])
  const file = useMemo(() => (result ? new File([result.blob], name, { type: mp3 ? 'audio/mpeg' : 'video/mp4' }) : null), [result])
  // The subtitles as SRT, at their times after the cuts, as the export shows them (the bleeped words hidden): always offered when there are subtitles.
  const srt = useMemo(() => {
    if (mp3 || job.cues.length === 0) return null
    return URL.createObjectURL(new Blob([toSrt(cutCues(job.cues, new CutMap(job.cuts)))], { type: 'application/x-subrip' }))
  }, [job])
  useEffect(() => () => { if (srt) URL.revokeObjectURL(srt) }, [srt])
  const [srtAsk, setSrtAsk] = useState(false)
  // The file was downloaded from here (a browser cannot save to a folder by itself: the file goes to its downloads).
  const [downloaded, setDownloaded] = useState(false)
  /** Face blur was on for this video: only then does this screen speak of faces (a video made with no blur says nothing about them, as no warning is due). */
  const blurred = job.blur ?? (job.tracks.length > 0 || !!job.twoSteps)
  /** Subtitles that may show a bleeped word when the video was exported (its export asked, and the file asks too). */
  const maskWarnedN = job.showsBleeps ? 0 : job.maskWarned ?? 0
  const left = job.translationsLeft ?? 0
  const canShare = !!file && typeof navigator.canShare === 'function' && navigator.canShare({ files: [file] })

  if (error) {
    return (
      <main class="side narrow">
        <div class="card error">
          <strong>{t('משהו השתבש')}</strong>
          <p class="small export-error" style="margin:6px 0 12px">{error.message}</p>
          <ErrorDetails details={error.details} />
          <button class="btn tonal" onClick={onBack}>{job.standalone ? t('חזרה') : t('חזרה לעריכה')}</button>
        </div>
      </main>
    )
  }

  if (!result || !url) {
    const pct = Math.floor(progress * 100)
    const elapsed = (performance.now() - started) / 1000
    const left = progress > 0.05 ? (elapsed / progress) * (1 - progress) : null
    return (
      <main class="side narrow">
        {!mp3 && (
          <div class={'live' + (seen ? '' : ' empty')}>
            <canvas ref={live} />
            {seen && <div class="pill"><span class="dot" />{t('תצוגה חיה של הייצוא')}</div>}
          </div>
        )}
        <div class="card">
          <div class="row">
            <div class="face-icon"><SaveIcon /></div>
            <div class="grow">
              <strong>{job.twoSteps ? t('שלב 2 מתוך 2 · מטשטש ושומר') : t('מייצא')}</strong>
              <div class="small muted export-time">{left !== null ? t('%s · עוד כ-%s', duration(elapsed), duration(left)) : t('עברו %s', duration(elapsed))}</div>
            </div>
            {mp3 ? <div class="big-num">{pct}%</div> : <button type="button" class="big-num stats-toggle" aria-expanded={debug} onClick={() => setDebug((d) => !d)}>{pct}%</button>}
          </div>
          <div class="export-stats-slot">{!mp3 && <ExportStatsPanel open={debug && !!stats} stats={stats} percent={pct} elapsedSec={elapsed} leftSec={left} />}</div>
          {/* The bar and Cancel stay at the screen's foot however tall the card grows (the stats scroll above them). */}
          <div class="progress-foot">
            <div class="progress"><div style={{ width: `${Math.max(2, pct)}%` }} /></div>
            <div class="row">
              <div class="small muted grow export-keep">{t('השאירו את הלשונית פתוחה')}</div>
              <button class="btn tonal export-cancel" onClick={onBack}>{t('ביטול')}</button>
            </div>
          </div>
        </div>
      </main>
    )
  }

  return (
    <main class={'result' + (mp3 ? ' audio' : '')}>
      {/* A slim top bar, not the site's header: the way back to the editing. */}
      <div class="done-bar">{!job.standalone && <button class="btn ghost done-back" onClick={onBack}><span class="flip"><BackIcon /></span> {t('חזרה לעריכה')}</button>}</div>
      {mp3 ? <audio src={url} controls /> : <video src={url} controls playsInline />}
      <div class="side">
      <div class="row" style="gap:10px">
        <div class="grow">
          <strong class="done-title"><span class="done-check" aria-hidden="true"><CheckIcon size={22} /></span>{downloaded ? t('הקובץ הורד') : mp3 ? t('קובץ ה-MP3 מוכן') : t('הסרטון מוכן')}</strong>
          <div class="small muted done-file"><bdi dir="ltr">{name}</bdi> · <bdi dir="ltr">{(result.blob.size / 1e6).toFixed(1)} MB</bdi>{!mp3 && blurred && <span class="face-count"> · {peopleOf(job.tracks).length === 1 ? t('פנים אחת') : t('%d פנים', peopleOf(job.tracks).length)}</span>}</div>
        </div>
      </div>
      {!mp3 && hdr && <p class="small hdr-done-note" role="note" style="margin:0;color:var(--primary);font-weight:600">{t('הסרטון המקורי הוא HDR, ויוצא ב-SDR (צבעים רגילים): הצבעים עלולים להיראות אחרת.')}</p>}
      {!mp3 && blurred && <p class="small muted review-note"><WarnLineIcon size={16} /><span>{t('כדאי לעבור על הסרטון לפני פרסום: זיהוי אוטומטי עלול לפספס פנים מסובבות, מוסתרות או קטנות מאוד.')}</span></p>}
      {!mp3 && !blurred && (job.words?.length ?? 0) > 0 && <p class="small muted review-note">{t('כדאי לעבור על הכתוביות לפני פרסום: זיהוי דיבור ותרגום אוטומטיים עלולים לטעות.')}</p>}
      {!mp3 && left > 0 && <p class="small left-note" role="status" style="margin:0;color:var(--primary)">{left === 1 ? t('התרגום של משפט אחד לא היה מוכן, ולכן הוא לא נכלל.') : t('התרגום של %d משפטים לא היה מוכן, ולכן הוא לא נכלל.', left)}</p>}
      {downloaded && <p class="small muted downloaded-note" role="status" style="margin:0">{t('הקובץ נשמר בתיקיית ההורדות של הדפדפן. אם לא מצאת אותו, חפש בהיסטוריית ההורדות.')}</p>}
      {!downloaded && !mp3 && !blurred && !((job.words?.length ?? 0) > 0) && <p class="small muted review-note">{t('כדאי לצפות בסרטון לפני שמפרסמים.')}</p>}
      <div class="actions">
        <a class={'btn ' + (downloaded ? 'tonal' : 'primary') + ' download-btn'} href={url} download={name} style="text-decoration:none" onClick={() => setDownloaded(true)}><SaveIcon /> {downloaded ? t('הורד שוב') : t('הורד')}</a>
      </div>
      <div class="done-secondary">
        {canShare && (
          <button class="btn sec share-btn" onClick={() => navigator.share({ files: [file!], title: name }).catch(() => {})}><ShareIcon /> {t('שתף')}</button>
        )}
      {srt && !job.showsBleeps && !maskWarnedN && <a class="btn sec srt-link" href={srt} download={base + '.srt'} style="text-decoration:none"><SubtitlesIcon /> {t('שמור כתוביות (SRT)')}</a>}
      {/* Hiding the bleeped words is off, or a subtitle may show one: the file would show it, so it asks first (as the subtitles panel). */}
      {srt && (job.showsBleeps || maskWarnedN > 0) && (
        <button class="btn sec srt-link srt-shows" onClick={() => setSrtAsk(true)} title={job.showsBleeps ? t('ההסתרה כבויה: הקובץ יכלול את המילים המצופצפות כפי שהן') : t('הקובץ כמו בייצוא: המילים המצופצפות מוסתרות')}><SubtitlesIcon /> {job.showsBleeps ? t('שמור כתוביות (SRT, בלי הסתרה)') : t('שמור כתוביות (SRT)')}</button>
      )}
      </div>
      {srt && (job.showsBleeps || maskWarnedN > 0) && srtAsk && (
            <div class="confirm srt-ask" role="alertdialog" aria-label={job.showsBleeps ? t('לשמור SRT בלי הסתרה?') : t('לשמור SRT שאולי חושף מילה מצופצפת?')}>
              <span class="small">{job.showsBleeps ? t('קובץ ה-SRT יכלול את המילים המצופצפות כפי שהן. אל תפרסם אותו.') : maskWarnedN === 1 ? t('בכתובית אחת מופיעה מילה שאולי היא המילה המצופצפת, ולכן היא עלולה להיראות גם בקובץ ה-SRT. בדוק אותה לפני ששומרים. אל תפרסם את הקובץ.') : t('ב-%d כתוביות מופיעה מילה שאולי היא המילה המצופצפת, ולכן היא עלולה להיראות גם בקובץ ה-SRT. בדוק אותן לפני ששומרים. אל תפרסם את הקובץ.', maskWarnedN)}</span>
              <div class="row">
                <a class="btn small-btn danger-btn srt-ask-yes" href={srt} download={base + '.srt'} style="text-decoration:none" onClick={() => setSrtAsk(false)}>{t('שמור')}</a>
                <button class="btn ghost small-btn srt-ask-no" onClick={() => setSrtAsk(false)}>{t('ביטול')}</button>
              </div>
            </div>
      )}
      <div class="done-tertiary">
        {onEdit && <button class="btn ghost edit-saved" onClick={onEdit}>{t('ערוך')}</button>}
        <button class="btn ghost new-video" onClick={onNew}>{t('סרטון חדש')}</button>
      </div>
      </div>
    </main>
  )
}
