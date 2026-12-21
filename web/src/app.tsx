import { useEffect, useState } from 'preact/hooks'
import { lang, t } from './i18n'
import { theme } from './theme'
import type { Analysis } from './lib/types'
import { Editor, type EditorTab } from './ui/Editor'
import { Exporting, type ExportJob } from './ui/Exporting'
import { LockIcon, SettingsIcon } from './ui/icons'
import { loadProject, type ProjectPicture, type ProjectState } from './lib/projects'
import { cancelDeleteFor } from './lib/projectdelete'
import { takeShared } from './lib/share'
import { BETA } from './lib/channel'
import { BetaName } from './ui/Beta'
import { BatchQueue, BatchSetup } from './ui/Batch'
import { ModelDialogs, ModelToast } from './ui/Models'
import { Home } from './ui/Home'
import { Settings } from './ui/SettingsPage'
import { fullOpen } from './lib/orient'
import { loadTemplates } from './lib/templatestore'
import { running as batchRunning, version as batchVersion } from './lib/batch'
import './ui/templates-en'
import './ui/home-en'
import './ui/flow-en'
import { SpeechAsk } from './ui/SpeechUi'
import { CrashDialog } from './ui/ErrorReport'
import { releaseMedia } from './lib/mediarelease'
import { technical } from './lib/errors'
import { takeInterrupted } from './lib/crashmark'
import { crumbText, orphanCrumb, takeCrumb } from './lib/breadcrumb'
import { lowMemoryDevice, noteKilled } from './lib/lowmem'

type Screen =
  | { name: 'home'; error?: string; details?: string }
  | { name: 'editor'; file: File; analysis: Analysis; thumbs: (string | null)[]; info: string; tab?: EditorTab; project?: { id: string; state: ProjectState | null; picture: ProjectPicture | null; name?: string } }
  | { name: 'batchSetup' }
  | { name: 'batch' }

