// The analysis pass, off the main thread: decodes every frame (small), finds cuts, detects faces
// on a regular subset of frames, then builds the face tracks and a thumbnail of each face.
import { ALL_FORMATS, BlobSource, CanvasSink, EncodedPacketSink, Input, type InputVideoTrack } from 'mediabunny'
import { CPU_SIDE, FaceDetector, GPU_SIDE, LOW_SIDE, startup, type DetectStats } from '../lib/detector'
import { DetectGate, FrameRate, Pacer, follow, fullRate, leaveGpuForSpeed, needRate, pace, runSide, type Timing } from '../lib/pace'
import { CoverageMeter, type Coverage } from '../lib/coverage'
import { YunetWorker } from '../lib/yunet-worker'
import { YunetStream } from '../lib/yunet-stream'
import { StreamPace, StreamTimer, fusedRate, streamFrame, strideFor, strideRate } from '../lib/hybrid'
import { mergeStreams, streamDets } from '../lib/fusion'
import { SELFIE_NO_GPU, StatsHistory, summary, type AnalysisStats, type StatsSnapshot } from '../lib/analysis-stats'
import { DetectorPool } from '../lib/detector-pool'
import { fallbackPoolSize, poolSize as wantedPool, wasmSimd, type DeviceDiag, type GpuDiag } from '../lib/devicediag'
import { CutDetector } from '../lib/cuts'
import { finalTracks, newCoverCache, partialTracks, trackFps, type Cover } from '../lib/partial'
import { planOf, reidentify } from '../lib/reid-run'
import { lowConfidenceTracks } from '../lib/lowconf'
import { modeOf, quantize, type DetectMode } from '../lib/sensitivity'
import { TILE_DECODE_SIDE, paceLowersDetection, tilePlan } from '../lib/tiles'
import { BLAZEFACE_MODEL, BlazeFaceDetector } from '../lib/blazeface-detector'
import type { Det, Track } from '../lib/types'
import { lean } from '../lib/ort-lean'
import { profileOf, type LowLevel } from '../lib/lowmem'
import { reducedBy, type ReducedBy } from '../lib/reducedby'
import { installLeakCount, leakText } from '../lib/leakcount'

export type AnalyzeRequest = { file: File; /** The page shows the faces found so far (a first search): the worker makes and posts them. */ partial?: boolean; sensitive: boolean; /** Fast detection (the hybrid: YuNet at full size 15 a second + the fused pass 2.5 a second; [sensitive] wins). */ fast?: boolean; /** Selfie detection (BlazeFace on every frame; [sensitive] and [fast] win). */ selfie?: boolean; /** 0..1: more faces blurred, never fewer (lib/sensitivity.ts). */ sensitivity?: number; base: string; backend?: 'webgpu' | 'wasm'; /** How many CPU detectors to run side by side (default: by core count). */ workers?: number; /** The device's main pointer is touch (a phone or tablet, even when its browser asks for the desktop site): the pool is sized as for a phone. */ touch?: boolean; /** For tests on localhost only (the page's ?detect=yunet:0,side:640,rate:5): detection pinned to these settings, no pacing. A tune weaker than the default marks the video reduced, with the thresholds as they are. */ tune?: Tune; /** The low-memory profile's level (lib/lowmem.ts; absent: 0, a normal device): one detector, no spare set of workers, a lighter pass after a kill. */ low?: LowLevel; /** For tests on localhost only (?leakcount=1): counts the bitmaps and video frames this worker leaves open. */ leak?: boolean; /** The faces are grouped into people as the last step of the detection (the model, 38.7 MB, is fetched once). Without it they are not, and no model is fetched: the page leaves it out when the person turned grouping off or the mobile-data rule says wait for Wi-Fi. */ reid?: boolean }
/** Prepare the detector ahead of a run (the models, the runtime, the workers, the sessions): the run that follows with the same settings starts from it. */
export type AnalyzeWarm = { type: 'warm'; base: string; backend?: 'webgpu' | 'wasm'; workers?: number; touch: boolean; yunet: boolean; low?: LowLevel }
export type AnalyzeMessage =
  | { type: 'warmed' }
  /** Where the engine's preparation is: 1 loading its files, 2 starting it (the runtime and its sessions; the long step) (of 2). The strip says it, so a long preparation is not a 0% that does not move. */
  | { type: 'step'; n: 1 | 2 }
  /** Where the run is, for the breadcrumb the page keeps (lib/breadcrumb.ts): numbers and words only. */
  | { type: 'crumb'; c: { phase: string; backend?: string; frame?: number; t?: number; side?: number; rate?: number; workers?: number; chk?: number; ver?: number; til?: number } }
  | { type: 'ready'; backend: string; width: number; height: number; duration: number; fps: number }
  | { type: 'progress'; done: number; total: number; preview?: ImageBitmap; dets?: Det[]; faces: number; backend: string; stats: AnalysisStats }
  | { type: 'done'; /** Why it was reduced (lib/lowmem.ts). */ reducedBy?: ReducedBy; times: Float64Array; width: number; height: number; fps: number; tracks: Track[]; cuts: number[]; lowConfidence: number; /** Detection ran lighter than the app's (see lib/pace.ts). */ reduced: boolean; /** Fast detection ran (its notice, a batch's flag). */ fast: boolean; /** Selfie detection ran (its notice, a batch's flag). */ selfie: boolean; /** Extended detection ran. */ sensitive: boolean; sensitivity: number; thumbs: (ImageBitmap | null)[]; backend: string; ms: number; /** The crops the faces can be grouped from later (lib/reid-run.ts). */ reidPlan?: { id: number; frame: number; box: [number, number, number, number] }[] }
  | { type: 'partial'; times: Float64Array; tracks: Track[]; /** The safety cover of the frames up to [until] (lib/partial.ts). */ cover: Cover | null; /** The frames shown at or before this time (seconds) are as far as the preview may show them; Infinity: these are the result's tracks. */ until: number }
  | { type: 'reid'; done: number; total: number }
  | { type: 'error'; code: string; message: string }
  | { type: 'log'; message: string }

export type Tune = { /** A test's: the container's frame rate is not known (the preview stays covered). */ nofps?: boolean; yunet?: boolean; side?: number; rate?: number; /** Fast detection's YuNet stream pinned to this many a second (no pacing); under the target it is reduced. */ ynrate?: number; /** false: Fast detection without its YuNet stream, as Fast was before the hybrid (the fused pass at 5 a second): the baseline of the hybrid's test. */ stream?: boolean; /** false: the faces are not grouped into people (the test of grouping compares the blurs with and without it). */ reid?: boolean; /** As if the device were too slow: the reduced mode from the start (the notice, the flag, the lower thresholds). */ reduced?: boolean; /** The second decode (the tiles' frames) throws after this many frames: a test's hook. */ nativefail?: number; /** The second decode never answers after this many frames: a test's hook (the 5 s wait). */ nativehang?: number; /** Waits this many ms after every frame (a test that must act while the detection runs, tests/playdet.cjs). */ delay?: number; /** Logs every frame's final boxes (tests/smallfaces.cjs reads them). */ dump?: boolean; /** false: Extended detection without its tiles (the baseline of tests/smallfaces.cjs). */ tiles?: boolean; /** The verify batch always at its biggest size (true) or at the size it needs (false), whatever the session: the test of tests/lowmem.cjs that the padding changes nothing. */ padverify?: boolean }

/** The measures for a log line: "D 15.0/s (window min 14.6, need 12.0, 30 windows, 0 short), G 2 frames 0.083 s, cuts 3 (0 missed), S 960 px, YuNet on". */
const coverageText = (c: Coverage, side: number, yunet: boolean) =>
  `D ${c.rate.toFixed(2)}/s (window min ${c.minWindow?.toFixed(2) ?? '-'}, need ${c.need.toFixed(2)}, ${c.windows} windows, ${c.short} short), G ${c.maxGapFrames} frames ${c.maxGapS.toFixed(3)} s, cuts ${c.cuts} (${c.cutsMissed} missed), S ${side} px, YuNet ${yunet ? 'on' : 'off'}`
const measuredText = (c: Coverage) =>
  `the frames detected fall short: ${c.shortRate?.toFixed(1)}/s from ${c.shortAt?.toFixed(2)} s, ${c.shortNeed?.toFixed(1)}/s needed there`

const post = (m: AnalyzeMessage, transfer: Transferable[] = []) => (self as unknown as Worker).postMessage(m, transfer)
const log = (message: string) => post({ type: 'log', message })
const step = (n: 1 | 2) => post({ type: 'step', n })
const crumb = (c: Extract<AnalyzeMessage, { type: 'crumb' }>['c']) => post({ type: 'crumb', c })

/** The device report's placement probe (FaceDetector.probePlacement), asked for when the stats panel opens. */
let probe: (() => void) | null = null
let probeWanted = false

