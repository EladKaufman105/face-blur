import type { ComponentChildren } from 'preact'
import { releaseMedia } from '../lib/mediarelease'
import { useEffect, useLayoutEffect, useMemo, useRef, useState } from 'preact/hooks'
import { BETA, storageKey } from '../lib/channel'
import { t, duration, lang } from '../i18n'
import { BlurRenderer, ellipseFor, type Ellipse } from '../lib/renderer'
import type { Found } from '../lib/finaltracks'
import { trackBoxes } from '../lib/boxes'
import { frameAt, loadLook, saveLook, trackBox, type Analysis, type BlurMode, type Look, type Track } from '../lib/types'
import type { ExportJob } from './Exporting'
import { TemplateIcon, AddIcon, BackIcon, ChevronDownIcon, ChevronUpIcon, ChevronLeftIcon, ChevronRightIcon, CloseIcon, FullscreenIcon, FullscreenExitIcon, EyeOffIcon, TuneIcon, VisibleIcon, EditLineIcon, FacesLineIcon, PictureLineIcon, SafeAreaIcon, SettingsIcon, PauseIcon, PlayIcon, RedoIcon, SaveIcon, SoundLineIcon, SubsLineIcon, UndoIcon, MoreIcon, PeopleIcon, MergeIcon, RefreshIcon } from './icons'
import { ActionItem, PanelActions, PanelPair, PanelPrimary } from './PanelButtons'
import { FRAME, Timeline, packFaceRows } from './Timeline'
import { addPeopleTo, separateOff, settleAlone, unchangedGroups, mergePeople, peopleOf, splitOut, unmerge, type Person } from '../lib/reid'
import { modelSize } from '../lib/modelstore'
import { IDENTITY_BYTES, groupWithDetection, identityWanted, mayFetchIdentity } from '../lib/identity'
import { cancel as cancelModel, jobs as modelJobs, net } from '../lib/modeldl'
import { giveUpHebrew } from '../lib/hebrewoffer'
import { tasks, useTask } from '../lib/tasks'
import { useComputed } from '@preact/signals'
import { hiddenKind } from '../lib/linetranslate'
import { afterBleeps, showsTr, typedHidden } from '../lib/retranslate'
import { maskGate, worseThan, type MaskGate } from '../lib/retranslate'
import { useRetranslate } from './useRetranslate'
import { useLineTranslate, TargetAsk } from './LineTranslate'
import type { ReidMessage, ReidRequest } from '../workers/reid.worker'
import { trackLast } from '../lib/types'
import { BlurBar } from './BlurBar'
import { DeskAlerts, type DeskAlert } from './DeskAlerts'
import { CutBar } from './CutBar'
import { CueBar, CueSidePanel } from './CueBar'
import { NoticeToast } from './NoticeToast'
import { SafeZoneBar, SAFE_PILL_RESERVED } from './SafeZoneBar'
import { EditorBrand } from './EditorBrand'
import { appliesTo, easeOut, GLIDE_MS, mixZone, zoneOf, type Platform, type Zone } from '../lib/safezone'
import { drawSafeZone } from '../lib/safezonemock'
import { CutTab, wordSpan } from './CutTab'
import { addCuts, CutMap, cutTotal, skipTarget, uncut, type Range } from '../lib/cutmap'
import { isFiller } from '../lib/silence'
import { freshTrackId, idMarkOf } from '../lib/ids'
import { exportFaces } from '../lib/exportfaces'
import { applyFollow, boxNear, MAX_SCALE, MIN_SCALE, newTrack, setEnd, setStart, shift, split, type Box } from '../lib/tracks'
import type { FollowMessage, FollowRequest } from '../workers/follow.worker'
import { SfxScheduler, type SfxClip } from '../lib/sfx'
import { drawWatermark, normalizeWatermark, watermarkOn, type Watermark } from '../lib/watermark'
import { CleanupCard, SoundTab, SubtitlesTab, WatermarkTab, loadWatermark, type LostBleeps } from './EditorTabs'
import { ExportSheet } from './ExportSheet'
import { BackgroundCard, FrameCard, StabilizeCard, type PictureBusy } from './PictureTab'
import { maskAt, maskIndex, NO_BACKGROUND, type Background, type PeopleMasks } from '../lib/background'
import { ASPECT_RATIO, cropFraction, reframePath, steady, viewRect } from '../lib/camera'
import type { PictureMessage, PictureRequest } from '../workers/picture.worker'
import { createProject, saveProject, THUMB_STAMP, summarize, type ProjectPicture, type ProjectState } from '../lib/projects'
import { reserveCueIds, wordsToCues } from '../lib/subtitles'
import { speakerColor } from '../lib/speakers'
import { reserveClipIds } from './EditorTabs'
import { speechLine } from './SpeechUi'
import { cleanupOn, type Cleanup } from '../lib/cleanup'
import { loadExportOptions, saveExportOptions } from '../lib/exportopts'
import { Column, ChipTabs, PANEL_ID, subsOf, useDesk, deskColumns, deskShape, useNarrow, useTablet, useWideScreen } from './panels'
import { cueShow, handTimesAllowed, timingOf, type SubTiming } from '../lib/cueshow'
import { atShownTimes } from '../lib/shownexport'
import { mendedSpan, bleepRanges, cutCues, dropCutWords, cueAt, cueRoom, cueWi, maskCue, maskWarning, mergeCues, migrateCues, orphansKey, orphansOf, retimeCue, setWordCuts, shownText, splitCue, splitCueAtTime, approvalStamp, approved, typedTr, type Cue, type SubStyle, type Word } from '../lib/subtitles'
import { DEFAULT_SUB_STYLE, loadSubFont, normalizeStyle } from '../lib/substyle'
import { cueWordTimes, drawCue } from '../lib/subrender'
import { getFont } from '../lib/projects'
import { loadSfx, makeBuffer, sfxName } from '../lib/sfx'
import type { VoiceFx } from '../lib/voice'
import type { AudioMessage, AudioRequest } from '../workers/audio.worker'
import { applyTemplate, currentSettings, exportOptionsOf, hasProcessing, savedLanguage, styleOf, type Template, type TemplateSettings } from '../lib/template'
import { Aborted, dropDetector, findFaces, findPauses, prepareDetector, StepError, transcribe } from '../lib/templaterun'
import { clearAnalysis, clearAnalysisIf, installAnalysisMark, markAnalysis } from '../lib/crashmark'
import { isMemoryError } from '../lib/memerr'
import { useWakeLock } from '../lib/wakelock'
import { AnalysisStatsPanel, type VideoFacts } from './AnalysisStatsPanel'
import type { AnalysisStats } from '../lib/analysis-stats'
import { translateCues, translateNote, canTranslate } from '../lib/translate'
import { releaseSpeechForExport, speechEnvelope } from '../lib/speech'
import { SaveTemplate } from './SaveTemplate'
import { DetectionNotice, NoticeWhy, noticeLine, useShortScreen, type NoticeKind } from './DetectionNotice'
import { AlertStrip, type AlertItem } from './AlertStrip'
import { useSqueeze } from '../lib/squeeze'
import { previewSide } from '../lib/previewsize'
import { RerunAsk, RerunSheet } from './RerunSheet'
import { StatusStrip, type BlurStatus } from './StatusStrip'
import { blursFaces, TemplateSheet } from './TemplateSheet'
import { NORMAL_DETECT, DetectControls, detectSummary, type DetectChoice } from './DetectControls'
import { holes, nextPlace, stillThere, unseen } from '../lib/holes'
import { isPartial } from '../lib/lowconf'
import { modeOf } from '../lib/sensitivity'
import { mergeFlags, mergeRerun, resample, RERUN_KEY, sameFrames, type RerunMode } from '../lib/rerun'
import { getChoice, rememberChoice } from '../lib/choices'
import { killedCount, lowMemory } from '../lib/lowmem'
import { allowRotate, backToPortrait, fullOpen, gateShown } from '../lib/orient'
import { ModelToast } from './Models'
import { SHEET, SNAP_NAME, timelineFull, alertMax, densityFor, keepSnap, keptSnap, keyboardLayout, nearest, sheetFlag, sheetLayout, snapHeight, snapsOf, tlHeight, type Density, type SheetLayout, type SheetSnap } from '../lib/sheet'
import { AmountRow, fitSeg, WarnBox } from './controls'

type Props = {
  file: File
  analysis: Analysis
  thumbs: (string | null)[]
  info: string
  onExport: (job: ExportJob) => void
  onClose: () => void
  initialTab?: EditorTab
  hidden?: boolean
  /** A project opened again (its id and what was saved), or none: a new one is made. */
  project?: { id: string; state: ProjectState | null; picture: ProjectPicture | null; /** The project's name, as the home list shows it. */ name?: string }
}

export type EditorTab = 'faces' | 'edit' | 'picture' | 'subs' | 'sound'

/** The five groups of tools, in the order of the work, each with its one fixed color (styles.css's --c-*), keys 1 to 5. The watermark is the Picture group's third tab. */
const GROUPS: [EditorTab, string, (p: { size?: number }) => any, string][] = [
  ['faces', 'פנים', FacesLineIcon, 'var(--c-faces)'],
  ['edit', 'עריכה', EditLineIcon, 'var(--c-edit)'],
  ['picture', 'תמונה', PictureLineIcon, 'var(--c-picture)'],
  ['subs', 'כתוביות', SubsLineIcon, 'var(--c-subs)'],
  ['sound', 'סאונד', SoundLineIcon, 'var(--c-sound)'],
]

/** What undo and redo move between: the blurs and the ones turned off, the sounds, the subtitles, the cuts. */
type Snap = { an: Analysis; off: Set<number>; sfx: SfxClip[]; cues: Cue[]; words: Word[]; bleeped: Set<number>; tracks: Track[]; cuts: Range[]; analyzed: boolean }

/** A key for frame [k]'s mask of [m] (a new pass gives new keys): the renderer uploads a mask once. */
const maskGens = new WeakMap<PeopleMasks, number>()
let maskGen = 0
function maskKey(m: PeopleMasks, k: number): string {
  let g = maskGens.get(m)
  if (g === undefined) { g = ++maskGen; maskGens.set(m, g) }
  return g + ':' + k
}

/** Width of a new blur when there's no face under the tap, in frame widths (as in the app). */
const NEW_BLUR = 0.12
/** The preview's long side in px: a 4K phone video is drawn at this size, not whole (three 4K canvases and a 33 MB upload a frame stall a phone). */
/** While the video plays, the rest of the editor (the clock, the cue lists, the panels) learns its time this often; the picture and the timeline's playhead follow every frame. */
const TIME_TICK_MS = 100
/** A playing video that shows no progress (neither its time nor a decoded frame) for this long has stalled; a 4K clip gets longer (a phone's decoder takes seconds to start one). */
const STALL_MS = 5000
const STALL_BIG_MS = 10000
/** A frame that stays gone this long shows the small "loading" pill (a seek or a slow 4K frame is shorter). */
const LOADING_MS = 400
/** A paused picture whose frame stays gone this long (the browser let go of the decoder) loads the video again by itself. */
const GONE_MS = 3000
/** A reload that has made no frame in this long is tried again, after a pause that grows (RELOAD_BACKOFF_MS), up to RELOAD_TRIES times; then the person is asked. */
const RELOAD_WAIT_MS = 8000
const RELOAD_BACKOFF_MS = [1500, 4000, 10000]
const RELOAD_TRIES = 4
/** A playing video that stalls again and again is loaded again this many times by itself, then paused and said so. */
const STALL_REVIVES = 2
/** While the faces are found the preview is drawn at most this often (about 15 a second): the video plays on, its sound and time too, but the detection keeps the phone's cores and GPU. A frame not drawn leaves the picture before it. */
const DETECT_DRAW_MS = 66
/** For the tests, on localhost only: a page that sets window.__onitFailPreview makes the preview renderer fail; __onitStallMs, __onitGoneMs, __onitReloadMs and __onitBackoffMs shorten the waits. */
const hook = (name: string): number | null => (location.hostname === 'localhost' && typeof (window as any)[name] === 'number' ? (window as any)[name] : null)
/** A test counter on the page (renders of the editor, frames drawn): only on localhost. */
const count = (name: string) => { if (location.hostname === 'localhost') { const w = window as any; w[name] = (w[name] | 0) + 1 } }
const testHooks = { stallMs: (big: boolean): number => hook('__onitStallMs') ?? (big ? STALL_BIG_MS : STALL_MS), goneMs: (): number => hook('__onitGoneMs') ?? GONE_MS, reloadMs: (): number => hook('__onitReloadMs') ?? RELOAD_WAIT_MS, backoff: (n: number): number => hook('__onitBackoffMs') ?? RELOAD_BACKOFF_MS[Math.min(n, RELOAD_BACKOFF_MS.length - 1)], detectDrawMs: (): number => hook('__onitDetectDrawMs') ?? DETECT_DRAW_MS, failPreview: () => location.hostname === 'localhost' && (window as any).__onitFailPreview === true }

/** What a tap does while a blur is added by hand. The licence-plate line goes when the hint would take over about a quarter of the video. */
function AddHint() {
  const ref = useRef<HTMLDivElement>(null)
  useLayoutEffect(() => {
    const el = ref.current!, view = el.closest('.screen')!.querySelector<HTMLElement>('.view')!
    const fit = () => { el.classList.remove('short'); el.classList.toggle('short', el.scrollHeight > view.clientHeight * 0.27) }
    const watch = new ResizeObserver(fit)
    watch.observe(view)
    fit()
    return () => watch.disconnect()
  }, [])
  return <div class="screen-hint" ref={ref}>{t('הקש על הסרטון במקום שצריך לטשטש')}<small>{t('גם ללוחית רישוי')}</small></div>
}

