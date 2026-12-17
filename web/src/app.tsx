import { useEffect, useState } from 'preact/hooks'
import { lang, t } from './i18n'
import { palette, theme } from './theme'
import type { Analysis } from './lib/types'
import { Editor, type EditorTab } from './ui/Editor'
import { Exporting, type ExportJob } from './ui/Exporting'
import { LockIcon, SettingsIcon } from './ui/icons'
import { DEFAULT_LOOK } from './lib/types'
import { NO_WATERMARK } from './lib/watermark'
import { DEFAULT_SUB_STYLE } from './lib/subtitles'
import { DEFAULT_EXPORT } from './lib/exportopts'
import { loadProject, type ProjectPicture, type ProjectState } from './lib/projects'
import { takeShared } from './lib/share'
import { BETA } from './lib/channel'
import { BetaLogo, BetaName, BetaNote } from './ui/Beta'
import { BatchQueue, BatchSetup } from './ui/Batch'
import { ModelDialogs, ModelToast } from './ui/Models'
import { Home, type Tool } from './ui/Home'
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

type Screen =
  | { name: 'home'; error?: string; details?: string }
  | { name: 'editor'; file: File; analysis: Analysis; thumbs: (string | null)[]; info: string; tab?: EditorTab; project?: { id: string; state: ProjectState | null; picture: ProjectPicture | null; name?: string } }
  | { name: 'batchSetup' }
  | { name: 'batch' }

export function App() {
  // A page the browser closed in the middle of finding faces (WebKit does it silently when a tab uses too much memory) starts here: the home screen says so.
  const [screen, setScreen] = useState<Screen>(() => {
    const n = takeInterrupted()
    if (!n) return { name: 'home' }
    return { name: 'home', error: t('הדפדפן סגר את הדף באמצע זיהוי הפנים, כנראה כי נגמר הזיכרון במכשיר. סגור לשוניות ואפליקציות אחרות, השאר את המסך דלוק ונסה שוב. אם זה חוזר, נסה סרטון קצר יותר או ברזולוציה נמוכה יותר.'), details: technical(`face detection interrupted: the page was closed while it ran (${n.mode}, ${n.mb} MB video, started ${new Date(n.at).toISOString()})`, 'page closed by the browser') }
  })
  // Exporting keeps the editor (and everything in it) underneath, for "back to editing".
  const [job, setJob] = useState<ExportJob | null>(null)
  // Re-render on a change of language, theme or palette.
  useEffect(() => { loadTemplates() }, [])
  // A new screen starts at its top (the home screen is long on a phone: a tap on a tool low down must not open the editor scrolled).
  useEffect(() => { window.scrollTo(0, 0) }, [screen.name, job !== null])
  void batchVersion.value
  void lang.value
  void theme.value
  void palette.value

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
  // A video picked (the home screen's button, a dropped file, a shared one): the editor opens at once, no questions and no face detection first.
  // Faces are looked for only when the person turns blur on there (Faces), or applies a template with blur: in the background.
  const pick = (file: File) => { void pickTool(file, undefined) }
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
  // A tool from the home screen: straight to the editor (faces can be found from there).
  const pickTool = async (file: File, tab: Tool | undefined) => {
    if (!supported()) return
    if (tab === 'mp3') {
      setJob({ file, times: new Float64Array(0), tracks: [], look: DEFAULT_LOOK, width: 0, height: 0, sfx: [], watermark: NO_WATERMARK, cues: [], subStyle: DEFAULT_SUB_STYLE, voice: null, anonymize: false, cuts: [], options: { ...DEFAULT_EXPORT, format: 'mp3' }, standalone: true })
      return
    }
    const size = await videoSize(file)
    if (!size) {
      setScreen({ name: 'home', error: t('לא ניתן לפתוח את הסרטון') })
      return
    }
    setScreen({ name: 'editor', file, analysis: { times: new Float64Array(0), width: size[0], height: size[1], fps: 30, tracks: [] }, thumbs: [], info: '', tab: tab as EditorTab | undefined })
  }

  return (
    <div class={'app' + (screen.name === 'home' && !job ? ' on-home' : '')}>
      <Header />
      <SpeechAsk />
      <ModelDialogs />
      {!fullOpen.value && <ModelToast />}
      <CrashDialog />
      {screen.name === 'home' && !job && <Home onPick={pick} onTool={pickTool} onProject={openProject} onBatch={() => { if (supported()) setScreen({ name: 'batchSetup' }) }} onQueue={() => setScreen({ name: 'batch' })} error={screen.error} details={screen.details} />}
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
        {BETA ? <BetaLogo /> : (
          <>
            <img class="logo light" src="icons/logo-light.png" alt="" />
            <img class="logo dark" src="icons/logo-dark.png" alt="" />
          </>
        )}
        <div class="grow">
          <h1>ONIT{BETA && <BetaName />}</h1>
          <p class="tag"><LockIcon size={14} /> {t('הכל מעובד על המכשיר. שום דבר לא עולה לרשת.')}</p>
          {BETA && <BetaNote />}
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