/** Grouping the faces into people runs inside the detection; this stops it (the person skipping it, or its time budget) and the tracks come back ungrouped. */
const reidStop = new AbortController()
/** The page's answer to "grouping begins": go (the rule lets the model be fetched now), or skip (which aborts [reidStop]). */
let reidGo: (() => void) | null = null
/** The most grouping may take after the faces are found (the model's download and the comparing): blur must never wait longer for an optional step. */
const REID_BUDGET_MS = 120_000

/** The result's own tracks to the page while the faces are grouped (copies: the result keeps its own). */
function postFinalTracks(times: number[], tracks: Track[]) {
  const ft = Float64Array.from(times)
  const copy = tracks.map((x) => ({ ...x, boxes: Float32Array.from(x.boxes) }))
  post({ type: 'partial', times: ft, tracks: copy, cover: null, until: Infinity }, [ft.buffer, ...copy.map((x) => x.boxes.buffer)])
}

/**
 * The frame rate the result tracks with, from the container's own frame times: known before the first frame is decoded, so the preview's tracks (lib/partial.ts) and the result's
 * count the tracker's limits in frames the same way (a variable frame rate's median would move as frames arrive). It runs beside the detection, never in front of it: until it is
 * known the preview is covered whole. Null when the packets can't be listed (or take over 8 s): the result takes the decoded frames' median, and the preview stays covered to the end.
 */
async function containerFps(video: InputVideoTrack, nominal: number, fail = false): Promise<number | null> {
  if (fail) return null
  try {
    const ts: number[] = []
    let stop = false
    const list = (async () => { for await (const p of new EncodedPacketSink(video).packets(undefined, undefined, { metadataOnly: true })) { if (stop) return; ts.push(p.timestamp) } })()
    // (The time limit is a timer of its own: a packet that never comes does not hold the answer back.)
    let timer = 0
    const slow = new Promise<'slow'>((res) => { timer = setTimeout(() => res('slow'), 8000) as unknown as number })
    list.catch(() => {})
    const r = await Promise.race([list.then(() => 'done' as const), slow])
    clearTimeout(timer)
    if (r === 'slow') { stop = true; return null }
    return ts.length > 1 ? trackFps(ts, ts.length, nominal) : null
  } catch { return null }
}

/** The most a post may spend on the preview's cover (ms): in a crowd the rest is made by the next posts, and the frames it has not reached stay covered. */
const COVER_BUDGET_MS = 80

/** What the detection needs before the video matters: the models' bytes, the runtime, the workers and sessions. */
type BootOpts = { base: string; backend?: 'webgpu' | 'wasm'; workers?: number; touch: boolean; yunet: boolean; low?: LowLevel }
type Boot = {
  cores: number
  memory: number | undefined
  poolWanted: number
  cpuOnly: boolean
  poolSize: number
  fallbackPool: number
  yunet: Uint8Array | null
  startPool: (model: Uint8Array) => Promise<DetectorPool | null>
  pool: DetectorPool | null
  poolTried: boolean
  ynWorker: YunetWorker | null
  detector: FaceDetector | null
}
const bootKey = (o: BootOpts) => JSON.stringify([o.base, o.backend ?? null, o.workers ?? null, o.touch, o.yunet, o.low ?? 0])

/**
 * The detector as the first frame needs it: on the GPU one detector in this thread; on the CPU, where a detection is a long single-thread
 * WebAssembly run, a few detectors in workers of their own, each with a frame at a time. Everything that does not wait for something else
 * runs side by side: the models' files and the GPU adapter start together, the runtime (a worker's script and its WebAssembly) loads while
 * the bytes come, YuNet's worker starts while RetinaFace's session is made.
 */
async function boot(o: BootOpts, lap: (what: string) => void): Promise<Boot> {
  const { base, backend, workers, touch } = o
  const cores = (self.navigator?.hardwareConcurrency ?? 2)
  // Detectors side by side on the CPU: one per core but two (see devicediag.ts' poolSize: memory, phones).
  const memory = (self.navigator as any)?.deviceMemory as number | undefined
  const mobile = /Android|iPhone|iPad|Mobile/i.test(self.navigator?.userAgent ?? '') || (self.navigator as any)?.userAgentData?.mobile === true || touch === true
  const prof = profileOf(o.low ?? 0)
  lean.on = !!prof
  // The low-memory profile: one detector (each worker holds a runtime and a heap of 140 to 350 MB), and never a second set started beside the GPU's.
  const poolWanted = prof ? prof.workers : wantedPool(cores, memory, mobile)
  const asked = workers !== undefined ? Math.min(8, Math.max(1, Math.round(workers))) : prof ? prof.workers : undefined
  const poolSize = asked ?? poolWanted
  // When detection leaves the GPU the workers take over only with cores for them (4 or more): on two cores a detector with
  // YuNet in a worker of its own (the two overlap) measured faster than two workers (each runs YuNet after RetinaFace).
  const fallbackPool = asked ?? fallbackPoolSize(cores, poolWanted)
  const bytesOf = (name: string) => fetch(base + 'models/' + name).then(async (r) => (r.ok ? new Uint8Array(await r.arrayBuffer()) : null)).catch(() => null)
  // YuNet's bytes (null: it couldn't be had, and detection says so; or a test's tune turned it off), RetinaFace's float32 file (the CPU's, and the GPU's fallback and check).
  const yunetP = o.yunet ? bytesOf('yunet.onnx') : Promise.resolve(null)
  const rfP = bytesOf('retinaface_fp32.onnx').then((b) => { if (!b) throw new Error('retinaface_fp32.onnx: not found'); return b })
  rfP.catch(() => {})
  // No GPU also where the browser has WebGPU but no adapter for it (common on Android and Linux).
  const gpu = (self.navigator as any)?.gpu
  const cpuOnly = backend === 'wasm' || !gpu || !(await gpu.requestAdapter().catch(() => null))
  lap('adapter')
  const yunet = await yunetP
  lap('yunet bytes')
  // Both files are here (the RetinaFace's may still be on its way: the workers start while it comes): the engine starts.
  rfP.then(() => step(2), () => {})
  const startPool = async (model: Uint8Array) => {
    try {
      return await DetectorPool.create(model, yunet, poolSize)
    } catch (err) {
      log(`detector pool failed, one detector: ${String((err as Error)?.message ?? err)}`)
      return null
    }
  }
  let pool: DetectorPool | null = null
  let poolTried = false
  if (cpuOnly && poolSize > 1) {
    poolTried = true
    try {
      pool = await DetectorPool.create(rfP, yunet, poolSize)
    } catch (err) {
      log(`detector pool failed, one detector: ${String((err as Error)?.message ?? err)}`)
    }
    lap('pool ready')
  }
  let ynWorker: YunetWorker | null = null
  let ynStart: Promise<YunetWorker | null> | null = null
  // (The low-memory profile runs YuNet in this thread: a worker of its own is a second WebAssembly runtime and heap.)
  const ynMake = prof ? null : () => (ynStart ??= (async () => (ynWorker ??= yunet ? await YunetWorker.create(yunet) : null))())
  // Workers to start if detection ends on the CPU (a software adapter, a GPU that failed): then this detector makes no CPU session or YuNet worker.
  const detector = pool ? null : await FaceDetector.create(base + 'models/', cpuOnly ? 'wasm' : backend, await rfP, yunet, ynMake, fallbackPool > 1 && !poolTried, !prof).catch((e) => { ynWorker?.close(); throw e })
  return { cores, memory, poolWanted, cpuOnly, poolSize, fallbackPool, yunet, startPool, pool, poolTried, ynWorker, detector }
}

/** A detector prepared ahead (the editor opened: the person is about to turn blur on): the first run with the same settings takes it. */
let warm: { key: string; ready: Promise<Boot> } | null = null

function bootFor(o: BootOpts, lap: (what: string) => void): Promise<Boot> {
  const w = warm
  warm = null
  if (w && w.key === bootKey(o)) {
    return w.ready.then((b) => { lap('prepared detector taken'); return b }, () => boot(o, lap))
  }
  return boot(o, lap)
}

const t00 = performance.now()
const warmLap = (what: string) => log(`t+${(performance.now() - t00).toFixed(0)} warm: ${what}`)


self.onmessage = async (e: MessageEvent<AnalyzeRequest | AnalyzeWarm | { type: 'probe' } | { type: 'skipreid' } | { type: 'goreid' }>) => {
  if ('type' in e.data) {
    if (e.data.type === 'warm') {
      const { base, backend, workers, touch, yunet, low } = e.data
      const o: BootOpts = { base, backend, workers, touch, yunet, low }
      const ready = boot(o, warmLap)
      ready.then(() => { warmLap('ready'); post({ type: 'warmed' }) }, () => {})
      warm = { key: bootKey(o), ready }
      return
    }
    if (e.data.type === 'skipreid') { reidStop.abort(); return }
    if (e.data.type === 'goreid') { reidGo?.(); return }
    probeWanted = true
    probe?.()
    return
  }
  try {
    await analyze(e.data)
  } catch (err) {
    post({ type: 'error', code: 'failed', message: String((err as Error)?.message ?? err) })
  }
}