export function Editor({ file, analysis, thumbs: thumbs0, info, onExport, onClose, initialTab: initTab, hidden = false, project }: Props) {
  count('__onitRenderCount')
  const initialTab: EditorTab = initTab ?? 'faces'
  // A project opened again starts as it was left.
  const saved = project?.state ?? null
  useMemo(() => {
    if (saved) { reserveCueIds(saved.cues); reserveClipIds(saved.sfx) }
  }, [])
  // Opened from a tool on the home screen, faces aren't found yet; they can be, from here.
  const [an, setAn] = useState(saved?.analysis ?? analysis)
  const [tracks, setTracks] = useState<Track[]>(saved?.tracks ?? analysis.tracks)
  // Blur ids are never reused in a project (as the app's): the highest id there has been, so a blur added after one was deleted gets a new id
  // and can never inherit what the deleted one had (its crops for grouping, a person).
  const idMark = useRef(0)
  idMark.current = Math.max(idMark.current, Number.isFinite(saved?.idMark) ? saved!.idMark! : 0, idMarkOf(tracks, saved?.analysis?.reidPlan ?? analysis.reidPlan ?? [], saved?.off ?? []))
  const freshId = (ts: Track[]) => { const id = freshTrackId(ts, idMark.current, state.current.off); idMark.current = id + 1; return id }
  const [thumbOf, setThumbOf] = useState<Map<number, string | null>>(() => new Map(saved?.thumbs ?? analysis.tracks.map((tr, k): [number, string | null] => [tr.id, thumbs0[k] ?? null])))
  const [detectInfo, setDetectInfo] = useState(saved?.detectInfo ?? info)
  // Faces searched for (a video opened from a tool has frame times only once a blur is added).
  const [analyzed, setAnalyzed] = useState(saved?.analyzed ?? analysis.times.length > 0)
  const { times, width: W, height: H } = an
  /** The preview is drawn at the size the picture fills on the screen (at most 1280 px on its long side, and 2 px for each CSS pixel: see previewSide; a 4K frame is never drawn on canvases of its own size); its coordinates stay the video's (W x H), scaled by PS. */
  const [viewW, setViewW] = useState(0)
  // (Not measured yet, or hidden with no width: the last width it had, else the window's: never the biggest size for a box nobody has seen.)
  const lastViewW = useRef(0)
  if (viewW > 0) lastViewW.current = viewW
  const boxW = viewW || lastViewW.current || innerWidth
  const PS = Math.min(1, previewSide(Math.max(boxW, (boxW * H) / Math.max(W, 1)), devicePixelRatio) / Math.max(W, H, 1))
  const PW = Math.max(1, Math.round(W * PS)), PH = Math.max(1, Math.round(H * PS))
  const [selected, setSelected] = useState<number | null>(null)
  const [adding, setAdding] = useState(false)
  const [following, setFollowing] = useState<{ id: number; progress: number } | null>(null)
  const [cuts, setCuts] = useState<Range[]>(saved?.cuts ?? [])
  const [cutStart, setCutStart] = useState<number | null>(null)
  const [cutBusy, setCutBusy] = useState(false)
  const [notice, setNotice] = useState<string | null>(null)
  // "Run detection again": its sheet, the question about the blurs there (with the detection chosen), the progress (0..1) and the toast with Undo.
  const [rerunSheet, setRerunSheet] = useState(false)
  /** The detection the Faces panel starts (its mode and caution; a template's, when it brings its own). */
  const [detectChoice, setDetectChoice] = useState<DetectChoice>(NORMAL_DETECT)
  const [tplSheet, setTplSheet] = useState(false)
  const autoStarted = useRef(false)
  // The detection's live numbers for the stats panel (a tap on its percentage; ?debug opens it from the start), the same-person grouping, and why it failed (blur is then NOT on: said in the strip until it runs).
  const [detStats, setDetStats] = useState<AnalysisStats | null>(null)
  const [detVideo, setDetVideo] = useState<VideoFacts | null>(null)
  // Which of the engine's two preparation steps the run is at (0: not heard yet).
  const [detStep, setDetStep] = useState(0)
  const [detGrouping, setDetGrouping] = useState<number | null>(null)
  /** Ends only the grouping step of the running detection (Cancel while it compares faces): the faces found stay, ungrouped. */
  const skipGrouping = useRef<(() => void) | null>(null)
  const runGroups = useRef(false)
  const [detDebug, setDetDebug] = useState(() => new URLSearchParams(location.search).has('debug'))
  const [detFail, setDetFail] = useState<string | null>(null)
  /** The person asked for face blur (a detection was started) and it has not finished: kept in the project, so a reopened project (or one the browser closed under a running detection) says the faces are NOT blurred instead of looking as if blur was never on. Cleared only by the person's own "No face blur": a cancelled or failed detection keeps it. */
  const [blurWanted, setBlurWanted] = useState(saved?.blurWanted ?? false)
  /** The "check these faces" notice of a lighter detection was closed (never an edit of the undo history; a new detection takes it back). */
  const [checkDone, setCheckDone] = useState(saved?.checkDone ?? false)
  /** The "protected" line was thrown away (never an edit of the undo history; a new detection brings it back). It hides that line only. */
  const [okDone, setOkDone] = useState(saved?.okDone ?? false)
  /** The suspected holes gone to, or closed (groups of their keys, lib/holes.ts); a new detection takes them back. */
  const [seenHoles, setSeenHoles] = useState<number[][]>(saved?.seenHoles?.filter(Array.isArray) ?? [])
  /** The suspected hole gone to last. */
  const holeAt = useRef(-1)
  /** The detection running now (what a template that brings its own can compare with), and whether the person (not a restart or leaving) stopped it. */
  const runChoice = useRef<DetectChoice | null>(null)
  const userStop = useRef(false)
  const detStarted = useRef(0)
  /** The one-time hint on a phone: where the tools are. Gone for good once it is dismissed or a group is opened. */
  const HINT = storageKey('hint.tools')
  const [hint, setHint] = useState(() => { if (project) return false; try { return localStorage.getItem(HINT) !== '1' } catch { return true } })
  const dismissHint = () => { setHint(false); try { localStorage.setItem(HINT, '1') } catch {} }
  const [rerunAsk, setRerunAsk] = useState<DetectChoice | null>(null)
  const [rerunProgress, setRerunProgress] = useState<number | null>(null)
  // The detection caveats the person closed (the card or the alert line): gone from the editor then; the export sheet's footer still shows each before the export.
  const [closedNotes, setClosedNotes] = useState<NoticeKind[]>([])
  const toggleNote = (k: NoticeKind, close: boolean) => setClosedNotes((c) => (close ? [...c.filter((x) => x !== k), k] : c.filter((x) => x !== k)))
  const [rerunToast, setRerunToast] = useState<{ text: string; token: number } | null>(null)
  // The snackbar goes where it covers nothing that matters: above the alert strip and the sheet; where there is no room there (a short screen), over the sheet's body at the
  // bottom edge; and where even that would cover the status strip, the hint, the picture (with its "Original" badge and cover) or an alert row, the existing toast says it instead.
  const [snackLift, setSnackLift] = useState<number | null>(null)
  useEffect(() => {
    if (!rerunToast) { setSnackLift(null); return }
    const SNACK_H = 48
    const rect = (e: Element) => e.getBoundingClientRect()
    const measure = () => {
      const avoid = [...document.querySelectorAll('.status-strip, .first-hint, .view, .view .orig-badge, .view .preview-cover, .view .preview-stalled, .notes .preview-stalled, .alert-strip, .alert-row')].map(rect).filter((r) => r.height > 0)
      const hits = (lift: number) => { const top = innerHeight - lift - SNACK_H, bottom = innerHeight - lift; return top < 0 || avoid.some((r) => top < r.bottom - 0.5 && bottom > r.top + 0.5) }
      const sheetTops = [...document.querySelectorAll('.editor.tsheet > .alert-strip, .editor.tsheet > .side')].map(rect).filter((r) => r.height > 0).map((r) => r.top)
      if (!sheetTops.length) { setSnackLift(null); return } // (Only the tool-sheet layout is arranged here; the others keep the bottom edge.)
      const edge = 8
      const above = Math.max(edge, Math.round(innerHeight - Math.min(...sheetTops) + 8))
      const lift = !hits(above) ? above : !hits(edge) ? edge : -1
      if (lift < 0) { setSnackLift(null); setNotice(rerunToast.text); setRerunToast(null); return }
      setSnackLift(lift)
    }
    measure()
    const id = setInterval(measure, 200)
    return () => clearInterval(id)
  }, [rerunToast])
  const rerunAbort = useRef<AbortController | null>(null)
  // Whether blur was already wanted when the run began (the step before the first detection keeps it).
  useEffect(() => () => rerunAbort.current?.abort(), [])
  // The face detector is made ahead (its files, the runtime, the sessions take a while on a phone) once the person shows they want face blur: the editor opened by the Face blur tool, or a tap on the Faces group. Never otherwise (nothing face-related loads for someone who only edits), and never reads the video.
  useEffect(() => {
    // (A low-memory device prepares it on a tap on the Faces group only (pickGroup below), and ends it 30 s after it is ready if no run took it: an editor that opened on the Faces panel and sits there holds no idle detector. The comment above is for the other devices.)
    if (initTab === 'faces' && !analyzedRef.current && !lowMemory()) prepareDetector()
    return dropDetector
  }, [])
  useEffect(() => {
    if (!rerunToast || gateShown.value) return
    const id = setTimeout(() => setRerunToast(null), 6000)
    return () => clearTimeout(id)
  }, [rerunToast, gateShown.value])
  // The sound's cleanup: noise, a clearer voice, the networks' loudness (measured once).
  const [denoise, setDenoise] = useState(saved?.denoise ?? 0)
  const [enhance, setEnhance] = useState(saved?.enhance ?? false)
  const [loudOn, setLoudOn] = useState(saved?.loud ?? false)
  /** The gain to the networks' loudness, as measured on the cleaned sound (null until it is). */
  const [loudGain, setLoudGain] = useState<number | null>(null)
  const clean: Cleanup = useMemo(() => ({ denoise, enhance, loud: loudOn }), [denoise, enhance, loudOn])
  const [exportOpen, setExportOpen] = useState(false)
  const [exportOpts, setExportOpts] = useState(() => ({ ...loadExportOptions(), aspect: saved?.aspect ?? 'original' }))
  const [srcInfo, setSrcInfo] = useState<{ codec: string; fps: number; bitrate: number; audioBitrate: number; hdr: boolean } | null>(null)
  // The safe zone, a view aid: where a short-video platform's own screens cover a vertical frame (drawn here only, never exported).
  const safeAvailable = appliesTo(exportOpts.aspect, W, H)
  // On or off for good once chosen: kept with the project, and it stays on while the chooser is out of the way (a panel open on a phone) until it is turned off.
  const [safeOn, setSafeOn] = useState(saved?.safe?.on ?? false)
  // The guides' menu (platform, mirror, close) over the video: it opens with the guides and can be closed with them staying on; only the grid button turns them off.
  const [safeMenu, setSafeMenu] = useState(saved?.safe?.on ?? false)
  const toggleGuides = () => { if (safeOn) { setSafeOn(false); setSafeMenu(false) } else { setSafeOn(true); setSafeMenu(true) } }
  // The phone bar's overflow menu (guides, view, template, settings).
  const [moreOpen, setMoreOpen] = useState(false)
  const [morePos, setMorePos] = useState<{ top: number; left?: number; right?: number }>({ top: 56 })
  const moreBtn = useRef<HTMLButtonElement>(null)
  /** The zone mirrored, for an app in a right-to-left language (the button column at the left). */
  const [safeMirror, setSafeMirror] = useState(saved?.safe?.mirrored ?? false)
  /** The blur view (as the app's): the real blur in the player, or outlines only (to see the faces under it). Only here, never in the export. */
  const [blurView, setBlurView] = useState(true)
  // With no blur left the switch goes (it shows only with blurs): the next blur starts on the real blur again.
  useEffect(() => { if (tracks.length === 0 && !blurView) setBlurView(true) }, [tracks.length, blurView])
  const [safePlatform, setSafePlatform] = useState<Platform>(() => { const k = saved?.safe?.platform; if (k === 'tiktok' || k === 'reels' || k === 'shorts') return k; try { const p = localStorage.getItem(storageKey('safezone.platform')); return p === 'reels' || p === 'shorts' ? p : 'tiktok' } catch { return 'tiktok' } })
  const safe = useRef<{ platform: Platform; from: Zone; at: number }>({ platform: safePlatform, from: zoneOf(safePlatform), at: -1e9 })
  // The picture tools: the camera's motion, the cuts and the people (from one pass over the video).
  const [picture, setPicture] = useState<ProjectPicture | null>(project?.picture ?? null)
  const [picBusy, setPicBusy] = useState<PictureBusy>(null)
  const [background, setBackground] = useState<Background>(saved?.background ?? NO_BACKGROUND)
  const [steadyLevel, setSteadyLevel] = useState(saved?.steady ?? 0)
  const bgImage = useRef<HTMLImageElement | null>(null)
  const steadied = useMemo(() => (picture && steadyLevel > 0 ? steady(picture.motion, picture.cuts, H / W, an.fps, steadyLevel) : null), [picture, steadyLevel, an.fps])
  const crop = useMemo(() => cropFraction(W, H, ASPECT_RATIO[exportOpts.aspect]), [exportOpts.aspect])
  const shotCuts = an.cuts ?? picture?.cuts ?? []
  const framePath = useMemo(
    () => (exportOpts.aspect !== 'original' && times.length ? reframePath(times.length, tracks, shotCuts, an.fps, crop[0], crop[1]) : null),
    [exportOpts.aspect, times, tracks, shotCuts, an.fps, crop],
  )
  const cutMap = useMemo(() => new CutMap(cuts), [cuts])
  const url = useMemo(() => URL.createObjectURL(file), [file])
  // How wide the exported frame is on screen: the safe zone's floating chooser is as wide as it (at most 122 px).
  const viewBox = useRef<HTMLDivElement>(null)
  useEffect(() => {
    const el = viewBox.current
    if (!el || typeof ResizeObserver === 'undefined') return
    const ro = new ResizeObserver(() => setViewW(el.clientWidth))
    ro.observe(el)
    setViewW(el.clientWidth)
    return () => ro.disconnect()
  }, [])
  // The full-screen preview: the video fills the screen as it will be exported (blurs, subtitles, cuts skipped), with no handles or outlines.
  const [full, setFull] = useState(false)
  const [chromeOn, setChromeOn] = useState(true)
  const screenBox = useRef<HTMLDivElement>(null)
  const exitNative = () => { try { const d = document as any; if (d.fullscreenElement) void d.exitFullscreen().catch(() => {}); else if (d.webkitFullscreenElement) d.webkitExitFullscreen?.() } catch {} }
  // Opening with the playhead in a cut: the preview is the export, which has no such time, so it shows the first kept time after it; the editor gets its time back on leaving (if nothing moved it since).
  const fullSnap = useRef<{ from: number; to: number } | null>(null)
  const openFull = () => {
    setChromeOn(true)
    setFull(true)
    fullSnap.current = null
    const v = video.current
    if (v && !cutMap.empty && cutMap.isCut(v.currentTime)) {
      const to = cutMap.snapKept(v.currentTime, v.duration, 1 / (an.fps > 0 ? Math.min(an.fps, 240) : 30))
      fullSnap.current = { from: v.currentTime, to }
      v.currentTime = to
    }
    // The Fullscreen API where there is one; the CSS fixed layout (.screen.fs) is the same picture where there is not.
    try { const el = screenBox.current as any; const r = el?.requestFullscreen ? el.requestFullscreen() : el?.webkitRequestFullscreen?.(); r?.then?.(allowRotate)?.catch?.(() => {}) } catch {}
  }
  // Leaving (by the button, Esc, or the browser's own exit from the native full screen): the editor's time comes back if the preview only
  // snapped out of a cut and nothing moved it. The snap is taken once, so a second way out finds nothing to restore.
  const leaveFull = () => {
    const v = video.current, sn = fullSnap.current
    fullSnap.current = null
    if (v && sn && v.paused && Math.abs(v.currentTime - sn.to) < 0.02) v.currentTime = sn.from
    setFull(false)
  }
  const closeFull = () => { leaveFull(); exitNative() }
  // The controls hide 2.5 s after the last touch while playing (paused, they stay).
  const idleTimer = useRef(0)
  const poke = () => { setChromeOn(true); clearTimeout(idleTimer.current); idleTimer.current = window.setTimeout(() => setChromeOn(false), 2500) }
  useEffect(() => {
    if (!full) return
    const onFs = () => { const d = document as any; if (!d.fullscreenElement && !d.webkitFullscreenElement) leaveFull() }
    // Esc leaves the CSS fallback too, whatever has the focus (the seek bar) and whatever the editor is doing.
    const onEsc = (e: KeyboardEvent) => { if (e.key === 'Escape') { e.stopPropagation(); closeFull() } }
    document.addEventListener('fullscreenchange', onFs)
    document.addEventListener('webkitfullscreenchange', onFs)
    window.addEventListener('keydown', onEsc, true)
    return () => { document.removeEventListener('fullscreenchange', onFs); document.removeEventListener('webkitfullscreenchange', onFs); window.removeEventListener('keydown', onEsc, true) }
  }, [full])
  // A phone may turn in the full-screen preview (the lock needs the native full screen where the browser has one: asked after it opens), and goes back upright on leaving.
  useEffect(() => {
    if (!full) return
    fullOpen.value = true
    allowRotate()
    return () => { fullOpen.value = false; backToPortrait() }
  }, [full])
  useEffect(() => () => URL.revokeObjectURL(url), [url])
  const video = useRef<HTMLVideoElement>(null)
  // The player is let go of when the editor goes (a new analysis or export decodes the same video): lib/mediarelease.ts.
  const playerEl = useRef<HTMLVideoElement | null>(null)
  useEffect(() => { if (video.current) playerEl.current = video.current })
  useEffect(() => () => releaseMedia(playerEl.current), [])
  const canvas = useRef<HTMLCanvasElement>(null)
  const overlay = useRef<HTMLCanvasElement>(null)
  const rings = useRef<HTMLCanvasElement>(null)
  const renderer = useRef<BlurRenderer | null>(null)
  const [off, setOff] = useState<Set<number>>(() => new Set(saved?.off ?? []))
  const [look, setLook] = useState<Look>(() => saved?.look ?? loadLook())
  const [playing, setPlaying] = useState(false)
  const [time, setTime] = useState(0)
  const [dur, setDur] = useState(times.length ? times[times.length - 1] : 0)
  const [tab, setTab] = useState<EditorTab>(initialTab)
  // On a phone the timeline and a group's panel share one place (as in the app): the timeline shows, and a group opens its panel in its place (a tool picked from the home screen opens its panel).
  // On a tablet a panel is always open beside the video (until its X); on a phone it opens in the timeline's place.
  const tabletMq = useTablet(), deskNow = useDesk()
  const tabletNow = tabletMq || deskNow
  const [panelOpenState, setPanelOpenState] = useState(initTab !== undefined || tabletNow)
  /** Speech, speakers or translation is running in the subtitles tab: it stays mounted (hidden) when another group is open, so the job goes on. */
  const [subsBusy, setSubsBusy] = useState(false)
  /** The subtitles tab was opened once: from then on it stays mounted (hidden when another group is open), so a job, its notice or its error is never lost. */
  const subsSeen = useRef(initTab === 'subs')
  /** Bleeped words the new subtitles had no word for: an alert in every group and a line in the export sheet, until dismissed or undone. */
  const [lost, setLost] = useState<LostBleeps | null>(null)
  /** An error came in the subtitles tab while another group was open: its group says so. */
  const [subsAlert, setSubsAlert] = useState(false)
  const subsTime = useRef(0)
  // A phone shows one sub-tool of the open group at a time (as the app does); a wide screen shows them all.
  const phone = useNarrow()
  const desk = deskNow
  // (A computer's detection notices are one line each in a short window, with a task's line up, or with alerts up.)
  const deskShort = useShortScreen(720)
  const anyTask = useComputed(() => tasks.value.length > 0)
  const tablet = tabletNow
  const wideScreen = useWideScreen()
  /** One group's panel at a time, its tools as chips, one top bar: a phone and a tablet (the page as before on a wider screen). */
  const narrow = phone || tablet
  /** The wide screen's compact top row (the site header gives way to the brand and settings in it). */
  const compact = wideScreen && !narrow
  // The phone's pinned stage and resizing tool sheet (lib/sheet.ts).
  const sheetOn = useMemo(sheetFlag, [])
  const sheet = sheetOn && phone && !tablet
  const edRef = useRef<HTMLElement>(null)
  const alertRef = useRef<HTMLDivElement>(null)
  const layoutRef = useRef<SheetLayout | null>(null)
  const [sheetSnap, setSheetSnap] = useState<SheetSnap>(initTab !== undefined ? keptSnap(null) : 'peek')
  const [availH, setAvailH] = useState(0)
  const [alertH, setAlertH] = useState(0)
  const [ctxH, setCtxH] = useState(0)
  // The status strip's and the first hint's real heights (their text may wrap on a narrow phone).
  const [stripH, setStripH] = useState(0)
  const [hintH, setHintH] = useState<number>(SHEET.hint)
  const [dragH, setDragH] = useState<number | null>(null)
  const [kbUp, setKbUp] = useState(false)
  /** On a phone with the sheet the panel is open when the sheet is not at peek; elsewhere it is its own state. */
  const panelOpen = sheet ? sheetSnap !== 'peek' : panelOpenState
  const setPanelOpen = (open: boolean) => {
    if (sheet) setSheetSnap(open ? (sheetSnap === 'peek' ? keptSnap(layoutRef.current) : sheetSnap) : 'peek')
    else setPanelOpenState(open)
  }
  const [subTab, setSubTab] = useState<Record<string, string>>({})
  const bodyRef = useRef<HTMLDivElement>(null)
  // A computer with a tall video has a wide, low panel: the group's tools sit side by side as columns (2 or 3) in place of tabs.
  const [columns, setColumns] = useState<1 | 2 | 3>(1)
  // A link into one tool ("words to check", Edit > By text...): with columns, that column is brought into view and marked.
  const [jump, setJump] = useState<{ id: string } | null>(null)
  const jumpTo = (id: string) => setJump({ id })
  const [cues, setCues] = useState<Cue[]>(() => migrateCues(saved?.cues ?? [], saved?.words ?? []))
  const [words, setWords] = useState<Word[]>(saved?.words ?? [])
  const [bleeped, setBleeped] = useState<Set<number>>(() => new Set(saved?.bleeped ?? []))
  const [tone, setTone] = useState(saved?.tone ?? true)
  const [voice, setVoice] = useState<VoiceFx>(saved?.voice ?? 'none')
  const [voiceAudio, setVoiceAudio] = useState<{ rate: number; data: Float32Array; buffer: AudioBuffer } | null>(null)
  // True from the moment the wanted sound (voice change, bleeps, cleanup) differs from the
  // processed one until the matching result arrives: it starts true, and the effect below clears it.
  const [voiceBusy, setVoiceBusy] = useState(true)
  /** Counts up when the editor wants the subtitles list in view (Edit > By text opens it). */
  const [listFocus, setListFocus] = useState(0)
  const [foldOpen, setFoldOpen] = useState(0)
  /** The sound step failed: [hard] when a voice change or bleeps are asked for (then nothing can be exported). */
  const [soundFail, setSoundFail] = useState<{ hard: boolean } | null>(null)
  /** The worker has the current settings' request and has not answered or failed (so a late answer can still come). */
  const [soundInflight, setSoundInflight] = useState(false)
  /** The video has no sound: nothing to change or anonymise. */
  const [noAudio, setNoAudio] = useState(false)
  const [audioTry, setAudioTry] = useState(0)
  const [selectedSfx, setSelectedSfx] = useState<number | null>(null)
  /** The subtitle selected on the timeline (its bar and its edges' handles), and whether its properties are open. */
  const [selectedCue, setSelectedCue] = useState<number | null>(null)
  const [cueOpen, setCueOpen] = useState(false)
  const [sfxLength, setSfxLength] = useState<Map<string, number>>(new Map())
  const [subStyle, setSubStyle] = useState<SubStyle>(() => {
    if (saved) return normalizeStyle(saved.subStyle)
    try { return normalizeStyle(JSON.parse(localStorage.getItem(storageKey('substyle')) ?? 'null')) } catch { return normalizeStyle(null) }
  })
  const [sfx, setSfx] = useState<SfxClip[]>(saved?.sfx ?? [])
  const [mark, setMark] = useState<Watermark>(() => (saved?.mark ? normalizeWatermark(saved.mark) : loadWatermark()))
  const logo = useRef<HTMLImageElement | null>(null)
  const scheduler = useMemo(() => new SfxScheduler(), [])
  if (location.hostname === 'localhost') (window as any).__onitSched = scheduler
  // Words cut out of the video are not "heard" (the masking warns for a respelling of a bleeped word only when the word is not said as is).
  setWordCuts(words, cutMap)
  const orphans = useMemo(() => orphansOf(cues, bleeped, words), [cues, bleeped, words])
  const anRef = useRef(an)
  // The shift of all the subtitles and "no gaps" (kept with the project; settings like the style, not part of undo).
  const [subTiming, setSubTiming] = useState<SubTiming>(() => timingOf(saved?.subTiming))
  const showView = useMemo(() => cueShow(cuts, subTiming, dur), [cuts, subTiming, dur])
  // Setting a subtitle's times by hand (add here, start/end here, a dragged edge): the one place that allows it (see handTimesAllowed).
  const [timesRefused, setTimesRefused] = useState(false)
  const handTimes = () => {
    const ok = handTimesAllowed(subTiming)
    if (!ok) setTimesRefused(true)
    return ok
  }
  useEffect(() => {
    if (!timesRefused) return
    const id = setTimeout(() => setTimesRefused(false), 6000)
    return () => clearTimeout(id)
  }, [timesRefused])
  const shownMap = useMemo(() => {
    const sorted = [...cues].sort((a, b) => a.start - b.start)
    const at = showView.times(sorted)
    return new Map(sorted.map((c, i) => [c.id, at[i]]))
  }, [cues, showView])
  /** A subtitle with its shown times, for what is on screen (never to be stored back). */
  const atShown = (c: Cue): Cue => {
    const s = shownMap.get(c.id)
    return !s || (s.start === c.start && s.end === c.end && s.sayEnd === c.end) ? c : { ...c, start: s.start, end: s.end, shown: { sayEnd: s.sayEnd, words: null } }
  }
  const shownCues = useMemo(() => cues.map(atShown), [cues, shownMap])
  const state = useRef({ shownCues, showView, off, look, mediaTime: 0, sfx, mark, cues, subStyle, words, bleeped, orphans, voiceBuf: null as AudioBuffer | null, tracks, selected, cuts, cutMap, fps: an.fps, times, steadied, crop, framePath, masks: null as PeopleMasks | null, background, safeOn: false, safeMirror: false, safePill: true, blurView: true, full: false, burn: true, searching: false })
  // (The drawing runs in callbacks made once: it reads the frame times from here, as they can
  // arrive later, from a search for faces or a first blur by hand.)
  state.current.times = times
  state.current.steadied = steadied
  state.current.crop = crop
  state.current.framePath = framePath
  state.current.masks = picture?.masks ?? null
  state.current.background = background
  state.current.safeOn = safeOn && safeAvailable
  state.current.safeMirror = safeMirror
  // The pill is only there while it is shown (not behind an open phone panel, not on a short screen): the mock's top makes room for it then.
  state.current.safePill = safeMenu && !(phone && panelOpen)
  state.current.blurView = blurView
  state.current.full = full
  state.current.searching = rerunProgress !== null
  state.current.burn = exportOpts.burn !== false
  state.current.tracks = tracks
  anRef.current = an
  const analyzedRef = useRef(analyzed)
  analyzedRef.current = analyzed
  state.current.selected = selected
  state.current.cuts = cuts
  state.current.cutMap = cutMap
  state.current.fps = an.fps
  state.current.off = off
  state.current.look = look
  state.current.sfx = sfx
  state.current.mark = mark
  state.current.cues = cues
  // When the subtitles show (shifted, "no gaps"). Only what is seen: cues, bleeps and masking keep the stored times.
  state.current.shownCues = shownCues
  state.current.showView = showView
  state.current.subStyle = subStyle
  state.current.words = words
  state.current.bleeped = bleeped
  state.current.orphans = orphans
  state.current.voiceBuf = voiceAudio?.buffer ?? null

  useEffect(() => {
    saveLook(look)
  }, [look])

  /** Every ellipse [tr] blurs on frame [i]: its own box's and its guessed boxes'. */
  const ellipsesOf = (tr: Track, i: number): Ellipse[] => trackBoxes(tr, i).map((b) => ellipseFor(b, W, H, state.current.look.padding * (tr.scale ?? 1)))
  const facesAt = (i: number, wantOff: boolean): Ellipse[] => {
    const out: Ellipse[] = []
    for (const tr of state.current.tracks) {
      if (state.current.off.has(tr.id) !== wantOff) continue
      out.push(...ellipsesOf(tr, i))
    }
    return out
  }

  /** The safe zone's margins now: gliding from the last platform's to the chosen one's (260 ms, easing out). */
  const zoneNow = (): Zone => {
    const s = safe.current
    return mixZone(s.from, zoneOf(s.platform), easeOut(Math.min(1, (performance.now() - s.at) / GLIDE_MS)))
  }
  const choosePlatform = (p: Platform) => {
    if (p === safe.current.platform) return
    const reduced = typeof matchMedia === 'function' && matchMedia('(prefers-reduced-motion: reduce)').matches
    safe.current = { platform: p, from: zoneNow(), at: reduced ? -1e9 : performance.now() }
    setSafePlatform(p)
    try { localStorage.setItem(storageKey('safezone.platform'), p) } catch {}
    // A paused video is redrawn through the glide (a playing one is drawn every frame anyway).
    const step = () => {
      redraw()
      if (performance.now() - safe.current.at < GLIDE_MS + 30) requestAnimationFrame(step)
    }
    requestAnimationFrame(step)
  }

  /** The blurred preview can't be drawn (no WebGL2, a lost context, a failed upload): the picture is covered, never the raw video (a face would show unblurred). */
  const previewDown = useRef(false)
  const [previewOut, setPreviewOut] = useState(false)
  const failPreview = () => {
    renderer.current = null
    if (previewDown.current) return
    previewDown.current = true
    setPreviewOut(true)
  }
  /** The video was playing but its time stopped (a heavy clip): paused, and said so, with a retry. */
  const [stalled, setStalled] = useState(false)
  /** Loads the player's video again from where it was (a decoder another job held, or a stuck one, lets go): set by the playback effect. */
  const revive = useRef<(resume: boolean) => void>(() => {})
  useEffect(() => {
    const c = canvas.current
    if (!c) return
    const lost = (e: Event) => { e.preventDefault(); failPreview() }
    // The GPU gives the context back (a phone's browser drops it while the page is in the background): the preview is drawn again by itself.
    const restored = () => retryPreview()
    c.addEventListener('webglcontextlost', lost)
    c.addEventListener('webglcontextrestored', restored)
    return () => { c.removeEventListener('webglcontextlost', lost); c.removeEventListener('webglcontextrestored', restored) }
  }, [])
  /** The canvas holds a picture that can't be trusted (its frame is gone and the faces or the eye changed since it was drawn, so it may show a face the blur now covers): covered, never shown. */
  const [staleOut, setStaleOut] = useState(false)
  /** The frame is gone for a moment (a seek, a slow 4K frame, a reload): the last picture stays (it was drawn with the same blur) and a small pill says it loads. */
  const [loading, setLoading] = useState(false)
  const drawnKey = useRef<{ found: unknown; tracks: unknown; off: unknown; blurView: boolean; full: boolean; look: Look; cues: unknown; words: unknown; bleeped: unknown; mask: unknown; masks: unknown; bg: unknown } | null>(null)
  const stale = useRef({ now: false, drawn: false, timer: 0 as any })
  /** The picture on the canvas was drawn with what the faces and the eye say now (or with more blur than the look now says): it may stay while the frame is gone. */
  const drawnIsCurrent = (): boolean => {
    const d = drawnKey.current, k = state.current
    if (!d) return false
    // A first detection's faces came in since it was drawn: it lacks their blurs.
    if (d.found !== found.current) return false
    if (d.tracks !== k.tracks || d.off !== k.off || d.blurView !== k.blurView || d.full !== k.full) return false
    // What the picture hides besides the faces: the bleeped words (in the subtitles) and the person mask / background. A change here is one the kept picture lacks.
    if (d.cues !== k.cues || d.words !== k.words || d.bleeped !== k.bleeped || d.mask !== k.subStyle.maskBleeped || d.masks !== k.masks || d.bg !== k.background) return false
    // A look that blurs more than the drawn one (a bigger area, a stronger blur, another kind) is a change the old picture lacks.
    return k.look === d.look || (k.look.mode === d.look.mode && k.look.padding <= d.look.padding && k.look.strength <= d.look.strength)
  }
  const markStale = () => {
    const st = stale.current
    st.now = true
    if (st.drawn && !drawnIsCurrent()) { setStaleOut(true); return }
    if (st.timer) return
    // A seek may drop the frame for a moment: only a frame that stays gone says it loads.
    st.timer = setTimeout(() => { st.timer = 0; if (st.now) setLoading(true) }, LOADING_MS)
  }
  const markFresh = () => {
    const st = stale.current
    st.now = false
    st.drawn = true
    if (st.timer) { clearTimeout(st.timer); st.timer = 0 }
    setStaleOut((o) => (o ? false : o))
    setLoading((o) => (o ? false : o))
  }
  /** A reload of the player (revive) is current while its number is the latest: any pause by the person, an export or a new reload cancels it. */
  const reviveGen = useRef(0)
  const live = useRef({ hidden: false, detecting: false, locked: false })
  /** The faces of a first detection that is over while they are still being grouped (the result brings them into the editor at the run's end). Null while it searches: nothing of a search is drawn. */
  const found = useRef<Found | null>(null)
  /** The picture on the canvas was drawn during a first search, without its faces: it is labelled, until a frame is drawn with them (or the search ends). */
  const [bare, setBare] = useState(false)
  const retryPreview = () => {
    previewDown.current = false
    renderer.current = null
    setPreviewOut(false)
    const c = canvas.current
    // The canvas is emptied: nothing is drawn on it until the next frame.
    stale.current.drawn = false
    drawnKey.current = null
    if (c) { c.width = PW; c.height = PH }
    draw()
  }
  /** The two layers over the picture hold nothing (nothing is cleared and drawn again for a frame that has nothing to show on them). */
  const layerClean = useRef({ rings: false, top: false, move: '' })
  /** When the frames last came from the player (a playing video draws each one itself). */
  const lastFrameAt = useRef(0)
  /** Draws the picture again after a change (the look, the faces, the guides, the eye): at once when the player is paused, or playing with no frames arriving (a stalled one), else with the next frame. */
  const redraw = () => {
    const v = video.current
    if (v?.paused || (v && v.readyState < 2) || performance.now() - lastFrameAt.current > 250) draw()
  }
  /** The time the editor shows. While the video plays, a frame moves the timeline's playhead at once (clock.follow, straight on the DOM) but tells the editor's state only every TIME_TICK_MS: a render of the whole editor per frame is what made a phone play at half speed. */
  const clock = useRef<{ follow: ((t: number) => void) | null; at: number }>({ follow: null, at: 0 })
  const pushTime = (t: number) => {
    const c = clock.current
    c.follow?.(t)
    const v = video.current
    const now = performance.now()
    if (v && !v.paused && !v.seeking && now - c.at < TIME_TICK_MS) return
    c.at = now
    setTime(t)
  }
  /** The layers over the picture (the rings, the subtitle, the watermark, the guides): they need no video frame, so they are drawn when the frame is gone too (a bleeped word is masked at once). */
  const drawLayers = (i: number) => {
    const c = canvas.current
    if (!c) return
    // The steadied picture (and the blurs' rings with it): moved and enlarged, as exported.
    const st = state.current.steadied
    const k = st ? Math.min(i, st.sx.length - 1) : 0
    const move = st ? `scale(${st.zoom}) translate(${(st.sx[k] * 100).toFixed(3)}%, ${(st.sy[k] * 100).toFixed(3)}%)` : ''
    // (Written only when it changed: a style write on every frame makes the browser compute the styles of the picture again.)
    if (layerClean.current.move !== move) {
      layerClean.current.move = move
      c.style.transform = move
      if (rings.current) rings.current.style.transform = move
    }
    const rg = rings.current
    if (rg) {
      if (rg.width !== PW || rg.height !== PH) { rg.width = PW; rg.height = PH; layerClean.current.rings = false }
    }
    // Faces the user un-blurred: a dashed ring, so they can be tapped back on.
    const o = rings.current
    const top = overlay.current
    if (o && top) {
      if (top.width !== PW || top.height !== PH) { top.width = PW; top.height = PH; layerClean.current.top = false }
      const unblurred = facesAt(i, true)
      const sel = state.current.tracks.find((tr) => tr.id === state.current.selected)
      const se = sel ? ellipsesOf(sel, i) : []
      // A layer with nothing on it and nothing to draw is left alone (a playing frame does not clear and compose two empty canvases).
      const wantRings = unblurred.length > 0 || !state.current.blurView || se.length > 0
      const ctx = o.getContext('2d')!
      if (wantRings || !layerClean.current.rings) {
        ctx.setTransform(PS, 0, 0, PS, 0, 0)
        ctx.clearRect(0, 0, W, H)
      }
      layerClean.current.rings = !wantRings
      if (wantRings) {
      ctx.setLineDash([W / 120, W / 160])
      ctx.lineWidth = Math.max(2, W / 400)
      ctx.strokeStyle = 'rgba(255,255,255,0.85)'
      for (const e of unblurred) {
        ctx.beginPath()
        ctx.ellipse(e.cx, e.cy, e.rx, e.ry, 0, 0, Math.PI * 2)
        ctx.stroke()
      }
      ctx.setLineDash([])
      // Outlines only (the blur view off): each blur a light shape with its number, the faces seen through it (as the app's).
      if (!state.current.blurView) {
        ctx.lineWidth = Math.max(2, W / 400)
        ctx.font = `bold ${Math.max(12, Math.round(W / 45))}px system-ui, sans-serif`
        ctx.textAlign = 'center'
        ctx.textBaseline = 'bottom'
        for (const tr of state.current.tracks) {
          if (state.current.off.has(tr.id)) continue
          for (const e of ellipsesOf(tr, i)) {
          // (A blur by hand in the timeline's pink; the selected one's ring, drawn after, is yellow.)
          const c = tr.manual ? '255,140,190' : '255,255,255'
          ctx.fillStyle = `rgba(${c},0.16)`
          ctx.strokeStyle = `rgb(${c})`
          ctx.beginPath()
          ctx.ellipse(e.cx, e.cy, e.rx, e.ry, 0, 0, Math.PI * 2)
          ctx.fill()
          ctx.stroke()
          ctx.fillStyle = '#fff'
          ctx.shadowColor = '#000'
          ctx.shadowBlur = 5
          ctx.fillText(String(tr.id + 1), e.cx, Math.max(Math.round(W / 45) + 2, e.cy - e.ry - 4))
          ctx.shadowBlur = 0
          }
        }
      }
      // The selected blur: a solid ring.
      for (const e of se) {
        ctx.lineWidth = Math.max(3, W / 260)
        ctx.strokeStyle = '#ffc53d'
        ctx.beginPath()
        ctx.ellipse(e.cx, e.cy, e.rx, e.ry, 0, 0, Math.PI * 2)
        ctx.stroke()
      }
      }
      // Over the picture: the exported frame (when it's cut to a shape), and in it the watermark
      // and the subtitle, where they'll be.
      const tc = top.getContext('2d')!
      const [cw, ch] = state.current.crop
      const m = state.current.mark
      const cue = cueAt(state.current.shownCues, state.current.mediaTime)
      // (The full-screen preview is the export: with the subtitles not burned in, none is shown.)
      const showCue = !!cue && (state.current.burn || !state.current.full)
      const wantTop = cw < 0.999 || ch < 0.999 || watermarkOn(m) || showCue || (state.current.safeOn && !state.current.full)
      if (wantTop || !layerClean.current.top) {
        tc.setTransform(PS, 0, 0, PS, 0, 0)
        tc.clearRect(0, 0, W, H)
      }
      layerClean.current.top = !wantTop
      let fx = 0, fy = 0, fw = W, fh = H
      if (wantTop && (cw < 0.999 || ch < 0.999)) {
        const fp = state.current.framePath
        const q = fp ? Math.min(i, fp.x.length - 1) : 0
        const [x, y, w, h] = viewRect(W, H, [cw, ch], fp ? [fp.x[q], fp.y[q]] : [0.5, 0.5], 0, 0, 1)
        fx = x; fy = y; fw = w; fh = h
        tc.fillStyle = 'rgba(0,0,0,0.6)'
        tc.fillRect(0, 0, W, H)
        tc.clearRect(fx, fy, fw, fh)
        if (!state.current.full) {
          tc.strokeStyle = 'rgba(255,255,255,0.9)'
          tc.lineWidth = Math.max(2, W / 500)
          tc.strokeRect(fx, fy, fw, fh)
        }
      }
      if (wantTop) {
      tc.save()
      tc.translate(fx, fy)
      if (watermarkOn(m)) drawWatermark(tc, m, fw, fh, m.image ? logo.current : null)
      if (cue && showCue) {
        const st = state.current.subStyle
        // What is hidden is decided on the stored subtitle (a typed line's words go by its time); only its times here are the shown ones.
        const own = state.current.cues.find((c) => c.id === cue.id) ?? cue
        const text = state.current.subStyle.maskBleeped === false ? own.text : maskCue(own, state.current.words, state.current.bleeped, state.current.orphans)
        const blocks = shownText(own, text, st.show, st.maskBleeped !== false, state.current.bleeped.size > 0, approved(own, state.current.words, state.current.bleeped, state.current.orphans, state.current.cues)).split('\n')
        const sayEnd = cue.shown?.sayEnd ?? cue.end
        const said = st.show === 'tr' ? null : cueWordTimes(text, own.wi, state.current.words, own.start, own.end)
        const times = st.show === 'tr' ? [] : [said && state.current.showView.words(said, { start: cue.start, end: cue.end, sayEnd })]
        drawCue(tc, blocks, cue.start, cue.end, state.current.mediaTime, { ...st, color: speakerColor(st.color, cue.speaker, st.speakerColors) }, fw, fh, times, sayEnd)
      }
      tc.restore()
      // The safe zone's mock of a platform's screens, over everything and only here (never in the export).
      if (state.current.safeOn && !state.current.full && fw >= 2 && fh >= 2) drawSafeZone(tc, safe.current.platform, zoneNow(), fx, fy, fw, fh, state.current.safePill && !matchMedia('(max-height: 479px)').matches ? Math.max(0, SAFE_PILL_RESERVED * (W / (viewBox.current?.clientWidth || W)) - fy) : 0, state.current.safeMirror)
      }
    }
  }
  const draw = (frameKey?: number) => {
    const v = video.current, c = canvas.current
    if (!v || !c) return
    if (previewDown.current) return
    if (v.readyState < 2) {
      // The frame is gone: the picture drawn before stays while it is the one the faces and the eye now ask for; if they changed since, it is covered at once.
      markStale()
      drawLayers(frameAt(state.current.times, state.current.mediaTime))
      return
    }
    if (!renderer.current) {
      try { renderer.current = new BlurRenderer(c) } catch { failPreview(); return }
    }
    count('__onitDrawCount')
    const i = frameAt(state.current.times, state.current.mediaTime)
    const r = renderer.current
    // The background (behind the people, or a screen's color).
    const bg = state.current.background
    r.setBackground(bg)
    const masks = state.current.masks
    if (bg.key === 'person' && masks) {
      const k = maskIndex(masks, i)
      r.setMask(masks.w, masks.h, k >= 0 ? maskAt(masks, k) : null, maskKey(masks, k))
    } else r.setMask(1, 1, null, null)
    r.setBackgroundImage(bg.fill === 'image' ? bgImage.current : null, bg.image)
    const shown = state.current.blurView || state.current.full ? facesAt(i, false) : []
    // A first search: the video as it is, with the blurs placed by hand; its faces come in all at once, when it is over.
    const searching = (live.current.detecting || state.current.searching) && !analyzedRef.current
    const got = searching ? found.current : null
    if (got) {
      // (Whatever the view says: these have no outlines to show yet.)
      const k = frameAt(got.times, state.current.mediaTime)
      for (const tr of got.tracks) {
        for (const b of trackBoxes(tr, k)) shown.push(ellipseFor(b, W, H, state.current.look.padding))
      }
    }
    try {
      r.draw(v, PW, PH, PS < 1 ? shown.map((e) => ({ ...e, cx: e.cx * PS, cy: e.cy * PS, rx: e.rx * PS, ry: e.ry * PS })) : shown, state.current.look, frameKey)
      const gl = (r as any).gl as WebGL2RenderingContext | undefined
      if (gl && (gl.isContextLost() || (testHooks.failPreview && testHooks.failPreview()))) throw new Error('the preview renderer is not drawing')
    } catch { failPreview(); return }
    // (A test's log of what was drawn, on localhost only: tests/playdet.cjs sets window.__onitDraws.)
    const dlog = location.hostname === 'localhost' ? (window as any).__onitDraws : null
    if (dlog) dlog.push({ t: state.current.mediaTime, searching, got: !!got, faces: shown.length, hand: state.current.blurView || state.current.full ? state.current.tracks.filter((tr) => tr.manual && !state.current.off.has(tr.id) && trackBox(tr, i)).length : 0 })
    setBare(searching && !got)
    drawnKey.current = { found: found.current, tracks: state.current.tracks, off: state.current.off, blurView: state.current.blurView, full: state.current.full, look: state.current.look, cues: state.current.cues, words: state.current.words, bleeped: state.current.bleeped, mask: state.current.subStyle.maskBleeped, masks: state.current.masks, bg: state.current.background }
    markFresh()
    drawLayers(i)
  }

  /** The newest draw: the player's callbacks (set up once per video) call it, so a change of the preview's size (PS, PW, PH) reaches them. */
  const drawRef = useRef(draw)
  drawRef.current = draw
  // The picture's size changed (the box it fills, the screen): its canvases were emptied, so it is drawn again at once.
  useEffect(() => {
    const v = video.current
    if (v && v.readyState >= 2 && renderer.current) draw()
  }, [PW, PH])

  // Draw every new frame while playing, and after each seek.
  useEffect(() => {
    const v = video.current
    if (!v) return
    const draw = (frameKey?: number) => drawRef.current(frameKey)
    let stop = false
    const hasVfc = 'requestVideoFrameCallback' in v
    // Playing, the cut stretches are jumped over: once per cut (not again while the jump is under
    // way), to the first frame after it, and never back. Returns whether it jumped.
    const skipCut = (at: number): boolean => {
      const st = state.current
      if (st.cutMap.empty || v.paused || v.seeking) return false
      const sk = skipTarget(st.cutMap, at, v.currentTime, st.fps || 30, v.duration, st.times)
      if (!sk) return false
      if (sk.end) {
        // The cut reaches the end of the video: playback stops there.
        v.pause()
        v.currentTime = sk.to
      } else v.currentTime = sk.to
      return true
    }
    let vfc = 0
    const onFrame = (_: number, meta: { mediaTime: number }) => {
      if (stop) return
      // Registered again whatever happens in the drawing: one exception must not end the frames for good.
      try {
        if (!skipCut(meta.mediaTime)) {
          // (Not drawn: the one before stays. The frame's own time is read again with the next one; every guard of the picture reads the player's time too.)
          if (live.current.detecting && !v.paused && !v.seeking && performance.now() - lastFrameAt.current < testHooks.detectDrawMs()) return
          state.current.mediaTime = meta.mediaTime
          lastFrameAt.current = performance.now()
          draw(meta.mediaTime)
          pushTime(meta.mediaTime)
        }
      } finally {
        vfc = (v as any).requestVideoFrameCallback(onFrame)
      }
    }
    let raf = 0
    const loop = () => {
      if (stop) return
      if (!skipCut(v.currentTime)) {
        state.current.mediaTime = v.currentTime
        lastFrameAt.current = performance.now()
        draw()
        pushTime(v.currentTime)
      }
      raf = requestAnimationFrame(loop)
    }
    if (hasVfc) vfc = (v as any).requestVideoFrameCallback(onFrame)
    else raf = requestAnimationFrame(loop)
    const onSeeked = () => {
      state.current.mediaTime = v.currentTime
      draw()
      setTime(v.currentTime)
    }
    const onMeta = () => {
      if (isFinite(v.duration)) setDur(v.duration)
      onSeeked()
      // A new video plays at once (the browser may refuse it with no tap before: then it waits for Play).
      if (!project && !autoStarted.current) { autoStarted.current = true; v.play().catch(() => {}) }
    }
    // A video that plays but shows no progress (a 4K clip on a phone whose decoder is busy or can't keep up) is loaded again by itself, and when that does not
    // help it is paused and said so: the transport must never show "playing" over a frozen picture. Slow is not stalled: a frame decoded counts as progress,
    // a paused picture or a seek in flight is not a stall, nor is a page in the background. The picture is redrawn each tick (a frame callback that no
    // longer comes redraws nothing).
    const frames = (): number => { try { return (v as any).getVideoPlaybackQuality?.().totalVideoFrames ?? -1 } catch { return -1 } }
    let lastT = -1, lastF = -1, since = performance.now(), stallRevives = 0, reviveAt = -1
    let ownPause = false
    let reloadTimer: any = 0
    /** Reloads that made no frame, one after the other: the next waits longer; reset by a frame or by the person's tap. */
    let reloadFails = 0
    let goneSince = 0
    let seekingSince = 0
    /** A reload is under way (its frame has not come), and the tries ran out (only the person's tap loads again). */
    let reloadBusy = false, gaveUp = false
    /** Where the video is wanted again: kept across the tries (a reload that has not loaded has no time of its own), set from the player by a tap's reload and by the first automatic one. */
    let wantAt = 0
    let metaHandler: (() => void) | null = null
    const reload = (resume: boolean, manual: boolean) => {
      const now = performance.now()
      if (manual) { reloadFails = 0; stallRevives = 0; gaveUp = false }
      reloadBusy = true
      const my = ++reviveGen.current
      // The player's time when it has one (a player with no media says 0, or the time the person sought to meanwhile: that one counts): never a reset 0 over the wanted time.
      if (v.readyState >= 1 || v.currentTime !== 0) wantAt = v.currentTime
      const t = wantAt
      reviveAt = t
      lastT = -1; lastF = -1; since = now; goneSince = 0
      markStale()
      try { if (!v.paused) { ownPause = true; v.pause() } v.removeAttribute('src'); v.load() } catch {}
      // The reload drops the queued pause event: the transport and the sounds are told here, and the flag that would swallow the next real pause is cleared.
      setTimeout(() => { ownPause = false }, 100)
      setPlaying(false)
      scheduler.stop()
      // One listener at a time: an older try's must not fire later and seek somewhere else.
      if (metaHandler) v.removeEventListener('loadedmetadata', metaHandler)
      metaHandler = () => {
        v.removeEventListener('loadedmetadata', metaHandler!)
        metaHandler = null
        // (A seek the person made while it loaded is the time the player starts at: it wins over the one asked for.)
        try { v.currentTime = v.currentTime > 0.05 ? v.currentTime : t } catch {}
        if (my !== reviveGen.current) return
        if (resume && !live.current.hidden && !(live.current.detecting && live.current.locked)) v.play().catch(() => {})
      }
      v.addEventListener('loadedmetadata', metaHandler)
      clearTimeout(reloadTimer)
      // A reload that has made no picture in a while is tried again by itself (the decoder another job held may be free by then), after a pause that grows;
      // after the last try the picture stays and a notice with a retry says so.
      reloadTimer = setTimeout(() => {
        if (my !== reviveGen.current || v.readyState >= 2) return
        if (reloadFails + 1 >= RELOAD_TRIES) { reloadBusy = false; gaveUp = true; setStalled(true); return }
        const wait = testHooks.backoff(reloadFails++)
        reloadTimer = setTimeout(() => { if (my === reviveGen.current && v.readyState < 2 && !live.current.hidden) reload(resume, false) }, wait)
      }, testHooks.reloadMs())
      v.src = url
      v.load()
    }
    revive.current = (resume) => reload(resume, true)
    const onError = () => { markStale(); setStalled(true) }
    v.addEventListener('error', onError)
    v.addEventListener('emptied', markStale)
    // A page back from the background starts its waits again (the browser held the timers and the frames meanwhile), and a frame that went missing meanwhile is asked for.
    const onVisible = () => {
      since = performance.now(); lastT = -1; lastF = -1; goneSince = 0; seekingSince = 0
      // Drawn now only when paused, and at the time the player is at (while it was hidden it went on: the old time would put the blurs where the faces were); a playing one draws with its next frame.
      if (!document.hidden && v.paused && v.readyState >= 2) { state.current.mediaTime = v.currentTime; draw() }
    }
    document.addEventListener('visibilitychange', onVisible)
    const watch = setInterval(() => {
      const now = performance.now()
      if (document.hidden) { since = now; lastT = -1; lastF = -1; goneSince = 0; return }
      if (v.ended) { lastT = -1; since = now; return }
      if (v.seeking) {
        lastT = -1; lastF = -1; since = now
        // A seek that never ends (a decoder that lost its place) is loaded again.
        if (!seekingSince) seekingSince = now
        else if (now - seekingSince > 4 * testHooks.reloadMs() && !live.current.detecting) { seekingSince = 0; reload(!v.paused, false) }
        return
      }
      seekingSince = 0
      if (v.readyState >= 2) { if (gaveUp) setStalled(false); reloadBusy = false; gaveUp = false }
      if (v.paused) {
        lastT = -1; lastF = -1; since = now
        if (v.readyState < 2 && v.getAttribute('src')) {
          // The paused picture's frame is gone for good (the browser let go of the decoder): loaded again by itself, from here.
          if (!goneSince) goneSince = now
          else if (now - goneSince >= testHooks.goneMs() && !reloadBusy && !gaveUp) { goneSince = 0; reload(false, false) }
        } else {
          goneSince = 0
          reloadFails = 0
          // The frame is back but nothing drew it (its event was lost): drawn now.
          if (stale.current.now) { state.current.mediaTime = v.currentTime; draw() }
        }
        return
      }
      if (v.readyState >= 2) reloadFails = 0
      const f = frames()
      const moved = v.currentTime !== lastT
      // (Frames decoded while the player waits for data (it has less than the next frame) count as progress: a slow start. With data enough and a time that stands still the player is frozen.)
      const decoding = f >= 0 && f !== lastF && v.readyState < 3
      lastF = f
      if (moved || decoding) {
        if (!moved) { since = now; return }
        lastT = v.currentTime; since = now; if (v.currentTime > reviveAt + 0.3) stallRevives = 0
        // The time moves but no frame has reached the picture for a while (the frame callbacks were lost): drawn from the clock, the callbacks asked for again.
        if (now - lastFrameAt.current > 800 && v.readyState >= 2) {
          state.current.mediaTime = v.currentTime
          draw()
          pushTime(v.currentTime)
          if (hasVfc) { try { (v as any).cancelVideoFrameCallback?.(vfc) } catch {} vfc = (v as any).requestVideoFrameCallback(onFrame) }
        }
        return
      }
      if (now - since >= testHooks.stallMs(W * H >= 3e6)) {
        // Twice, the video is loaded again from here (the detection's decoder may have had the phone's one); if that does not move it, it stops and says so.
        if (stallRevives++ < STALL_REVIVES && !live.current.detecting) { reload(true, false); return }
        reviveGen.current++
        v.pause()
        setStalled(true)
        state.current.mediaTime = v.currentTime
        draw()
      }
    }, 500)
    // A frame is known by the time the player presented it (a frame callback's): a seek, a new source or Play makes the picture in the GPU's texture unknown.
    const forget = () => renderer.current?.invalidateFrame()
    for (const e of ['seeking', 'emptied', 'play', 'loadstart']) v.addEventListener(e, forget)
    v.addEventListener('seeked', onSeeked)
    v.addEventListener('loadeddata', onMeta)
    // The sound effects play along, from wherever the video starts.
    const onPlay = () => {
      setPlaying(true)
      setStalled(false)
      scheduler.start(state.current.sfx, v.currentTime, state.current.voiceBuf)
    }
    const onPause = () => {
      if (ownPause) ownPause = false
      else reviveGen.current++
      setPlaying(false)
      // (The clock shows where it stopped: the last frames were not all told to the editor.)
      setTime(v.currentTime)
      scheduler.stop()
    }
    const onSeeking = () => { scheduler.stop(); setStalled(false) }
    const onSeekedPlaying = () => { if (!v.paused) scheduler.start(state.current.sfx, v.currentTime, state.current.voiceBuf) }
    v.addEventListener('play', onPlay)
    v.addEventListener('pause', onPause)
    v.addEventListener('ended', onPause)
    v.addEventListener('seeking', onSeeking)
    v.addEventListener('seeked', onSeekedPlaying)
    return () => {
      stop = true
      scheduler.stop()
      v.removeEventListener('play', onPlay)
      v.removeEventListener('pause', onPause)
      v.removeEventListener('ended', onPause)
      v.removeEventListener('seeking', onSeeking)
      v.removeEventListener('seeked', onSeekedPlaying)
      cancelAnimationFrame(raf)
      clearInterval(watch)
      if (metaHandler) v.removeEventListener('loadedmetadata', metaHandler)
      clearTimeout(reloadTimer)
      document.removeEventListener('visibilitychange', onVisible)
      v.removeEventListener('error', onError)
      v.removeEventListener('emptied', markStale)
      try { (v as any).cancelVideoFrameCallback?.(vfc) } catch {}
      v.removeEventListener('seeked', onSeeked)
      for (const e of ['seeking', 'emptied', 'play', 'loadstart']) v.removeEventListener(e, forget)
      v.removeEventListener('loadeddata', onMeta)
    }
  }, [url])

  // Redraw the paused frame when the look, the faces or the watermark change.
  useEffect(() => {
    redraw()
  }, [off, look, mark, cues, shownCues, subStyle, tracks, selected, background, picture, steadied, framePath, crop, bleeped, words, safeOn, safeMenu, safeMirror, safeAvailable, blurView, phone, panelOpen, full, viewW, exportOpts.burn])

  // The background's picture, loaded once for the preview.
  useEffect(() => {
    if (!background.image) { bgImage.current = null; return }
    const img = new Image()
    img.onload = () => { bgImage.current = img; redraw() }
    img.src = background.image
  }, [background.image])

  // ---------------------------------------------------------------- the picture pass

  const pictureWorker = useRef<Worker | null>(null)
  useEffect(() => () => pictureWorker.current?.terminate(), [])
  /** One pass over the video: the camera's motion and the cuts, and ([people]) where the people are. */
  const runPicture = (people: boolean) => {
    pictureWorker.current?.terminate()
    video.current?.pause()
    releaseSpeechForExport() // a phone gives the speech model's memory back first
    dropDetector()
    const w = new Worker(new URL('../workers/picture.worker.ts', import.meta.url), { type: 'module' })
    pictureWorker.current = w
    setPicBusy({ what: people ? 'people' : 'motion', progress: 0 })
    const end = () => { w.terminate(); if (pictureWorker.current === w) pictureWorker.current = null; setPicBusy(null) }
    w.onmessage = (e: MessageEvent<PictureMessage>) => {
      const m = e.data
      if (m.type === 'progress') { setPicBusy((b) => (b ? { ...b, progress: m.progress } : b)); return }
      end()
      if (m.type === 'error') { setNotice(t('משהו השתבש') + ': ' + m.message); return }
      if (!state.current.times.length) setAn((a) => (a.times.length ? a : { ...a, times: m.times, fps: m.fps }))
      setPicture((p) => ({ motion: m.motion, cuts: m.cuts, masks: m.masks ?? (people ? null : p?.masks ?? null) }))
    }
    w.onerror = (e) => { end(); setNotice(t('משהו השתבש') + ': ' + (e.message || '')) }
    const forced = new URLSearchParams(location.search).get('backend')
    const req: PictureRequest = { file, times: state.current.times, people, model: new URL('models/people.onnx', document.baseURI).href, backend: forced === 'wasm' || forced === 'webgpu' ? forced : undefined }
    w.postMessage(req)
  }
  const cancelPicture = () => {
    pictureWorker.current?.terminate()
    pictureWorker.current = null
    setPicBusy(null)
  }
  const chooseSteady = (level: number) => {
    setSteadyLevel(level)
    if (level > 0 && !picture && !picBusy) runPicture(false)
  }

  // ---------------------------------------------------------------- a template's processing

  /** What the template is doing now (its step and how far), and what couldn't be done. */
  const [tplRun, setTplRun] = useState<{ step: string | null; progress: number; indet?: boolean; notes: string[] } | null>(null)
  const [saveTpl, setSaveTpl] = useState(false)
  const tplCtl = useRef<AbortController | null>(null)
  /** Stops the template's processing now (its speech worker is ended with it). */
  const cancelTpl = () => {
    tplCtl.current?.abort()
    setTplRun({ step: null, progress: 1, notes: [t('התבנית בוטלה')] })
  }
  useEffect(() => () => tplCtl.current?.abort(), [])
  /** A template's processing (subtitles, cuts, sound, the people and the camera's motion), run from the editor's template sheet. */
  const runTemplate = (tpl: TemplateSettings) => {
    tplCtl.current?.abort()
    if (!hasProcessing(tpl)) { setTplRun(null); return }
    const ctl = new AbortController()
    tplCtl.current = ctl
    setTplRun({ step: null, progress: 0, notes: [] })
    ;(async () => {
      const notes: string[] = []
      const run = (step: string | null, progress = 0) => setTplRun({ step, progress, notes: [...notes] })
      let ws: Word[] = []
      if (tpl.createSubs) {
        run(t('יוצר כתוביות'))
        try {
          ws = await transcribe(file, tpl.language, (st) => { const l = speechLine(st); setTplRun({ step: l.text, progress: l.progress ?? 0, indet: l.progress === null, notes: [...notes] }) }, ctl.signal)
          const cs = wordsToCues(ws, tpl.split.words, tpl.split.chars, dur, speechEnvelope(file))
          if (tpl.noGaps) setSubTiming((x) => timingOf({ ...x, noGaps: true }))
          reserveCueIds(cs)
          setWords(ws)
          setBleeped(new Set())
          setCues(cs)
          if (cs.length === 0) notes.push(t('לא נמצא דיבור בסרטון'))
          else if (tpl.translate) {
            // The template's translation (as the app's): each subtitle that still says what was translated, and has no translation typed meanwhile, takes it.
            run(t('מתרגם… %d%', 0))
            try {
              const tr = new Map((await translateCues(cs, tpl.language, (stage, p) => setTplRun({ step: stage === 'download' ? t('מוריד את חבילת השפה… %d%', Math.round(p * 100)) : t('מתרגם… %d%', Math.round(p * 100)), progress: p, notes: [...notes] }), ctl.signal, tpl.translateTo)).map((c) => [c.id, c]))
              setCues((now) => now.map((c) => { const x = tr.get(c.id); return x && x.text === c.text && !c.tr ? { ...c, tr: x.tr, trs: x.trs } : c }))
            } catch (e) {
              if (ctl.signal.aborted) return
              notes.push(translateNote(e, cs.length))
            }
          }
        } catch (e) {
          if (e instanceof Aborted) {
            // The wait task's own Cancel ends only the queued step: the template is cancelled with it.
            if (!ctl.signal.aborted && tplCtl.current === ctl) { ctl.abort(); setTplRun({ step: null, progress: 1, notes: [t('התבנית בוטלה')] }) }
            return
          }
          notes.push((e as any)?.code === 'no-audio' ? t('לסרטון אין פס קול.') : t('הכתוביות לא נוצרו: %s', String((e as Error)?.message ?? e).slice(0, 160)))
          // A stuck or failed recognition can be run again from the subtitles tab.
        }
      }
      if (tpl.cutSilences || tpl.cutFillers) {
        run(t('חותך'))
        let ranges = state.current.cuts
        if (tpl.cutSilences) {
          try { ranges = addCuts(ranges, await findPauses(file, tpl.minPauseMs / 1000, ws.map(mendedSpan), ctl.signal)).ranges } catch (e) { if (e instanceof Aborted) return; notes.push(t('אין סאונד בסרטון')) }
        }
        if (tpl.cutFillers) {
          if (ws.length === 0) notes.push(t('אין כתוביות, אז לא נחתכו מילות מילוי'))
          else ranges = addCuts(ranges, ws.filter((w) => isFiller(w.text)).map(wordSpan)).ranges
        }
        setCuts(ranges)
      }
      if (tpl.voice !== 'none' || tpl.denoise > 0 || tpl.enhance || tpl.loud) run(t('מעבד את הסאונד'))
      // The people (for the background) and the camera's motion: one pass, shown with its own bar.
      const people = tpl.background.fill !== 'none' && tpl.background.key === 'person'
      if (people || tpl.stabilize > 0) runPicture(people)
      setTplRun({ step: null, progress: 1, notes })
    })()
  }
  /** The settings as the editor stands now, with nothing for a template to start again (no subtitles to make, no cuts to find): what a template is laid over. */
  const settingsNow = (): TemplateSettings => ({
    ...currentSettings({ sensitive: detectChoice.mode === 'extended', fast: detectChoice.mode === 'fast', selfie: detectChoice.mode === 'selfie', sensitivity: detectChoice.sensitivity, hebrewUi: lang.value === 'he', watermark: mark, options: exportOpts }),
    blurOff: !blurOn, look, subStyle, voice, denoise, enhance, loud: loudOn, background, stabilize: steadyLevel,
  })
  /**
   * A template applied from the sheet: what it includes replaces what the editor has (the rest stays), its processing runs, and when it has face blur the faces
   * are looked for in the background (added to any blurs there: never fewer). Nothing is exported before that detection ends.
   */
  const applyTpl = (tp: Template) => {
    setTplSheet(false)
    const s = applyTemplate(tp, settingsNow())
    setLook(s.look)
    setSubStyle(styleOf(s))
    setVoice(s.voice); setDenoise(s.denoise); setEnhance(s.enhance); setLoudOn(s.loud)
    setBackground(s.background)
    setSteadyLevel(s.stabilize)
    setMark(normalizeWatermark(s.watermark))
    setExportOpts(exportOptionsOf(s, exportOpts))
    const inc = (x: boolean) => x
    runTemplate({ ...s, createSubs: inc(!!tp.subs?.create) && s.createSubs, cutSilences: !!tp.cuts && s.cutSilences, cutFillers: !!tp.cuts && s.cutFillers, voice: tp.voice ? s.voice : 'none', denoise: tp.voice ? s.denoise : 0, enhance: !!tp.voice && s.enhance, loud: !!tp.voice && s.loud, background: tp.background ? s.background : NO_BACKGROUND, stabilize: tp.stabilize !== undefined ? s.stabilize : 0 })
    if (blursFaces(tp)) {
      const choice: DetectChoice = { mode: modeOf(s.sensitive, s.fast, s.selfie), sensitivity: s.sensitivity }
      setDetectChoice(choice)
      // A detection already running with another choice is stopped and started again with the template's: what is recorded as how the faces were found (and the export's caveats) must be what ran.
      const run = runChoice.current
      void startRerun(choice, 'add', !!rerunAbort.current && !!run && (run.mode !== choice.mode || run.sensitivity !== choice.sensitivity))
    }
  }
  // The sound's (voice change, cleanup, loudness) processing and the picture pass go on in their own places: said here too.
  const tplBusy = tplRun !== null && (tplRun.step !== null || voiceBusy || picBusy !== null)

  // ---------------------------------------------------------------- the project, kept as it's edited

  const projectId = useRef<string | null>(project?.id ?? null)
  const savedPicture = useRef<ProjectPicture | null | undefined>(project ? project.picture : undefined)
  const storageFull = useRef(false)
  useEffect(() => {
    if (projectId.current) return
    createProject(file, { name: file.name.replace(/\.[^.]+$/, ''), duration: 0, thumb: null, ...summarize({ analyzed, blurWanted, tracks, cues, bleeped: [...bleeped], voice, sfx, background, cuts }) })
      .then((id) => { projectId.current = id; setProjectTick((n) => n + 1) })
      .catch(() => { storageFull.current = true; setNotice(t('אין מקום לשמור את הפרויקט בדפדפן. אפשר להמשיך לערוך ולייצא.')) })
  }, [])
  const [projectTick, setProjectTick] = useState(0)
  const thumbRetries = useRef(0)
  /**
   * A small picture of the video as edited (faces blurred), for the projects' list. Always with the blur: with the blur view
   * on outlines the preview holds the faces as they are, so the frame is drawn blurred for the picture and then as it was.
   * Undefined (the saved picture is kept) when it can't be drawn blurred now.
   */
  const snapshot = (): string | null | undefined => {
    const c = canvas.current
    if (!c || !c.width) return null
    // Face blur asked for and not done (the detection is running, or was cut short): the frame would show the faces as they are. No picture is kept
    // (the list shows a neutral one), and an earlier picture is dropped too.
    if (blurWanted && !analyzed) return null
    if (previewDown.current || stale.current.now) return undefined
    const outlines = !state.current.blurView
    try {
      if (outlines) {
        const v = video.current
        if (!v || v.readyState < 2) return undefined
        state.current.blurView = true
        draw()
        if (previewDown.current || stale.current.now) return undefined
      }
      const small = document.createElement('canvas')
      small.width = 160
      small.height = Math.max(1, Math.round((160 * c.height) / c.width))
      small.getContext('2d')!.drawImage(c, 0, 0, small.width, small.height)
      return small.toDataURL('image/jpeg', 0.7)
    } catch {
      return outlines ? undefined : null
    } finally {
      if (outlines) {
        state.current.blurView = false
        draw()
      }
    }
  }
  useEffect(() => {
    const id = projectId.current
    if (!id || storageFull.current) return
    const timer = setTimeout(() => {
      const state: ProjectState = {
        analysis: an, analyzed, blurWanted, checkDone, okDone, seenHoles, detectInfo, tracks, thumbs: [...thumbOf.entries()], off: [...off], idMark: idMark.current, look, cues, words, bleeped: [...bleeped], tone, voice,
        sfx, mark, subStyle, subTiming, cuts, denoise, enhance, loud: loudOn, background, steady: steadyLevel, aspect: exportOpts.aspect, safe: { on: safeOn, platform: safePlatform, mirrored: safeMirror },
      }
      const pic = savedPicture.current !== picture ? picture : undefined
      savedPicture.current = picture
      const thumb = snapshot()
      // The picture is stamped as drawn with the blur applied. When it can't be drawn now (the video isn't ready) the stamp is taken off: the list
      // shows a placeholder, never a frame taken before the blurs it holds were applied, and the picture is tried again shortly.
      const stamp = thumb === undefined ? { thumbStamp: 0 } : thumb ? { thumbStamp: THUMB_STAMP } : { thumbStamp: 0 }
      if (thumb === undefined && thumbRetries.current < 30) { thumbRetries.current++; setTimeout(() => setProjectTick((n) => n + 1), 1500) } else if (thumb !== undefined) thumbRetries.current = 0
      saveProject(id, { duration: dur, ...(thumb !== undefined ? { thumb } : {}), ...stamp, ...summarize(state) }, state, pic).catch(() => {
        storageFull.current = true
        setNotice(t('אין מקום לשמור את הפרויקט בדפדפן. אפשר להמשיך לערוך ולייצא.'))
      })
    // (Quickly while blur is wanted and not done: leaving the editor, or the browser closing the tab, must find "detection didn't finish" saved.)
    }, blurWanted && !analyzed ? 150 : 1200)
    return () => clearTimeout(timer)
  }, [projectTick, an, analyzed, blurWanted, checkDone, okDone, seenHoles, tracks, thumbOf, off, look, cues, words, bleeped, tone, voice, sfx, mark, subStyle, subTiming, cuts, denoise, enhance, loudOn, background, steadyLevel, exportOpts.aspect, safeOn, safePlatform, safeMirror, picture, dur])

  // A short message over the video (what a tool did, or why it couldn't).
  useEffect(() => {
    // Not counted while the "turn your phone" screen covers it.
    if (!notice || gateShown.value) return
    const id = setTimeout(() => setNotice(null), 4500)
    return () => clearTimeout(id)
  }, [notice, gateShown.value])

  useEffect(() => {
    try { localStorage.setItem(storageKey('substyle'), JSON.stringify(subStyle)) } catch {}
  }, [subStyle])

  // The watermark's font, loaded for the preview.
  useEffect(() => {
    let live = true
    if (!mark.image && mark.text.trim()) loadSubFont(mark, document.fonts, document.baseURI).then((ok) => { if (ok && live) redraw() })
    return () => { live = false }
  }, [mark.font, mark.round, mark.image, !!mark.text.trim()])

  // The subtitles' font, loaded for the preview (an imported one from the browser's storage).
  useEffect(() => {
    let live = true
    ;(async () => {
      const bytes = subStyle.customFont ? await getFont(subStyle.customFont) : null
      if (await loadSubFont(subStyle, document.fonts, document.baseURI, bytes)) { if (live) redraw() }
    })()
    return () => { live = false }
  }, [subStyle.font, subStyle.customFont, subStyle.round])

  // The logo, decoded once for the preview.
  useEffect(() => {
    if (!mark.image) { logo.current = null; return }
    const img = new Image()
    img.onload = () => { logo.current = img; redraw() }
    // A project saved before logos were kept as data has a dead object URL: no logo, rather than a blank one.
    const dead = mark.image
    img.onerror = () => { if (dead.startsWith('blob:')) setMark((m) => (m.image === dead ? { ...m, image: null } : m)) }
    img.src = mark.image
  }, [mark.image])

  // A changed sound list (or voice) is heard right away if the video is playing; with a changed
  // voice the video's own sound is muted and the processed one plays instead.
  useEffect(() => {
    const v = video.current
    if (!v) return
    v.muted = voiceAudio !== null
    if (!v.paused) scheduler.start(sfx, v.currentTime, voiceAudio?.buffer ?? null)
  }, [sfx, voiceAudio])

  // The voice change and the bleeps, processed in a worker (the sound is decoded once). Each
  // request has a number, and only the latest one's answer counts.
  const audioSeq = useRef(0)
  // (The worker is made at the first request on a low-memory device: an editor that only looks at the video holds no sound runtime. Elsewhere it is made at once, as before.)
  const audio = useMemo(() => {
    let w: Worker | null = null
    return { get: () => (w ??= new Worker(new URL('../workers/audio.worker.ts', import.meta.url), { type: 'module' })), end: () => { w?.terminate(); w = null } }
  }, [file, audioTry])
  useEffect(() => { if (!lowMemory()) audio.get(); return audio.end }, [audio])
  // A layout effect, so the sound counts as busy before the changed settings are ever painted.
  useLayoutEffect(() => {
    const seq = ++audioSeq.current
    setSoundFail(null)
    setNoAudio(false)
    setSoundInflight(false)
    if (voice === 'none' && bleeped.size === 0 && !cleanupOn(clean)) {
      setVoiceAudio(null)
      setVoiceBusy(false)
      return
    }
    setVoiceBusy(true)
    const audioWorker = audio.get()
    const hard = voice !== 'none' || bleeped.size > 0
    const failed = (over = true) => {
      if (audioSeq.current !== seq) return
      // Never silently the original voice: a voice change that did not happen blocks the export.
      setVoiceAudio(null)
      setVoiceBusy(false)
      // The worker died or answered with an error: nothing is coming. A silent one (the watchdog) may still answer, and until it does a request is in flight.
      if (over) setSoundInflight(false)
      setSoundFail({ hard })
    }
    audioWorker.onerror = () => failed()
    audioWorker.onmessageerror = () => failed()
    // A worker that is dead or stuck (its script did not load, or it hung) is a failure, with a retry. A long job is not:
    // the worker sends a message at least every few seconds while it works, and each one restarts this clock.
    const silentMs = Math.min(600000, Math.max(500, Number(new URLSearchParams(location.search).get('audiowd')) || 20000))
    let watchdog: ReturnType<typeof setTimeout> | undefined
    const timer = setTimeout(() => {
      audioWorker.onmessage = (e: MessageEvent<AudioMessage>) => {
        const m = e.data
        if (audioSeq.current !== seq) return
        // Any heartbeat shows the worker is alive, an older job's too: this request waits behind it.
        if (m.type === 'started' || m.type === 'progress') { clearTimeout(watchdog); watchdog = setTimeout(() => failed(false), silentMs); return }
        if ((m as { id?: number }).id !== seq) return
        clearTimeout(watchdog)
        setSoundInflight(false)
        if (m.type === 'done') {
          // A late answer, after the watchdog gave up, is a success all the same.
          setSoundFail(null)
          setVoiceBusy(false)
          setVoiceAudio({ rate: m.rate, data: m.data, buffer: makeBuffer(m.data, m.rate) })
          if (clean.loud) {
            setLoudGain(m.lufs === null ? null : m.gainDb)
            if (m.lufs === null) { setLoudOn(false); setNotice(t('לא נמצא דיבור למדידה')) }
            else if (loudGain === null) setNotice(t('העוצמה: %s ← %s', `\u2066${m.lufs.toFixed(1)} LUFS\u2069`, `\u2066${(m.lufs + m.gainDb).toFixed(1)} LUFS\u2069`))
          }
        } else if (m.type === 'error' && m.code === 'no-audio') {
          // Nothing to anonymise or clean: the video has no sound.
          setVoiceAudio(null)
          setVoiceBusy(false)
          setNoAudio(true)
          if (cleanupOn(clean)) setNotice(t('אין סאונד בסרטון'))
        } else failed()
      }
      const req: AudioRequest = { id: seq, file, voice, bleeps: bleepRanges(words, bleeped), tone, clean }
      setSoundInflight(true)
      audioWorker.postMessage(req)
      watchdog = setTimeout(() => failed(false), silentMs)
    }, 250)
    return () => { clearTimeout(timer); clearTimeout(watchdog) }
  }, [voice, bleeped, tone, words, clean, audio])

  const needsAudio = voice !== 'none' || bleeped.size > 0
  /** The sound isn't ready to be exported: still processing, or a voice change (or bleeps) without its processed sound. */
  const soundBlocked = voiceBusy || (needsAudio && !voiceAudio && !noAudio) || !!soundFail?.hard || soundInflight
  const retrySound = () => setAudioTry((n) => n + 1)
  // Only the voice change goes; the bleeps stay (and are made, or block the export again). They go only by their own action.
  const dropVoice = () => setVoice('none')
  const dropBleeps = () => setBleepedH(new Set())


  // Undo and redo. Quick changes in a row (typing, dragging a sound) are one step.
  const past = useRef<Snap[]>([])
  const future = useRef<Snap[]>([])
  const lastChange = useRef(0)
  const [historyVersion, setHistoryVersion] = useState(0)
  const snap = (): Snap => ({ an: anRef.current, off: state.current.off, sfx: state.current.sfx, cues: state.current.cues, words: state.current.words, bleeped: state.current.bleeped, tracks: state.current.tracks, cuts: state.current.cuts, analyzed: analyzedRef.current })
  /** Before a change: a new undo step, or ([merge]) the same one as a change just before it. */
  /** Counts every change to the history (record, undo, redo): the re-run's Undo toast stays only while it is what it was. */
  const histCount = useRef(0)
  const record = (merge = true) => {
    histCount.current++
    const now = performance.now()
    const burst = merge && now - lastChange.current < 800
    lastChange.current = merge ? now : 0
    future.current = []
    if (!burst) {
      past.current.push(snap())
      if (past.current.length > 100) past.current.shift()
    }
    setHistoryVersion((n) => n + 1)
  }
  const put = (s: Snap) => {
    histCount.current++
    // (The detection's flags come back with the blurs: undoing a re-run is the project as it was, notices included.)
    setAn(s.an.times.length === 0 ? { ...s.an, times: anRef.current.times, fps: anRef.current.fps } : s.an)
    setOff(s.off)
    setSfx(s.sfx)
    setCues(s.cues)
    setWords(s.words)
    setBleeped(s.bleeped)
    setTracks(s.tracks)
    setCuts(s.cuts)
    // Whether the faces were searched goes with the blurs: undoing the first detection is "not searched" again (the export warns), redoing it is protected again.
    setAnalyzed(s.analyzed)
    // A redo that brings the first detection back is blur asked for again: undoing it then reads "not finished", never "off".
    if (s.analyzed) setBlurWanted(true)
    // (Blur being wanted is not in the history: only the person's own choice turns it off, so undo never saves a project as "off" with faces unsearched.)
    if (s.tracks.every((tr) => tr.id !== state.current.selected)) setSelected(null)
    setSelectedCue((id) => (id !== null && s.cues.some((c) => c.id === id) ? id : null))
    lastChange.current = 0
    setHistoryVersion((n) => n + 1)
  }
  const undo = () => {
    if (following) return
    const s = past.current.pop()
    if (!s) return
    future.current.push(snap())
    put(s)
  }
  const redo = () => {
    if (following) return
    const s = future.current.pop()
    if (!s) return
    past.current.push(snap())
    put(s)
  }
  const setOffH = (v: Set<number> | ((s: Set<number>) => Set<number>)) => { record(false); setOff(v) }
  const setSfxH = (v: SfxClip[] | ((s: SfxClip[]) => SfxClip[])) => { record(); setSfx(v) }
  const setCuesH = (v: Cue[], step = false) => { record(!step); setCues(v) }
  /** Bleeped words are part of the undo steps (a quick run of taps is one). */
  const setBleepedH = (v: Set<number>) => {
    record(true)
    setBleeped(v)
    // A translation that showed is brought back or waits to be made again (lib/retranslate.ts): the same undo step.
    const { cues: now, words: w, bleeped: was } = state.current
    const from = { words: w, bleeped: was, orphans: orphansOf(now, was, w) }, to = { words: w, bleeped: v, orphans: orphansOf(now, v, w) }
    const next = afterBleeps(now, from, to, canTranslate())
    setCues(next)
    // Translations typed by hand that this change hides: said, so that it is no surprise.
    const hid = subStyle.maskBleeped === false ? 0 : typedHidden(now, next, from, to)
    if (hid > 0) setNotice(hid === 1 ? t('תרגום אחד שערכת ביד מוסתר עד שתבדוק אותו') : t('%d תרגומים שערכת ביד מוסתרים עד שתבדוק אותם', hid))
  }
  /** The subtitles replaced as one undo step, with the words and the bleeps that belong to them. */
  const replaceSubs = (c: Cue[], w: Word[], b: Set<number>) => { record(false); setCues(c); setWords(w); setBleeped(b) }
  const setTracksH = (v: Track[] | ((s: Track[]) => Track[]), merge = false) => { record(merge); setTracks(v) }
  const setCutsH = (v: Range[]) => { record(false); setCuts(v) }
  const seek = (at: number) => { const v = video.current; if (v) v.currentTime = at }
  const frameNow = () => frameAt(state.current.times, state.current.mediaTime)
  const timelineControls = useRef<{ zoom?: (f: number) => void }>({}).current

  const toggle = (id: number) => {
    setOffH((s) => {
      const n = new Set(s)
      if (n.has(id)) n.delete(id)
      else n.add(id)
      return n
    })
  }

  /** The detection's mode and sensitivity as the video was detected (the sheet starts there). */
  const detectedAs = (): DetectChoice => ({ mode: modeOf(!!an.sensitive, !!an.fast, !!an.selfie), sensitivity: an.sensitivity ?? 0 })
  /** "Run" in the sheet: ask what to do with the blurs there (unless a remembered choice, or no blur, answers), then run. */
  const rerunChosen = (choice: DetectChoice) => {
    setRerunSheet(false)
    if (state.current.tracks.length === 0) return void startRerun(choice, 'add')
    const known = getChoice(RERUN_KEY)
    if (known === 'add' || known === 'replace') void startRerun(choice, known)
    else setRerunAsk(choice)
  }
  const stopRerun = () => {
    // Grouping is the last, optional step of the detection: Cancel there keeps the faces found (blurred, ungrouped) and ends only it.
    if (detGrouping !== null && skipGrouping.current) { skipGrouping.current(); return }
    userStop.current = true
    rerunAbort.current?.abort()
  }
  /** Finds the faces again with the existing detection pipeline; Stop (or leaving) ends the worker and changes nothing. */
  const startRerun = async (choice: DetectChoice, mode: RerunMode, restart = false) => {
    if (rerunAbort.current) {
      if (!restart) return
      // Stopped for the new one (never by the person): the old run ends quietly, the strip stays on "detecting" and the export stays blocked.
      userStop.current = false
      rerunAbort.current.abort()
    }
    setSelected(null)
    setAdding(false)
    const ctl = new AbortController()
    rerunAbort.current = ctl
    runChoice.current = choice
    setBlurWanted(true)
    setRerunToast(null)
    // From here the preview draws nothing of the search (a first search shows the original video with its label; with faces found before, their blurs stay as they were): set now, not at the next render.
    found.current = null
    live.current.detecting = true
    redraw()
    setRerunProgress(0)
    setDetFail(null)
    // Whether this run groups the faces by itself (it does unless the person turned that off or the rule waits for Wi-Fi).
    runGroups.current = groupWithDetection()
    setDetStats(null); setDetVideo(null); setDetGrouping(null); setDetStep(0)
    detStarted.current = performance.now()
    let noteAt: number | null = null
    try {
      const res = await findFaces(file, choice.mode === 'extended', setRerunProgress, ctl.signal, { fast: choice.mode === 'fast', selfie: choice.mode === 'selfie', sensitivity: choice.sensitivity }, {
        // A note in the tab's storage while this runs, made once the detection really starts (not while it waits for the subtitles): a page the browser closes under it is told on the home screen (lib/crashmark.ts).
        onStart: () => {
          installAnalysisMark()
          // The browser closed the page under the last detection: this one runs lighter (lib/lowmem.ts level 2), said before it starts.
          if (killedCount() > 0) setNotice(t('בפעם הקודמת הדפדפן סגר את הדף. נשתמש במצב קל יותר.'))
          noteAt = Date.now()
          markAnalysis({ at: noteAt, mode: choice.mode, mb: Math.round(file.size / 1e5) / 10 })
        },
        onEnd: () => { if (noteAt !== null) clearAnalysisIf(noteAt) },
        onStep: setDetStep,
        onReady: (v) => { setDetVideo(v); detStarted.current = performance.now() },
        onStats: setDetStats,
        // The faces of a first search, as soon as they are found: they are drawn at once (a paused picture would wait) while they are grouped.
        // (A run on faces searched before keeps their blurs in the picture until the result replaces them.)
        ...(analyzedRef.current ? {} : { onFound: (f) => { if (rerunAbort.current === ctl) { found.current = f; redraw() } } }),
        onGrouping: setDetGrouping,
        onControl: (c) => { skipGrouping.current = c.skipGrouping },
        onRuleSkip: () => { runGroups.current = false },
      })
      if (ctl.signal.aborted) return
      applyRerun(res, mode)
    } catch (e) {
      if (!(e instanceof Aborted)) {
        const msg = String((e as Error)?.message ?? e)
        const why = (e instanceof StepError && e.code === 'codec') ? t('הדפדפן לא מצליח לפענח את הסרטון הזה (%s). נסה Chrome או Safari מעודכנים.', msg.replace("can't decode ", '')) : isMemoryError(msg) ? t('אין מספיק זיכרון במכשיר כדי לזהות פנים בסרטון הזה. סגור לשוניות ואפליקציות אחרות ונסה שוב. אם זה חוזר, נסה סרטון קצר יותר או ברזולוציה נמוכה יותר.') : t('זיהוי הפנים נכשל')
        setDetFail(why)
        setNotice(why)
      }
    } finally {
      // (A run another one took over from leaves everything to that one.)
      if (rerunAbort.current === ctl) {
        clearAnalysis()
        found.current = null
        live.current.detecting = false
        setDetGrouping(null)
        skipGrouping.current = null
        rerunAbort.current = null
        runChoice.current = null
        setRerunProgress(null)
        setClosedNotes([])
        userStop.current = false
      }
    }
  }
  /**
   * The found faces come in (one undo step). The blurs are read as they are now, so what was edited while it ran stays. The detection's
   * flags (notices, the check) follow the run: the new run's for Replace, the stricter of the two for Add.
   */
  const applyRerun = (res: { analysis: Analysis; thumbs: (string | null)[]; ms: number; backend: string }, mode: RerunMode) => {
    const old = anRef.current
    const fresh = res.analysis
    const firstSearch = !analyzedRef.current
    // Looked for now: blur is on from here (with whatever was found, or nothing: the strip and the export say so).
    setAnalyzed(true)
    setBlurWanted(true)
    const same = sameFrames(old.times, fresh.times)
    const cur = same ? state.current.tracks : state.current.tracks.map((tr) => resample(tr, old.times, fresh.times))
    const m0 = mergeRerun(cur, state.current.off, fresh.tracks, mode, idMark.current)
    // A person the run made of blurs that are off and blurs that are on is never kept as one: the off ones go to people of their own.
    const m = { ...m0, tracks: separateOff(m0.tracks, m0.off, new Set(m0.added.map((x) => x.id))) }
    for (const tr of m.added) idMark.current = Math.max(idMark.current, tr.id + 1)
    // The crops for grouping: the earlier plan's, and the new run's for the blurs it added (under their new ids).
    const plan = [...(same ? old.reidPlan ?? [] : []), ...(fresh.reidPlan ?? []).flatMap((pk) => m.added.filter((tr) => m.from.get(tr.id) === pk.id).map((tr) => ({ ...pk, id: tr.id })))]
    const flags = mergeFlags(old, fresh, mode)
    const nextAn: Analysis = { ...(same ? old : fresh), ...flags, reidPlan: plan.length ? plan : undefined }
    // A new detection: its notice is said again.
    setCheckDone(false)
    setOkDone(false)
    setSeenHoles([])
    holeAt.current = -1
    const info = t('זמן עיבוד: %s', duration(res.ms / 1000)) + ' · ' + t('הזיהוי רץ על %s', res.backend === 'webgpu' ? t('המעבד הגרפי') : t('המעבד'))
    if (m.added.length === 0 && m.removed.length === 0) {
      // The first successful search still gets a step (undo goes back to "not searched"); a later re-run that changes nothing makes none.
      if (firstSearch) record(false)
      // The flags still follow, so a weaker run never hides a notice.
      if (!same) setTracks(cur)
      setAn(nextAn)
      // The raised flags go into every undo and redo step too (Android's EditModel.raiseDetection does the same): no undo or redo brings back weaker ones.
      if (mode === 'add') for (const st of [...past.current, ...future.current]) st.an = { ...st.an, ...mergeFlags(st.an, fresh, 'add') }
      setDetectInfo(info)
      setNotice(t('לא נמצאו פנים נוספים'))
      return
    }
    const thumbAt = new Map(fresh.tracks.map((tr, k): [number, string | null] => [tr.id, res.thumbs[k] ?? null]))
    record(false)
    setAn(nextAn)
    setTracks(m.tracks)
    setOff(m.off)
    // A run that was to group its faces and left some ungrouped (it failed, or Cancel skipped it) is not retried by itself: the Faces panel says so and keeps the button.
    if (runGroups.current) autoTried.current.add(m.tracks.filter((x) => !x.manual && x.person === undefined).map((x) => x.id).sort((p, q) => p - q).join(','))
    // (Pictures of blurs that went stay: an undo brings them back.)
    setThumbOf((prev) => new Map([...prev, ...m.added.map((tr): [number, string | null] => [tr.id, thumbAt.get(m.from.get(tr.id)!) ?? null])]))
    setSelected(null)
    setDetectInfo(info)
    const n = m.added.length
    const text = mode === 'add'
      ? firstSearch ? (n === 1 ? t('נמצא פנים אחד') : t('נמצאו %d פנים', n))
      : (n === 1 ? t('נמצאו פנים נוספים: אחד') : t('נמצאו %d פנים נוספים', n))
      : (n === 0 ? t('הוחלף: לא נמצאו פנים') : n === 1 ? t('הוחלף: פנים אחד') : t('הוחלף: %d פנים', n))
    setRerunToast({ text, token: histCount.current })
  }

  const updateSfx = (id: number, patch: Partial<SfxClip>) => setSfxH((list) => list.map((c) => (c.id === id ? { ...c, ...patch } : c)).sort((a, b) => a.at - b.at))
  const selectedClip = sfx.find((c) => c.id === selectedSfx) ?? null

  // How long each placed sound is (for its block on the timeline).
  useEffect(() => {
    for (const c of sfx) {
      if (sfxLength.has(c.sound)) continue
      loadSfx(c.sound).then((b) => setSfxLength((m) => new Map(m).set(c.sound, b.duration))).catch(() => {})
    }
  }, [sfx])

  // ---------------------------------------------------------------- blurs by hand

  /** The blur under a point of the video (fractions), if any: the nearest center. */
  const blurAt = (fx: number, fy: number): number | null => {
    const x = fx * W, y = fy * H
    const i = frameAt(times, state.current.mediaTime)
    let hit: number | null = null, best = Infinity
    for (const tr of state.current.tracks) {
      for (const el of ellipsesOf(tr, i)) {
        const d = Math.hypot((x - el.cx) / el.rx, (y - el.cy) / el.ry)
        if (d < 1.1 && d < best) { best = d; hit = tr.id }
      }
    }
    return hit
  }

  /** A square picture of [box] on the frame shown, for the blurs' list. */
  const grabThumb = (box: Box): string | null => {
    const v = video.current
    // (Never while the faces are first searched: the frame is bare, and the crop would be kept, unblurred, with the video.)
    const searching = (live.current.detecting || state.current.searching) && !analyzedRef.current
    if (!v || v.readyState < 2 || !v.videoWidth || searching) return null
    const c = document.createElement('canvas')
    c.width = c.height = 160
    const ctx = c.getContext('2d')!
    const vw = v.videoWidth, vh = v.videoHeight
    const r = Math.max(box[2] * vw, box[3] * vh) * 0.8
    ctx.fillStyle = '#000'
    ctx.fillRect(0, 0, 160, 160)
    ctx.drawImage(v, box[0] * vw - r, box[1] * vh - r, 2 * r, 2 * r, 0, 0, 160, 160)
    try { return c.toDataURL('image/jpeg', 0.8) } catch { return null }
  }

  const followWorker = useRef<Worker | null>(null)
  useEffect(() => () => followWorker.current?.terminate(), [])
  const runFollow = (req: FollowRequest, onMsg: (m: FollowMessage) => void) => {
    followWorker.current?.terminate()
    const w = new Worker(new URL('../workers/follow.worker.ts', import.meta.url), { type: 'module' })
    followWorker.current = w
    const end = () => { w.terminate(); if (followWorker.current === w) followWorker.current = null }
    w.onmessage = (e: MessageEvent<FollowMessage>) => { if (e.data.type !== 'progress') end(); onMsg(e.data) }
    w.onerror = (e) => { end(); onMsg({ type: 'error', message: e.message || 'error' }) }
    w.postMessage(req)
  }

  /** Every frame's time (from the packets), for a video whose faces weren't searched yet. */
  const frameTimes = (): Promise<{ times: Float64Array; fps: number }> => {
    if (times.length) return Promise.resolve({ times, fps: an.fps })
    return new Promise((resolve, reject) => runFollow({ type: 'times', file }, (m) => {
      if (m.type === 'times') { setAn((a) => ({ ...a, times: m.times, fps: m.fps })); resolve(m) }
      else if (m.type === 'error') reject(new Error(m.message))
    }))
  }

  /** The source's codec and frame rate (and its frame times, if they weren't known), for the export's choices. */
  const probe = () => {
    const w = new Worker(new URL('../workers/follow.worker.ts', import.meta.url), { type: 'module' })
    w.onmessage = (e: MessageEvent<FollowMessage>) => {
      w.terminate()
      const m = e.data
      if (m.type !== 'times') { if (m.type === 'error') console.warn('[probe] the source could not be read:', m.message); return }
      setSrcInfo({ codec: m.codec, fps: m.fps, bitrate: m.bitrate, audioBitrate: m.audioBitrate, hdr: m.hdr })
      if (!state.current.times.length) setAn((a) => (a.times.length ? a : { ...a, times: m.times, fps: m.fps }))
    }
    w.onerror = (e) => { console.warn('[probe] worker failed:', e.message); w.terminate() }
    w.postMessage({ type: 'times', file } satisfies FollowRequest)
  }

  /** Follows blur [tr] from frame [from]: 0 both ways (a new one), 1 forward, -1 back. */
  const follow = (tr: Track, from: number, dir: number, tm: Float64Array, fps: number) => {
    const sc = tr.scale ?? 1
    const b = boxNear(tr, from)
    setFollowing({ id: tr.id, progress: 0 })
    runFollow({
      type: 'follow', file, times: tm, fps, from, dir,
      box: [b[0], b[1], b[2] * sc, b[3] * sc],
      guides: state.current.tracks.filter((x) => !x.manual && x.id !== tr.id).map((x) => ({ first: x.first, boxes: x.boxes })),
    }, (m) => {
      if (m.type === 'progress') { setFollowing({ id: tr.id, progress: m.progress }); return }
      setFollowing(null)
      if (m.type !== 'done') { setNotice(t('לא הצלחתי לעקוב מכאן. אפשר להזיז את הטשטוש ולקבוע התחלה וסוף ידנית.')); return }
      const n = m.boxes.length / 4
      if (n <= 1) { setNotice(t('לא הצלחתי לעקוב מכאן. אפשר להזיז את הטשטוש ולקבוע התחלה וסוף ידנית.')); return }
      // Followed at the size shown; kept without the user's size.
      for (let k = 0; k < n; k++) { m.boxes[k * 4 + 2] /= sc; m.boxes[k * 4 + 3] /= sc }
      const apply = (ts: Track[]) => ts.map((x) => (x.id === tr.id ? applyFollow(x, from, m, dir) : x))
      // A new blur's following is part of adding it (one undo step).
      if (dir === 0) setTracks(apply)
      else setTracksH(apply)
      setNotice(t('הטשטוש עוקב %s שניות. בדוק וקצר אם צריך.', (n / Math.max(1, fps)).toFixed(1)))
    })
  }
  const cancelFollow = () => {
    followWorker.current?.terminate()
    followWorker.current = null
    setFollowing(null)
  }

  /** A new blur where the video was tapped (sized from a face found there, if any), then followed both ways. */
  const addAt = async (fx: number, fy: number) => {
    setAdding(false)
    video.current?.pause()
    let tm = times, fps = an.fps
    try {
      if (!tm.length) ({ times: tm, fps } = await frameTimes())
    } catch {
      setNotice(t('מעקב אוטומטי לא זמין לסרטון הזה'))
      return
    }
    const i = frameAt(tm, state.current.mediaTime)
    let box: Box | null = null
    for (const tr of state.current.tracks) {
      if (tr.manual) continue
      const b = trackBox(tr, i)
      if (b && Math.abs(fx - b[0]) < b[2] / 2 && Math.abs(fy - b[1]) < b[3] / 2) box = [b[0], b[1], b[2], b[3]]
    }
    if (!box) {
      const h = Math.min(0.6, NEW_BLUR * 1.25 * W / H)
      box = [fx, fy + 0.06 * h, NEW_BLUR, h]
    }
    const tr = newTrack(freshId(state.current.tracks), i, box)
    setTracksH((ts) => [...ts, tr])
    setThumbOf((m) => new Map(m).set(tr.id, grabThumb(box!)))
    setSelected(tr.id)
    setSelectedSfx(null)
    setSelectedCue(null)
    follow(tr, i, 0, tm, fps)
  }

  const selTrack = tracks.find((tr) => tr.id === selected) ?? null
  const changeSel = (f: (tr: Track) => Track | null, merge = false) => {
    if (!selTrack) return
    const next = f(selTrack)
    if (next) setTracksH((ts) => ts.map((x) => (x.id === selTrack.id ? next : x)), merge)
  }
  const splitSel = () => {
    if (!selTrack) return
    const id = freshId(tracks)
    const parts = split(selTrack, frameNow(), id)
    if (!parts) { setNotice(t('כדי לפצל, הזז את הסמן לתוך טווח הטשטוש')); return }
    setTracksH((ts) => ts.flatMap((x) => (x.id === selTrack.id ? parts : [x])))
    setThumbOf((m) => new Map(m).set(id, m.get(selTrack.id) ?? null))
    if (off.has(selTrack.id)) setOff((s) => new Set(s).add(id))
    setSelected(id)
  }
  const deleteSel = () => {
    if (!selTrack) return
    // One undo step: the blur goes, and so does its place in the off list (a later blur must never be born turned off).
    setTracksH((ts) => ts.filter((x) => x.id !== selTrack.id))
    setOff((s) => { if (!s.has(selTrack.id)) return s; const n = new Set(s); n.delete(selTrack.id); return n })
    setSelected(null)
  }

  // A tap on a blur in the video selects it (dragging the selected one moves it); with "add a
  // blur" on, a tap places one; elsewhere a tap plays or pauses.
  const press = useRef<{ x: number; y: number; fx: number; fy: number; hit: number | null; base: Track | null; moved: boolean; far: boolean; at: number; cut: boolean } | null>(null)
  const toFrac = (e: PointerEvent): [number, number] => {
    const r = canvas.current!.getBoundingClientRect()
    return [(e.clientX - r.left) / r.width, (e.clientY - r.top) / r.height]
  }
  // Two fingers on the video resize the selected blur (as the app's pinch; the slider in its bar does the same).
  const touches = useRef(new Map<number, [number, number]>())
  const pinch = useRef<{ id: number; dist: number; scale: number; recorded: boolean } | null>(null)
  const onScreenDown = (e: PointerEvent) => {
    if (!canvas.current) return
    // A button or a field over the picture (a message, the guides' menu) is its own.
    if ((e.target as Element).closest?.('button, input, select, textarea, label, a')) return
    if (e.isPrimary) touches.current.clear()
    touches.current.set(e.pointerId, [e.clientX, e.clientY])
    if (touches.current.size === 2 && !adding && !following) {
      const tr = state.current.tracks.find((x) => x.id === state.current.selected)
      if (tr && trackBoxes(tr, frameAt(times, state.current.mediaTime)).length > 0) {
        const [a, b] = [...touches.current.values()]
        // The first finger's tap is no tap any more, and nothing moves while the two are down.
        press.current = null
        pinch.current = { id: tr.id, dist: Math.max(20, Math.hypot(a[0] - b[0], a[1] - b[1])), scale: tr.scale ?? 1, recorded: false }
        for (const id of touches.current.keys()) { try { (e.currentTarget as HTMLElement).setPointerCapture(id) } catch {} }
        return
      }
    }
    if (touches.current.size > 1) { press.current = null; return }
    const [fx, fy] = toFrac(e)
    // Nothing is hit on the black around the picture (a blur is never drawn there).
    const hit = adding || offPicture(fx, fy) ? null : blurAt(fx, fy)
    const base = hit !== null && hit === selected && !following ? state.current.tracks.find((x) => x.id === hit) ?? null : null
    // (The cut's bar closes on this very press, before this: that is kept, so the tap that closes it plays nothing.)
    press.current = { x: e.clientX, y: e.clientY, fx, fy, hit, base, moved: false, far: false, at: e.timeStamp, cut: !!cutBar || cutClosedBy.current === e.timeStamp }
    if (base) (e.currentTarget as HTMLElement).setPointerCapture(e.pointerId)
  }
  const onScreenMove = (e: PointerEvent) => {
    if (touches.current.has(e.pointerId)) touches.current.set(e.pointerId, [e.clientX, e.clientY])
    const pc = pinch.current
    if (pc) {
      if (touches.current.size < 2) return
      const [a, b] = [...touches.current.values()]
      const sc = Math.min(MAX_SCALE, Math.max(MIN_SCALE, pc.scale * Math.hypot(a[0] - b[0], a[1] - b[1]) / pc.dist))
      // One undo step for the whole pinch.
      if (!pc.recorded) { pc.recorded = true; record(false) }
      setTracks((ts) => ts.map((x) => (x.id === pc.id ? { ...x, scale: sc } : x)))
      return
    }
    const d = press.current
    if (d && Math.hypot(e.clientX - d.x, e.clientY - d.y) >= 6) d.far = true
    if (!d?.base) return
    if (!d.moved && Math.hypot(e.clientX - d.x, e.clientY - d.y) < 6) return
    if (!d.moved) { d.moved = true; record(false) }
    const [fx, fy] = toFrac(e)
    const moved = shift(d.base, fx - d.fx, fy - d.fy)
    setTracks((ts) => ts.map((x) => (x.id === moved.id ? moved : x)))
  }
  const onScreenUp = (e?: PointerEvent) => {
    if (e) touches.current.delete(e.pointerId)
    if (pinch.current) { if (touches.current.size < 2) pinch.current = null; press.current = null; return }
    if (touches.current.size > 0) { press.current = null; return }
    const d = press.current
    press.current = null
    // Only a tap: a drag is none.
    if (!d || d.moved || d.far) return
    if (adding) { if (!offPicture(d.fx, d.fy)) void addAt(d.fx, d.fy); return }
    if (d.hit !== null && d.hit !== selected) { setSelected(d.hit); setSelectedSfx(null); setSelectedCue(null) }
    // On nothing, or on the blur already selected: the selection is cleared (not by a press held long).
    else if (selected !== null || selectedCue !== null || selectedSfx !== null || d.cut) { if (!e || e.timeStamp - d.at < 500) clearSelection() }
    else playPause()
  }
  const offPicture = (fx: number, fy: number) => fx < 0 || fx > 1 || fy < 0 || fy > 1
  const clearSelection = () => {
    if (following) return
    setSelected(null); setSelectedSfx(null); setSelectedCue(null); setCutSel(null)
  }
  // A tap on an empty part of the row of the time and the play button clears the selection too.
  const rowPress = useRef<{ x: number; y: number; at: number } | null>(null)
  const onRowDown = (e: PointerEvent) => {
    rowPress.current = (e.target as Element).closest?.('button, input, a, .sel-sfx') ? null : { x: e.clientX, y: e.clientY, at: e.timeStamp }
  }
  const onRowUp = (e: PointerEvent) => {
    const d = rowPress.current
    rowPress.current = null
    if (d && !adding && Math.hypot(e.clientX - d.x, e.clientY - d.y) < 6 && e.timeStamp - d.at < 500) clearSelection()
  }

  // ---------------------------------------------------------------- cuts

  const cutSilences = (minPause: number) => {
    setCutBusy(true)
    const w = new Worker(new URL('../workers/audio.worker.ts', import.meta.url), { type: 'module' })
    w.onmessage = (e: MessageEvent<AudioMessage>) => {
      const m = e.data
      if (m.type === 'started' || m.type === 'progress') return
      w.terminate()
      setCutBusy(false)
      if (m.type !== 'silences') { setNotice(t('אין סאונד בסרטון')); return }
      const before = cutTotal(state.current.cuts)
      const { ranges, added } = addCuts(state.current.cuts, m.ranges)
      if (added === 0) { setNotice(t('לא נמצאו שתיקות ארוכות')); return }
      setCutsH(ranges)
      setNotice(t('נחתכו %d שתיקות · %s שנ׳', added, (cutTotal(ranges) - before).toFixed(1)))
    }
    w.onerror = () => { w.terminate(); setCutBusy(false); setNotice(t('אין סאונד בסרטון')) }
    const req: AudioRequest = { type: 'silences', file, minPause, words: words.map(mendedSpan) }
    w.postMessage(req)
  }
  const cutFillers = () => {
    const { ranges, added } = addCuts(cuts, words.filter((w) => isFiller(w.text)).map(wordSpan))
    if (added === 0) { setNotice(t('לא נמצאו מילות מילוי בכתוביות')); return }
    setCutsH(ranges)
    setNotice(t('נחתכו %d מילות מילוי', added))
  }

  /** The video plays while the faces are found (on a phone too), as it was before the search. Not on a low-memory device (an iPhone: the profile of lib/lowmem.ts): its player rests while the faces are found, and plays again when the detection ends. */
  const playLocked = lowMemory() && rerunProgress !== null
  live.current.hidden = hidden
  live.current.detecting = rerunProgress !== null
  live.current.locked = playLocked
  // The label of a first search: from its start until a frame is drawn with what it found (see [bare]).
  const notYet = bare || (rerunProgress !== null && !analyzed && !found.current)
  const subsAtTop = cues.length > 0 && subStyle.position < 0.3 && (!full || exportOpts.burn !== false)
  // The detection began or ended (finished, stopped, failed): the picture is drawn again now (a paused one would keep the unsearched one).
  useEffect(() => {
    if (playLocked) { reviveGen.current++; video.current?.pause() }
  }, [playLocked])
  const detectSeen = useRef(false)
  useEffect(() => { if (!detectSeen.current) { detectSeen.current = true; return } redraw() }, [rerunProgress === null])
  useEffect(() => { if (hidden) reviveGen.current++ }, [hidden])
  /** The timeline scrubs the video live: one seek at a time, the latest wanted time wins (a 4K seek takes long; the picture is drawn with the blur from each frame that arrives). */
  const scrubSeek = useRef({ at: -1, busy: false })
  const scrubTo = (at: number) => {
    const v = video.current
    if (!v) return
    const sk = scrubSeek.current
    if (!sk.busy) {
      sk.busy = true
      sk.at = -1
      v.currentTime = at
      const done = () => {
        v.removeEventListener('seeked', done)
        sk.busy = false
        if (sk.at >= 0) { const n = sk.at; sk.at = -1; scrubTo(n) }
      }
      v.addEventListener('seeked', done)
      // A seek that never ends must not block the next ones.
      setTimeout(() => { if (sk.busy) { v.removeEventListener('seeked', done); sk.busy = false; if (sk.at >= 0) { const n = sk.at; sk.at = -1; scrubTo(n) } } }, 3000)
    } else sk.at = at
  }
  const playPause = () => {
    const v = video.current
    if (!v) return
    if (v.paused && playLocked) return
    if (v.paused) v.play().catch(() => {})
    else v.pause()
  }

  // The keyboard, on a computer: Space, J K L, the arrows (a frame), Ctrl+Z / Ctrl+Shift+Z,
  // − and + (the timeline's zoom), 1 to 5 (the groups), Delete (the selected sound).
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if (e.defaultPrevented) return // (a control that took the key, as the task stack's arrows, keeps it)
      const el = e.target as HTMLElement | null
      if (el && (el.tagName === 'INPUT' || el.tagName === 'TEXTAREA' || el.tagName === 'SELECT' || el.isContentEditable)) return
      if (hidden) return
      if (e.key === 'Escape' && full) { closeFull(); return }
      if (e.key === 'Escape') { setCutSel(null); setAdding(false); setSelected(null); setSelectedSfx(null); setSelectedCue(null); setCutStart(null); return }
      const v = video.current
      if (!v) return
      const k = e.key
      const end = isFinite(v.duration) ? v.duration : dur
      if ((e.ctrlKey || e.metaKey) && (k === 'z' || k === 'Z')) { e.preventDefault(); if (e.shiftKey) redo(); else undo(); return }
      if ((e.ctrlKey || e.metaKey) && (k === 'y' || k === 'Y')) { e.preventDefault(); redo(); return }
      if (e.ctrlKey || e.metaKey || e.altKey) return
      switch (k) {
        case ' ': e.preventDefault(); playPause(); break
        case 'k': case 'K': v.pause(); break
        case 'j': case 'J': v.currentTime = Math.max(0, v.currentTime - 2); break
        case 'l': case 'L': if (v.paused) { if (!playLocked) v.play().catch(() => {}) } else v.currentTime = Math.min(end, v.currentTime + 2); break
        case 'ArrowLeft': e.preventDefault(); stepFrame(-1); break
        case 'ArrowRight': e.preventDefault(); stepFrame(1); break
        case '-': case '_': timelineControls.zoom?.(1 / 1.5); break
        case '+': case '=': timelineControls.zoom?.(1.5); break
        case '1': case '2': case '3': case '4': case '5': pickGroup(GROUPS[Number(k) - 1][0], true); break
        case 'Delete': case 'Backspace':
          if (selectedSfx !== null) { setSfxH((list) => list.filter((c) => c.id !== selectedSfx)); setSelectedSfx(null) }
          else if (selected !== null && !following) deleteSel()
          else if (selCue) deleteCue()
          break
      }
    }
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  }, [hidden, selectedSfx, selected, selectedCue, cues, bleeped, following, tracks, dur, an, full])

  // ---------------------------------------------------------------- the selected subtitle

  const sortedCues = useMemo(() => [...cues].sort((a, b) => a.start - b.start), [cues])
  const selCue = cues.find((c) => c.id === selectedCue) ?? null
  const cueAtIdx = selCue ? sortedCues.findIndex((c) => c.id === selCue.id) : -1
  const selectCue = (id: number | null) => { setSelectedCue(id); if (id !== null) { setSelected(null); setSelectedSfx(null); setCueOpen(!phone) } }
  /** A link into one line ("Go to the subtitle"): with columns, the text column is where it opens. */
  const goToLine = (id: number) => {
    if (columns > 1) { setTab('subs'); setPanelOpen(true); jumpTo('list') }
    selectCue(id)
  }
  /** The selected subtitle now starts (or ends) at the playhead: the video's words stay where they were said. */
  const cueEdgeHere = (start: boolean) => {
    if (!selCue || !handTimes()) return
    const [lo, hi] = cueRoom(cues, selCue, dur)
    setCuesH(cues.map((c) => (c.id === selCue.id ? retimeCue(c, start, state.current.mediaTime, lo, hi) : c)), true)
  }
  const splitSelCue = () => {
    if (!selCue) return
    video.current?.pause()
    const parts = splitCueAtTime(selCue, showView.stored(state.current.mediaTime), words, bleeped, orphans)
    if (!parts) { setNotice(t('אי אפשר לפצל כאן: הכתובית קצרה מדי, יש בה מילה אחת, או שמילה מוסתרת לא תישאר מוסתרת')); return }
    setCuesH(cues.flatMap((c) => (c.id === selCue.id ? parts : [c])), true)
  }
  /** Merge with the next subtitle or the one before it; the bar's Merge (auto) takes the next one, the last one the one before (as the app's). */
  const mergeSelCue = (with_: 'next' | 'prev' | 'auto' = 'auto') => {
    if (!selCue) return
    const next = with_ === 'prev' ? undefined : sortedCues[cueAtIdx + 1]
    const prev = with_ === 'next' ? undefined : sortedCues[cueAtIdx - 1]
    if (next) setCuesH(cues.filter((c) => c.id !== next.id).map((c) => (c.id === selCue.id ? mergeCues(selCue, next) : c)), true)
    else if (prev) { setCuesH(cues.filter((c) => c.id !== selCue.id).map((c) => (c.id === prev.id ? mergeCues(prev, selCue) : c)), true); setSelectedCue(prev.id) }
  }
  function deleteCue() {
    if (!selCue) return
    setCuesH(cues.filter((c) => c.id !== selCue.id), true)
    setSelectedCue(null)
    // Its words stay bleeped (the sound is as it was): the subtitles tab lists the bleeps no subtitle has and can remove them.
    const n = cueWi(selCue).filter((k) => bleeped.has(k) && !cues.some((c) => c.id !== selCue.id && cueWi(c).includes(k))).length
    if (n > 0) setNotice(n === 1 ? t('הכתובית נמחקה. מילה מצופצפת אחת נשארת מצופצפת בסאונד.') : t('הכתובית נמחקה. %d מילים מצופצפות נשארות מצופצפות בסאונד.', n))
  }
  /** Split before the word at [at] of the selected subtitle's text (its properties' word chips). */
  const splitSelAt = (at: number) => {
    if (!selCue) return
    const parts = splitCue(selCue, at, words, bleeped, orphans)
    if (!parts) { setNotice(t('אי אפשר לפצל כאן: הכתובית קצרה מדי, יש בה מילה אחת, או שמילה מוסתרת לא תישאר מוסתרת')); return }
    setCuesH(cues.flatMap((c) => (c.id === selCue.id ? parts : [c])), true)
  }
  const patchCue = (patch: Partial<Cue>) => { if (selCue) setCuesH(cues.map((c) => (c.id === selCue.id ? { ...c, ...patch } : c))) }
  const bleepMarks = useMemo(() => bleepRanges(words, bleeped), [words, bleeped])
  const cueSpeakers = cues.reduce((m, c) => Math.max(m, c.speaker ?? 0), 0)

  // The people: tracks of one face seen in several stretches share `Track.person` (lib/reid.ts). A blur turned on or off here is one per
  // person; every stretch keeps its own state, so a person with some stretches off is shown as partly blurred (never counted as blurred).
  const people = useMemo(() => peopleOf(tracks), [tracks])
  const personNo = useMemo(() => new Map(people.flatMap((p, k) => p.tracks.map((tr): [number, number] => [tr.id, k + 1]))), [people])
  const blurredAll = (p: Person) => p.tracks.every((tr) => !off.has(tr.id))
  const enabled = tracks.filter((tr) => !off.has(tr.id))
  const peopleBlurred = people.filter(blurredAll)
  /** Face blur is on: faces were looked for (or are being), or a blur was added. Never on by itself: it is the person's choice (the strip's "Turn on", the Faces panel, a template with blur). */
  const blurOn = analyzed || tracks.length > 0 || rerunProgress !== null || blurWanted
  /** Blur was asked for (or failed) and the faces were never searched for to the end: the faces are NOT blurred, whatever blurs there are by hand. */
  const unfinished = !analyzed && rerunProgress === null && (!!detFail || blurWanted)
  /** Where a face may have gone unblurred (lib/holes.ts), each hole its own. */
  const holeFrames = useMemo(() => {
    if (!analyzed || an.width <= 0) return []
    const hard = (an.cuts ?? []).filter((c) => !an.softCuts?.includes(c))
    return holes(tracks.filter((tr) => !off.has(tr.id)), hard, an.fps, an.height / an.width, look.padding)
  }, [analyzed, tracks, off, an.cuts, an.softCuts, an.fps, an.width, an.height, look.padding])
  const openHoles = useMemo(() => unseen(holeFrames, seenHoles, an.fps), [holeFrames, seenHoles, an.fps])
  // A hole that is gone is forgotten, with those gone to together with it: see lib/holes.ts.
  useEffect(() => {
    if (!analyzed || an.width <= 0) return
    setSeenHoles((s) => { const kept = stillThere(s, holeFrames); return kept.length === s.length ? s : kept })
  }, [analyzed, holeFrames, an.fps, an.width])
  const blurStatus: BlurStatus = rerunProgress !== null ? { kind: 'detecting', progress: detGrouping !== null ? detGrouping / 100 : rerunProgress, preparing: detGrouping === null && detVideo === null, step: detStep, grouping: detGrouping !== null }
    : unfinished ? { kind: 'blocked', text: tracks.length > 0 ? t('הזיהוי לא הסתיים: רק הטשטושים שהוספת פעילים') : detFail ? t('הפנים לא מטושטשות: זיהוי הפנים נכשל') : t('הזיהוי לא הסתיים: הפנים לא מטושטשות'), action: detFail && tracks.length === 0 ? t('נסה שוב') : t('זהה פנים מחדש') }
    : !blurOn ? { kind: 'off' }
    : enabled.length === 0 ? { kind: 'blocked', text: tracks.length === 0 ? t('לא נמצאו פנים. אם יש פנים בסרטון, הוסף טשטוש ידנית.') : t('אין טשטוש פעיל: הפנים בסרטון לא יטושטשו.'), action: tracks.length === 0 ? t('הוסף טשטוש') : t('הפעל הכל') }
    // The holes first: blurs turned off are the person's own choice, a hole is not.
    : openHoles.length > 0 ? { kind: 'check', text: openHoles.length === 1 ? t('לבדיקה: ייתכן שפנים לא טושטשו במקום אחד') : t('לבדיקה: ייתכן שפנים לא טושטשו ב-%d מקומות', openHoles.length), action: t('בדוק'), close: true, holes: true, places: holeFrames.map((h) => h.key).filter((key) => !seenHoles.flat().includes(key)).join() }
    : peopleBlurred.length < people.length ? { kind: 'check', text: t('לבדיקה: %d מתוך %d פנים מטושטשות', peopleBlurred.length, people.length), action: t('בדוק') }
    : !analyzed ? { kind: 'check', text: t('הפנים לא נסרקו: רק הטשטושים שהוספת פעילים'), action: t('זהה פנים') }
    : !checkDone && isPartial(an) ? { kind: 'check', text: t('לבדיקה: הזיהוי חלקי, כדאי לעבור על הפנים'), action: t('בדוק'), close: true }
    : { kind: 'ok', blurred: peopleBlurred.length, total: people.length }
  /** Only blurs by hand, faces never searched for (and nothing failed): said in the strip and the export sheet, the Detect button is the fix. */
  const unsearched = !analyzed && rerunProgress === null && (unfinished || tracks.length > 0)
  // The export sheet's line about the faces: not before a search finished or while one runs, not where one of its two warnings about no blur says it, not for nothing.
  const faceCount = exportOpen && analyzed && rerunProgress === null && enabled.length > 0 ? exportFaces(people, off, an.times, cutMap) : null
  // (With the places the strip still says are to check.)
  const exportFaceCount = faceCount && faceCount.on + faceCount.off > 0 ? { ...faceCount, holes: openHoles.length } : undefined
  /** Turn blur on: the faces are looked for, in the background, with the detection chosen in the Faces panel (normal by default). */
  const startDetect = () => { if (following) return; void startRerun(detectChoice, 'add') }
  useWakeLock(rerunProgress !== null)
  // The other background tasks, in the strip under the video (the detection is the strip's own state).
  useTask('picture', picBusy ? (picBusy.what === 'people' ? { kind: 'background', label: t('מזהה אנשים…'), progress: picBusy.progress, onCancel: cancelPicture } : { kind: 'motion', label: t('מודד את תנועת המצלמה…'), progress: picBusy.progress, onCancel: () => { cancelPicture(); if (!picture) setSteadyLevel(0) } }) : null)
  useTask('follow', following ? { kind: 'follow', label: t('עוקב אחרי הפנים…'), progress: following.progress, onCancel: cancelFollow } : null)
  useTask('template', tplRun && tplBusy ? { kind: 'template', label: t('מחיל את התבנית…'), hint: tplRun.step ?? undefined, progress: tplRun.step !== null && !tplRun.indet ? tplRun.progress : null, onCancel: tplRun.step !== null ? cancelTpl : undefined } : null)
  // The sound being made (a voice change, bleeps, cleanup): shown once it takes a moment, so a slider moved never makes the strip flicker.
  const [soundSlow, setSoundSlow] = useState(false)
  useEffect(() => {
    if (!voiceBusy) { setSoundSlow(false); return }
    const id = setTimeout(() => setSoundSlow(true), 700)
    return () => clearTimeout(id)
  }, [voiceBusy])
  useTask('sound', voiceBusy && soundSlow ? { kind: 'sound', label: t('מעבד את הקול…'), progress: null } : null)
  // A model that downloads (a pack started from the subtitles' offer or from Settings): one task for the first of them.
  const dl = Object.entries(modelJobs.value).find(([, j]) => j && (j.kind === 'downloading' || j.kind === 'checking' || j.kind === 'queued'))
  const dlJob = dl?.[1]
  useTask('download', dl && dlJob ? { kind: 'download', label: dlJob.kind === 'checking' ? t('בודק את המודל…') : t('מוריד את המודל…'), progress: dlJob.kind === 'downloading' && dlJob.total > 0 ? dlJob.loaded / dlJob.total : null, onCancel: () => (dl[0] === 'ivrit' ? giveUpHebrew() : cancelModel(dl[0] as any)) } : null)
  /** The strip's one button: what fixes what it says. */
  const stripFix = () => {
    if (unfinished || (blurStatus.kind === 'check' && !analyzed && peopleBlurred.length >= people.length)) { startDetect(); return }
    // Suspected holes: each tap goes to the next place not seen yet; after the last the notice is done.
    if (blurStatus.kind === 'check' && blurStatus.holes) {
      const to = nextPlace(openHoles, holeAt.current)
      if (to === undefined) return
      video.current?.pause()
      seek(an.times[to.frame] ?? 0)
      holeAt.current = to.frame
      setSeenHoles((seen) => [...seen, to.keys])
      return
    }
    if (blurStatus.kind === 'blocked' && tracks.length > 0) { setOffH(new Set()); return }
    pickGroup('faces')
    if (blurStatus.kind === 'blocked' && tracks.length === 0) setAdding(true)
  }
  const [mergeMode, setMergeMode] = useState(false)
  const [mergePick, setMergePick] = useState<number[]>([])
  // With one blur left (or none) there is nothing to merge or separate: the mode ends.
  const canMerge = tracks.length > 1
  useEffect(() => { if (!canMerge) { setMergeMode(false); setMergePick([]) } }, [canMerge])
  // Its row is at the foot of the list: the tiles to choose from come into view.
  // (In the phone's panel the card goes to its top; elsewhere the page itself would move, so only as far as needed.)
  useLayoutEffect(() => {
    const hint = mergeMode ? document.querySelector('.merge-hint') : null
    if (narrow) hint?.closest('.card')?.scrollIntoView({ block: 'start' })
    else hint?.scrollIntoView({ block: 'center' })
  }, [mergeMode])
  // Grouping the faces of one person is part of the detection (lib/identity.ts groupWithDetection). It runs here, on its own, only for blurs the
  // detection left without a person: the mobile-data rule said wait for Wi-Fi, it failed or was skipped, or a re-run's new faces (one tap, or by itself when the rule lets the model come).
  const [grouping, setGrouping] = useState<number | null>(null)
  const groupAbort = useRef<Worker | null>(null)
  // Blurs with no person yet can be grouped, against the people there are.
  const canGroup = !!an.reidPlan?.length && tracks.filter((x) => !x.manual).length > 1 && tracks.some((x) => !x.manual && x.person === undefined)
  /** Why grouping did not run with the detection: the person turned it off, the rule waits for Wi-Fi, or it did not finish. */
  // (mayFetchIdentity reads the network and the rule signals, so this follows them.)
  const groupWhy: 'off' | 'wifi' | 'offline' | 'later' = !identityWanted() ? 'off' : net.value === 'none' ? 'offline' : !mayFetchIdentity(false) ? 'wifi' : 'later'
  /** The ungrouped blurs an automatic try was already made for, or whose grouping was undone (once each: a failure or an Undo is not retried in a loop). */
  const autoTried = useRef<Set<string>>(new Set())
  const ungroupedKey = (ts: readonly Track[]) => ts.filter((x) => !x.manual && x.person === undefined).map((x) => x.id).sort((a, b) => a - b).join(',')
  const currentKey = ungroupedKey(tracks)
  /** The running grouping is the editor's own (not a tap) and may be ended by a change of rule, an export or a template. */
  const groupAuto = useRef<string | null>(null)
  /** Ends an automatic grouping that is running (the rule says wait, an export or a template began): nothing is applied, and it is not counted as tried. */
  const abortAuto = () => {
    const w = groupAbort.current
    if (!w || groupAuto.current === null) return
    w.terminate()
    groupAbort.current = null
    autoTried.current.delete(groupAuto.current)
    groupAuto.current = null
    setGrouping(null)
  }
  const groupNow = (auto = false) => {
    if (grouping !== null || !an.reidPlan) return
    // (Counted as tried for every grouping, a tap too: an Undo of its result must not bring it back by itself.)
    const key = ungroupedKey(state.current.tracks)
    autoTried.current.add(key)
    groupAuto.current = auto ? key : null
    if (!auto && !mayFetchIdentity(true)) { autoTried.current.delete(key); setNotice(t('מיזוג הפנים מחכה ל-Wi-Fi: הכלל שלך מאפשר להוריד מודלים רק ב-Wi-Fi.')); return }
    if (!auto) video.current?.pause()
    const w = new Worker(new URL('../workers/reid.worker.ts', import.meta.url), { type: 'module' })
    groupAbort.current = w
    setGrouping(0)
    const done = () => { w.terminate(); if (groupAbort.current === w) { groupAbort.current = null; groupAuto.current = null }; setGrouping(null) }
    // A failure leaves the blurs as they are (ungrouped, still blurred); by itself it says nothing, the panel's line and button stay.
    const failed = () => { done(); if (!auto) setNotice(t('מיזוג הפנים נכשל. אפשר לנסות שוב.')) }
    w.onmessage = (e: MessageEvent<ReidMessage>) => {
      const m = e.data
      if (m.type === 'progress') { setGrouping(Math.min(99, Math.floor((m.done / Math.max(1, m.total)) * 100))); return }
      if (m.type === 'error') { failed(); return }
      done()
      // Redo steps exist (an Undo came before): an automatic result would clear them. It is dropped and tried again once an edit or a Redo ends them.
      if (auto && future.current.length > 0) { autoTried.current.delete(key); return }
      const now = new Map(state.current.tracks.map((x) => [x.id, x]))
      const groups = unchangedGroups(m.groups, sent, now)
      // Only the blurs that are still exactly what was sent are settled (an edited one is compared again).
      const same = new Set([...sent.keys()].filter((id) => { const a = sent.get(id)!, b = now.get(id); return !!b && a.boxes === b.boxes && a.first === b.first }))
      setMergePick([])
      // Undoing back to any state before this grouping never brings it back by itself: those states' ungrouped blurs count as tried.
      for (const st of past.current) autoTried.current.add(ungroupedKey(st.tracks))
      autoTried.current.add(ungroupedKey(state.current.tracks))
      // Compared and found alone: each gets its own person, so the note and the button do not stay (a label only: no undo step).
      if (!groups.length) { setTracks((prev) => settleAlone(prev, same)); if (!auto) setNotice(t('לא נמצאו פנים של אותו אדם')); return }
      // Only blurs with no person yet are labelled (people made before and by hand stay), never one that shares a frame with its person's,
      // and never one of a person that has a stretch turned off.
      setTracksH((prev) => settleAlone(addPeopleTo(prev, groups, state.current.off), same))
      setNotice(t('פנים מוזגו לאנשים. אפשר לבטל.'))
    }
    w.onerror = failed
    // What was sent, to be checked against the blurs as they are when the answer comes: a blur edited meanwhile (split, trimmed, followed
    // again, deleted) is not labelled from crops of what it was.
    const sentTracks = state.current.tracks.filter((x) => !x.manual)
    const sent = new Map(sentTracks.map((x) => [x.id, { boxes: x.boxes, first: x.first }]))
    const req: ReidRequest = { file, tracks: sentTracks.map((x) => ({ id: x.id, first: x.first, last: trackLast(x), piece: x.piece, boxes: x.boxes })), plan: an.reidPlan, times: an.times, width: an.width, height: an.height, base: new URL('.', document.baseURI).href }
    w.postMessage(req)
  }
  // The rule lets the model come now (Wi-Fi arrived) or a re-run left new faces: group them by itself, once for each set of ungrouped blurs.
  // Not while the editor is hidden (an export runs) or a template is applying; one that runs when that begins, or when the rule says wait, ends.
  useEffect(() => {
    if (grouping !== null && groupAuto.current !== null && (hidden || tplBusy || groupWhy !== 'later')) { abortAuto(); return }
    if (!canGroup || !analyzed || rerunProgress !== null || grouping !== null || following || hidden || tplBusy || groupWhy !== 'later') return
    // Not while redo steps exist: a grouping step would clear them (it waits for an edit or a Redo).
    if (future.current.length > 0 || autoTried.current.has(currentKey)) return
    groupNow(true)
  }, [canGroup, analyzed, rerunProgress, grouping, following, hidden, tplBusy, groupWhy, currentKey, historyVersion])
  useEffect(() => () => groupAbort.current?.terminate(), [])
  /** A tap on a person's face: all its stretches off if they are all on, else all on. */
  const togglePerson = (p: Person) => {
    const on = blurredAll(p)
    setOffH((s) => {
      const n = new Set(s)
      for (const tr of p.tracks) { if (on) n.add(tr.id); else n.delete(tr.id) }
      return n
    })
  }
  /** Two people joined by hand (refused when they are on screen together). One undo step. */
  const pickToMerge = (p: Person) => {
    const next = mergePick.includes(p.key) ? mergePick.filter((k) => k !== p.key) : [...mergePick, p.key]
    if (next.length < 2) { setMergePick(next); return }
    const r = mergePeople(tracks, next[0], next[1])
    setMergePick([])
    if (!r) { setNotice(t('שני אלה מופיעים יחד בסרטון, אז הם לא אותו אדם')); return }
    setTracksH(r)
    setMergeMode(false)
    setNotice(t('מוזגו לאדם אחד. אפשר לבטל.'))
  }
  /** The selected stretch taken out of its person (a wrong merge), or all of a person's stretches apart. */
  const separateSel = () => {
    if (!selTrack) return
    const r = splitOut(tracks, [selTrack.id])
    if (!r) return
    setTracksH(r)
    setNotice(t('הקטע הופרד. אפשר לבטל.'))
  }
  const separateAll = (p: Person) => {
    setTracksH(unmerge(tracks, p.key))
    setMergePick([])
    setNotice(t('הקטעים הופרדו. אפשר לבטל.'))
  }
  const setMode = (mode: BlurMode) => setLook({ ...look, mode })
  /** The cut stretch the user tapped on the timeline: its bar (as the selected clip's) offers to bring it back. Passing over a cut shows nothing. */
  const [cutSel, setCutSel] = useState<Range | null>(null)
  /** When the last press that closed the cut's bar was. */
  const cutClosedBy = useRef(-1)
  const cutBar = cutSel && cuts.some((c) => c[0] === cutSel[0] && c[1] === cutSel[1]) ? cutSel : null
  useEffect(() => {
    if (!cutSel) return
    // A tap anywhere but on the cut or its bar closes the bar.
    const away = (e: PointerEvent) => { if (!(e.target as Element | null)?.closest?.('.cut-bar, .tl-cut')) { cutClosedBy.current = e.timeStamp; setCutSel(null) } }
    document.addEventListener('pointerdown', away, true)
    return () => document.removeEventListener('pointerdown', away, true)
  }, [cutSel])
  useEffect(() => { if (playing) setCutSel(null) }, [playing])
  useEffect(() => {
    if (full && playing) poke()
    return () => clearTimeout(idleTimer.current)
  }, [full, playing])
  /** One frame back (-1) or forward (1), paused. */
  const stepFrame = (dir: number) => {
    const v = video.current
    if (!v) return
    const end = isFinite(v.duration) ? v.duration : dur
    v.pause()
    v.currentTime = Math.min(end, Math.max(0, v.currentTime + dir / (an.fps || 30)))
  }
  /** A subtitle's text with the bleeped words hidden (unless they're to show as said). */
  const masked = (c: Cue) => (subStyle.maskBleeped === false ? c.text : maskCue(c, words, bleeped, orphans))
  /** What the video shows of a subtitle: its masked text, and its translation where that can't give a masked word away. */
  const okd = (c: Cue) => approved(c, words, bleeped, orphans, cues)
  const shown = (c: Cue) => shownText(c, masked(c), subStyle.show, subStyle.maskBleeped !== false, bleeped.size > 0, okd(c))
  /** The subtitles as the video and the .srt file have them: the words cut out of the video taken out first (a translation goes with them), then what shows. */
  const exportedCues = () => {
    // An approval is of the whole subtitle: asked before its text is swapped for the masked one.
    const ok = new Set(cues.filter(okd).map((c) => c.id))
    // The masking is the preview's (decided on the whole subtitle); the cut words are taken out of that, and it is never masked again.
    return atShownTimes(dropCutWords(cues, cutMap, words, masked).map((c) => ({ ...c, text: shownText(c, c.text, subStyle.show, subStyle.maskBleeped !== false, bleeped.size > 0, ok.has(c.id)) })), cues, words, cuts, subTiming, dur)
  }
  /** The subtitles whose text was edited so that a bleeped word of theirs may show (see [maskWarning]). */
  // Only the subtitles that changed are checked again (a cue object is replaced when it is edited).
  const warnCache = useRef<{ key: unknown[]; byCue: WeakMap<Cue, boolean> }>({ key: [], byCue: new WeakMap() })
  const maskWarned = useMemo(() => {
    if (subStyle.maskBleeped === false) return []
    const key = [words, bleeped, orphansKey(orphans), cutMap]
    if (key.some((k, i) => k !== warnCache.current.key[i])) warnCache.current = { key, byCue: new WeakMap() }
    const by = warnCache.current.byCue
    return cues.filter((c) => { let w = by.get(c); if (w === undefined) { w = maskWarning(c, words, bleeped, orphans); by.set(c, w) } return w })
  }, [cues, words, bleeped, orphans, cutMap, subStyle.maskBleeped])
  const lineCtx = { cues, words, bleeped, maskOn: subStyle.maskBleeped !== false, orphans }
  const lineTr = useLineTranslate(lineCtx, subsBusy || tplBusy, (next) => setCuesH(next, true), setNotice)
  /** "I checked, show it": this translation as it is now, one undo step. */
  const approveTr = (id: number) => {
    const c = cues.find((q) => q.id === id)
    const ok = c && approvalStamp(c, words, bleeped, orphans, cues)
    // Nothing that can be approved: no undo step for nothing.
    if (ok) setCuesH(cues.map((q) => (q.id === id ? { ...q, ok, pend: undefined } : q)), true)
  }
  const retr = useRetranslate(cues, { words, bleeped, orphans }, subStyle.maskBleeped !== false,
    (c, all) => !showsTr(c, { words, bleeped, orphans }, all), setCues, setNotice)
  // An approval that no longer matches is forgotten, so going back to what was approved asks again.
  useLayoutEffect(() => {
    if (cues.every((c) => !c.ok || approved(c, words, bleeped, orphans, cues))) return
    setCues(cues.map((c) => (!c.ok || approved(c, words, bleeped, orphans, cues) ? c : { ...c, ok: undefined })))
  }, [cues, words, bleeped, orphans])
  // Read again after a wait, so the export is of what is there then.
  const startExport = useRef<(left?: number, confirmed?: MaskGate) => void>(() => {})
  const gate = () => maskGate(cues, { words, bleeped, orphans }, subStyle.maskBleeped !== false)
  const [waitingExport, setWaitingExport] = useState(false)
  useTask('retranslate-wait', waitingExport ? { kind: 'translate', label: t('מחכה לתרגום…'), progress: null } : null)
  startExport.current = (left, confirmed) => {
      // A template or the sound still working, or a voice change that isn't in the processed sound: not exported.
      // Face detection still running (blur on): nothing partly blurred is ever exported, the button waits for it.
      if (tplBusy || soundBlocked || rerunProgress !== null) { setExportOpen(false); return }
      // The people background has no masks (yet): saving would leave it out without a word, as the app's MaskPolicy.exportBlocked refuses.
      if (background.fill !== 'none' && background.key === 'person' && (!picture?.masks || picBusy?.what === 'people')) { setExportOpen(false); setNotice(t('הרקע של האנשים עדיין לא מוכן: קודם מזהים את האנשים בלשונית הרקע, או מכבים את הרקע.')); return }
      setExportOpen(false)
      saveExportOptions(exportOpts)
      // Translations on their way after a bleep are waited for; one that does not come is left out, never the old one. (An MP3 has no text.)
      if (left === undefined && retr.coming.size > 0 && exportOpts.format !== 'mp3') {
        if (waitingExport) return
        const asked = gate()
        setWaitingExport(true)
        void retr.settle().then((n) => { setWaitingExport(false); startExport.current(n, asked) })
        return
      }
      // The editor stayed open while it waited: asked again of what would be written now.
      if (confirmed && worseThan(gate(), confirmed)) {
        setExportOpen(true)
        setNotice(t('בזמן ההמתנה משהו השתנה ואולי תיראה מילה מצופצפת. בדוק ואשר שוב.'))
        return
      }
      onExport({ translationsLeft: left, blur: analyzed, file, times, tracks: enabled, look, width: W, height: H, sfx, watermark: mark, cues: exportedCues(), subStyle, voice: voiceAudio ? { rate: voiceAudio.rate, data: voiceAudio.data } : null, anonymize: voice !== 'none' || bleeped.size > 0, showsBleeps: subStyle.maskBleeped === false && bleeped.size > 0, maskWarned: maskWarned.length, cuts, words, options: exportOpts, picture: { background: background.fill !== 'none' ? background : null, masks: background.key === 'person' && background.fill !== 'none' ? picture?.masks ?? null : null, steady: steadied, path: framePath } })
  }
  /** The selected subtitle's bar and properties (a tablet with its panel open shows the properties there, as the app's). */
  const cueProps = selCue && !selTrack ? {
    cue: atShown(selCue),
    hasNext: cueAtIdx >= 0 && cueAtIdx < sortedCues.length - 1,
    hasPrev: cueAtIdx > 0,
    hasTranslation: cues.some((c) => c.tr !== undefined),
    open: cueOpen,
    onOpen: setCueOpen,
    sheet: phone,
    speakers: cueSpeakers > 1 ? cueSpeakers : 0,
    warn: maskWarned.some((c) => c.id === selCue.id),
    trHidden: hiddenKind(selCue, lineCtx),
    trState: lineTr.state(selCue),
    onTranslate: () => lineTr.run(selCue.id),
    onApprove: () => approveTr(selCue.id),
    onSplitAt: (at: number) => splitSelAt(at),
    color: subStyle.color,
    chosen: subStyle.speakerColors,
    onStart: () => cueEdgeHere(true),
    onEnd: () => cueEdgeHere(false),
    onSplit: splitSelCue,
    onMerge: () => mergeSelCue(),
    onMergePrev: () => mergeSelCue('prev'),
    onMergeNext: () => mergeSelCue('next'),
    onDelete: deleteCue,
    onText: (text: string) => patchCue({ text }),
    onTranslation: (tr: string) => patchCue(typedTr(tr)),
    onSpeaker: (sp: number) => patchCue({ speaker: sp }),
    onClose: () => setSelectedCue(null),
  } : null
  // With the text in a column of its own, a tapped subtitle opens there and the columns stay.
  const textShowing = columns > 1 && panelOpen && tab === 'subs' && cues.length > 0
  // (On a computer also with the panel closed: properties under the video's bar would take the side's height, and with it its alerts.)
  const sideCue = !!cueProps && tablet && (panelOpen || desk) && !textShowing
  // Where the panel goes on a computer, and how many tools sit side by side in it (panels.tsx decides both). Read before paint, so no frame is laid out twice.
  const shape = desk && !hidden ? deskShape(W, H) : null
  useLayoutEffect(() => {
    const side = edRef.current?.querySelector(':scope > .side') as HTMLElement | null
    if (shape !== 'tall' || !side) { setColumns(1); return }
    const fit = () => { if (side.clientWidth > 0) setColumns(deskColumns(side.clientWidth)) }
    fit()
    const ro = new ResizeObserver(fit)
    ro.observe(side)
    return () => ro.disconnect()
  }, [shape])
  const cols = columns > 1
  // A computer's side: its height decides how the alerts look, and the text being typed in stays in view as the panel gets lower.
  const [sideH, setSideH] = useState(0)
  const [showBox, setShowBox] = useState(0)
  useLayoutEffect(() => {
    const side = edRef.current?.querySelector(':scope > .side') as HTMLElement | null
    if (!desk || hidden || !side) return
    const typed = () => {
      const el = document.activeElement as HTMLElement | null
      if (el && side.contains(el) && el.matches('textarea, input')) keepInView(el, side)
    }
    const ro = new ResizeObserver(() => { setSideH(side.clientHeight); typed() })
    const watch = () => { ro.observe(side); for (const el of side.children) ro.observe(el) }
    watch()
    const mo = new MutationObserver(watch)
    mo.observe(side, { childList: true })
    return () => { ro.disconnect(); mo.disconnect() }
  }, [desk, hidden])
  // "Go to the subtitle": its text box is in view once its line is open.
  useEffect(() => {
    if (!showBox || !desk) return
    const done = setTimeout(() => {
      const side = edRef.current?.querySelector(':scope > .side') as HTMLElement | null
      const el = side?.querySelector('.clip.open .line-input, .cue-side .cue-prop-text') as HTMLElement | null
      if (side && el) keepInView(el, side)
    }, 120)
    return () => clearTimeout(done)
  }, [showBox])
  // A window resized over a threshold: the control that had the focus keeps it (columns closing into tabs open its tool's tab first).
  const focused = useRef<HTMLElement | null>(null)
  const layoutKey = `${desk}|${shape}|${columns}`
  useEffect(() => {
    const root = edRef.current
    if (!root) return
    const note = (e: Event) => { focused.current = e.target as HTMLElement }
    root.addEventListener('focusin', note)
    return () => root.removeEventListener('focusin', note)
  }, [])
  const lastColumns = useRef(columns)
  useLayoutEffect(() => {
    const from = lastColumns.current
    lastColumns.current = columns
    const el = focused.current
    if (from > 1 && columns === 1) {
      const id = el?.closest<HTMLElement>('.tool-col')?.dataset.sec
      // (Typing in a line of the text column: a picked subtitle is let go, else its own panel would take that line's place.)
      if (id === 'list') setSelectedCue(null)
      if (id && subsOf(tab, { hasCues: cues.length > 0, hasWords: words.length > 0, hasFaces: true }).some(([x]) => x === id)) setSubTab((s) => ({ ...s, [tab]: id }))
    }
  }, [layoutKey])
  useEffect(() => {
    let el = focused.current
    // (A subtitle's text with the panel closed is at the side on a computer and under the bar otherwise: another box, the same field.)
    if (el && !el.isConnected && el.classList.contains('cue-prop-text')) el = edRef.current?.querySelector<HTMLElement>('.cue-prop-text') ?? null
    if (el?.isConnected && el !== document.activeElement && (!document.activeElement || document.activeElement === document.body) && el.offsetParent) el.focus({ preventScroll: true })
  }, [layoutKey, subTab])
  useEffect(() => {
    if (!jump || !cols) return
    const sec = bodyRef.current?.querySelector(`.tool-col[data-sec="${jump.id}"]`) as HTMLElement | null
    if (!sec) return
    // (A column that scrolls as one with another: the box scrolls to it. Never scrollIntoView: it would move the page's hidden overflow.)
    sec.scrollTop = 0
    const box = sec.closest('.subs-keep') as HTMLElement | null
    if (box && box.scrollHeight > box.clientHeight + 2) box.scrollTop = jump.id === 'make' ? box.scrollTop + sec.getBoundingClientRect().top - box.getBoundingClientRect().top : 0
    sec.classList.add('flash')
    const done = setTimeout(() => sec.classList.remove('flash'), 1800)
    return () => { clearTimeout(done); sec.classList.remove('flash') }
  }, [jump, cols])
  /** One tool of a group as a titled column; with tabs, just the tool. */
  // (The wrapper is there on every screen, so a tool keeps what it holds when the layout changes; without columns it takes no box.)
  const sec = (id: string, title: string, body: ComponentChildren) => <Column key={'sec-' + id} id={id} title={t(title)} region={cols} lone={!cols && narrow}>{body}</Column>

  const subList = subsOf(tab, { hasCues: cues.length > 0, hasWords: words.length > 0, hasFaces: analyzed || tracks.length > 0 })
  const part = (subTab[tab] && subList.some(([id]) => id === subTab[tab]) ? subTab[tab] : subList[0]?.[0]) ?? ''
  if (tab === 'subs') subsSeen.current = true
  useEffect(() => { if (tab === 'subs' && subsAlert) setSubsAlert(false) }, [tab, subsAlert])
  const lostBleeps = lost && lost.words === words && lost.bleeped === bleeped ? lost.n : 0
  // The subtitles tab's own tool (the one the Subtitles group has open), whichever group is open now.
  const subsList = subsOf('subs', { hasCues: cues.length > 0, hasWords: words.length > 0, hasFaces: false })
  const subsPart = (subTab.subs && subsList.some(([id]) => id === subTab.subs) ? subTab.subs : subsList[0][0]) as 'make' | 'list' | 'style'
  // One panel body serves every group and tool: each opens at its top.
  useLayoutEffect(() => { bodyRef.current?.scrollTo(0, 0) }, [tab, part])
  /** Whether a sub-tool's controls show: all of them on a wide screen, the open one on a phone. */
  const S = (k: string) => !narrow || subList.length === 0 || part === k || cols
  /** The group is changing the video now: a dot on its button (as in the app). */
  const groupOn = (g: EditorTab) => g === 'edit' ? cuts.length > 0 || steadyLevel > 0
    : g === 'picture' ? background.fill !== 'none' || exportOpts.aspect !== 'original' || watermarkOn(mark)
    : g === 'subs' ? cues.length > 0
    : g === 'sound' ? voice !== 'none' || cleanupOn(clean) || loudOn || sfx.length > 0 || bleeped.size > 0
    : false
  /** A group's button: on a phone it opens the panel in the timeline's place, and a second tap closes it (as the app's group bar). */
  function pickGroup(g: EditorTab, keyboard = false) {
    if (g === 'faces' && !analyzedRef.current) prepareDetector()
    if (phone && panelOpen && tab === g && !keyboard) { setPanelOpen(false); return }
    // (A blur being followed keeps its bar, with the progress and Cancel.)
    // (Focus inside the subtitles tab, which is about to be hidden, goes to the group's button.)
    if ((document.activeElement as HTMLElement | null)?.closest('.subs-keep') && g !== 'subs') (document.querySelector(`.tabs [data-g=${g}]`) as HTMLElement | null)?.focus()
    if (phone) { video.current?.pause(); if (!following) setSelected(null); setSelectedSfx(null); setAdding(false) }
    // A tablet's side panel shows the selected subtitle in the tool's place: a group picked there is shown instead.
    if (tablet) setSelectedCue(null)
    setTab(g)
    setPanelOpen(true)
    if (hint) dismissHint()
  }
  /** The panel's close button: the timeline is back, and the focus goes to the group's button. */
  function closePanel() {
    setPanelOpen(false)
    // (The group's button is on screen all along: focused at once, not after a render.)
    ;(document.querySelector(`.tabs [data-g=${tab}]`) as HTMLElement | null)?.focus()
  }
  const groupName = GROUPS.find((g) => g[0] === tab)![1]
  const groupColor = GROUPS.find((g) => g[0] === tab)![3]
  const groupBar = (
    <div class="tabs" role="tablist">
          {GROUPS.map(([id, label, Icon, color], k) => (
            <button role="tab" data-g={id} class={tab === id && (!narrow || panelOpen) ? 'on' : ''} aria-selected={tab === id && (!narrow || panelOpen)} style={{ '--g': color } as any} title={`${t(label)} (${k + 1})`} onClick={() => pickGroup(id)}>
              <span class="pill-ic"><Icon size={24} />{(groupOn(id) || (id === 'subs' && (subsBusy || subsAlert))) && <span class={'dot' + (id === 'subs' && subsAlert ? ' alert' : id === 'subs' && subsBusy ? ' busy' : '')} aria-hidden="true" />}</span>
              <span>{t(label)}{id === 'sound' && sfx.length > 0 ? <span class="count"> · {sfx.length}</span> : id === 'edit' && cuts.length > 0 ? <span class="count"> · {cuts.length}</span> : null}</span>
            </button>
          ))}
        </div>
  )
  const exportBtn = (
    <>
      <button
        class="btn primary"
        // Not while a template is still being applied or the sound is being processed: the
        // export would go out without the voice change (anonymity), the cleanup or the cuts.
        disabled={!!following || tplBusy || soundBlocked}
        // While the faces are searched for it stays focusable (aria-disabled): a tap says why, and the reason is its description.
        aria-disabled={rerunProgress !== null ? 'true' : undefined}
        aria-describedby={rerunProgress !== null ? 'export-why' : undefined}
        title={rerunProgress !== null ? t('הייצוא יתאפשר כשזיהוי הפנים יסתיים') : undefined}
        onClick={() => {
          if (rerunProgress !== null) { setNotice(t('הייצוא יתאפשר כשזיהוי הפנים יסתיים')); return }
          video.current?.pause()
          setExportOpen(true)
          if (!srcInfo) probe()
        }}
      >
        <SaveIcon /> <span class="exp-label">{t('ייצוא')}</span>
      </button>
      {rerunProgress !== null && <span id="export-why" hidden>{t('הייצוא יתאפשר כשזיהוי הפנים יסתיים')}</span>}
    </>
  )
  // "Template": the sheet with the templates (apply one) and "save the settings as a template".
  const tplBtn = <button class="btn tonal template-btn" aria-label={t('תבנית')} title={t('תבנית')} onClick={() => { video.current?.pause(); setTplSheet(true) }}><TemplateIcon size={20} /><span class="tpl-label">{t('תבנית')}</span></button>
  // The phone bar's overflow menu: the quiet actions (guides, original / blurred view, template, settings), one tap away, in one place.
  const closeMore = () => setMoreOpen(false)
  const openMore = () => {
    const b = moreBtn.current
    if (b) {
      const r = b.getBoundingClientRect()
      const rtl = getComputedStyle(document.documentElement).direction === 'rtl'
      setMorePos(rtl ? { top: Math.round(r.bottom + 4), left: 8 } : { top: Math.round(r.bottom + 4), right: 8 })
    }
    setMoreOpen(true)
  }
  const moreDot = (safeOn && safeAvailable) || (!blurView && tracks.length > 0)
  const moreMenu = narrow && moreOpen && (
    <div class="top-menu" role="group" aria-label={t('עוד')} style={morePos} onPointerDown={(e) => e.stopPropagation()}>
      {safeAvailable && <button class={'menu-item safe-toggle' + (safeOn ? ' on' : '')} aria-pressed={safeOn} onClick={() => { closeMore(); toggleGuides() }}><SafeAreaIcon size={22} /><span>{t('אזור בטוח')}</span></button>}
      {tracks.length > 0 && <button class={'menu-item blur-view' + (blurView ? ' on' : '')} aria-pressed={blurView} aria-label={t('תצוגה')} onClick={() => { closeMore(); setBlurView(!blurView) }}>{blurView ? <VisibleIcon size={22} /> : <EyeOffIcon size={22} />}<span>{t('תצוגה: טשטוש או קווי מתאר')}</span></button>}
      <button class="menu-item template-btn" onClick={() => { closeMore(); video.current?.pause(); setTplSheet(true) }}><TemplateIcon size={22} /><span>{t('תבנית')}</span></button>
      <button class="menu-item settings-open" onClick={() => { closeMore(); window.dispatchEvent(new Event('onit:settings')) }}><SettingsIcon size={22} /><span>{t('הגדרות')}</span></button>
    </div>
  )
  useLayoutEffect(() => {
    if (!moreOpen) return
    const away = (e: PointerEvent) => { const el = e.target as Element | null; if (!el?.closest('.top-menu, .top-more')) setMoreOpen(false) }
    const esc = (e: KeyboardEvent) => { if (e.key === 'Escape') { e.stopPropagation(); setMoreOpen(false); moreBtn.current?.focus({ preventScroll: true }) } }
    document.addEventListener('pointerdown', away, true)
    document.addEventListener('keydown', esc, true)
    return () => { document.removeEventListener('pointerdown', away, true); document.removeEventListener('keydown', esc, true) }
  }, [moreOpen])
  // The guides' menu closes with a tap outside it (the guides stay); the grid button is the only way to turn them off.
  useLayoutEffect(() => {
    if (!safeMenu || !safeOn) return
    const away = (e: PointerEvent) => { const el = e.target as Element | null; if (!el?.closest('.safe-wrap, .safe-toggle, .top-more, .top-menu')) setSafeMenu(false) }
    document.addEventListener('pointerdown', away, true)
    return () => document.removeEventListener('pointerdown', away, true)
  }, [safeMenu, safeOn])
  // The keyboard's shortcuts: under the panel; on a computer in the (i) window, so they take no height.
  const keysList = (
        <details class="keys" open={desk || undefined}>
          <summary>{t('קיצורי מקלדת')}</summary>
          <dl>
            <dt><kbd>Space</kbd></dt><dd>{t('ניגון ועצירה')}</dd>
            <dt dir="ltr"><kbd>J</kbd> <kbd>K</kbd> <kbd>L</kbd></dt><dd>{t('אחורה, עצירה, קדימה')}</dd>
            <dt dir="ltr"><kbd>←</kbd> <kbd>→</kbd></dt><dd>{t('פריים אחורה או קדימה')}</dd>
            <dt dir="ltr"><kbd>Ctrl+Z</kbd> <kbd>Ctrl+Shift+Z</kbd></dt><dd>{t('בטל ובצע שוב')}</dd>
            <dt dir="ltr"><kbd>−</kbd> <kbd>+</kbd></dt><dd>{t('זום בציר הזמן')}</dd>
            <dt dir="ltr"><kbd>1</kbd>–<kbd>5</kbd></dt><dd>{t('קבוצות הכלים')}</dd>
            <dt><kbd>Delete</kbd></dt><dd>{t('מחיקת הטשטוש או האפקט הנבחר')}</dd>
            <dt><kbd>Esc</kbd></dt><dd>{t('ביטול הבחירה')}</dd>
          </dl>
        </details>
  )
  const editTools = (
    <div class="edit-tools">
            {!sideCue && tablet && !panelOpen && cueProps && <button class="btn tonal small-btn props-open" onClick={() => setPanelOpen(true)}><TuneIcon size={18} /> {t('מאפיינים')}</button>}
            {(!narrow || desk) && safeAvailable && <button class={'icon-btn safe-toggle' + (safeOn ? ' on' : '')} aria-pressed={safeOn} aria-label={t('אזור בטוח')} title={t('אזור בטוח')} onClick={toggleGuides}><SafeAreaIcon /></button>}
            <button class="icon-btn undo-btn" disabled={past.current.length === 0 || !!following} aria-label={t('בטל פעולה')} title={t('בטל פעולה') + ' (Ctrl+Z)'} onClick={undo}><span class="flip"><UndoIcon /></span></button>
            <button class="icon-btn redo-btn" disabled={future.current.length === 0 || !!following} aria-label={t('בצע שוב')} title={t('בצע שוב') + ' (Ctrl+Shift+Z)'} onClick={redo}><span class="flip"><RedoIcon /></span></button>
            {/* (After undo and redo: the tests find those by place. Only with blurs to show either way.) */}
            {(!narrow || desk) && tracks.length > 0 && <button class={'icon-btn blur-view' + (blurView ? ' on' : '')} aria-pressed={blurView} aria-label={t('תצוגה')} title={t('תצוגה: טשטוש או קווי מתאר')} onClick={() => setBlurView(!blurView)}>{blurView ? <VisibleIcon /> : <EyeOffIcon />}</button>}
          </div>
  )
  const addBlurBtn = (
    <button type="button" class={'btn tonal small-btn add-blur' + (adding ? ' on' : '')} title={t('לכל מה שלא נמצא, גם לוחית רישוי')} disabled={!!following} onClick={() => { video.current?.pause(); setAdding(!adding) }}>
      {adding ? <CloseIcon size={18} /> : <AddIcon size={18} />} {adding ? t('ביטול') : t('הוסף טשטוש')}
    </button>
  )
  const panelBody = (
    <>
        {tab === 'faces' && (S('list') || S('look')) && (() => {
          const has = analyzed || tracks.length > 0
          const people_ = <>
        {tab === 'faces' && S('list') && (!analyzed || rerunProgress !== null) && (
          <section class={'card detect-card' + (rerunProgress !== null ? ' rerun-progress' : '')}>
            <h3 class="section-title keep">{t('פנים')}</h3>
            {rerunProgress !== null ? (
              <>
                <div class="row"><b class="grow">{detGrouping !== null ? t('משווה פנים… %d%%', detGrouping).replace('%%', '%') : <>{t('מזהה פנים…')} <button type="button" class="stats-toggle num" aria-expanded={detDebug} onClick={() => setDetDebug((d) => !d)}>{Math.min(99, Math.floor(rerunProgress * 100))}%</button></>}</b><button class="btn tonal small-btn rerun-stop" onClick={stopRerun}>{t('ביטול')}</button></div>
                <AnalysisStatsPanel open={detDebug && !!detStats} stats={detStats} video={detVideo} percent={Math.min(99, Math.floor(rerunProgress * 100))} elapsed={() => (performance.now() - detStarted.current) / 1000} />
                <p class="small muted" style="margin:8px 0 0">{t('אפשר להמשיך לערוך. הזיהוי רץ ברקע על המכשיר, והייצוא יתאפשר כשהוא מסתיים.')}</p>
                {/* A blur can be placed by hand while the search runs. (With faces on the list, the button is in their card.) */}
                {!analyzed && tracks.length === 0 && addBlurBtn}
              </>
            ) : (
              <>
                {/* Fast's and selfie's warnings stay in view with the settings folded (open, they show their own): then it is the warning, the button, the words. */}
                {(detectChoice.mode === 'fast' || detectChoice.mode === 'selfie') && <WarnBox cls="small detect-warn">{detectChoice.mode === 'selfie' ? t('מצב סלפי מהיר מאוד, אבל מיועד לאדם אחד קרוב למצלמה. פנים קטנות או רחוקות ברקע עלולות לא להיטשטש. צפה בתוצאה לפני שמשתפים.') : t('זיהוי מהיר מפספס פחות פנים מבעבר, אבל עלול לטשטש גם כמה דברים שאינם פנים. בקהל כדאי לבדוק את התוצאה בעורך לפני ששומרים או משתפים.')}</WarnBox>}
                <div class="mcard detect-words"><div class="mblock"><p class="small muted">{t('הפנים בסרטון עוד לא זוהו. אפשר לזהות ולטשטש אותן עכשיו; הכתוביות, הסאונד וסימן המים יישארו.')}</p></div></div>
                {/* The main button right under the words: in view on a half-open sheet. Adding by hand and the settings come after it. */}
                <PanelPrimary cls="detect-faces" disabled={!!following} onClick={startDetect}>{t('זהה פנים')}</PanelPrimary>
                {!analyzed && tracks.length === 0 && addBlurBtn}
                {/* Blur was asked for and never finished: a deliberate way to go on without it (the app's same button). */}
                {blurWanted && <button type="button" class="btn ghost drop-blur" style="width:100%" onClick={() => { setBlurWanted(false); setDetFail(null) }}>{t('בלי טשטוש פנים')}</button>}
                <div class="mcard">
                  <div class="mblock">
                    <details class="more detect-opts">
                      <summary><span class="more-title">{t('זיהוי')}</span><span class="more-val">{detectSummary(detectChoice)}</span></summary>
                      <DetectControls value={detectChoice} onChange={setDetectChoice} />
                    </details>
                  </div>
                </div>
              </>
            )}
          </section>
        )}
        {has && <>
        {S('list') && <section class="card faces-card">
          <div class="mcard"><div class="mblock">
          <div class="faces-head">
            <h3 class="section-title keep">{t('טשטוש פנים')} <span class="small muted faces-count">{t('%d מתוך %d מטושטשות', peopleBlurred.length, people.length)}</span></h3>
            {addBlurBtn}
          </div>
          {tracks.length === 0 ? (
            <p class="muted small" style="margin:0">{t('לא נמצאו פנים בסרטון.')}</p>
          ) : (
            <>
              {mergeMode && <p class="small muted merge-hint" style="margin:0 0 8px">{t('בחר שני אנשים שהם אותו אדם')}</p>}
              <div class="faces">
                {people.map((p, k) => {
                  const tr = p.tracks.find((x) => thumbOf.get(x.id)) ?? p.tracks[0]
                  const allOn = blurredAll(p), allOff = p.tracks.every((x) => off.has(x.id))
                  const sel = p.tracks.some((x) => x.id === selected)
                  const picked = mergePick.includes(p.key)
                  return (
                    <button class={'face' + (allOff ? ' off' : '') + (!allOn && !allOff ? ' part' : '') + (sel ? ' sel' : '') + (picked ? ' picked' : '') + (p.tracks.length > 1 ? ' multi' : '')} data-person={p.key} data-segments={p.tracks.length} onClick={() => (mergeMode ? pickToMerge(p) : togglePerson(p))} aria-pressed={mergeMode ? picked : allOn} title={p.tracks.length > 1 ? t('אותו אדם ב-%d קטעים', p.tracks.length) : tr.manual ? t('טשטוש %d', tr.id + 1) : t('פנים %d', k + 1)}>
                      {thumbOf.get(tr.id) ? <img src={thumbOf.get(tr.id)!} alt={t('פנים %d', k + 1)} /> : <div class="ph" />}
                      <span class="badge">{allOff ? '–' : allOn ? '✓' : '~'}</span>
                      {p.tracks.length > 1 && <bdi dir="ltr" class="segs">×{p.tracks.length}</bdi>}
                      <span class="lbl">{allOff ? t('גלוי') : tr.manual ? t('ידני') : t('מטושטש')}</span>
                    </button>
                  )
                })}
              </div>
              {mergeMode ? (
                <>
                  <div class="p-stack" style="margin-top:8px">
                    {(() => {
                      const one = mergePick.length === 1 ? people.find((p) => p.key === mergePick[0]) : undefined
                      return <button class="btn tonal p-wide separate-all" disabled={!one || one.tracks.length < 2} onClick={() => separateAll(one!)}>{t('הפרד הכל')}</button>
                    })()}
                    <button class="btn p-wide p-quiet merge-done" onClick={() => { setMergeMode(false); setMergePick([]) }}>{t('סיום')}</button>
                  </div>
                </>
              ) : (
                <>
                  <p class="small muted" style="margin:8px 0">{t('הקש על פנים כדי לבטל או להחזיר את הטשטוש שלהן. הקש על טשטוש בסרטון או בציר הזמן כדי לערוך אותו, וגרור אותו בסרטון כדי להזיז.')}</p>
                  <PanelPair cls="faces-all">
                    <button class="btn tonal" onClick={() => setOffH(new Set())}>{t('הכל')}</button>
                    <button class="btn tonal" onClick={() => setOffH(new Set(tracks.map((x) => x.id)))}>{t('אף אחד')}</button>
                  </PanelPair>
                  {canGroup && grouping === null && groupWhy === 'wifi' && <p class="small muted group-wifi-note" role="status" style="margin:12px 0 0">{t('המיזוג לאנשים יופעל כשיהיה Wi-Fi')}</p>}
                  {canGroup && grouping === null && (groupWhy === 'later' || groupWhy === 'offline') && autoTried.current.has(currentKey) && <p class="small muted group-later-note" role="status" style="margin:12px 0 0">{t('המיזוג לאנשים לא הושלם. הפנים נשארות מטושטשות.')}</p>}
                </>
              )}
            </>
          )}
          </div></div>
        </section>}

        </>}
          </>
          const look_ = has ? <>
        {S('look') && <details class="card more look-fold" open={cols || undefined}>
          <summary><TuneIcon size={20} /><span class="more-title">{t('עיצוב הטשטוש')}</span><span class="more-val">{look.mode === 'blur' ? t('טשטוש') : look.mode === 'pixelate' ? t('פיקסלים') : t('כיסוי')}</span></summary>
          <div ref={fitSeg} class="seg" role="radiogroup">
            {(['blur', 'pixelate', 'solid'] as BlurMode[]).map((m) => (
              <button class={look.mode === m ? 'on' : ''} role="radio" aria-checked={look.mode === m} onClick={() => setMode(m)}>
                {m === 'blur' ? t('טשטוש') : m === 'pixelate' ? t('פיקסלים') : t('כיסוי')}
              </button>
            ))}
          </div>
          {look.mode !== 'solid' && (
            <AmountRow label={t('עוצמה')} value={<bdi dir="ltr">{Math.round(look.strength * 100)}%</bdi>}>
              <input type="range" min={0} max={1} step={0.01} value={look.strength} aria-label={t('עוצמה')} onInput={(e) => setLook({ ...look, strength: Number((e.currentTarget as HTMLInputElement).value) })} />
            </AmountRow>
          )}
          <AmountRow label={t('גודל')} value={<bdi dir="ltr">{Math.round((look.padding - 1.1) / 1.3 * 100)}%</bdi>}>
            <input type="range" min={1.1} max={2.4} step={0.01} value={look.padding} aria-label={t('גודל')} onInput={(e) => setLook({ ...look, padding: Number((e.currentTarget as HTMLInputElement).value) })} />
          </AmountRow>
        </details>}

        {S('list') && !mergeMode && (analyzed || canGroup || people.length > 1) && (
            <PanelActions cls="faces-acts">
              {tracks.length > 0 && canGroup && (
                <ActionItem cls="group-people" icon={<PeopleIcon size={22} />} label={<span class="gp-main">{grouping !== null ? t('משווה פנים… %d%%', grouping).replace('%%', '%') : t('מזג פנים של אותו אדם')}</span>} note={grouping === null && groupWhy !== 'later' && <small class="gp-size">{t('הורדה חד-פעמית, %s. ההשוואה נעשית על המכשיר, ושום תמונה לא יוצאת ממנו.', `\u2066${modelSize(IDENTITY_BYTES)}\u2069`)}</small>} disabled={grouping !== null} onClick={() => groupNow()} />
              )}
              {tracks.length > 0 && people.length > 1 && <ActionItem cls="merge-people" icon={<MergeIcon size={22} />} label={t('מזג')} opens onClick={() => { setMergeMode(true); setMergePick([]) }} />}
              {analyzed && <ActionItem cls="rerun-open" icon={<RefreshIcon size={22} />} label={t('זהה פנים שוב')} opens disabled={!!following || rerunProgress !== null} onClick={() => { video.current?.pause(); setSelected(null); setRerunSheet(true) }} />}
            </PanelActions>
          )}
          </> : null
          return <>{(!has || S('list')) && sec('list', 'פנים', people_)}{has && sec('look', 'עיצוב הטשטוש', look_)}</>
        })()}
        {tab === 'sound' && S('clean') && sec('clean', 'ניקוי', (
          <CleanupCard
            clean={clean}
            onClean={(c) => { setDenoise(c.denoise); setEnhance(c.enhance) }}
            loud={{ on: loudOn, gainDb: loudGain }}
            loudBusy={loudOn && voiceBusy}
            onLoud={(on) => { setLoudOn(on); if (!on) setLoudGain(null) }}
          />
        ))}
        {tab === 'sound' && !(narrow && !cols && part === 'clean') && (
          <SoundTab
            columns={cols}
            part={narrow && !cols ? (part as 'voice' | 'sfx') : undefined}
            voice={voice}
            onVoice={setVoice}
            voiceBusy={voiceBusy}
            clips={sfx}
            time={time}
            onChange={setSfxH}
            onSeek={(at) => { const v = video.current; if (v) v.currentTime = at }}
          />
        )}
        {tab === 'edit' && S('cut') && sec('cut', 'חיתוך', (
          <CutTab
            cuts={cuts}
            onCuts={setCutsH}
            duration={dur}
            time={time}
            now={() => video.current?.currentTime ?? time}
            cues={cues}
            words={words}
            onOpenLines={() => { setTab('subs'); setPanelOpen(true); setSubTab({ ...subTab, subs: 'list' }); setListFocus((n) => n + 1); jumpTo('list') }}
            cutStart={cutStart}
            onCutStart={setCutStart}
            busy={cutBusy}
            onSilences={cutSilences}
            onFillers={cutFillers}
            onMakeSubtitles={() => { setTab('subs'); setPanelOpen(true); setSubTab({ ...subTab, subs: 'make' }); jumpTo('make') }}
            onPause={() => video.current?.pause()}
          />
        ))}
        {tab === 'edit' && S('steady') && sec('steady', 'ייצוב', <StabilizeCard level={steadyLevel} onLevel={chooseSteady} busy={picBusy} zoom={steadied ? Math.round((steadied.zoom - 1) * 100) : null} onCancel={() => { cancelPicture(); if (!picture) setSteadyLevel(0) }} />)}
        {tab === 'picture' && (
          <>
            {S('bg') && sec('bg', 'רקע\u200E', <BackgroundCard bg={background} onChange={setBackground} masksReady={!!picture?.masks} busy={picBusy} onFindPeople={() => runPicture(true)} onCancel={cancelPicture} />)}
            {S('frame') && sec('frame', 'פורמט', <FrameCard aspect={exportOpts.aspect} onChange={(a) => setExportOpts((o) => ({ ...o, aspect: a }))} hasFaces={tracks.length > 0} />)}
            {S('mark') && sec('mark', 'סימן מים', <WatermarkTab mark={mark} onChange={setMark} />)}
          </>
        )}

        {(tab === 'subs' || subsSeen.current) && (
          <div class="subs-keep" hidden={tab !== 'subs'}>
          <SubtitlesTab
            focusList={listFocus}
            openFold={foldOpen}
            cuts={cuts}
            onCuts={setCutsH}
            srtCues={() => cutCues(exportedCues(), cutMap)}
            onBusy={setSubsBusy}
            onLost={setLost}
            onSrtWait={retr.coming.size === 0 ? null : async () => {
              setWaitingExport(true)
              const left = await retr.settle()
              setWaitingExport(false)
              if (left > 0) setNotice(left === 1 ? t('התרגום של משפט אחד לא היה מוכן, ולכן הוא לא נכלל.') : t('התרגום של %d משפטים לא היה מוכן, ולכן הוא לא נכלל.', left))
            }}
            onAttention={() => { setSubsAlert(true); setSubTab((s) => ({ ...s, subs: 'make' })); jumpTo('make') }}
            hidden={tab !== 'subs'}
            part={narrow ? subsPart : undefined}
            columns={cols ? columns as 2 | 3 : undefined}
            picked={textShowing ? selectedCue : null}
            onPick={(id) => { setSelectedCue(id) }}
            onPart={(p) => { setSubTab((s) => ({ ...s, subs: p })); jumpTo(p) }}
            file={file}
            cues={cues}
            onCues={setCuesH}
            line={lineTr}
            onApprove={approveTr}
            words={words}
            onReplace={replaceSubs}
            bleeped={bleeped}
            onBleeped={setBleepedH}
            onPlay={(at) => { const v = video.current; if (!v) return; v.currentTime = at; if (!playLocked) v.play().catch(() => {}) }}
            tone={tone}
            onTone={setTone}
            style={subStyle}
            onStyle={setSubStyle}
            videoLength={dur}
            timing={subTiming}
            onTiming={(x) => setSubTiming(timingOf(x))}
            showing={{ at: atShown, point: showView.point }}
            handTimes={handTimes}
            time={tab === 'subs' ? (subsTime.current = time) : subsTime.current}
            onSeek={(at) => { const v = video.current; if (v) v.currentTime = at }}
          />
          </div>
        )}

    </>
  )
  // ---- The phone's tool sheet (lib/sheet.ts). The stage (top bar, video, transport, timeline, alert strip) is pinned; the sheet under it has
  // three snaps (peek, half, full) set by a drag on its header or by its buttons; the video takes what is left. Nothing overlaps.
  const peopleBlocked = background.fill !== 'none' && background.key === 'person' && (!picture?.masks || picBusy?.what === 'people')
  /** With the sheet the detection notices (reduced, fast, selfie) are lines of the alert strip, never a box over the video: they stay reachable and never cover the picture. */
  const noteKinds: NoticeKind[] = [...(an.reduced ? ['reduced' as const] : []), ...(an.fast ? ['fast' as const] : []), ...(an.selfie ? ['selfie' as const] : [])]
  /** The caveat card was closed (the person knows): nothing of it stays in the editor; the export sheet's footer still says it before the export. */
  const notesClosed = noteKinds.length > 0 && noteKinds.every((k) => closedNotes.includes(k))
  const pillsInStrip = sheet && noteKinds.length > 0 && !notesClosed
  // With the tool sheet, a partial detection (reduced, fast, selfie) is already a persistent line of the alert strip: the status strip would only repeat it, and the phone has no room for both.
  const lowOnly = blurStatus.kind === 'check' && !blurStatus.holes && analyzed && isPartial(an) && peopleBlurred.length >= people.length
  // (Also once the caveat was closed: the strip would only say it again, and a closed caveat leaves nothing in the editor.)
  // (A notice that was closed leaves no "protected" line in its place beside the lighter detection's own lines.)
  const stripInAlerts = (sheet && noteKinds.length > 0 && (lowOnly || (checkDone && blurStatus.kind === 'ok')))
  const alertItems: AlertItem[] = !sheet ? [] : [
    // Privacy and gates first (the mask warning, lost bleeps, a failed sound step, the people block, then the detection reminders), then progress and other notices.
    ...(maskWarned.length > 0 ? [{
      id: 'mask-warn',
      strong: true,
      line: t('מילה מצופצפת עלולה להיראות בכתוביות'),
      body: (
        <>
          <p class="small" style="margin:0">{maskWarned.length === 1 ? t('בכתובית אחת מופיעה מילה שאולי היא המילה המצופצפת, ולכן היא עלולה להיראות. בדוק אותה: תקן את הטקסט, או צפצף את המילה שוב.') : t('ב-%d כתוביות מופיעה מילה שאולי היא המילה המצופצפת, ולכן היא עלולה להיראות. בדוק אותן: תקן את הטקסט, או צפצף את המילה שוב.', maskWarned.length)}</p>
          <div class="row"><button class="btn tonal small-btn mask-warn-go" onClick={() => { const c = [...maskWarned].sort((a, b) => a.start - b.start)[0]; goToLine(c.id); seek(atShown(c).start + 0.01) }}>{t('עבור לכתובית')}</button></div>
        </>
      ),
    }] : []),
    ...(lostBleeps > 0 ? [{
      id: 'lost-bleeps',
      strong: true,
      line: lostBleeps === 1 ? t('מילה מצופצפת אחת אבדה') : t('%d מילים מצופצפות אבדו', lostBleeps),
      body: (
        <>
          <p class="small" style="margin:0">{lostBleeps === 1 ? t('מילה מצופצפת אחת לא נמצאה בכתוביות החדשות, ולכן היא לא מצופצפת. בטל את הפעולה או צפצף אותה שוב.') : t('%d מילים מצופצפות לא נמצאו בכתוביות החדשות, ולכן הן לא מצופצפות. בטל את הפעולה או צפצף אותן שוב.', lostBleeps)}</p>
          <div class="row"><button class="btn ghost small-btn" onClick={() => setLost(null)}>{t('הבנתי')}</button></div>
        </>
      ),
    }] : []),
    ...(soundFail ? [{
      id: 'sound-error',
      strong: true,
      line: soundFail.hard ? t('שינוי הקול נכשל: אי אפשר לייצא') : t('עיבוד הסאונד נכשל'),
      body: (
        <>
          <p class="small" style="margin:0">{soundFail.hard ? t('שינוי הקול נכשל, ולכן אי אפשר לייצא (כדי שהקול המקורי לא יישמר בטעות)') : t('עיבוד הסאונד נכשל. הסרטון ייוצא עם הסאונד המקורי')}</p>
          <div class="row" style="gap:8px;flex-wrap:wrap">
            <button class="btn tonal sound-retry" onClick={retrySound}>{t('נסה שוב')}</button>
            {soundFail.hard && <button class="btn ghost sound-drop" onClick={voice !== 'none' ? dropVoice : dropBleeps}>{voice !== 'none' ? t('הסר את שינוי הקול') : t('הסר את הצפצופים')}</button>}
            {!soundFail.hard && <button class="btn ghost" onClick={() => setSoundFail(null)}>{t('הבנתי')}</button>}
          </div>
        </>
      ),
    }] : []),
    ...(peopleBlocked ? [{
      id: 'people-block',
      strong: true,
      line: t('הרקע של האנשים לא מוכן: אי אפשר לייצא'),
      body: <p class="small" style="margin:0">{t('הרקע של האנשים עדיין לא מוכן: קודם מזהים את האנשים בלשונית הרקע, או מכבים את הרקע.')}</p>,
    }] : []),
    // One line for all that apply (reduced, fast, selfie): it opens to each one's text. Not a line each: they would take the video's room.
    ...(pillsInStrip ? (() => {
      const kinds = noteKinds
      const more = kinds.length > 1 ? ` \u2066+${kinds.length - 1}\u2069` : ''
      return [{
        id: an.reduced ? 'detect-reduced' : an.fast ? 'detect-fast' : 'detect-selfie',
        line: noticeLine(kinds[0]) + more,
        body: <NoticeWhy kinds={kinds} by={an.reducedBy} />,
        onClose: () => setClosedNotes((c) => [...c.filter((x) => !kinds.includes(x)), ...kinds]),
      }]
    })() : []),
    ...(tplRun && (tplBusy || tplRun.notes.length > 0) ? [{
      id: 'tpl-run',
      line: tplBusy ? t('מחיל את התבנית…') : t('שלב בתבנית לא הושלם'),
      body: (
        <>
          {tplBusy && (
            <>
              <div class="small muted tpl-step">{tplRun.step ?? (voiceBusy ? t('מעבד את הסאונד') : picBusy ? (picBusy.what === 'people' ? t('מזהה אנשים… %d%', Math.round(picBusy.progress * 100)) : t('מודד את תנועת המצלמה… %d%', Math.round(picBusy.progress * 100))) : '')}</div>
            </>
          )}
          {tplRun.notes.map((n) => <p class="small tpl-note" style="margin:0;color:var(--primary)">{n}</p>)}
          {!tplBusy && <div class="row"><button class="btn ghost small-btn" onClick={() => setTplRun(null)}>{t('סגור')}</button></div>}
        </>
      ),
    }] : []),
  ]
  const hasAlert = alertItems.length > 0
  // The same alerts as cards (the old phone and tablet layouts, and a computer with one alert and room for it) and, on a computer, as low rows.
  const goWarned = () => { const c = [...maskWarned].sort((a, b) => a.start - b.start)[0]; goToLine(c.id); seek(atShown(c).start + 0.01); setShowBox((n) => n + 1) }
  const tplCard = tplRun && (tplBusy || tplRun.notes.length > 0) ? (
    <section class="card tpl-run" role="status">
      <div class="row">
        <strong class="grow">{tplBusy ? t('מחיל את התבנית…') : t('שלב בתבנית לא הושלם')}</strong>
        {!tplBusy && <button class="icon-btn" aria-label={t('סגור')} onClick={() => setTplRun(null)}><CloseIcon size={18} /></button>}
      </div>
      {tplBusy && (
        <>
          <div class="small muted tpl-step">{tplRun.step ?? (voiceBusy ? t('מעבד את הסאונד') : picBusy ? (picBusy.what === 'people' ? t('מזהה אנשים… %d%', Math.round(picBusy.progress * 100)) : t('מודד את תנועת המצלמה… %d%', Math.round(picBusy.progress * 100))) : '')}</div>
        </>
      )}
      {tplRun.notes.map((n) => <p class="small tpl-note" style="margin:0;color:var(--primary)">{n}</p>)}
    </section>
  ) : null
  const lostCard = lostBleeps > 0 ? (
    <div class="lost-bleeps card confirm" role="alert">
      <p class="small" style="margin:0">{lostBleeps === 1 ? t('מילה מצופצפת אחת לא נמצאה בכתוביות החדשות, ולכן היא לא מצופצפת. בטל את הפעולה או צפצף אותה שוב.') : t('%d מילים מצופצפות לא נמצאו בכתוביות החדשות, ולכן הן לא מצופצפות. בטל את הפעולה או צפצף אותן שוב.', lostBleeps)}</p>
      <div class="row"><button class="btn ghost small-btn" onClick={() => setLost(null)}>{t('הבנתי')}</button></div>
    </div>
  ) : null
  const maskCard = maskWarned.length > 0 ? (
    <div class="mask-warn card confirm" role="alert">
      <p class="small" style="margin:0">{maskWarned.length === 1 ? t('בכתובית אחת מופיעה מילה שאולי היא המילה המצופצפת, ולכן היא עלולה להיראות. בדוק אותה: תקן את הטקסט, או צפצף את המילה שוב.') : t('ב-%d כתוביות מופיעה מילה שאולי היא המילה המצופצפת, ולכן היא עלולה להיראות. בדוק אותן: תקן את הטקסט, או צפצף את המילה שוב.', maskWarned.length)}</p>
      <div class="row"><button class="btn tonal small-btn mask-warn-go" onClick={goWarned}>{t('עבור לכתובית')}</button></div>
    </div>
  ) : null
  const soundCard = soundFail ? (
    <div class="sound-error card" role="alert" data-hard={soundFail.hard ? '1' : '0'}>
      <p class="small" style="margin:0">{soundFail.hard ? t('שינוי הקול נכשל, ולכן אי אפשר לייצא (כדי שהקול המקורי לא יישמר בטעות)') : t('עיבוד הסאונד נכשל. הסרטון ייוצא עם הסאונד המקורי')}</p>
      <div class="row" style="gap:8px;flex-wrap:wrap">
        <button class="btn tonal sound-retry" onClick={retrySound}>{t('נסה שוב')}</button>
        {soundFail.hard && <button class="btn ghost sound-drop" onClick={voice !== 'none' ? dropVoice : dropBleeps}>{voice !== 'none' ? t('הסר את שינוי הקול') : t('הסר את הצפצופים')}</button>}
        {!soundFail.hard && <button class="btn ghost" onClick={() => setSoundFail(null)}>{t('הבנתי')}</button>}
      </div>
    </div>
  ) : null
  // The order they are shown in: what holds the export first, then the other privacy alerts, then the template's notice.
  const soundItem = (hard: boolean): DeskAlert[] => [
    ...(soundCard && soundFail && soundFail.hard === hard ? [{ id: 'sound-error', card: soundCard, title: soundFail.hard ? t('שינוי הקול נכשל: אי אפשר לייצא') : t('עיבוד הסאונד נכשל'), text: soundFail.hard ? t('שינוי הקול נכשל, ולכן אי אפשר לייצא (כדי שהקול המקורי לא יישמר בטעות)') : t('עיבוד הסאונד נכשל. הסרטון ייוצא עם הסאונד המקורי'), action: { label: t('נסה שוב'), cls: 'sound-retry', run: retrySound }, more: soundFail.hard ? { label: voice !== 'none' ? t('הסר את שינוי הקול') : t('הסר את הצפצופים'), cls: 'sound-drop', run: voice !== 'none' ? dropVoice : dropBleeps } : undefined, onClose: soundFail.hard ? undefined : () => setSoundFail(null) }] : []),
  ]
  const deskAlerts: DeskAlert[] = !desk ? [] : [
    ...soundItem(true),
    ...(lostCard ? [{ id: 'lost-bleeps', card: lostCard, title: lostBleeps === 1 ? t('מילה מצופצפת אחת אבדה') : t('%d מילים מצופצפות אבדו', lostBleeps), text: lostBleeps === 1 ? t('מילה מצופצפת אחת לא נמצאה בכתוביות החדשות, ולכן היא לא מצופצפת. בטל את הפעולה או צפצף אותה שוב.') : t('%d מילים מצופצפות לא נמצאו בכתוביות החדשות, ולכן הן לא מצופצפות. בטל את הפעולה או צפצף אותן שוב.', lostBleeps), action: { label: t('הבנתי'), run: () => setLost(null) } }] : []),
    ...(maskCard ? [{ id: 'mask-warn', card: maskCard, title: t('מילה מצופצפת עלולה להיראות בכתוביות'), text: maskWarned.length === 1 ? t('בכתובית אחת מופיעה מילה שאולי היא המילה המצופצפת, ולכן היא עלולה להיראות. בדוק אותה: תקן את הטקסט, או צפצף את המילה שוב.') : t('ב-%d כתוביות מופיעה מילה שאולי היא המילה המצופצפת, ולכן היא עלולה להיראות. בדוק אותן: תקן את הטקסט, או צפצף את המילה שוב.', maskWarned.length), action: { label: t('עבור לכתובית'), cls: 'mask-warn-go', run: goWarned } }] : []),
    ...soundItem(false),
    ...(tplCard && tplRun ? [{ id: 'tpl-run', card: tplCard, title: tplBusy ? t('מחיל את התבנית…') : t('שלב בתבנית לא הושלם'), text: [tplBusy ? tplRun.step ?? (voiceBusy ? t('מעבד את הסאונד') : picBusy ? (picBusy.what === 'people' ? t('מזהה אנשים… %d%', Math.round(picBusy.progress * 100)) : t('מודד את תנועת המצלמה… %d%', Math.round(picBusy.progress * 100))) : '') : '', ...tplRun.notes].filter(Boolean).join(' '), onClose: tplBusy ? undefined : () => setTplRun(null) }] : []),
  ]
  const alertsUp = desk && !hidden ? deskAlerts.map((a) => a.id).join() : ''
  // (An alert that arrives can bring a warning of its own into the line being typed, with nothing resized: the text box is kept in view then too.)
  useEffect(() => {
    if (!alertsUp) return
    const frame = requestAnimationFrame(() => {
      const side = edRef.current?.querySelector(':scope > .side') as HTMLElement | null
      const el = document.activeElement as HTMLElement | null
      if (side && el && side.contains(el) && el.matches('textarea, input')) keepInView(el, side)
    })
    return () => cancelAnimationFrame(frame)
  }, [alertsUp])
  /** Alert cards are up (the mask warning, lost bleeps, a failed sound step, the people block, a template running): a quiet strip (off, protected) gives its room to them on a short phone; a strip with something to look at never does. */
  const cardsUp = maskWarned.length > 0 || lostBleeps > 0 || !!soundFail || peopleBlocked || !!(tplRun && (tplBusy || tplRun.notes.length > 0))
  const alertKey = alertItems.map((a) => a.id).join()
  // The old phone layout: with the alert cards up and the page still taller than the screen, the layout squeezes (the timeline, the panel, the video give up their minimum) until the cards, the bar of groups and the rest are in view.
  useSqueeze(edRef, !sheet && phone && !tablet && !hidden)
  // What the stage's other parts take (with the gap above each): the alert strip, and a selected blur's bar under the timeline.
  useEffect(() => {
    const ed = edRef.current
    if (!sheet || !ed || typeof ResizeObserver === 'undefined') { setAvailH(0); return }
    const measure = () => {
      const pad = parseFloat(getComputedStyle(ed).paddingBottom) || 0
      setAvailH(ed.clientHeight - pad)
      const a = alertRef.current
      setAlertH(a ? a.offsetHeight : 0)
      const c = ed.querySelector('.player > .ctx-bar') as HTMLElement | null
      setCtxH(c ? c.offsetHeight : 0)
      // Every line under the video counts (a task, a warning), with the gap above each but the first. (Several tasks are a deck of cards in one strip: one block, measured whole.)
      const ss = [...ed.querySelectorAll('.player > .status-strip')] as HTMLElement[]
      const hs = ss.map((x) => x.offsetHeight).filter((h) => h > 0)
      setStripH(hs.reduce((a, h) => a + h, 0) + Math.max(0, hs.length - 1) * SHEET.gap)
      const hn = ed.querySelector('.first-hint') as HTMLElement | null
      setHintH(hn ? hn.offsetHeight : SHEET.hint)
    }
    const ro = new ResizeObserver(measure)
    const watch = () => { for (const el of [alertRef.current, ed.querySelector('.player > .ctx-bar'), ...ed.querySelectorAll('.player > .status-strip'), ed.querySelector('.first-hint'), ed.querySelector('.player')]) if (el) ro.observe(el) }
    ro.observe(ed)
    watch()
    // (A strip comes and goes inside the player, at the stage's fixed height: its coming or going is watched too.)
    const player = ed.querySelector('.player')
    const mo = typeof MutationObserver === 'undefined' || !player ? null : new MutationObserver(() => { watch(); measure() })
    if (player) mo?.observe(player, { childList: true })
    return () => { ro.disconnect(); mo?.disconnect() }
  // (The status strip is a new element whenever its state changes, and it may come after the first measure: the observer is set again with it, or its room would be left out of the layout.)
  }, [sheet, hidden, alertKey, !!selTrack, !!cueProps, kbUp, hint, panelOpen, blurStatus.kind, rerunProgress !== null])
  // The panel is open when the sheet is (a tool opened from elsewhere opens the sheet at the snap kept for the session).
  useEffect(() => { if (sheet && sheetSnap !== 'peek') keepSnap(sheetSnap) }, [sheet, sheetSnap])
  // The keyboard: a text field in the sheet has the focus (lib/keyboard.ts sets the viewport's mode and `--kb` on the page: where the layout
  // viewport shrinks with the keyboard the editor's height is what the arithmetic counts; where it does not, `--kb` is taken off it by the padding).
  useEffect(() => {
    if (!sheet) return
    const isText = (el: Element | null) => !!el && !!el.closest('.side') && (el.tagName === 'TEXTAREA' || (el.tagName === 'INPUT' && /^(text|search|number|email|url|tel|password)$/.test((el as HTMLInputElement).type)) || (el as HTMLElement).isContentEditable)
    // A real on-screen keyboard (not only a focused field: a hardware keyboard takes none of the room): `--kb` says so (Safari), or the layout
    // viewport shrank by one (Chrome on Android: 80 px is a browser bar, not a keyboard).
    let baseH = innerHeight
    let baseW = innerWidth
    const real = () => {
      if (innerWidth !== baseW) { baseW = innerWidth; baseH = innerHeight }
      baseH = Math.max(baseH, innerHeight)
      const kb = parseFloat(document.documentElement.style.getPropertyValue('--kb')) || 0
      return kb > 0 || baseH - innerHeight >= 80
    }
    const on = () => {
      const f = document.activeElement
      const up = isText(f) && real()
      setKbUp(up)
      // The focused field scrolls into view in the sheet's one scroller (after the layout has settled).
      if (up) setTimeout(() => { if (document.activeElement === f) (f as HTMLElement).scrollIntoView({ block: 'nearest', behavior: 'instant' as ScrollBehavior }) }, 260)
    }
    const off = () => setTimeout(on, 0)
    const later = () => setTimeout(on, 30)
    addEventListener('focusin', on)
    addEventListener('focusout', off)
    addEventListener('resize', later)
    window.visualViewport?.addEventListener('resize', later)
    return () => { removeEventListener('focusin', on); removeEventListener('focusout', off); removeEventListener('resize', later); window.visualViewport?.removeEventListener('resize', later) }
  }, [sheet])
  // (The status strip under the video takes its room with the selected blur's bar: none where it has nothing to say.)
  /** The chosen sound effect's controls. */
  const selSfx = selectedClip && (
    <div class="sel-sfx">
      <strong>{sfxName(selectedClip.sound)}</strong>
      <input type="range" min={0} max={2} step={0.05} value={selectedClip.gain} aria-label={t('עוצמה')} onInput={(e) => updateSfx(selectedClip.id, { gain: Number((e.currentTarget as HTMLInputElement).value) })} />
      <span class="muted small" dir="ltr">{Math.round(selectedClip.gain * 100)}%</span>
      <button class="btn tonal small-btn" onClick={() => updateSfx(selectedClip.id, { at: video.current?.currentTime ?? time })}>{t('העבר לכאן')}</button>
      <button class="icon-btn" aria-label={t('מחק')} onClick={() => { setSfxH(sfx.filter((c) => c.id !== selectedClip.id)); setSelectedSfx(null) }}><CloseIcon size={18} /></button>
    </div>
  )
  // (Not on a computer: the tools are in the rail at the side, named, and "below" would be wrong.)
  const hintShown = hint && narrow && !desk && !panelOpen && innerHeight >= 640
  const ctxTot = (ctxH > 0 ? ctxH + SHEET.gap : 0) + stripH + (hintShown ? hintH + SHEET.gap : 0)
  const extraH = (hasAlert ? alertH + SHEET.gap : 0) + ctxTot + (stripH > 0 ? SHEET.gap : 0)
  const faceRowCount = useMemo(() => packFaceRows(tracks, times).length, [tracks, times])
  const tlFullH = timelineFull(cues.length > 0, sfx.length > 0, faceRowCount)
  const layout = sheet && availH > 0 ? sheetLayout(availH, extraH, tlFullH) : null
  layoutRef.current = layout
  const kbMode = !!layout && kbUp
  const kbLayout = kbMode ? keyboardLayout(availH, extraH) : null
  const snapNow: SheetSnap = !layout ? 'peek' : layout.half === null && sheetSnap === 'half' ? 'full' : sheetSnap
  const clampH = (h: number) => (layout ? Math.max(layout.peek, Math.min(layout.full, h)) : h)
  const sheetH = !layout ? 0 : kbLayout ? kbLayout.sheet : dragH !== null ? clampH(dragH) : snapHeight(layout, snapNow)
  const density: Density = kbMode ? 'mini' : layout ? (dragH !== null ? densityFor(layout, availH, sheetH, nearest(layout, dragH)) : densityFor(layout, availH, sheetH, snapNow)) : 'full'
  const tlH = kbLayout ? kbLayout.timeline : layout ? tlHeight(layout, density) : tlFullH
  // (The video's minimum gives way where the strip and the rest leave no more: it is never forced past what the stage has.)
  const videoMinNow = kbLayout ? kbLayout.videoMin : layout ? Math.min(layout.videoMin, Math.max(0, availH - layout.fixed - sheetH - tlH)) : 140
  const topNow = kbLayout ? kbLayout.top : SHEET.top
  const alertMaxNow = Math.round(alertMax(availH, kbMode, ctxTot))
  // The sheet's height changed while a field has the focus (the mask warning came up, a strip grew): the field is kept in view.
  useEffect(() => {
    if (!sheet || !kbMode) return
    const f = document.activeElement
    if (!f || !f.closest('.side') || !(f.tagName === 'TEXTAREA' || f.tagName === 'INPUT' || (f as HTMLElement).isContentEditable)) return
    const id = setTimeout(() => { if (document.activeElement === f) (f as HTMLElement).scrollIntoView({ block: 'nearest', behavior: 'instant' as ScrollBehavior }) }, 260)
    return () => clearTimeout(id)
  }, [sheet, kbMode, Math.round(sheetH)])
  const snapList = layout ? snapsOf(layout) : []
  /** A snap the person chose: kept for the session when a tool is open. */
  const snapTo = (s: SheetSnap) => { setDragH(null); setSheetSnap(s); keepSnap(s) }
  const stepSnap = (d: 1 | -1) => { const i = snapList.indexOf(snapNow); const n = snapList[Math.max(0, Math.min(snapList.length - 1, i + d))]; if (n) snapTo(n) }
  const grip = useRef<{ id: number; x0: number; y0: number; h0: number; moved: boolean; pts: [number, number][] } | null>(null)
  const gripped = useRef(false)
  const gripDown = (e: PointerEvent) => {
    if (!layout || kbMode || e.button > 0) return
    const el = e.currentTarget as HTMLElement
    grip.current = { id: e.pointerId, x0: e.clientX, y0: e.clientY, h0: sheetH, moved: false, pts: [[e.timeStamp, e.clientY]] }
    // The move and the release are heard on the window: a mouse that leaves the handle in one step is still dragging it (a finger is held by the page already).
    const move = (ev: PointerEvent) => gripMove(ev, el)
    const up = (ev: PointerEvent) => { removeEventListener('pointermove', move); removeEventListener('pointerup', up); removeEventListener('pointercancel', up); gripUp(ev) }
    addEventListener('pointermove', move)
    addEventListener('pointerup', up)
    addEventListener('pointercancel', up)
  }
  const gripMove = (e: PointerEvent, el: HTMLElement) => {
    const g = grip.current
    if (!g || g.id !== e.pointerId || !layout) return
    if (!g.moved) {
      // A drag starts after 8 px of vertical movement (a tap on a group is still a tap).
      if (Math.abs(e.clientY - g.y0) < 8 || Math.abs(e.clientY - g.y0) < Math.abs(e.clientX - g.x0)) return
      g.moved = true
      g.y0 = e.clientY
      try { el.setPointerCapture(e.pointerId) } catch {}
    }
    g.pts.push([e.timeStamp, e.clientY])
    while (g.pts.length > 2 && e.timeStamp - g.pts[0][0] > 100) g.pts.shift()
    setDragH(clampH(g.h0 - (e.clientY - g.y0)))
  }
  const gripUp = (e: PointerEvent) => {
    const g = grip.current
    grip.current = null
    if (!g || !g.moved || !layout) return
    gripped.current = true
    setTimeout(() => { gripped.current = false }, 0)
    // Where the sheet would stop if it went on at the speed it was let go with (up is positive, px per ms, 180 ms ahead).
    const a = g.pts[0]
    const b = g.pts[g.pts.length - 1]
    const v = b[0] > a[0] ? (a[1] - b[1]) / (b[0] - a[0]) : 0
    const h = clampH(g.h0 - (e.clientY - g.y0) + v * 180)
    snapTo(nearest(layout, h))
  }
  const sheetHandle = sheet && (
    <div class="ts-handle" onPointerDown={gripDown} onClickCapture={(e) => { if (gripped.current) { e.stopPropagation(); e.preventDefault() } }}>
      <button
        class="ts-grip"
        aria-label={`${t('גודל לוח הכלים')}: ${t(SNAP_NAME[snapNow])}`}
        onClick={() => snapTo(snapNow === 'peek' ? keptSnap(layout) : 'peek')}
        onKeyDown={(e) => {
          if (e.key === 'ArrowUp') { e.preventDefault(); stepSnap(1) }
          else if (e.key === 'ArrowDown') { e.preventDefault(); stepSnap(-1) }
          else if (e.key === 'Home') { e.preventDefault(); snapTo('peek') }
          else if (e.key === 'End') { e.preventDefault(); snapTo('full') }
        }}
      ><span class="ts-bar" /></button>
      {!kbMode && (
        <div class="ts-size">
          <button class="ts-smaller" aria-label={t('הקטן')} title={t('הקטן')} disabled={snapNow === 'peek'} onClick={() => stepSnap(-1)}><ChevronDownIcon size={22} /></button>
          <button class="ts-bigger" aria-label={t('הגדל')} title={t('הגדל')} disabled={snapNow === 'full'} onClick={() => stepSnap(1)}><ChevronUpIcon size={22} /></button>
        </div>
      )}
    </div>
  )
  /** A tap on the mini timeline moves the sheet to half, or to full on a short screen (the timeline still scrubs: a tap is a press that did not move). */
  const miniTap = () => {
    if (!sheet || density !== 'mini' || kbMode || !layout) return
    // A tap goes to half, or to full where there is no half (as the app).
    const to: SheetSnap = layout.half !== null ? 'half' : 'full'
    if (snapNow !== to) snapTo(to)
  }

  // The picture's notices. During a first search (with the preview up) they share one column with the search's label (see .notes).
  const noted = notYet && !previewOut && !staleOut
  // (One sentence, its second half apart: a short box says only the first.)
  const [notYetNow, notYetThen] = t('הפנים עוד לא טושטשו · הטשטוש יופיע בסיום').split(' · ')
  const notYetLabel = <div class="not-yet" role="status">{notYetNow}<span class="more"> · {notYetThen}</span>{playLocked && !playing && <small id="play-hint">{t('הנגינה תחזור בסיום הזיהוי')}</small>}</div>
  const safeBar = safeAvailable && !full && <SafeZoneBar open={safeOn && safeMenu} platform={safePlatform} mirrored={safeMirror} onPick={choosePlatform} onMirror={setSafeMirror} onClose={() => setSafeMenu(false)} />
  const addHint = adding && <AddHint />
  // (The app's toast, a model ready or failed, over the full-screen preview too: the page's own is outside the full-screen element.)
  const messages = <>{notice && <div class="toast" role="status">{notice}</div>}{fullOpen.value && <ModelToast />}</>
  const stalledNotice = <div class="preview-stalled" role="status"><span>{rerunProgress !== null ? t('הנגינה נעצרה בזמן הזיהוי') : t('הנגינה נעצרה: הסרטון כבד למכשיר')}</span><button class="btn" onClick={() => { const v = video.current; if (v) { setStalled(false); revive.current(true) } }}>{t('נסה שוב')}</button></div>
  return (
    <>
    {lineTr.ask != null && <TargetAsk from={lineTr.ask} onClose={lineTr.closeAsk!} />}
    {rerunSheet && <RerunSheet initial={detectedAs()} onRun={rerunChosen} onClose={() => setRerunSheet(false)} />}
    {rerunAsk && (
      <RerunAsk
        count={tracks.length}
        onCancel={() => setRerunAsk(null)}
        onChoose={(m, remember) => {
          const choice = rerunAsk
          setRerunAsk(null)
          if (remember) rememberChoice(RERUN_KEY, m)
          void startRerun(choice, m)
        }}
      />
    )}
    <main ref={edRef} data-blur={blurStatus.kind} data-tool={tab} data-tl-full={sheet ? Math.round(tlFullH) : undefined} class={'editor' + (narrow && !hidden ? ' narrow' : '') + (sheet && !hidden ? ' tsheet ts-' + snapNow + ' tl-' + density + (kbMode ? ' ts-kb' : '') + (dragH !== null ? ' ts-drag' : '') + (hasAlert ? ' ts-alert' : '') + (topNow <= 0 ? ' ts-notop' : '') + (tlH <= 0 ? ' ts-notl' : '') : '') + (tablet && !hidden ? ' tablet' : '') + (phone && !sheet && panelOpen ? ' panel-open' : '') + (tablet && panelOpen ? ' panel-shown' : '') + (desk && !hidden ? ' desk desk-' + shape + (cols ? ' cols cols' + columns : '') : '') + (compact && !hidden ? ' compact-top' : '')} style={hidden ? 'display:none' : shape === 'tall' ? ({ '--ratio': (W / H).toFixed(4) } as any) : sheet && layout ? ({ '--sheet-h': `${sheetH}px`, '--tl-h': `${tlH}px`, '--video-min': `${Math.round(videoMinNow)}px`, '--top-h': `${Math.round(topNow)}px`, '--alert-max': `${alertMaxNow}px` } as any) : undefined}>
      {tablet && groupBar}
      <div class="player">
        <div class={'row top-row' + (BETA ? ' beta' : '') + (safeAvailable && tracks.length > 0 ? ' many' : '')}>
          {narrow && !desk
            ? <button class="icon-btn back-btn" onClick={onClose} aria-label={t('חזרה לדף הבית')} title={t('חזרה לדף הבית')}><span class="flip"><BackIcon /></span></button>
            : <button class="btn ghost" onClick={onClose} style="padding-inline:6px"><span class="flip"><BackIcon /></span> {t('לדף הבית')}</button>}
          {narrow && !desk && BETA && <span class="beta-mini">BETA</span>}
          {narrow && !desk && editTools}
          {(compact || desk) && <EditorBrand extra={desk ? keysList : undefined} />}
          {narrow ? <span class="top-title grow"><bdi>{project?.name ?? file.name.replace(/\.[^.]+$/, '')}</bdi></span> : <div class="grow" />}
          <span class="small muted detect-info">{detectInfo}</span>
          {(!narrow || desk) && editTools}
          {compact && <button class="icon-btn settings-open" onClick={() => window.dispatchEvent(new Event('onit:settings'))} aria-label={t('הגדרות')} title={t('הגדרות')}><SettingsIcon size={22} /></button>}
          {desk && <div class="export-bar">{tplBtn}<button class="icon-btn settings-open" onClick={() => window.dispatchEvent(new Event('onit:settings'))} aria-label={t('הגדרות')} title={t('הגדרות')}><SettingsIcon size={22} /></button>{exportBtn}</div>}
          {narrow && !desk && <div class="export-bar"><button ref={moreBtn} class={'icon-btn top-more' + (moreDot ? ' dot' : '')} aria-haspopup="true" aria-expanded={moreOpen} aria-label={t('עוד')} title={t('עוד')} onClick={() => (moreOpen ? closeMore() : openMore())}><MoreIcon size={22} /></button>{exportBtn}</div>}
        </div>
        {moreMenu}
        {an.reduced && !narrow && <DetectionNotice by={an.reducedBy} closed={closedNotes} onToggle={toggleNote} />}
        {an.fast && !narrow && <DetectionNotice fast closed={closedNotes} onToggle={toggleNote} />}
        {an.selfie && !narrow && <DetectionNotice selfie closed={closedNotes} onToggle={toggleNote} />}
        <div ref={screenBox} class={'screen' + (adding ? ' adding' : '') + (selected !== null ? ' sel' : '') + (full ? ' fs' : '')} onPointerDown={full ? undefined : onScreenDown} onPointerMove={full ? undefined : onScreenMove} onPointerUp={full ? undefined : onScreenUp} onPointerCancel={full ? undefined : (e) => { press.current = null; touches.current.delete(e.pointerId); if (touches.current.size < 2) pinch.current = null }}>
          <div class="view" ref={viewBox} style={{ aspectRatio: `${W} / ${H}`, width: `min(100%, calc(var(--screen-h) * ${(W / H).toFixed(4)}))` }}>
            <canvas ref={canvas} width={PW} height={PH} />
            <canvas ref={rings} class="layer rings" width={PW} height={PH} />
            <canvas ref={overlay} class="layer" width={PW} height={PH} />
            {loading && !stalled && !previewOut && !staleOut && <div class="preview-loading" role="status"><i aria-hidden="true" />{t('התמונה נטענת…')}</div>}
            {!blurView && !full && tracks.length > 0 && !notYet && !previewOut && !staleOut && <div class="orig-badge" role="status">{t('מקור: הפנים לא מטושטשות')}</div>}
            {stalled && !previewOut && !noted && stalledNotice}
            {previewOut && <div class="preview-cover" role="alert"><span>{t('התצוגה המקדימה לא זמינה: הפנים לא מוצגות')}</span><button class="btn" onClick={retryPreview}>{t('נסה שוב')}</button></div>}
            {staleOut && !previewOut && <div class="preview-cover" role="alert"><span>{t('התמונה נטענת מחדש: הפנים לא מוצגות')}</span><button class="btn" onClick={() => { const v = video.current; if (v) revive.current(!v.paused) }}>{t('נסה שוב')}</button></div>}
          </div>
          {!noted && safeBar}
          {/* The whole of a first search, playing too, the video's own frames are shown under a label. Whatever else shares the picture's edges then (the guides' menu,
              the add hint, a message, the stall notice) is laid out in one column with it, by its own size: the label comes first at its edge and is never covered. */}
          {/* (In the player box: a narrow portrait video would cut it. It takes no touches. A phone whose Play is locked says why in the same pill.) */}
          {noted
            ? <div class="notes">
              {!subsAtTop && notYetLabel}
              {safeBar}
              {addHint}
              {full && messages}
              <div class="notes-gap" />
              {!full && messages}
              {stalled && stalledNotice}
              {subsAtTop && notYetLabel}
            </div>
            : playLocked && !playing && <div class="play-hint" id="play-hint" role="status">{t('הנגינה תחזור בסיום הזיהוי')}</div>}
          <video ref={video} src={url} playsInline preload="auto" disablePictureInPicture disableRemotePlayback style={{ aspectRatio: `${W} / ${H}`, width: `min(100%, calc(var(--screen-h) * ${(W / H).toFixed(4)}))` }} />
          {full && (
            <div class={'fs-chrome' + (chromeOn || !playing ? '' : ' idle')} onPointerMove={poke} onClick={poke}>
              <button class="icon-btn fs-exit" onClick={(e) => { e.stopPropagation(); closeFull() }} aria-label={t('צא ממסך מלא')} title={t('צא ממסך מלא') + ' (Esc)'}><FullscreenExitIcon size={24} /></button>
              <div class="fs-bar" dir="ltr" onClick={(e) => e.stopPropagation()} onPointerDown={poke}>
                <button class="round fs-play" onClick={playPause} aria-label={playing ? t('השהה') : t('נגן')}>{playing ? <PauseIcon size={24} /> : <PlayIcon size={24} />}</button>
                <input class="fs-seek" type="range" min={0} max={cutMap.out(dur) || 1} step={0.01} value={Math.min(cutMap.out(time), cutMap.out(dur) || 1)} aria-label={t('מיקום בסרטון')} onInput={(e) => { const v = video.current; if (v) v.currentTime = cutMap.src(Number((e.currentTarget as HTMLInputElement).value), v.duration, 1 / (an.fps > 0 ? Math.min(an.fps, 240) : 30)) }} />
                <span class="time fs-time">{duration(cutMap.out(time))} / {duration(cutMap.out(dur))}</span>
              </div>
            </div>
          )}
          {!noted && addHint}
          {!noted && messages}
        </div>
        {/* The detection's caveats on a phone without the tool sheet: lines under the strip, never a pill over the picture. */}
        {(an.reduced || an.fast || an.selfie) && narrow && !pillsInStrip && !full && <DetectionNotice reduced={!!an.reduced} by={an.reducedBy} fast={!!an.fast} selfie={!!an.selfie} closed={closedNotes} onToggle={toggleNote} line={desk && (deskShort || anyTask.value || deskAlerts.length > 0)} />}
        <div class="transport" onPointerDown={onRowDown} onPointerUp={onRowUp}>
          <div class="step-group" dir="ltr">
            <button class="icon-btn frame-prev" onClick={() => stepFrame(-1)} aria-label={t('פריים קודם')} title={t('פריים קודם')}><ChevronLeftIcon size={26} /></button>
            <button class={'round' + (playLocked && !playing ? ' locked' : '')} onClick={playPause} disabled={playLocked && !playing} aria-describedby={playLocked && !playing ? 'play-hint' : undefined} aria-label={playing ? t('השהה') : t('נגן')}>{playing ? <PauseIcon size={26} /> : <PlayIcon size={26} />}</button>
            <button class="icon-btn frame-next" onClick={() => stepFrame(1)} aria-label={t('פריים הבא')} title={t('פריים הבא')}><ChevronRightIcon size={26} /></button>
          </div>
          <span class="time">{duration(time)} / {duration(dur)}</span>
          <div class="grow" />
          <button class="icon-btn fs-open" onClick={openFull} aria-label={t('מסך מלא')} title={t('מסך מלא')}><FullscreenIcon size={24} /></button>
          {!desk && selSfx}
        </div>
        {/* (A computer: the chosen sound's controls are a row of their own. Inside the transport they widen its column, and what is beside it,
            the warning and the export among them, is pushed out of the window.) */}
        {desk && !cutBar && selSfx}
        {cutBar && (
          <CutBar
            onRestore={() => { setCutsH(uncut(cuts, cutBar[0], cutBar[1])); setCutSel(null) }}
            onClose={() => setCutSel(null)}
          />
        )}
        {selTrack && !cutBar && (
          <BlurBar
            track={selTrack}
            label={selTrack.manual ? t('טשטוש %d', selTrack.id + 1) : t('פנים %d', personNo.get(selTrack.id) ?? selTrack.id + 1)}
            segments={people.find((p) => p.tracks.some((tr) => tr.id === selTrack.id))?.tracks.length ?? 1}
            onSeparate={separateSel}
            off={off.has(selTrack.id)}
            following={following?.id === selTrack.id ? following.progress : null}
            onToggle={() => toggle(selTrack.id)}
            onSplit={splitSel}
            onStart={() => changeSel((tr) => setStart(tr, frameNow()))}
            onEnd={() => changeSel((tr) => setEnd(tr, frameNow()))}
            onFollow={(dir) => follow(selTrack, frameNow(), dir, times, an.fps)}
            onScale={(sc) => changeSel((tr) => ({ ...tr, scale: sc }), true)}
            strength={look.mode === 'solid' ? undefined : look.strength}
            onStrength={(strength) => setLook({ ...look, strength })}
            onDelete={deleteSel}
            onCancelFollow={cancelFollow}
            onClose={() => setSelected(null)}
          />
        )}
        <StatusStrip status={blurStatus} onCancel={stopRerun} onFix={stripFix} onClose={() => { if (blurStatus.kind === 'check' && blurStatus.holes) setSeenHoles(holeFrames.map((h) => [h.key])); else setCheckDone(true) }} okDone={okDone} onCloseOk={() => setOkDone(true)} low={lowOnly || (cardsUp && blurStatus.kind === 'ok')} busy={!!following} hideStatus={stripInAlerts} />
        {hintShown && (
          <div class="first-hint" role="note">
            <span class="grow">{t('כל הכלים כאן למטה: פנים, עריכה, תמונה, כתוביות, סאונד')}</span>
            <button class="ss-btn hint-ok" onClick={dismissHint}>{t('הבנתי')}</button>
          </div>
        )}
        <Timeline
          file={file}
          duration={dur}
          time={time}
          follow={clock.current}
          playing={playing}
          times={times}
          tracks={tracks}
          off={off}
          cues={cues.map((c) => ({ ...atShown(c), text: shown(c) }))}
          sfx={sfx}
          sfxLength={sfxLength}
          selectedSfx={selectedSfx}
          selectedCue={selCue ? selCue.id : null}
          onSelectCue={selectCue}
          maskWarn={new Set(maskWarned.map((c) => c.id))}
          onTrimCueStart={() => { if (handTimes()) record(false) }}
          onTrimCue={(id, start, at) => {
            if (!handTimes()) return
            setCues((cs) => {
              const c = cs.find((x) => x.id === id)
              if (!c) return cs
              const [lo, hi] = cueRoom(cs, c, dur)
              return cs.map((x) => (x.id === id ? retimeCue(x, start, at, lo, hi) : x))
            })
            seek(Math.min(dur, Math.max(0, at)))
          }}
          bleeps={bleepMarks}
          speakerColor={(sp) => speakerColor(subStyle.color, sp, subStyle.speakerColors)}
          onScrub={scrubTo}
          onTap={sheet ? miniTap : undefined}
          onEmptyTap={sheet && density === 'mini' ? undefined : clearSelection}
          onScrubStart={() => video.current?.pause()}
          selectedTrack={selected}
          onSelectTrack={(id) => { setSelected(id === selected ? null : id); setSelectedSfx(null); setSelectedCue(null) }}
          onTrimStart={() => record(false)}
          onTrim={(id, start, at) => {
            const i = frameAt(times, start ? at : at - FRAME)
            setTracks((ts) => ts.map((x) => (x.id === id ? (start ? setStart(x, i) : setEnd(x, i)) : x)))
            seek(times[i] ?? at)
          }}
          cuts={cuts}
          selectedCut={cutBar}
          onSelectCut={(r) => { setSelected(null); setSelectedSfx(null); setSelectedCue(null); setCutSel(r) }}
          cutStart={cutStart}
          onSelectSfx={(id) => { setSelectedSfx(id); if (id !== null) { setSelected(null); setSelectedCue(null) } }}
          onMoveSfx={(id, at) => updateSfx(id, { at })}
          controls={timelineControls}
        />
        {/* (After the timeline, so the timeline does not move when a subtitle is selected on a wide screen; on a phone and a tablet the layout orders it.) */}
        {cueProps && <CueBar {...cueProps} open={cueOpen && !sideCue && !textShowing} noEdit={sideCue || textShowing} />}
      </div>

      {sheet && hasAlert && <AlertStrip items={alertItems} innerRef={alertRef} kb={kbMode} />}
      <aside class="side">
        {sheetHandle}
        {!desk && !sheet && tplCard}
        {!tablet && (sheet ? <div class="ts-groups" onPointerDown={gripDown} onClickCapture={(e) => { if (gripped.current) { e.stopPropagation(); e.preventDefault() } }}>{groupBar}</div> : groupBar)}
        {/* One tree on every screen size (a phone turned past 600 px keeps a running job): the phone's panel, or on a wide screen a wrapper that is not there to the layout. */}
          {/* (A computer: the alerts come first and stay, whatever the panel or the properties under them scroll to.) */}
          {desk && !hidden && deskAlerts.length > 0 && <DeskAlerts items={deskAlerts} low={deskAlerts.length > 1 || (sideH > 0 && sideH < 260)} />}
          {sideCue && <CueSidePanel {...cueProps!} />}
          <div hidden={(narrow && !panelOpen) || sideCue} class={narrow ? 'panel' : 'panel-flat'} data-g={tab} style={{ '--g': groupColor } as any}>
            {/* A phone's panel takes the timeline's place: this thin scrubber stays over it (as the app's MiniScrubber), so moving through the video never means closing the panel. */}
            {phone && !tablet && !sheet && panelOpen && (
              <input
                type="range"
                class="mini-scrubber"
                dir="ltr"
                min={0}
                max={Math.max(0.01, dur)}
                step="any"
                value={Math.min(time, dur)}
                aria-label={t('מיקום בסרטון')}
                onPointerDown={() => video.current?.pause()}
                onInput={(e) => { const v = video.current; if (v) { v.pause(); v.currentTime = Number((e.currentTarget as HTMLInputElement).value) } }}
              />
            )}
            <div class="panel-head" hidden={!narrow}>
              {!narrow || cols ? null : subList.length > 0
                ? <ChipTabs items={subList} value={part} onPick={(id) => setSubTab({ ...subTab, [tab]: id })} label={t(groupName)} />
                : <h2 class="panel-title">{t(groupName)}</h2>}
              {narrow && (sheet
                ? <button class="btn tonal small-btn panel-done panel-close" onClick={closePanel}>{t('סיום')}</button>
                : <button class="icon-btn panel-close" onClick={closePanel} aria-label={t('סגור')} title={t('סגור')}><CloseIcon size={22} /></button>)}
            </div>
            <div class="panel-body" ref={bodyRef} id={PANEL_ID} role={narrow ? 'tabpanel' : undefined} aria-labelledby={narrow && subList.length > 0 ? `tab-tool-${part}` : undefined} aria-label={narrow && subList.length === 0 ? t(groupName) : undefined}>{panelBody}</div>
          </div>
        {!desk && keysList}
        {!desk && !sheet && lostCard}
        {!desk && !sheet && maskCard}
        {!desk && !sheet && soundCard}
        {!narrow && <div class="export-bar">
          {exportBtn}
          {tplBtn}
        </div>}
      </aside>
    </main>
    {!hidden && rerunToast && rerunProgress === null && histCount.current === rerunToast.token && !full && (
      <NoticeToast key={rerunToast.token} cls="rerun-toast" text={rerunToast.text} action={t('בטל פעולה')} lift={snackLift} onAction={() => { setRerunToast(null); undo() }} onDismiss={() => { const mine = rerunToast; setRerunToast((cur) => (cur === mine ? null : cur)) }} />
    )}
    {!hidden && timesRefused && subTiming.shift !== 0 && !full && (
      <NoticeToast cls="timing-toast" text={t('כדי לקבוע זמנים ידנית צריך לאפס את תזמון הכתוביות')} action={t('איפוס')} lift={null}
        onAction={() => { setTimesRefused(false); setSubTiming((x) => ({ ...x, shift: 0 })) }} onDismiss={() => setTimesRefused(false)} />
    )}
    {tplSheet && <TemplateSheet onApply={applyTpl} onSave={() => { setTplSheet(false); setSaveTpl(true) }} onClose={() => setTplSheet(false)} />}
    {saveTpl && (
      <SaveTemplate
        settings={{
          blurOff: false, look, sensitive: !!an.sensitive, fast: !!an.fast, selfie: !!an.selfie, sensitivity: an.sensitivity ?? 0, createSubs: cues.length > 0, language: savedLanguage(lang.value === 'he'), translate: false, subStyle,
          split: { words: 0, chars: 0 }, noGaps: subTiming.noGaps, burn: exportOpts.burn === false ? 'NONE' : subStyle.show === 'tr' ? 'TRANSLATED' : subStyle.show === 'both' ? 'BOTH' : 'ORIGINAL', saveSrt: exportOpts.srt,
          voice, denoise, enhance, loud: loudOn, cutSilences: cuts.length > 0, minPauseMs: 800, cutFillers: cuts.length > 0 && cues.length > 0,
          background, stabilize: steadyLevel, aspect: exportOpts.aspect, shortSide: exportOpts.shortSide, fps: exportOpts.fps, quality: exportOpts.quality, codec: exportOpts.codec, watermark: mark,
        }}
        initial={[...(blurOn ? ['blur' as const] : []), ...(cues.length || JSON.stringify(subStyle) !== JSON.stringify(DEFAULT_SUB_STYLE) ? ['subs' as const] : []), ...(voice !== 'none' || cleanupOn(clean) ? ['voice' as const] : []), ...(background.fill !== 'none' ? ['background' as const] : []), ...(steadyLevel > 0 ? ['stabilize' as const] : []), 'export']}
        onClose={() => setSaveTpl(false)}
        onSaved={() => { setSaveTpl(false); setNotice(t('התבנית נשמרה')) }}
      />
    )}
    {exportOpen && (
      <ExportSheet
        width={W}
        height={H}
        fps={srcInfo?.fps ?? (analyzed ? an.fps : null)}
        sourceHevc={srcInfo?.codec === 'hevc'}
        srcBitrate={srcInfo?.bitrate ?? null}
        audioBitrate={srcInfo?.audioBitrate}
        duration={cutMap.out(dur)}
        cut={cutMap.out(dur) < dur - 0.01}
        hasCues={cues.length > 0}
        noBlur={blurOn && enabled.length === 0}
        unsearched={unsearched}
        faces={exportFaceCount}
        onOpenFaces={() => {
          video.current?.pause()
          setExportOpen(false)
          setSubTab({ ...subTab, faces: 'list' })
          pickGroup('faces', true)
          jumpTo('list')
        }}
        reducedBy={an.reducedBy}
        lighter={[...(an.reduced ? ['reduced' as const] : []), ...(an.fast ? ['fast' as const] : []), ...(an.selfie ? ['selfie' as const] : [])]}
        hdr={srcInfo?.hdr ?? null}
        hasTranslation={cues.some((c) => c.tr !== undefined)}
        burnLang={subStyle.show ?? 'src'}
        onBurnLang={(v) => setSubStyle((s) => ({ ...s, show: v }))}
        lostBleeps={lostBleeps}
        bleepN={bleeped.size}
        bleepShown={subStyle.maskBleeped === false}
        onOpenBleeps={() => { setExportOpen(false); if (tablet) setSelectedCue(null); setTab('subs'); setPanelOpen(true); setSubTab({ ...subTab, subs: cues.length > 0 ? 'list' : 'make' }); setFoldOpen((n) => n + 1); jumpTo(cues.length > 0 ? 'list' : 'make') }}
        maskWarn={maskWarned.length}
        options={exportOpts}
        onChange={setExportOpts}
        onClose={() => setExportOpen(false)}
        onGo={() => startExport.current()}
      />
    )}
    </>
  )
}

/** Scrolls what scrolls between an element and `top` until the element is in view. Never scrollIntoView: it would move the page's hidden overflow. */
function keepInView(el: HTMLElement, top: HTMLElement) {
  for (let a = el.parentElement; a && a !== top; a = a.parentElement) {
    if (a.scrollHeight <= a.clientHeight + 1 || !/auto|scroll/.test(getComputedStyle(a).overflowY)) continue
    // (A column's title stays at its top, over what scrolls under it.)
    const title = a.querySelector(':scope > .tool-title')
    const box = a.getBoundingClientRect(), r = el.getBoundingClientRect()
    const from = box.top + (title && getComputedStyle(title).position === 'sticky' ? title.getBoundingClientRect().height : 0)
    if (r.bottom > box.bottom) a.scrollTop += Math.min(r.bottom - box.bottom, r.top - from)
    else if (r.top < from) a.scrollTop -= from - r.top
  }
}