export function App() {
  // A page the browser closed in the middle of finding faces (WebKit does it silently when a tab uses too much memory) starts here: the home screen says so.
  const [screen, setScreen] = useState<Screen>(() => {
    // The tab's note, or (when the tab's storage was lost) the breadcrumb of a page that is gone: both mean the browser closed the page under a detection.
    const note = takeInterrupted()
    // (The breadcrumb must be of that very run; and a record with no note is a closed page only on a low-memory device: on a computer or an Android phone a quit with no pagehide, or a second tab's record, is not a kill.)
    let crumb = note ? takeCrumb() : lowMemoryDevice() ? orphanCrumb() : null
    if (note && crumb && Math.abs(crumb.at - note.at) > 10_000) crumb = null
    const n = note ?? (crumb ? { at: crumb.at, mode: crumb.mode, mb: crumb.mb } : null)
    if (!n) return { name: 'home' }
    const where = crumb ? crumbText(crumb) : 'no breadcrumb was kept'
    // Subtitles (an iPhone or iPad only): the same, said for the subtitles; the face detection's level is not touched.
    if (n.mode === 'speech') {
      return { name: 'home', error: t('הדפדפן סגר את הדף באמצע יצירת הכתוביות, כנראה כי נגמר הזיכרון במכשיר. סגור לשוניות ואפליקציות אחרות, השאר את המסך דלוק ונסה שוב. אם זה חוזר, נסה סרטון קצר יותר.'), details: technical(`subtitles interrupted: the page was closed while they ran (${n.mb} MB video, started ${new Date(n.at).toISOString()})\n${where}`, 'page closed by the browser') }
    }
    // The next detections on this device use the lighter, low-memory pass until some end well (lib/lowmem.ts).
    noteKilled()
    return { name: 'home', error: t('הדפדפן סגר את הדף באמצע זיהוי הפנים, כנראה כי נגמר הזיכרון במכשיר. סגור לשוניות ואפליקציות אחרות, השאר את המסך דלוק ונסה שוב: הפעם הזיהוי יעבוד בהגדרה קלה יותר, וזה יסומן כזיהוי חלקי. אם זה חוזר, נסה סרטון קצר יותר או ברזולוציה נמוכה יותר.'), details: technical(`face detection interrupted: the page was closed while it ran (${n.mode}, ${n.mb} MB video, started ${new Date(n.at).toISOString()})\n${where}`, 'page closed by the browser') }
  })
  // Exporting keeps the editor (and everything in it) underneath, for "back to editing".
  const [job, setJob] = useState<ExportJob | null>(null)
  // Re-render on a change of language or theme.
  useEffect(() => { loadTemplates() }, [])
  // A new screen starts at its top (the home screen is long on a phone: a tap on a tool low down must not open the editor scrolled).
  useEffect(() => { window.scrollTo(0, 0) }, [screen.name, job !== null])
  void batchVersion.value
  void lang.value
  void theme.value

  const supported = () => {
    // A batch is working in the workers: another video waits for it (as in the app).
    if (batchRunning()) {
      setScreen({ name: 'home', error: t('אצווה רצה כרגע. אפשר להמשיך כשהיא תסתיים.') })
      return false
    }
    if ('VideoDecoder' in window && 'VideoEncoder' in window) return true
    setScreen({ name: 'home', error: t('הדפדפן הזה לא תומך בעיבוד וידאו (WebCodecs). נסה Chrome, Edge או Safari מעודכנים.') })
    return false
  }
  // A project opened again: the video and what was done to it, from the browser's storage.
  const openProject = async (id: string) => {
    if (!supported()) return
    // A delete of it waiting for its Undo is cancelled first: the editor saves into these records.
    cancelDeleteFor(id)
    const p = await loadProject(id).catch(() => null)
    if (!p) { setScreen({ name: 'home', error: t('לא ניתן לפתוח את הפרויקט') }); return }
    const analysis = p.state?.analysis ?? { times: new Float64Array(0), width: 0, height: 0, fps: 30, tracks: [] }
    if (!analysis.width) {
      const size = await videoSize(p.file)
      if (!size) { setScreen({ name: 'home', error: t('לא ניתן לפתוח את הפרויקט') }); return }
      analysis.width = size[0]
      analysis.height = size[1]
    }
    setScreen({ name: 'editor', file: p.file, analysis, thumbs: [], info: p.state?.detectInfo ?? '', project: { id, state: p.state, picture: p.picture, name: p.meta.name } })
  }
  // For the tests, on localhost only: opens a project as a tap on its card does.
  try { if (location.hostname === 'localhost') (window as any).__onitOpenProject = openProject } catch {}
  // A video picked (the home screen's button, a dropped file, a shared one): the editor opens at once, no questions and no face detection first.
  // Faces are looked for only when the person turns blur on there (Faces), or applies a template with blur: in the background.
  const pick = (file: File) => { void openVideo(file) }
  // A video shared to the installed app (from the gallery), or opened with it (a file handler).
  useEffect(() => {
    if (new URLSearchParams(location.search).has('shared')) {
      history.replaceState(null, '', location.pathname)
      takeShared().then((f) => { if (f) pick(f) })
    }
    ;(window as any).launchQueue?.setConsumer?.(async (p: { files?: FileSystemFileHandle[] }) => {
      const h = p.files?.[0]
      if (h) pick(await h.getFile())
    })
  }, [])
  // A video from the home screen: straight to the editor (faces can be found from there).
  const openVideo = async (file: File) => {
    if (!supported()) return
    const size = await videoSize(file)
    if (!size) {
      setScreen({ name: 'home', error: t('לא ניתן לפתוח את הסרטון') })
      return
    }
    setScreen({ name: 'editor', file, analysis: { times: new Float64Array(0), width: size[0], height: size[1], fps: 30, tracks: [] }, thumbs: [], info: '' })
  }

  return (
    <div class={'app' + (screen.name === 'home' && !job ? ' on-home' : '')}>
      <Header />
      <SpeechAsk />
      <ModelDialogs />
      {!fullOpen.value && <ModelToast />}
      <CrashDialog />
      {screen.name === 'home' && !job && <Home onPick={pick} onProject={openProject} onBatch={() => { if (supported()) setScreen({ name: 'batchSetup' }) }} onQueue={() => setScreen({ name: 'batch' })} error={screen.error} details={screen.details} />}
      {screen.name === 'batchSetup' && !job && <BatchSetup onBack={() => setScreen({ name: 'home' })} onStarted={() => setScreen({ name: 'batch' })} />}
      {screen.name === 'batch' && !job && <BatchQueue onHome={() => setScreen({ name: 'home' })} onCheck={(id) => { void openProject(id) }} />}
      {screen.name === 'editor' && (
        <Editor
          key={screen.project?.id ?? screen.file.name + screen.file.size + screen.file.lastModified}
          file={screen.file}
          analysis={screen.analysis}
          thumbs={screen.thumbs}
          info={screen.info}
          initialTab={screen.tab}
          hidden={job !== null}
          onExport={setJob}
          onClose={() => setScreen({ name: 'home' })}
          project={screen.project}
        />
      )}
      {job && (
        <Exporting
          job={job}
          onBack={() => setJob(null)}
          onNew={() => { setJob(null); setScreen({ name: 'home' }) }}
        />
      )}
    </div>
  )
}

function Header() {
  const [open, setOpen] = useState(false)
  // The phone editor has no header of its own (its top bar has a settings button that asks for this sheet).
  useEffect(() => {
    const on = () => setOpen(true)
    addEventListener('onit:settings', on)
    return () => removeEventListener('onit:settings', on)
  }, [])
  return (
    <>
    <header class="top">
      <div class="brand">
        <img class="logo light" src="icons/logo-light.png" alt="" />
        <img class="logo dark" src="icons/logo-dark.png" alt="" />
        <div class="grow">
          <h1>ONIT{BETA && <BetaName />}</h1>
          <p class="tag"><LockIcon size={14} /> {t('הכל מעובד על המכשיר. שום דבר לא עולה לרשת.')}</p>
        </div>
      </div>
      <button class="icon-btn settings-btn" onClick={() => setOpen(true)} aria-label={t('הגדרות')} title={t('הגדרות')}><SettingsIcon /></button>
    </header>
    {open && <Settings onClose={() => setOpen(false)} />}
    </>
  )
}

/** The video's displayed size, from the browser's own player (no decoding needed). */
function videoSize(file: File): Promise<[number, number] | null> {
  return new Promise((resolve) => {
    const v = document.createElement('video')
    const url = URL.createObjectURL(file)
    const done = (r: [number, number] | null) => { URL.revokeObjectURL(url); releaseMedia(v); resolve(r) }
    v.preload = 'metadata'
    v.muted = true
    v.onloadedmetadata = () => done(v.videoWidth > 0 ? [v.videoWidth, v.videoHeight] : null)
    v.onerror = () => done(null)
    v.src = url
  })
}