async function analyze({ file, partial: wantPartial, sensitive, fast: fastAsked, selfie: selfieAsked, sensitivity: sensAsked, base, backend, workers, touch, tune, reid, low, leak }: AnalyzeRequest) {
  if (leak) installLeakCount()
  const prof = profileOf(low ?? 0)
  // Grouping runs when the page asked for it (on by default unless the person turned it off, and the mobile-data rule lets the 38.7 MB model be fetched) and a test's tune can still turn it off.
  const wantReid = reid === true && tune?.reid !== false
  const t0 = performance.now()
  // Normal, extended, fast or selfie (extended wins); the sensitivity on its 5% steps.
  const mode: DetectMode = modeOf(sensitive, fastAsked, selfieAsked)
  const fast = mode === 'fast'
  const sensitivity = quantize(sensAsked ?? 0)
  log('start')
  step(1)
  /** Start-up timing marks: "t+<ms since start> <step>" (the log shows them; tests/startup.cjs prints them). */
  const lap = (what: string) => { log(`t+${(performance.now() - t0).toFixed(0)} ${what}`); if (!looping) crumb({ phase: what.slice(0, 40) }) }
  let looping = false
  startup.lap = lap
  // Selfie: BlazeFace alone on every frame, its own (much simpler) pass.
  if (mode === 'selfie') return analyzeSelfie(file, sensitivity, base, t0, wantReid, wantPartial === true)
  const input = new Input({ source: new BlobSource(file), formats: ALL_FORMATS })
  const video = await input.getPrimaryVideoTrack()
  lap('track')
  if (!video) return post({ type: 'error', code: 'no-video', message: 'no video track' })
  if (!(await video.canDecode())) return post({ type: 'error', code: 'codec', message: `can't decode ${video.codec}` })
  const width = video.displayWidth, height = video.displayHeight
  const duration = await input.computeDuration()
  log(`video ${width}x${height} ${duration}s ${video.codec}`)
  lap('duration')
  const stats = await video.computePacketStats(120)
  const nominalFps = stats.averagePacketRate > 0 ? stats.averagePacketRate : 30
  let knownFps: number | null = null
  const knownDone = containerFps(video, nominalFps, tune?.nofps === true).then((v) => (knownFps = v))
  const total = Math.max(1, Math.round(duration * nominalFps))

  log(`stats ${nominalFps} fps; isolated ${(self as any).crossOriginIsolated}`)
  lap('packet stats')
  // The detector, as far as it can be had before the video matters (it may have been prepared when the editor opened, see boot).
  FaceDetector.padVerifyTest = tune?.padverify ?? null
  const boo = await bootFor({ base, backend, workers, touch: touch === true, yunet: tune?.yunet !== false, low }, lap)
  step(2) // (a detector prepared ahead was made before this run listened: its steps are over)
  const { cores, memory, poolWanted, cpuOnly, fallbackPool, yunet, startPool } = boo
  const gpu = (self.navigator as any)?.gpu
  // Fast detection's stream: YuNet at the frame's full size (the same weights, input left open: models/yunet_full.onnx).
  const yunetFull = fast && tune?.yunet !== false && tune?.stream !== false ? await fetch(base + 'models/yunet_full.onnx').then(async (r) => (r.ok ? new Uint8Array(await r.arrayBuffer()) : null)).catch(() => null) : null
  lap('yunet full bytes')
  let pool: DetectorPool | null = boo.pool
  // The workers are tried once: a device that can't start them goes on with one detector.
  let poolTried = boo.poolTried
  // Workers started ahead of the move off the GPU (see FaceDetector.preparePool).
  let spare: DetectorPool | null = null
  // One detector here (the GPU's, or one on the CPU): YuNet in a worker of its own, so that it runs
  // while RetinaFace does (else, or if that worker fails, in this thread, after it). The pool's
  // detectors (all the cores busy already) run it in theirs.
  let ynWorker: YunetWorker | null = boo.ynWorker
  const ynMake = prof ? null : async () => (ynWorker ??= yunet ? await YunetWorker.create(yunet) : null)
  let detector: FaceDetector | null = boo.detector
  lap('detector created')
  crumb({ phase: 'detector created', backend: boo.detector?.backend ?? (boo.pool ? 'wasm' : '?') })
  if (prof) log(`low-memory profile: level ${low}, ${pool?.size ?? 1} detector(s), no spare workers ${prof.noSpare}, side cap ${prof.capSide || 'none'}, tiles ${prof.noTiles ? 'off' : 'as asked'}`)
  if (prof?.freeCheck && detector) detector.freeCheck = true
  // The GPU-vs-CPU check compares the GPU with the detectors the CPU would run side by side (speedGate decides).
  if (detector) {
    const gpuDet = detector
    probe = () => gpuDet.probePlacement()
    if (probeWanted) probe()
    detector.cpuLanes = fallbackPool
  }
  // Why detection isn't on the GPU after it left it (the detector is gone once the workers took over).
  let leftGpu: string | null = null
  // That move was for speed (the GPU works, the CPU is faster): the pace judges the CPU's frame size against the GPU's, so a drop is flagged.
  let leftSpeed = false
  // The stats of the detector that ran before the workers took over (so the counters never go back).
  let retired: DetectStats | null = null
  let gpuDiag: GpuDiag | null = null
  let precision = pool?.precision ?? detector?.precision ?? 'fp32'
  // The detections' times, in windows (the first ones, warm-up, left out).
  let pacer = new Pacer((pool?.size ?? 1) + 2)
  /**
   * Detection moves to the CPU (the GPU is slower than the CPU here, is a software adapter, or failed) on a device with cores
   * to spare: the workers start, as if there had been no GPU; one detector on one core would waste the others (a software
   * adapter's device measured "waves 1/16": one detector, 15 idle cores).
   */
  const toPool = async () => {
    if (!detector || detector.backend !== 'wasm' || pool || fallbackPool <= 1) return
    if (!spare && !poolTried) {
      poolTried = true
      spare = await startPool(detector.fp32Bytes)
    }
    const p = spare
    if (!p) return
    spare = null
    leftGpu = detector.fellBack
    leftSpeed = detector.leftForSpeed
    detector.release()
    gpuDiag = detector.gpuDiag
    retired = { ...detector.stats }
    probe = null // the retired detector can go
    pool = p
    ;(ynWorker as YunetWorker | null)?.close()
    ynWorker = null
    detector = null
    precision = p.precision
    pacer = new Pacer(p.size + 2)
    log(`detection moved to the CPU workers x${p.size}: ${leftGpu ?? ''}`)
  }
  await toPool()
  // Still one detector on the CPU (no workers wanted or started): its own session and YuNet worker.
  await detector?.settleCpu(ynMake)
  lap('cpu session / yunet')
  if (tune?.side && detector) detector.side = tune.side
  else if (prof?.capSide && detector) detector.side = Math.min(detector.side, prof.capSide)
  // Fast detection on the CPU: the fine pass at 640 px from the start (the app's LOW_SIDE), on frames decoded at 960 (crops see those).
  else if (fast && detector && detector.backend === 'wasm') detector.side = LOW_SIDE
  if (sensitivity > 0) detector?.setSensitivity(sensitivity)
  // Extended detection's tiles (lib/tiles.ts): wanted unless a test pins the side or turns them off; dropped for the clip if the device can't keep up or they fail.
  let tilingOn = sensitive && !tune?.side && tune?.tiles !== false && !prof?.noTiles
  if (detector) detector.tiling = tilingOn
  const backendNow = () => detector?.backend ?? 'wasm'
  // Why detection isn't on the GPU, for the stats panel.
  const noGpu = () => detector?.fellBack ?? leftGpu ?? (backend === 'wasm' ? 'forced with ?backend=wasm' : !gpu ? 'no WebGPU in this browser' : 'no WebGPU adapter')
  // Fast detection's YuNet stream, in a worker of its own (else here). None: Fast goes back to its old 5 a second and says reduced.
  let stream: YunetStream | null = yunetFull ? await YunetStream.create(yunetFull, !!prof) : null
  log(`detector ${backendNow()} ${precision}${pool ? ' x' + pool.size : ''}${ynWorker ? ', YuNet in a worker' : ''}${stream ? ', YuNet stream' : ''} ${(performance.now() - t0).toFixed(0)} ms`)
  lap('ready')
  post({ type: 'ready', backend: backendNow(), width, height, duration, fps: nominalFps })
  looping = true
  crumb({ phase: 'detect loop', backend: backendNow() })

  // Frames are decoded at the detector's starting size (it may lower it later): the app's 1280 px
  // on the GPU, 960 px on the CPU.
  // Fast detection: the frames' full size is the app's 1280 px (the YuNet stream runs on them as they are; the fused pass shrinks them to its own side).
  const startSide = Math.min(prof?.capSide || Infinity, tune?.side ?? (fast ? GPU_SIDE : detector?.side) ?? (cpuOnly || pool ? CPU_SIDE : GPU_SIDE))
  const side = Math.min(Math.max(width, height), startSide)
  const s = side / Math.max(width, height)
  const iw = Math.max(32, Math.round(width * s / 32) * 32)
  const ih = Math.max(32, Math.round(height * s / 32) * 32)
  // Detection 15 times per second of video (every frame of a clip with fewer), or on the app's
  // frames where those are more (every n-th frame, n = fps / 15 rounded: every frame of a 20 fps
  // clip; see fullRate: never under 15, even if the nominal frame rate reads lower), every frame
  // when sensitive; the tracker fills the frames between. A device that can't keep that up gets lighter
  // detection, stepwise (see lib/pace.ts), never lighter than the web's detection before YuNet.
  // That is never silent: the video is marked `reduced` (the editor says so, a batch flags it) and
  // detection gets lower score thresholds, so that two weak detections that agree can add up to a
  // face. Also when the frames really detected fall short (lib/coverage.ts), whatever the rate.
  // In wide detection the full rate is the frame rate measured as the frames come (the nominal one
  // can be far off, either way): every frame, or the pace's rate under it (see follow()).
  // Fast detection: the fused pass at 2.5 a second beside the YuNet stream (15 a second, on every n-th frame), never fewer (the pace's floor is the full rate
  // then); without the stream, the old 5 a second.
  // The stream's real rate (frames a second at its stride): under the old Fast's 5 a second, the fused pass goes back to 5 (never weaker than the old Fast).
  let streamRate = Infinity
  let streamFps = nominalFps
  const fusedNow = () => fusedRate(!!stream && !stream.dead, streamRate, streamFps)
  let maxRate = sensitive ? nominalFps : fast ? fusedNow() : fullRate(nominalFps)
  let rate = tune?.rate ? Math.min(maxRate, tune.rate) : maxRate
  const frameRate = new FrameRate(nominalFps)
  let all = sensitive && !tune?.rate
  // The fine pass's long side; fast detection on the CPU starts it at 640 px.
  const fastCpuSide = () => fast && backendNow() === 'wasm' && !tune?.side
  let fineSide = fastCpuSide() ? LOW_SIDE : startSide
  // The long side of the frames detection gets: a fine pass set bigger than that changes nothing.
  const frameSide = Math.max(iw, ih)
  let reduced = false
  // `reduced`: lighter than the app's (the notice, the flag). Then the score thresholds drop too, except in a test's pinned tune.
  let lowThr = false
  // Why it was reduced: the low-memory profile after a kill (memory), or the pace and the rest (slow).
  let byMemory = false, bySlow = false
  const reduce = (why: string, memory = false) => {
    if (memory) byMemory = true; else bySlow = true
    if (!reduced) log(`detection reduced: ${why}`)
    reduced = true
    if (!tune || tune.reduced) {
      lowThr = true
      detector?.setReduced(true)
    }
  }
  // No YuNet (the model couldn't be loaded): weaker than the app's detection.
  let yunetOn = !!yunet
  if (detector?.yunetMissing || (pool && !pool.yunet)) {
    yunetOn = false
    reduce('no YuNet')
  }
  // The stream is reported on its own (the fused pass still runs YuNet at 640 px without it).
  let streamOn = !!stream
  if (fast && !stream) {
    reduce('no YuNet stream')
  }
  if (tune?.reduced) reduce('forced for a test')
  // After the browser closed the page under a detection: the lighter pass is said on the video (never silently).
  if (prof?.capSide) reduce(`low-memory profile after the browser closed the page: ${prof.capSide} px`, true)
  if (prof?.noTiles && sensitive) reduce('low-memory profile after the browser closed the page: no tiles', true)
  // The YuNet stream's stride: a whole number of frames (see lib/hybrid.ts), judged against the target's; a test's pin only ever weaker.
  const streamPace = new StreamPace(nominalFps)
  const streamTimer = new StreamTimer()
  if (tune?.ynrate) streamPace.stride = strideFor(nominalFps, tune.ynrate)
  if (stream && streamPace.reduced) reduce('a weaker tune')
  // A pinned tune weaker than the default is a reduced detection like any other (a size that changes nothing for this video isn't).
  const long = Math.max(width, height)
  // (Fast decodes its frames at GPU_SIDE on every backend, so a pin under that is weaker there too.)
  const defaultSide = fast ? GPU_SIDE : cpuOnly || pool ? CPU_SIDE : GPU_SIDE
  if (tune && (Math.min(long, tune.side ?? startSide) < Math.min(long, defaultSide) || (tune.rate ?? maxRate) < Math.min(maxRate, nominalFps))) reduce('a weaker tune')
  const spent: number[] = []

  const sink = new CanvasSink(video, { width: iw, height: ih, fit: 'fill', poolSize: prof ? 2 : 3 })
  // Extended detection also runs a frame bigger than the fine pass in tiles at its own size (lib/tiles.ts). The default detection's frames (above) stay exactly as they
  // always were; the tiles read a second decode of the same video at the frame's own size (at most TILE_DECODE_SIDE), beside it, and nothing else does. A pinned side
  // (a test) has no tiles, and tiles:0 turns them off (it is not marked reduced: it is a test's baseline, the old Extended).
  const nside = Math.min(Math.max(width, height), TILE_DECODE_SIDE)
  const nw = Math.max(32, Math.round(width * nside / Math.max(width, height) / 32) * 32), nh = Math.max(32, Math.round(height * nside / Math.max(width, height) / 32) * 32)
  // The second decode only when the tiles will need it: a frame bigger than the main one, and a plan that cuts tiles from it at the fine pass's side now. A clip that fits the fine pass
  // keeps the tiles on with no second decode: the plan decides each frame from the detector's side then (empty while the GPU runs it whole; if the GPU is left for the CPU's
  // smaller side, the tiles are cut from the main frame).
  const nativeSink = tilingOn && Math.max(nw, nh) > Math.max(iw, ih) && tilePlan(nw, nh, fineSide).length > 0 ? new CanvasSink(video, { width: nw, height: nh, fit: 'fill', poolSize: prof ? 2 : 3 }) : null
  // The second decode, pulled frame by frame beside the first. A failure or a hang of it (no answer in NATIVE_WAIT_MS) ends the tiles for the clip, said once: the default
  // detection goes on as it is. A frame of it is matched to the main frame by its time (behind: skipped, ahead: held for the next main frame).
  const NATIVE_WAIT_MS = 5000, NATIVE_FIRST_WAIT_MS = 15000
  let nativeFrames: AsyncGenerator<{ canvas: unknown; timestamp: number }, void, unknown> | null = null
  let nativePending: Promise<{ r?: IteratorResult<{ canvas: unknown; timestamp: number }, void>; e?: unknown }> | null = null
  let nativeFirst = true
  let nativeHeld: { canvas: unknown; timestamp: number } | null = null
  // Ends the tiles for the rest of the clip (said once). It also works with no second decode (a clip that fits the fine pass): the tiles then ran on the frame itself.
  // It does not lower the default detection: the pace judges that on its own windows, as on develop.
  const dropNative = (why: string) => {
    const f = nativeFrames
    if (!tilingOn && !f) return
    log(`tiles stopped: ${why}`)
    nativeFrames = null
    nativePending = null
    nativeHeld = null
    tilingOn = false
    if (detector) detector.tiling = false
    // Never waited for: a hung decoder may not answer, and it then stays until the worker is terminated (nothing here can end it). The late answer, if any, is dropped.
    if (f) Promise.resolve(f.return(undefined)).catch(() => {})
  }
  // The pull's answer (or its error) as a value: the catch is attached here, so a late rejection is never unhandled.
  type NativePull = { r?: IteratorResult<{ canvas: unknown; timestamp: number }, void>; e?: unknown }
  const pullNative = (): Promise<NativePull> | null => {
    const f = nativeFrames
    if (!f) return null
    return f.next().then((r): NativePull => ({ r }), (e): NativePull => ({ e }))
  }
  /** The main frame's twin at its own size (time [ts]), or undefined: no tiles for that frame. */
  /** The second decode is ended (not waited for longer than a second: a hung decoder may not answer). */
  const closeNative = async () => {
    const f = nativeFrames
    nativeFrames = null
    nativePending = null
    nativeHeld = null
    if (f) await Promise.race([Promise.resolve(f.return(undefined)).catch(() => {}), new Promise((r) => setTimeout(r, 1000))])
  }
  const takeNative = async (ts: number): Promise<OffscreenCanvas | undefined> => {
    for (;;) {
      if (!nativeFrames || !tilingOn) return undefined
      if (!nativeHeld) {
        // The wait is timed from here (not from when the pull began: the detection in between is not the decoder's time); the first frame may take longer (the decoder starts).
        const f = nativeFrames, ms = nativeFirst ? NATIVE_FIRST_WAIT_MS : NATIVE_WAIT_MS
        let timer: ReturnType<typeof setTimeout> | undefined
        const got = await Promise.race([nativePending, new Promise<null>((r) => { timer = setTimeout(() => r(null), ms) })])
        clearTimeout(timer)
        if (nativeFrames !== f) return undefined
        if (!got) { dropNative(`no frame at its own size in ${ms} ms`); return undefined }
        if (got.e !== undefined || !got.r) { dropNative(`the second decode failed: ${String((got.e as Error)?.message ?? got.e).slice(0, 120)}`); return undefined }
        if (got.r.done) { dropNative('the second decode ended early'); return undefined }
        nativeFirst = false
        nativeHeld = got.r.value
        nativePending = pullNative()
      }
      const h = nativeHeld
      if (h.timestamp < ts - 1e-3) { nativeHeld = null; continue }
      if (h.timestamp > ts + 1e-3) return undefined
      nativeHeld = null
      return h.canvas as OffscreenCanvas
    }
  }
  const cuts = new CutDetector()
  const times: number[] = []
  const cutList: number[] = []
  const dets = new Map<number, Det[]>()
  // A sensitivity above 0: the faces only the lower thresholds find, per frame (lib/sensitivity.ts).
  const extraDets = new Map<number, Det[]>()
  let lastPost = 0
  let lastCrumb = 0
  let lastDets: Det[] = []
  // The faces so far for the preview that plays while this runs (lib/partial.ts): the frames whose detection was handed over and has not come back (a pool answers in any order) hold the
  // newest frame it may show back; the tracks are made again now and then, less often the more they cost.
  const open = new Set<number>()
  const coverCache = newCoverCache()
  // The tight tracks are made while they are few and cheap: in a crowd (or a long run) the cover alone is posted, which holds every blur the tracks would (the page draws no tracks there).
  let withTracks = true
  let lastPartial = 0, partialEvery = 1000
  const postPartial = (complete: boolean) => {
    if (!wantPartial || knownFps === null) return
    const t0 = performance.now()
    let fr = times.length - 1
    for (const k of open) { if (dets.has(k)) open.delete(k); else fr = Math.min(fr, k - 1) }
    const p = partialTracks({ times, dets, extra: extraDets, cuts: cutList, frontier: complete ? times.length - 1 : fr, fps: knownFps, aspect: height / width, sensitive, sensitivity, budgetMs: COVER_BUDGET_MS, withTracks }, coverCache)
    if (!p) return
    post({ type: 'partial', times: p.times, tracks: p.tracks, cover: p.cover, until: p.until }, [p.times.buffer, ...p.tracks.map((x) => x.boxes.buffer), ...(p.cover ? [p.cover.start.buffer, p.cover.boxes.buffer] : [])])
    const cost = performance.now() - t0
    lastPartial = performance.now()
    partialEvery = Math.min(6000, Math.max(1000, cost * 25))
    if (p.tracks.length > 12 || cost > 400) withTracks = false
  }
  // Which frames get a detection: the rate a second on a fixed schedule (lib/pace.ts), and every
  // frame develop's gate (at most 15 a second, or the nominal rate when sensitive) would have taken
  // at that rate; a cut's frame always; every frame in wide detection at its full rate. What that
  // really covered is measured as it goes.
  // Fast detection has no old gate to keep (the fused pass is new at this rate): the schedule alone.
  const gate = new DetectGate(fast ? undefined : sensitive ? nominalFps : 15)
  const meter = new CoverageMeter({ needAt: (f) => needRate(f, sensitive, maxRate, fast) })
  let cover: Coverage = meter.result()
  // The smallest fine pass that ran (its long side, px), recorded as each detection starts.
  let minSide = Infinity
  const ranSide = () => (Number.isFinite(minSide) ? minSide : runSide(fineSide, frameSide))
  let found = 0
  let decodeWait = 0, detectMs = 0, cutMs = 0, poolWait = 0
  // Fast detection: a frame both streams ran on gets the two merged (lib/fusion.ts mergeStreams) when the later one answers; any order.
  const both = new Set<number>()
  const pendingFused = new Map<number, Det[]>()
  const pendingStream = new Map<number, Det[]>()
  const fusedDone = (i: number, got: Det[]) => {
    const y = pendingStream.get(i)
    if (!both.has(i)) dets.set(i, got)
    else if (y) { dets.set(i, mergeStreams(got, y)); pendingStream.delete(i); both.delete(i) }
    else pendingFused.set(i, got)
  }
  // The stream's answer for frame [i]: scored for the tracker, alone on a frame only it ran on. Null: YuNet couldn't run (reduced at once; a dead stream sends the fused pass back to its old rate).
  let streamDeadSeen = false
  const streamDone = (i: number, raw: Det[] | null, ms: number, failed: boolean) => {
    if (failed) reduce('YuNet stream failed')
    if (stream?.dead && !streamDeadSeen) {
      streamDeadSeen = true
      streamOn = false
      reduce('YuNet stream lost')
    }
    if (raw) {
      const m = streamTimer.add(ms)
      if (m !== null && !tune?.ynrate) streamPace.step(m, 1)
      streamFps = frameRate.fps
      streamRate = strideRate(streamFps, streamPace.stride)
      if (streamPace.reduced) reduce(`YuNet stream ${ms.toFixed(0)} ms a run: every ${streamPace.stride} frames`)
    }
    // The fused pass's rate follows the stream: 2.5 a second beside a stream of 5 or more, else (or with no stream) the old Fast's 5.
    if (fast && !tune?.rate && fusedNow() !== maxRate) {
      maxRate = fusedNow()
      rate = maxRate
      // Only a slow stream is a reduction (the stream's own pace has set it already); back to 2.5 is its recovery.
      if (maxRate > fusedRate(true)) reduce(`the YuNet stream gives ${streamRate.toFixed(1)} a second: the fused pass at ${maxRate}`)
    }
    const mapped = raw ? streamDets(raw) : []
    if (raw && mapped.length) lastDets = mapped
    const f = pendingFused.get(i)
    if (!both.has(i)) dets.set(i, mapped)
    else if (f) { dets.set(i, mergeStreams(f, mapped)); pendingFused.delete(i); both.delete(i) }
    else pendingStream.set(i, mapped)
  }
  // Where a detection's result goes (in the pool, in any order), and the pace follows from it.
  const recordDets = (i: number, got: Det[], tm: Timing, yunetOk = true, extra: Det[] = []) => {
    const ms = tm.ms
    // YuNet lost on the way (a session that fails to run): from here on it is the reduced mode.
    if (!yunetOk || detector?.yunetMissing) {
      yunetOn = false
      reduce('YuNet failed')
    }
    lastDets = got
    detectMs += ms
    fusedDone(i, got)
    if (extra.length > 0) extraDets.set(i, extra)
    found = Math.max(found, got.filter((d) => d.score >= 0.6).length)
    // After the first (warm-up) detections, every 4 detections: the pace that keeps analysis
    // near the video's own speed (see lib/pace.ts). The GPU's check against the CPU is taken out
    // of a detection's time (it runs until faces are seen: on a video with none, all along).
    spent.push(ms)
    if (detector) fineSide = Math.min(fineSide, detector.side)
    // Fast detection that left the GPU (it falls back at 960): 640 px, as it would have started on the CPU.
    if (fastCpuSide() && fineSide > LOW_SIDE) {
      fineSide = LOW_SIDE
      if (detector) detector.side = LOW_SIDE
    }
    const w = pacer.add(tm)
    if (w && !tune && detector?.backend === 'webgpu' && detector.speed) speedWin = { w, side: fineSide, rate }
    if (!tune && w) {
      const { recentMs: recent, rfMs } = w
      const gpuNow = backendNow() === 'webgpu'
      const startNow = gpuNow || leftSpeed || detector?.leftForSpeed ? GPU_SIDE : fast ? LOW_SIDE : CPU_SIDE
      const p = pace({ ...w, workers: pool?.size ?? 1, maxRate, side: fineSide, startSide: startNow, rate, gpu: gpuNow, frameSide, frameRate: frameRate.fps, nominal: nominalFps, sizeRate: fast ? fusedNow() : undefined })
      // The pace is exactly develop's (the tiles' time is kept out of it). Once it lowers anything, the tiles end for the rest of the clip (the device can't keep up).
      if (tilingOn && paceLowersDetection(p, fineSide, rate)) {
        // A window in which tiles may have run (they and the second decode share the cores, and their time is not all kept out of the pace) decides nothing but their end; the next window, without them,
        // judges the default detection. Only when the size and the rate are at their floor already is there nothing left to lower: the reduced mode applies at once.
        dropNative('the pace lowered detection')
        if (p.reduced && p.side >= fineSide && p.rate >= rate) reduce(`${recent.toFixed(0)} ms a detection (RetinaFace ${rfMs.toFixed(0)}): ${runSide(fineSide, frameSide)} px, ${rate.toFixed(1)}/s`)
        return
      }
      rate = p.rate
      if (p.side !== fineSide) {
        // Fast detection on the CPU stays at its 640 (no step up to 960 that fastCpuSide takes back at once).
        fineSide = Math.min(p.side, startNow, startSide, fastCpuSide() ? LOW_SIDE : Infinity)
        if (detector) detector.side = fineSide
      }
      if (p.reduced) reduce(`${recent.toFixed(0)} ms a detection (RetinaFace ${rfMs.toFixed(0)}): ${runSide(fineSide, frameSide)} px, ${rate.toFixed(1)}/s`)
    }
  }
  // The GPU-vs-CPU check's answer, taken once from the first window of the GPU's own detections after the check (warm, no shader
  // compiling): a GPU that works is left only when the pace itself would have lowered detection on it (its frame size or its rate, for
  // the rate this clip needs) and the CPU is faster at the same size. No window yet: it waits for one (never an extrapolated time).
  let speedWin: { w: NonNullable<ReturnType<Pacer['add']>>; side: number; rate: number } | null = null
  let speedDecided = false
  const speedGate = async () => {
    const d = detector
    // (The low-memory profile never starts a second set of detectors beside the GPU: the pace's own reduced mode says it if the GPU is too slow.)
    if (speedDecided || !d || d.backend !== 'webgpu' || !d.speed || !speedWin || tune || prof?.noSpare) return
    speedDecided = true
    const { w, side, rate: r } = speedWin
    speedWin = null
    const paceIn = { ...w, workers: 1, maxRate, side, startSide: GPU_SIDE, rate: r, gpu: true, frameSide, frameRate: frameRate.fps, nominal: nominalFps, sizeRate: fast ? fusedNow() : undefined }
    let vs = { ...d.speed, lanes: fallbackPool }
    if (!leaveGpuForSpeed(paceIn, vs)) return
    // The workers start before the GPU is left for them; if they can't, the CPU is one detector (YuNet overlapping) or the GPU stays.
    if (vs.lanes > 1 && !spare && !pool) {
      poolTried = true
      spare = await startPool(d.fp32Bytes)
      if (!spare) {
        vs = { ...vs, lanes: 1 }
        if (!leaveGpuForSpeed(paceIn, vs)) return
      }
    }
    d.leaveForSpeed(`the CPU is faster here (${(vs.cpuMs + vs.yunetMs).toFixed(0)} ms${vs.lanes > 1 ? ` x${vs.lanes} detectors` : ''} vs the GPU's ${vs.gpuMs.toFixed(0)} ms, which the pace lowered: ${w.recentMs.toFixed(0)} ms a detection)`)
  }
  // The detectors' counters (the workers', or the one detector's, with those of the one that ran before the workers took over).
  const allStats = (): DetectStats => {
    const now = pool?.stats() ?? detector!.stats
    if (!retired) return now
    const sum = { ...now }
    for (const k of Object.keys(sum) as (keyof DetectStats)[]) sum[k] += retired[k]
    return sum
  }
  // What the device report says (lib/devicediag.ts): the GPU's find, the threads, the isolation, the workers.
  const diag = (): DeviceDiag => ({
    gpu: detector?.gpuDiag ?? gpuDiag, threads: 1, simd: wasmSimd(), isolated: !!(self as any).crossOriginIsolated,
    pool: pool?.size ?? 1, poolWanted, cores, memoryGB: memory ?? null,
  })
  // The counters for the stats panel; the history makes the per-second values of them.
  const history = new StatsHistory()
  const loopStart = performance.now()
  const snapshot = (): StatsSnapshot => {
    const d = allStats()
    const now = performance.now()
    return {
      atMs: now, frames: times.length, frameMs: Math.max(0, now - loopStart - decodeWait - poolWait), waitMs: poolWait, decodeWaitMs: decodeWait, cutMs,
      detections: spent.length, detectMs, partDetections: d.detections, pre: d.pre, inf: d.inf, dec: d.dec, coarse: d.coarse, coarseRuns: d.coarseRuns, check: d.check, verify: d.verify, merge: d.nms, tiles: d.tiles, tileMs: d.tileMs,
      backend: backendNow(), precision: detector?.precision ?? precision, noGpu: backendNow() === 'wasm' ? noGpu() : null,
      side: fineSide, rate, workers: pool?.size ?? 1, cores,
      measured: { rate: cover.rate, minWindow: cover.minWindow, need: cover.need, gapFrames: cover.maxGapFrames, gapS: cover.maxGapS, minSide: ranSide(), yunet: yunetOn },
      mode, sensitivity, diag: diag(),
    }
  }
  const statsNow = () => history.add(snapshot())
  // The next frame decodes while this one is in detection.
  // The stream's worker is closed whatever happens in the loop (a throw mid-way).
  try {
    const frames = sink.canvases()
    if (nativeSink) {
      const gen = nativeSink.canvases() as unknown as AsyncGenerator<{ canvas: unknown; timestamp: number }, void, unknown>
      // A test's hook (?detect=nativefail:N): the second decode throws after N frames.
      let pulled = 0
      // And ?detect=nativehang:N: it never answers after N frames.
      nativeFrames = tune?.nativefail === undefined && tune?.nativehang === undefined ? gen : (async function* () {
        for await (const f of gen) {
          if (tune?.nativefail !== undefined && pulled >= tune.nativefail) throw new Error('nativefail (a test)')
          if (tune?.nativehang !== undefined && pulled >= tune.nativehang) await new Promise(() => {})
          pulled++
          yield f
        }
      })()
      nativePending = pullNative()
    }
    let next = frames.next()
    while (true) {
      const tw = performance.now()
      const r = await next
      decodeWait += performance.now() - tw
      if (r.done) break
      next = frames.next()
      const wc = r.value
      const canvas = wc.canvas as OffscreenCanvas
      const i = times.length
      times.push(wc.timestamp)
      const tc = performance.now()
      const cut = cuts.isCut(canvas)
      cutMs += performance.now() - tc
      if (cut) cutList.push(i)
      frameRate.add(wc.timestamp)
      streamPace.setFps(frameRate.fps)
      if (sensitive) ({ maxRate, rate, all } = follow(frameRate.fps, maxRate, rate, !!tune?.rate))
      const take = gate.take(wc.timestamp, rate, cut, all)
      meter.frame(wc.timestamp, cut, take, rate)
      cover = meter.result()
      if (cover.short && !reduced) reduce(measuredText(cover))
      // Fast detection: the YuNet stream on every n-th frame (n whole frames) and on every frame the fused pass runs on; it starts before the fused pass, so the two overlap.
      if (stream && !stream.dead && streamFrame(i, streamPace.stride, take)) {
        open.add(i)
        if (take) both.add(i)
        await stream.submit(canvas, (raw, ms, failed) => streamDone(i, raw, ms, failed))
      }
      if (take) {
        open.add(i)
        minSide = Math.min(minSide, runSide(pool ? fineSide : detector!.side, frameSide))
        if (tilingOn && (pool?.tilesFailed || detector?.tileFailed)) dropNative('a tile failed'); // the default detection is untouched
        // The frame at its own size, for the tiles (only for a frame that is detected).
        const native = await takeNative(wc.timestamp)
        if (pool) {
          // Wait for a free detector (the decoder keeps going meanwhile), then pass the frame on.
          const tp = performance.now()
          await pool.free()
          poolWait += performance.now() - tp
          await pool.detect(canvas, i, (id, got, tm, ok, extra) => recordDets(id, got, tm, ok, extra), fineSide, lowThr, sensitivity, tilingOn, native)
        } else {
          const td = performance.now()
          const checkBefore = detector!.stats.check
          const got = await detector!.detect(canvas, native)
          recordDets(i, got, { ms: performance.now() - td, ...detector!.last, checkMs: detector!.stats.check - checkBefore }, true, detector!.lastExtras)
          // The GPU was left (slower than the CPU, or failed) on a device with cores to spare: the workers take over from the next frame.
          await speedGate()
          await toPool()
        }
      }
      if (tune?.delay) await new Promise((r) => setTimeout(r, tune.delay))
      const now = performance.now()
      if (now - lastCrumb > 500) {
        lastCrumb = now
        const st = allStats()
        crumb({ phase: 'detect loop', backend: backendNow(), frame: i, t: wc.timestamp, side: fineSide, rate, workers: (pool?.size ?? 1) + (ynWorker ? 1 : 0) + (stream && !stream.dead ? 1 : 0), chk: st.check, ver: st.verify, til: st.tileMs })
      }
      if (now - lastPost > 250) {
        if (lastPost === 0) lap('first frame detected')
        lastPost = now
        const ps = Math.min(1, 480 / Math.max(iw, ih))
        const preview = await createImageBitmap(canvas, { resizeWidth: Math.round(iw * ps), resizeHeight: Math.round(ih * ps) })
        post({ type: 'progress', done: i + 1, total: Math.max(total, i + 1), preview, dets: lastDets, faces: found, backend: backendNow(), stats: statsNow() }, [preview])
        if (now - lastPartial > partialEvery) postPartial(false)
      }
    }
  } catch (err) {
    stream?.close()
    await closeNative()
    throw err
  }
  crumb({ phase: 'drain', backend: backendNow() })
  try {
    await closeNative()
    if (pool) await pool.drain()
    await stream?.drain()
  } finally {
    stream?.close()
    pool?.close()
    ;(spare as DetectorPool | null)?.close()
    ;(ynWorker as YunetWorker | null)?.close()
  }
  // A frame whose other half never came (the stream lost): its own half counts.
  for (const [i, f] of pendingFused) dets.set(i, f)
  for (const [i, y] of pendingStream) dets.set(i, y)
  cover = meter.result(true)
  if (cover.short && !reduced) reduce(measuredText(cover))
  if (leak) log(leakText())
  log(`frames ${times.length}, detections ${spent.length}, detect avg ${(detectMs / Math.max(1, spent.length)).toFixed(0)} ms, decode wait ${decodeWait.toFixed(0)} ms, side ${fineSide}, rate ${rate.toFixed(1)}, reduced ${reduced}`)
  log(`stats ${summary(statsNow())}`)
  if (detector && prof) log(`input shapes ${detector.shapesRun.size}: ${[...detector.shapesRun].map(([k, v]) => `${k} x${v}`).join(', ')}`)
  let faces50 = 0
  for (const ds of dets.values()) faces50 += ds.filter((d) => d.score >= 0.5).length
  const n = times.length
  const fps = (await knownDone) ?? trackFps(times, n, nominalFps)
  // The result's tracks: the one pipeline of lib/partial.ts, that the preview runs over the detections so far.
  let tracks = finalTracks({ n, dets, extra: extraDets, cuts: cutList, fps, aspect: height / width, sensitive, sensitivity })
  // Fast detection's YuNet stream (a counter above 0 means YuNet really ran at the frame's full size): its runs, the faces in them, its stride, its size.
  if (fast) log(`stream runs ${stream?.runs ?? 0}, faces ${stream?.faces ?? 0}, stride ${streamPace.stride} of ${nominalFps.toFixed(1)} fps, size ${iw}x${ih}, ${streamOn ? 'on' : 'off'}`)
  // The result, and what detection really covered: D (detections a second within shots, and the
  // fewest in a 2 s window against the need), G (the longest gap within a shot), S (the smallest
  // fine pass that ran, YuNet).
  log(`result detections ${dets.size}, faces ${faces50}, tracks ${tracks.length}, reduced ${reduced}, yunet ${allStats().yunetFaces}; ${coverageText(cover, ranSide(), yunetOn)}; mode ${mode}, sensitivity ${sensitivity}, extra ${[...extraDets.values()].reduce((a, e) => a + e.length, 0)}`)

  // A test's tune: every frame's final boxes (cx, cy, w, h as fractions of the frame), and the size detection really ran at.
  if (tune?.dump) log(`dump ${JSON.stringify({ width, height, iw, ih, side: ranSide(), frames: Array.from({ length: n }, (_, f) => tracks.filter((t) => f >= t.first && f < t.first + t.boxes.length / 4).map((t) => Array.from(t.boxes.subarray((f - t.first) * 4, (f - t.first) * 4 + 4)).map((v) => Math.round(v * 1e5) / 1e5))) })}`)
  const reidPlan = planOf(tracks, dets, width, height)
  // The result's own tracks, for the preview while the faces are grouped (the grouping only says who is who; it never changes a box).
  if (wantReid && wantPartial && knownFps !== null) postFinalTracks(times, tracks)
  // What the result says of the detector, taken before it is let go.
  const finalBackend = backendNow()
  // The low-memory profile: the detector's sessions are given back before the grouping loads SFace and YuNet (WebAssembly's memory never shrinks: the next step reuses what the detector held, instead of adding to it).
  crumb({ phase: 'release detector', backend: finalBackend })
  if (prof) await detector?.releaseAll()
  crumb({ phase: 'grouping', backend: finalBackend })
  if (wantReid) tracks = await groupPeople(video, tracks, dets, times, width, height, base)
  crumb({ phase: 'thumbs', backend: finalBackend })
  const thumbs = await makeThumbs(video, tracks, times, width, height)
  crumb({ phase: 'done', backend: finalBackend })
  const msg: AnalyzeMessage = { type: 'done', times: Float64Array.from(times), width, height, fps, tracks, cuts: cutList, lowConfidence: lowConfidenceTracks(tracks, dets), reduced, reducedBy: reducedBy(byMemory, bySlow), fast, selfie: false, reidPlan, sensitive: mode === 'extended', sensitivity, thumbs, backend: finalBackend, ms: performance.now() - t0 }
  post(msg, [msg.times.buffer, ...tracks.map((t) => t.boxes.buffer), ...thumbs.filter((b): b is ImageBitmap => !!b)])
}

/**
 * The tracks with the people found among them (lib/reid-run.ts). Never fatal: with no face model, or if anything fails, the tracks come
 * back as they were (each its own person), as before this step existed.
 */
async function groupPeople(video: InputVideoTrack, tracks: Track[], dets: Map<number, Det[]>, times: number[], width: number, height: number, base: string): Promise<Track[]> {
  const budget = setTimeout(() => reidStop.abort(), REID_BUDGET_MS)
  try {
    // The first message says the grouping has begun (the model may still be coming): the strip shows it, and Cancel then skips only this step.
    // The mobile-data rule is asked again now, not when the detection began: the page answers go or skip for this very moment (the model
    // is fetched minutes after the start, and the person may have left Wi-Fi since). No answer in time is a skip (the budget).
    if (tracks.length > 1) {
      // (Already stopped, e.g. the rule said wait during the detection: no waiting, no fetching.)
      if (!reidStop.signal.aborted) {
        const go = new Promise<void>((res) => { reidGo = res; reidStop.signal.addEventListener('abort', () => res()) })
        post({ type: 'reid', done: 0, total: 0 })
        await go
      }
      reidGo = null
    }
    const r = await reidentify(video, tracks, dets, times, width, height, base, (done, total) => post({ type: 'reid', done, total }), reidStop.signal)
    log(r.line)
    return r.tracks
  } catch (err) {
    log(`reid failed: ${String((err as Error)?.message ?? err)}`)
    return tracks
  } finally {
    clearTimeout(budget)
  }
}

/**
 * A square thumbnail of each face, from its clearest frame. The frames are decoded in one pass in
 * time order (each packet at most once): fetching them one by one, each from its keyframe, kept a
 * crowd's video at the end of the progress bar for seconds.
 */
async function makeThumbs(video: InputVideoTrack, tracks: Track[], times: number[], width: number, height: number): Promise<(ImageBitmap | null)[]> {
  const thumbs: (ImageBitmap | null)[] = tracks.map(() => null)
  const wanted = tracks.slice(0, 40).map((t, i) => ({ i, f: t.best })).sort((a, b) => a.f - b.f)
  const frameTimes = [...new Set(wanted.map((w) => w.f))]
  const big = new CanvasSink(video, { poolSize: 1, width: Math.round(width * Math.min(1, 1280 / Math.max(width, height))) })
  let fi = 0
  for await (const wc of big.canvasesAtTimestamps(frameTimes.map((f) => times[f]))) {
    const f = frameTimes[fi++]
    if (!wc) continue
    const c = wc.canvas as OffscreenCanvas
    for (const w of wanted) {
      if (w.f !== f) continue
      const t = tracks[w.i], k = t.best - t.first
      const cx = t.boxes[k * 4] * c.width, cy = t.boxes[k * 4 + 1] * c.height
      const r = Math.max(t.boxes[k * 4 + 2] * c.width, t.boxes[k * 4 + 3] * c.height) * 0.8
      const out = new OffscreenCanvas(160, 160)
      const ctx = out.getContext('2d')!
      ctx.fillStyle = '#000'
      ctx.fillRect(0, 0, 160, 160)
      ctx.drawImage(c, cx - r, cy - r, 2 * r, 2 * r, 0, 0, 160, 160)
      thumbs[w.i] = out.transferToImageBitmap()
    }
  }
  return thumbs
}

/** The long side of the frames selfie detection decodes: the model sees 192 px, so more than this is wasted decoding. */
const SELFIE_FRAME_SIDE = 640

/**
 * Selfie mode's pass: every frame decoded (small), cuts found, BlazeFace on every frame (one
 * detector here, WebAssembly: no pace to keep, no second detector, nothing to adapt), then the
 * same tracks and thumbnails. The app's selfie pass is the same (FaceAnalyzer, BlazeFaceDetector).
 */
async function analyzeSelfie(file: File, sensitivity: number, base: string, t0: number, wantReid: boolean, wantPartial: boolean) {
  const input = new Input({ source: new BlobSource(file), formats: ALL_FORMATS })
  const video = await input.getPrimaryVideoTrack()
  if (!video) return post({ type: 'error', code: 'no-video', message: 'no video track' })
  if (!(await video.canDecode())) return post({ type: 'error', code: 'codec', message: `can't decode ${video.codec}` })
  const width = video.displayWidth, height = video.displayHeight
  const duration = await input.computeDuration()
  log(`video ${width}x${height} ${duration}s ${video.codec}`)
  const stats = await video.computePacketStats(120)
  const nominalFps = stats.averagePacketRate > 0 ? stats.averagePacketRate : 30
  let knownFps: number | null = null
  const knownDone = containerFps(video, nominalFps).then((v) => (knownFps = v))
  const total = Math.max(1, Math.round(duration * nominalFps))
  const r = await fetch(base + 'models/' + BLAZEFACE_MODEL)
  if (!r.ok) return post({ type: 'error', code: 'model', message: `${BLAZEFACE_MODEL}: ${r.status}` })
  const detector = await BlazeFaceDetector.create(new Uint8Array(await r.arrayBuffer()), sensitivity)
  log(`detector blazeface wasm ${(performance.now() - t0).toFixed(0)} ms`)
  post({ type: 'ready', backend: 'wasm', width, height, duration, fps: nominalFps })

  const side = Math.min(Math.max(width, height), SELFIE_FRAME_SIDE)
  const s = side / Math.max(width, height)
  const iw = Math.max(32, Math.round(width * s / 32) * 32)
  const ih = Math.max(32, Math.round(height * s / 32) * 32)
  const sink = new CanvasSink(video, { width: iw, height: ih, fit: 'fill', poolSize: 3 })
  const cuts = new CutDetector()
  const times: number[] = []
  const cutList: number[] = []
  const dets = new Map<number, Det[]>()
  // A sensitivity above 0: the faces only the lower threshold finds, per frame (lib/sensitivity.ts).
  const extraDets = new Map<number, Det[]>()
  let lastPost = 0
  let lastDets: Det[] = []
  const coverCache = newCoverCache()
  // The tight tracks are made while they are few and cheap: in a crowd (or a long run) the cover alone is posted, which holds every blur the tracks would (the page draws no tracks there).
  let withTracks = true
  let lastPartial = 0, partialEvery = 1000
  let found = 0, withFace = 0
  let decodeWait = 0, detectMs = 0, cutMs = 0
  const history = new StatsHistory()
  const loopStart = performance.now()
  const snapshot = (): StatsSnapshot => {
    const now = performance.now()
    const n = detector.stats.detections
    return {
      atMs: now, frames: times.length, frameMs: Math.max(0, now - loopStart - decodeWait), waitMs: 0, decodeWaitMs: decodeWait, cutMs,
      detections: n, detectMs, partDetections: n, pre: detector.stats.pre, inf: detector.stats.inf, dec: detector.stats.dec, coarse: 0, coarseRuns: 0, check: 0, verify: 0, merge: 0, tiles: 0, tileMs: 0,
      backend: 'wasm', precision: 'fp32', noGpu: SELFIE_NO_GPU,
      side: 192, rate: times.length / Math.max(1e-3, (times[times.length - 1] ?? 0) + 1e-3), workers: 1, cores: self.navigator?.hardwareConcurrency ?? 2,
      measured: { rate: times.length / Math.max(1e-3, (times[times.length - 1] ?? 0) + 1e-3), minWindow: null, need: 0, gapFrames: 0, gapS: 0, minSide: 192, yunet: false },
      mode: 'selfie', sensitivity,
    }
  }
  const frames = sink.canvases()
  let next = frames.next()
  while (true) {
    const tw = performance.now()
    const rr = await next
    decodeWait += performance.now() - tw
    if (rr.done) break
    next = frames.next()
    const wc = rr.value
    const canvas = wc.canvas as OffscreenCanvas
    const i = times.length
    times.push(wc.timestamp)
    const tc = performance.now()
    if (cuts.isCut(canvas)) cutList.push(i)
    cutMs += performance.now() - tc
    const td = performance.now()
    const got = await detector.detect(canvas)
    detectMs += performance.now() - td
    lastDets = got
    dets.set(i, got)
    if (detector.lastExtras.length > 0) extraDets.set(i, detector.lastExtras)
    if (got.length > 0) withFace++
    found = Math.max(found, got.length)
    const now = performance.now()
    if (now - lastPost > 250) {
      lastPost = now
      const ps = Math.min(1, 480 / Math.max(iw, ih))
      const preview = await createImageBitmap(canvas, { resizeWidth: Math.round(iw * ps), resizeHeight: Math.round(ih * ps) })
      post({ type: 'progress', done: i + 1, total: Math.max(total, i + 1), preview, dets: lastDets, faces: found, backend: 'wasm', stats: history.add(snapshot()) }, [preview])
      if (wantPartial && knownFps !== null && now - lastPartial > partialEvery) {
        // (This detector answers frame by frame: every frame up to this one is in.)
        const p = partialTracks({ times, dets, extra: extraDets, cuts: cutList, frontier: i, fps: knownFps, aspect: height / width, sensitive: false, sensitivity, selfie: true, budgetMs: COVER_BUDGET_MS, withTracks }, coverCache)
        if (p) post({ type: 'partial', times: p.times, tracks: p.tracks, cover: p.cover, until: p.until }, [p.times.buffer, ...p.tracks.map((x) => x.boxes.buffer), ...(p.cover ? [p.cover.start.buffer, p.cover.boxes.buffer] : [])])
        lastPartial = performance.now()
        partialEvery = Math.min(6000, Math.max(1000, (lastPartial - now) * 25))
        if (p && (p.tracks.length > 12 || lastPartial - now > 400)) withTracks = false
      }
    }
  }
  detector.release()
  const n = times.length
  const fps = (await knownDone) ?? trackFps(times, n, nominalFps)
  let tracks = finalTracks({ n, dets, extra: extraDets, cuts: cutList, fps, aspect: height / width, sensitive: false, sensitivity, selfie: true })
  const rate = n / Math.max(1e-3, (times[n - 1] ?? 0) - (times[0] ?? 0) + 1 / fps)
  log(`selfie frames ${n}, with a face ${withFace}, most faces on a frame ${found}, detect avg ${(detectMs / Math.max(1, n)).toFixed(1)} ms, decode wait ${decodeWait.toFixed(0)} ms`)
  log(`stats ${summary(history.add(snapshot()))}`)
  log(`result detections ${dets.size}, faces ${[...dets.values()].reduce((a, d) => a + d.length, 0)}, tracks ${tracks.length}, reduced false, yunet 0; D ${rate.toFixed(2)}/s, S 192 px; mode selfie, sensitivity ${sensitivity}, extra ${[...extraDets.values()].reduce((a, e) => a + e.length, 0)}`)
  const reidPlan = planOf(tracks, dets, width, height)
  if (wantReid && wantPartial && knownFps !== null) postFinalTracks(times, tracks)
  if (wantReid) tracks = await groupPeople(video, tracks, dets, times, width, height, base)
  const thumbs = await makeThumbs(video, tracks, times, width, height)
  const msg: AnalyzeMessage = { type: 'done', times: Float64Array.from(times), width, height, fps, tracks, cuts: cutList, lowConfidence: lowConfidenceTracks(tracks, dets), reduced: false, fast: false, selfie: true, reidPlan, sensitive: false, sensitivity, thumbs, backend: 'wasm', ms: performance.now() - t0 }
  post(msg, [msg.times.buffer, ...tracks.map((t) => t.boxes.buffer), ...thumbs.filter((b): b is ImageBitmap => !!b)])
}
