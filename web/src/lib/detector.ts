// The anchors and the box decoding (steps, sizes, variances 0.1 and 0.2) are adapted from the reference
// implementation's PriorBox and decode: biubug6/Pytorch_Retinaface (https://github.com/biubug6/Pytorch_Retinaface,
// MIT License, "Copyright (c) 2019"), which yakhyo/retinaface-pytorch follows (MIT, Copyright (c) 2024
// Yakhyokhuja Valikhujaev). Licence text: shared/assets/licences/MIT.txt, see THIRD-PARTY-NOTICES.md.
//
// RetinaFace (MobileNetV2 backbone, yakhyo/retinaface-pytorch, MIT; trained on WIDER FACE) fused
// with YuNet (OpenCV Zoo, 2023mar), the same models, decoding and fusion as the Android app, run
// with ONNX Runtime Web (RetinaFace on WebGPU when the browser has it, else WebAssembly; YuNet,
// a 230 KB model, on WebAssembly, in a worker of its own when it has one).
import * as ort from 'onnxruntime-web/webgpu'
import type { Det } from './types'
import { CLEAR, RF_THRESHOLD, RF_THRESHOLD_REDUCED, YUNET_THRESHOLD, YUNET_THRESHOLD_REDUCED, fuse, iou, nmsIou } from './fusion'
import { DET_THRESHOLD } from './tracker'
import { MAX_EXTRA_CHECKS, POOL_RF, POOL_YUNET, POOL_YUNET_ONLY, SAME_FACE_IOU, extras, quantize, thresholds } from './sensitivity'
import { MAX_TILE_CHECKS, isFlat, tileDets, tileExtras, tilePlan } from './tiles'
import { Yunet } from './yunet'
// The values: shared/detect/detect.json, shared with the app (generated).
import { COARSE_MIN_BOX, COARSE_SIDE, CPU_SIDE, FUSE_YUNET_ONLY, GPU_SIDE, LOW_SIDE, VERIFY_SIDE } from '../gen/detect'
import type { YunetWorker } from './yunet-worker'
import { adapterText, isSoftwareAdapter, type GpuDiag } from './devicediag'

export { RF_THRESHOLD, iou, nmsIou }
export type { GpuDiag }

const STEPS = [8, 16, 32]
const MIN_SIZES = [[16, 32], [64, 128], [256, 512]]
const MEAN_B = 104, MEAN_G = 117, MEAN_R = 123
/** The long side the fine pass runs at: on the GPU, on the CPU, and on a device too slow for those (as the app's 1280 / 960 / 640). */
export { GPU_SIDE, CPU_SIDE, LOW_SIDE }

export type Backend = 'webgpu' | 'wasm'

/** Where a detection's time goes, summed over the run (ms); the stats line shows the averages. */
export interface DetectStats {
  detections: number
  /** Fine pass: pixels to tensor, inference, decoding the outputs. */
  pre: number
  inf: number
  dec: number
  /** The whole coarse pass (resize, prep, inference, decode), and how many detections ran it. */
  coarse: number
  coarseRuns: number
  /** The GPU-vs-CPU check, the crop re-check of uncertain faces, the merge of both passes. */
  check: number
  verify: number
  nms: number
  /** Faces YuNet found (before the fusion), summed: 0 means it never ran. */
  yunetFaces: number
  /** Extended detection's tiled fine pass (lib/tiles.ts): the tiles run, and the time of all of it (the tiles, their faces' merge and crop re-check). 0: it never ran. */
  tiles: number
  tileMs: number
}

type Session = ort.InferenceSession

/**
 * One detection's own state, so that two detections can overlap on the GPU (the second's CPU work, the frame's copies and the decoding, runs while the first's
 * inference does): everything a detection writes while it runs lives here, nothing is shared between two in flight but the counters and the model sessions.
 */
interface Job {
  /** Which of the scratch canvases (the resized and the shrunk frame) this detection uses: two detections in flight never share one. */
  slot: number
  /** The time spent on a sensitivity's extra work (the pool's decoding, fusion and crops), kept out of the pace's timings. */
  extraMs: number
  /** This detection ran a shape for the first time on the GPU (its shaders compiled). */
  cold: boolean
  /** The time this detection waited for the model session (another detection's run was on it): not its own time. */
  lockWait: number
  /** The detection's own busy time (ms): its synchronous stretches plus its own model runs; waits are not in it. */
  busy: number
  /** Start of the current synchronous stretch (performance.now()). */
  mark: number
}

/** What a detection gives back ([FaceDetector.detectJob]): the faces, the extra ones (a sensitivity above 0) and the times the pace reads. */
export interface DetectResult {
  dets: Det[]
  extras: Det[]
  last: { fineMs: number; rfMs: number; extraMs: number; cold: boolean }
  /** The detection's own busy time (ms), what the pace reads: its synchronous stretches plus its own model runs. Waits (the other detection's model run, YuNet's worker, the single thread while the other detection ran) are left out, so overlap never makes a detection look slower than it is. */
  busyMs: number
  /** The detector's [FaceDetector.epoch] when this detection started. */
  epoch: number
}

/** Scratch canvases per slot: two detections in flight at most. */
export const MAX_OVERLAP = 2


export class FaceDetector {
  private priorCache = new Map<string, Float32Array>()
  private coarse: (OffscreenCanvas | null)[] = Array.from({ length: MAX_OVERLAP }, () => null)
  private fine: (OffscreenCanvas | null)[] = Array.from({ length: MAX_OVERLAP }, () => null)
  /** Slots of the scratch canvases in use by a detection in flight. */
  private busy: boolean[] = Array.from({ length: MAX_OVERLAP }, () => false)
  /** The model sessions run one at a time (a WebGPU session can't take two runs at once); the next run waits here. */
  private lock: Promise<void> = Promise.resolve()
  /** A test's hook (?detect=pipe:2): detections overlap on the CPU session too (the results must not change). */
  forceOverlap = false
  /** A test's hook (?pipe=N): short pauses inside every model run's timed window, as a GPU's wait gives the event loop turns (the WebAssembly session never yields). */
  simYield = false
  /** A test's hook (?ynfail=N): YuNet is lost during the N-th detection, as when its runtime fails. */
  ynFailAt = 0
  /**
   * Counts the changes that make a detection run differently (the reduced thresholds on or off, YuNet lost). A detection that started under an earlier count than the one it ends under
   * ran as a detection one earlier in the order would not have let it: the analysis runs it again (see [DetectResult.epoch]).
   */
  epoch = 0
  /**
   * Synchronous work done by anything but a model run while detections are in flight (each detection's own stretches between its awaits, the analysis loop's cut checks, gate, stats and
   * previews): a model run's time is its wall time less what this counter grew by during it, because that work held the thread while the run's GPU part had finished (never the run's own time).
   */
  foreignMs = 0
  /** The total [foreignMs] left out of model runs' times (for the log and a test). */
  foreignLeftOut = 0
  private crop = new OffscreenCanvas(VERIFY_SIDE, VERIFY_SIDE)
  private cpu: Session | null = null
  private yunetModel: Uint8Array | null
  private yn: Yunet | null = null
  /** YuNet in a worker of its own (runs while RetinaFace does); dropped if it fails, for [yn] (made then). */
  private ynWorker: YunetWorker | null = null
  private thr = RF_THRESHOLD
  private ynThr = YUNET_THRESHOLD
  /** 0..1 (lib/sensitivity.ts): above 0, the faces only lower thresholds find go to [lastExtras]. */
  private sens = 0
  /** The latest detection's extra faces (a sensitivity above 0), re-checked on a crop; else empty. */
  lastExtras: Det[] = []
  // The GPU's results are compared with the CPU's on the first frames with faces.
  private checking: boolean
  private agreed = 0
  /** Runs of the check that counted for the timing (warm ones only). */
  private timed = 0
  private gpuMs = 0
  private cpuMs = 0
  private yunetMs = 0
  private yunetN = 0
  /** The GPU-vs-CPU check's means (ms per frame, at the same size), once it ended with the two agreeing (null before): the analysis decides on them (pace.ts' leaveGpuForSpeed). */
  speed: { gpuMs: number; cpuMs: number; yunetMs: number } | null = null
  private probeLater = false
  /** Long side the fine pass runs at (lowered when the device is slow). */
  side: number
  /** The tiles failed (a model or the GPU, YuNet's worker): Extended goes on without them for good, and the default detector's own state (YuNet, the GPU, the size) is untouched. */
  tileFailed = false
  /** Extended detection: a frame bigger than the fine pass is also run in tiles at its own size (lib/tiles.ts); their faces are only ever extra detections. Off by default. */
  tiling = false
  private tileCanvas: OffscreenCanvas | null = null
  /** Why detection left the GPU, if it did. */
  fellBack: string | null = null
  /** Detection left a GPU that works because the CPU is faster (not a failure, a mismatch or a software adapter): the pace still judges it against the GPU's size, so the drop is flagged. */
  leftForSpeed = false
  /** YuNet couldn't be loaded: RetinaFace alone (weaker than the app's detection). */
  yunetMissing = false
  /** What the GPU path found (null: no WebGPU in this browser, or none tried). */
  gpuDiag: GpuDiag | null = null
  /**
   * CPU detectors that would run side by side if detection moves to the CPU (the analysis' worker pool): the GPU-vs-CPU check
   * compares the GPU with that many CPUs, not one (a 16-core CPU beats a weak GPU that a single core doesn't).
   */
  cpuLanes = 1
  /** Shapes each session has run (a WebGPU session compiles its shaders for each new one: that run isn't the device's pace). */
  private shapes = new Set<string>()
  /** The latest detection's RetinaFace passes (ms): the fine one, and fine + coarse (the pacing's inputs, see lib/pace.ts). */
  readonly last: { fineMs: number; rfMs: number; extraMs: number; cold: boolean } = { fineMs: 0, rfMs: 0, extraMs: 0, cold: false }
  readonly stats: DetectStats = { detections: 0, pre: 0, inf: 0, dec: 0, coarse: 0, coarseRuns: 0, check: 0, verify: 0, nms: 0, yunetFaces: 0, tiles: 0, tileMs: 0 }

  /** The float32 model's bytes (the analysis' CPU workers start from them when detection moves off the GPU). */
  get fp32Bytes(): Uint8Array {
    return this.model32
  }

  private constructor(private gpu: Session | null, private model32: Uint8Array, public precision: 'fp16' | 'fp32', yunet: Uint8Array | null) {
    this.checking = gpu !== null
    this.side = gpu ? GPU_SIDE : CPU_SIDE
    this.yunetModel = yunet
    this.yunetMissing = yunet === null
  }

  /**
   * The reduced mode (the device is too slow for the app's full detection): lower score
   * thresholds for both detectors' candidates, so two weak detections that agree can add up, in
   * the fusion, to a face the tracker takes (it keeps faces from 0.4: a candidate that stays
   * under that changes nothing).
   */
  setReduced(on: boolean) {
    if ((this.thr === RF_THRESHOLD_REDUCED) !== on) this.epoch++
    this.thr = on ? RF_THRESHOLD_REDUCED : RF_THRESHOLD
    this.ynThr = on ? YUNET_THRESHOLD_REDUCED : YUNET_THRESHOLD
  }

  /** The sensitivity (lib/sensitivity.ts): 0, the default, changes nothing (no extra work). */
  setSensitivity(s: number) {
    this.sens = quantize(s)
  }

  get backend(): Backend {
    return this.gpu ? 'webgpu' : 'wasm'
  }

  /**
   * [base]: the folder with retinaface_fp32.onnx, retinaface_fp16.onnx and yunet.onnx; [fp32], [yunet]: those models' bytes if already loaded.
   * [ynMake]: starts YuNet in a worker of its own (from [yunet]); this thread's YuNet is then made only if that fails (one YuNet runtime, not two, on a phone short of memory). [poolNext]: the CPU workers take over if detection ends up on the CPU (no CPU session or YuNet worker is made for that case).
   */
  static async create(base: string, force?: Backend, fp32?: Uint8Array, yunet?: Uint8Array | null, ynMake?: (() => Promise<YunetWorker | null>) | null, poolNext = false): Promise<FaceDetector> {
    // One thread: ORT's thread pool can't start from inside a bundled module worker (WebGPU is
    // the fast path anyway).
    ort.env.wasm.numThreads = 1
    ort.env.logLevel = 'error'
    const load = async (name: string) => {
      const r = await fetch(base + name)
      if (!r.ok) throw new Error(`${name}: ${r.status}`)
      return new Uint8Array(await r.arrayBuffer())
    }
    const model32 = fp32 ?? await load('retinaface_fp32.onnx')
    // yunet === null: the caller tried and failed. Without it detection goes on (RetinaFace alone) and says so.
    const ynBytes = yunet !== undefined ? yunet : await load('yunet.onnx').catch((e) => { console.warn('ONIT: no YuNet', e); return null })
    const gpuApi = (navigator as any).gpu
    let diag: GpuDiag | null = null
    let why: string | null = null
    if (gpuApi && force !== 'wasm') {
      try {
        const adapter = await gpuApi.requestAdapter()
        if (adapter) {
          // Half precision where the GPU has it: about twice the speed on phones and tablets.
          const half = adapter.features?.has?.('shader-f16') === true
          diag = { adapter: adapterText(adapter), f16: half, software: isSoftwareAdapter(adapter), nodesGpu: null, nodesCpu: null, model: half ? 'fp16' : 'fp32', firstRunMs: null }
          // A software adapter (the browser's WebGPU on the CPU, e.g. SwiftShader): measured 785 ms against the CPU's 273 ms for one
          // frame, and it keeps the CPU workers from starting. Never used: the CPU's own path is the faster one.
          if (diag.software) why = 'software WebGPU adapter (a slower CPU path)'
          else {
            const model = half ? await load('retinaface_fp16.onnx') : model32
            const s = await ort.InferenceSession.create(model, { executionProviders: ['webgpu'], graphOptimizationLevel: 'all' })
            const g = new FaceDetector(s, model32, half ? 'fp16' : 'fp32', ynBytes)
            g.gpuDiag = diag
            g.gpuModel = model
            await g.startYunet(await ynMake?.() ?? null)
            return g
          }
        }
      } catch (e) {
        console.warn('ONIT: no WebGPU face detection', e)
        why = `GPU failed: ${String((e as Error)?.message ?? e).slice(0, 160)}`
        if (diag) diag.failed = why
      }
    }
    const d = new FaceDetector(null, model32, 'fp32', ynBytes)
    d.gpuDiag = diag
    if (why) d.fellBack = why
    // The CPU workers take over at once (poolNext): this detector's own CPU session and YuNet worker would be thrown away.
    if (!poolNext) await d.settleCpu(ynMake)
    return d
  }

  /** The CPU path's own session and YuNet (in a worker of its own, from [ynMake], or here), made now: for a detector that stays on the CPU. */
  async settleCpu(ynMake?: (() => Promise<YunetWorker | null>) | null) {
    if (this.gpu) return
    await this.cpuSession()
    if (!this.ynWorker && !this.yn) await this.startYunet(await ynMake?.() ?? null)
  }

  /** The GPU session's model (fp16 or fp32), for the placement probe. */
  gpuModel: Uint8Array | null = null
  private probed = false

  /**
   * Where ONNX Runtime put the model's nodes (on the GPU, on the CPU), for the device report: a verbose session in a worker of its
   * own, started only when someone looks (the stats panel is opened; never in a normal analysis, never during the backend check).
   * The worker keeps the runtime's verbose log out of the console. The report says "not measured yet" until it answers; a worker
   * that fails or doesn't answer in 60 s leaves it so.
   */
  probePlacement() {
    const diag = this.gpuDiag, model = this.gpuModel
    if (this.probed || !diag || !model || typeof Worker === 'undefined') return
    // Not while the GPU-vs-CPU check runs (its timings): at its end.
    if (this.checking) { this.probeLater = true; return }
    this.probed = true
    let w: Worker | null = null
    const stop = () => { w?.terminate(); w = null }
    try {
      w = new Worker(new URL('../workers/placement.worker.ts', import.meta.url), { type: 'module' })
      const timer = setTimeout(stop, 60000)
      w.onmessage = (e: MessageEvent<{ gpu: number | null; cpu: number | null }>) => {
        diag.nodesGpu = e.data.gpu
        diag.nodesCpu = e.data.cpu
        clearTimeout(timer)
        stop()
      }
      w.onerror = (e) => { e.preventDefault(); clearTimeout(timer); stop() }
      w.postMessage({ model: model.slice() })
    } catch {
      stop()
    }
  }

  /** Gives back what this detector holds on the CPU (its WebAssembly session and YuNet) once the workers took over. The GPU session stays (see leaveGpu). */
  release() {
    this.cpu?.release().catch(() => {})
    this.cpu = null
    this.cpuMaking = null
    this.yn?.release()
    this.yn = null
  }

  private cpuMaking: Promise<Session> | null = null
  private async cpuSession(job?: Job): Promise<Session> {
    // One session even when two detections ask at once (the GPU left under both).
    if (this.cpu) return this.cpu
    // Made under the model lock when a detection asks (the runtime starts while no other run is on it).
    const make = () => ort.InferenceSession.create(this.model32, { executionProviders: ['wasm'], graphOptimizationLevel: 'all' })
    this.cpuMaking ??= (job ? this.locked(job, make) : make()).catch((e) => { this.cpuMaking = null; throw e })
    this.cpu = await this.cpuMaking
    return this.cpu
  }

  /** YuNet in this thread (always WebAssembly: the model is tiny); null if it can't be had. */
  private ynMaking: Promise<Yunet | null> | null = null
  private async yunetLocal(): Promise<Yunet | null> {
    if (!this.yn && this.yunetModel) {
      // One YuNet even when two detections ask at once (its worker failed under both).
      this.ynMaking ??= Yunet.create(this.yunetModel).catch((e) => {
        console.warn('ONIT: no YuNet', e)
        this.yunetModel = null
        this.yunetMissing = true
        this.epoch++
        return null
      })
      const made = await this.ynMaking
      this.ynMaking = null
      if (made && !this.yn) this.yn = made
    }
    return this.yn
  }

  /** YuNet in [w] (it runs at the same time as RetinaFace), else in this thread, started now: a failure to start it shows (yunetMissing) before the first frame. */
  private async startYunet(w?: YunetWorker | null) {
    if (w && !this.yunetMissing) this.ynWorker = w
    else await this.yunetLocal()
  }

  /** YuNet on [frame] in this thread, from [thr] up: its faces as fractions of the frame. */
  private yunet(frame: OffscreenCanvas, thr: number, job: Job): Promise<Det[]> {
    // Under the model lock, like the model runs: one WebAssembly runtime at a time (two detections in flight may both need this thread's YuNet when its worker failed).
    return this.away(job, this.locked(job, () => this.timedRun(job, async () => {
      const yn = await this.yunetLocal()
      if (!yn) return []
      try {
        return await yn.detect(frame, thr)
      } catch (e) {
        // YuNet fails to run: detection goes on with RetinaFace alone, and says so (yunetMissing).
        console.warn('ONIT: YuNet failed', e)
        yn.release()
        this.yn = null
        this.yunetModel = null
        this.yunetMissing = true
        this.epoch++
        return []
      }
    })))
  }

  /** From now on on the CPU. The GPU session isn't released: on some drivers that breaks WebGPU. */
  private leaveGpu(why: string, forSpeed = false) {
    this.leftForSpeed = forSpeed
    console.warn('ONIT: face detection moves to the CPU:', why)
    this.fellBack = why
    this.gpu = null
    this.endCheck()
    // The model that runs from now on is the float32 one (the stats said "CPU fp16" for a run that had left the half-precision GPU).
    this.precision = 'fp32'
    this.side = Math.min(this.side, CPU_SIDE)
  }

  /**
   * Fine pass on the frame (at [side]) + a coarse pass at 480 px for faces bigger than the
   * anchors, fused with YuNet's faces (as the app's FaceDetector; YuNet, in its worker, runs
   * meanwhile). Uncertain faces are then re-checked on a centered crop: clutter (knees, gloves,
   * walls) rarely survives that, real faces often do (the tracker uses it).
   */
  /** [native]: Extended detection's frame at its own size (lib/tiles.ts), which only the tiles and their re-check read; [frame] is the frame as develop's detection always had it. */
  async detect(frame: OffscreenCanvas, native: OffscreenCanvas = frame): Promise<Det[]> {
    const r = await this.detectJob(frame, native)
    Object.assign(this.last, r.last)
    this.lastExtras = r.extras
    return r.dets
  }

  /** Detections can overlap: the next one's frame copies and decoding run while the previous one's inference does (the GPU, not checking, no tiles; see [detectJob]). */
  get canOverlap(): boolean {
    return !this.checking && !this.tiling && (this.gpu !== null || this.forceOverlap)
  }

  /**
   * [detect] with its own state, so that up to [MAX_OVERLAP] calls can be in flight at once ([canOverlap]); the model's runs still go one at a time, in the order they ask. The frame is read
   * (copied, resized, shrunk) in the call's first, synchronous part and again for the crop re-check at its end: the caller keeps it unchanged until the call has settled.
   */
  async detectJob(frame: OffscreenCanvas, native: OffscreenCanvas = frame): Promise<DetectResult> {
    const slot = this.busy.indexOf(false)
    if (slot < 0) throw new Error('more detections in flight than scratch canvases')
    this.busy[slot] = true
    const epoch = this.epoch
    try {
      return { ...await this.detectIn({ slot, extraMs: 0, cold: false, lockWait: 0, busy: 0, mark: performance.now() }, frame, native), epoch }
    } finally {
      this.busy[slot] = false
    }
  }

  private async detectIn(job: Job, frame: OffscreenCanvas, native: OffscreenCanvas): Promise<DetectResult> {
    const src = Math.max(frame.width, frame.height) > this.side * 1.05 ? this.resize(frame, this.side, job.slot) : frame
    const st = this.stats
    st.detections++
    // YuNet in its worker starts first, on a copy of the frame, and works while RetinaFace does.
    const ynWorker = this.ynWorker
    // A sensitivity above 0: YuNet's candidates from the pool's lower threshold; the default ones are those from its own up
    // (the same faces: the decoding's NMS keeps the higher scores first, whatever the lower ones).
    const more = this.sens > 0
    const ynThr = more ? Math.min(this.ynThr, POOL_YUNET) : this.ynThr
    const rfPool: Det[] | undefined = more ? [] : undefined
    const ynJob = ynWorker ? createImageBitmap(src).then((b) => ynWorker.run(b, ynThr), () => null) : null
    const out: Det[] = []
    const last = { fineMs: 0, rfMs: 0, extraMs: 0, cold: false }
    // Below ~800 px the fine pass's biggest anchors (512 px) already cover the biggest faces.
    const big = Math.max(src.width, src.height) > 800
    let t = performance.now()
    const coarse = big ? this.shrink(src, job.slot) : src
    const shrinkMs = performance.now() - t
    if (big) st.coarse += shrinkMs
    if (this.checking) {
      t = performance.now()
      await this.check(coarse, ynJob, job)
      st.check += performance.now() - t
    }
    t = performance.now()
    // The pace reads the detection's own busy time, not its wall time (see Job.busy).
    const own = () => job.busy + (performance.now() - job.mark)
    let e0 = job.extraMs, o0 = own()
    out.push(...await this.run(src, this.thr, 0, job, st, rfPool))
    const fineMs = own() - o0 - (job.extraMs - e0)
    let coarseMs = 0
    if (big) {
      t = performance.now()
      e0 = job.extraMs
      o0 = own()
      out.push(...await this.run(coarse, this.thr, COARSE_MIN_BOX, job, undefined, rfPool))
      coarseMs = own() - o0 - (job.extraMs - e0) + shrinkMs
      st.coarse += own() - o0
      st.coarseRuns++
    }
    last.fineMs = fineMs
    last.rfMs = fineMs + coarseMs
    // Extended: the frame's own size in tiles, while YuNet's worker is still busy (the time is extra work, kept out of the pace).
    let tilePool: Det[] = []
    if (this.tiling && !this.tileFailed) {
      t = performance.now()
      try {
        tilePool = await this.tilePass(native, more ? Math.min(this.thr, POOL_RF) : this.thr, ynThr, more ? POOL_YUNET_ONLY : FUSE_YUNET_ONLY, job)
      } catch (e) {
        console.warn('ONIT: tiles stopped', e)
        this.tileFailed = true
        tilePool = []
      }
      st.tileMs += performance.now() - t
      job.extraMs += performance.now() - t
    }
    t = performance.now()
    const rf = nmsIou(out, 0.4)
    // YuNet adds the faces RetinaFace misses and raises the score where both agree; the wait for it and the fusion count as the merge.
    // A sensitivity above 0: YuNet's wait here and its run in this thread count as extra work (more than its extra candidates
    // cost: kept out of the pace, a sensitivity can only make it hold on longer, never lighter).
    const ty = performance.now()
    let ynAll = ynJob ? await this.away(job, ynJob) : null
    // Its worker failed: YuNet in this thread from now on.
    if (ynJob && !ynAll) this.ynWorker = null
    if (this.ynFailAt > 0 && st.detections === this.ynFailAt) {
      // A test's hook: YuNet's worker and model are lost during this detection.
      ynAll = null
      this.ynWorker = null
      this.yunetModel = null
      this.yunetMissing = true
      this.epoch++
    }
    ynAll ??= await this.yunet(src, ynThr, job)
    if (more) job.extraMs += performance.now() - ty
    const yn = more ? ynAll.filter((d) => d.score >= this.ynThr) : ynAll
    st.yunetFaces += yn.length
    const kept = fuse(rf, yn)
    st.nms += performance.now() - t
    // Re-check the uncertain ones (up to 12, all crops in one run): those the tracker counts
    // (from 0.4) but that aren't clear by themselves; clear faces count as strong evidence in the
    // tracker without it.
    t = performance.now()
    const o1 = own()
    await this.verify(src, kept.filter((d) => d.score >= DET_THRESHOLD && d.score < CLEAR).sort((a, b) => a.score - b.score).slice(0, 12), job)
    // A sensitivity above 0: the pool's faces that aren't one of those, from the cut up, re-checked too (the likeliest first).
    let lastExtras: Det[] = []
    if (rfPool) {
      const te = performance.now()
      const cut = thresholds(this.sens).cut
      // The pool is fused as the default faces are (fuse ends in the same NMS at 0.4), then cut: so the extras are nested as the cut goes down.
      lastExtras = extras(kept, fuse(rfPool, ynAll, POOL_YUNET_ONLY), cut)
      // Re-checked too: the default faces the tracker now counts (from the cut, under DET_THRESHOLD), as the app re-checks
      // every uncertain face; and the likeliest extra ones. A higher sensitivity checks every one a lower one does.
      const low = kept.filter((d) => d.score >= cut && d.score < DET_THRESHOLD).sort((a, b) => b.score - a.score).slice(0, MAX_EXTRA_CHECKS)
      await this.verify(src, low, job)
      await this.verify(src, [...lastExtras].sort((a, b) => b.score - a.score).slice(0, MAX_EXTRA_CHECKS), job)
      job.extraMs += performance.now() - te
    }
    // The tiles' faces that neither the default detection nor the pool has (they only add), re-checked on a crop of the frame at its own size.
    let tileVerifyMs = 0
    if (tilePool.length > 0) {
      const tt = performance.now()
      // In its own try, and through inferOn: a tile's failure (a GPU error too) ends the tiles, never the GPU (leaveGpu) or the frame.
      try {
        const found = tileExtras(kept, lastExtras, tilePool, thresholds(this.sens).cut, SAME_FACE_IOU)
        const likely = [...found].sort((a, b) => b.score - a.score).slice(0, MAX_TILE_CHECKS)
        for (let i = 0; i < likely.length; i += 12) await this.verify(native, likely.slice(i, i + 12), job, true)
        lastExtras = [...lastExtras, ...found]
      } catch {
        this.tileFailed = true
      }
      tileVerifyMs = performance.now() - tt
      st.tileMs += tileVerifyMs
      job.extraMs += tileVerifyMs
    }
    // The tiles' own re-check is counted as tile time, not twice.
    st.verify += own() - o1 - tileVerifyMs
    last.extraMs = job.extraMs
    last.cold = job.cold
    const busyMs = own()
    this.foreignMs += performance.now() - job.mark
    return { dets: kept, extras: lastExtras, last, busyMs, epoch: 0 }
  }

  /**
   * The tiles of [frame] (lib/tiles.ts), each at the frame's own size, RetinaFace (from [threshold]) and YuNet (from [ynThreshold], in its worker while RetinaFace
   * works) fused as a whole frame's are ([yunetOnly]: a face only YuNet finds joins from this score): their faces as fractions of the frame.
   */
  private async tilePass(frame: OffscreenCanvas, threshold: number, ynThreshold: number, yunetOnly: number, job: Job): Promise<Det[]> {
    const fw = frame.width, fh = frame.height
    const plan = tilePlan(fw, fh, this.side)
    const out: Det[] = []
    // This thread's YuNet (a pool's detector has no worker for it) is made before the first tile, not after the whole frame's pass: the first frame's tiles have it too.
    if (plan.length > 0 && !this.ynWorker) await this.yunetLocal()
    for (const t of plan) {
      const real = { w: Math.min(t.w, fw - t.x), h: Math.min(t.h, fh - t.y) }
      if (!this.tileCanvas || this.tileCanvas.width !== t.w || this.tileCanvas.height !== t.h) this.tileCanvas = new OffscreenCanvas(t.w, t.h)
      const ctx = this.tileCanvas.getContext('2d', { willReadFrequently: true })!
      ctx.fillStyle = '#000'
      ctx.fillRect(0, 0, t.w, t.h)
      ctx.drawImage(frame, t.x, t.y, real.w, real.h, 0, 0, real.w, real.h)
      // A flat tile (letterbox bars, padding) has no face in it: its brightest and darkest luma over all the pixels of the frame in it are close. The same pixels go to the model.
      const px = ctx.getImageData(0, 0, t.w, t.h).data
      let lo = 255, hi = 0
      for (let y = 0; y < real.h; y++) {
        for (let x = 0, i = y * t.w * 4; x < real.w; x++, i += 4) {
          const l = 0.299 * px[i] + 0.587 * px[i + 1] + 0.114 * px[i + 2]
          if (l < lo) lo = l
          if (l > hi) hi = l
        }
      }
      if (isFlat(lo, hi)) continue
      this.stats.tiles++
      // YuNet: in its worker if it has one (a failed worker ends the tiles; this detector's worker is not touched), else this thread's if it has one (a failure ends the tiles);
      // with no YuNet at all (the default detection is reduced for it) RetinaFace alone.
      const ynW = this.ynWorker
      const ynJob = ynW ? createImageBitmap(this.tileCanvas).then((b) => ynW.run(b, ynThreshold), () => null) : null
      const rf = await this.run(this.tileCanvas, threshold, 0, job, undefined, undefined, px)
      let yn: Det[] | null = []
      if (ynJob) yn = await ynJob
      else if (this.yn) yn = await this.yn.detect(this.tileCanvas, ynThreshold)
      if (!yn) throw new Error('the YuNet worker failed on a tile')
      out.push(...tileDets(fuse(rf, yn, yunetOnly), t, real, fw, fh))
    }
    return out
  }

  private resize(frame: OffscreenCanvas, side: number, slot: number): OffscreenCanvas {
    const w = frame.width, h = frame.height
    const s = side / Math.max(w, h)
    const cw = Math.max(32, Math.round(w * s / 32) * 32), ch = Math.max(32, Math.round(h * s / 32) * 32)
    let fine = this.fine[slot]
    if (!fine || fine.width !== cw || fine.height !== ch) fine = this.fine[slot] = new OffscreenCanvas(cw, ch)
    fine.getContext('2d', { willReadFrequently: true })!.drawImage(frame, 0, 0, cw, ch)
    return fine
  }

  private shrink(frame: OffscreenCanvas, slot: number): OffscreenCanvas {
    const w = frame.width, h = frame.height
    const s = COARSE_SIDE / Math.max(w, h)
    const cw = Math.max(32, Math.round(w * s / 32) * 32), ch = Math.max(32, Math.round(h * s / 32) * 32)
    let coarse = this.coarse[slot]
    if (!coarse || coarse.width !== cw || coarse.height !== ch) coarse = this.coarse[slot] = new OffscreenCanvas(cw, ch)
    coarse.getContext('2d', { willReadFrequently: true })!.drawImage(frame, 0, 0, cw, ch)
    return coarse
  }

  /** Compares the GPU's faces with the CPU's; on disagreement, detection moves to the CPU. */
  private async check(frame: OffscreenCanvas, ynJob: Promise<Det[] | null> | null, job: Job) {
    const t0 = performance.now()
    const was = job.cold
    job.cold = false
    const gpu = await this.run(frame, RF_THRESHOLD, 0, job)
    const coldRun = job.cold
    job.cold = job.cold || was
    const t1 = performance.now()
    if (!this.gpu) return
    const cpu = await this.runOn(await this.cpuSession(job), frame, RF_THRESHOLD, 0, job)
    const t2 = performance.now()
    if (gpu.length === 0 && cpu.length === 0) return
    const same = gpu.length === cpu.length && cpu.every((c) => gpu.some((g) => iou(g, c) > 0.8 && Math.abs(g.score - c.score) < 0.08))
    if (!same) return this.leaveGpu('results differ from the CPU')
    // Timing after the first (the GPU compiles its shaders then): a weak GPU can be slower
    // than the CPU. Only runs of a shape both sessions have run before count (a first run of either is warm-up, not pace).
    if (this.agreed > 0 && !coldRun) {
      this.gpuMs += t1 - t0
      this.cpuMs += t2 - t1
      this.timed++
    }
    // YuNet runs after RetinaFace in each CPU worker (beside it, on the GPU's path): its time counts on the CPU's side. Timed when its
    // worker is idle (this detection's own job done first), else the wait behind that job would be counted as YuNet's time.
    if (this.agreed > 0 && !coldRun && (this.ynWorker || this.yunetModel)) {
      if (ynJob) await ynJob.catch(() => null)
      const ty = performance.now()
      const ok = this.ynWorker ? await createImageBitmap(frame).then((b) => this.ynWorker!.run(b, this.ynThr), () => null).then((r) => r !== null) : (await this.yunet(frame, this.ynThr, job), !this.yunetMissing)
      if (ok) { this.yunetMs += performance.now() - ty; this.yunetN++ }
    }
    if (++this.agreed >= 3 && this.timed >= 2) {
      const n = this.timed
      this.speed = { gpuMs: this.gpuMs / n, cpuMs: this.cpuMs / n, yunetMs: this.yunetN > 0 ? this.yunetMs / this.yunetN : 0 }
      this.endCheck()
    }
  }

  /** The check is over (the faces agreed and were timed, or the GPU is left). */
  private endCheck() {
    this.checking = false
    if (this.probeLater) {
      this.probeLater = false
      this.probePlacement()
    }
  }

  /** The analysis found the CPU faster than a GPU that can't keep up: from now on on the CPU (flagged by the pace as a drop from the GPU's size). */
  leaveForSpeed(why: string) {
    this.leaveGpu(why, true)
  }

  /** Sets [dets]' verify scores: each re-detected on a square crop twice its size, 192 px. */
  private async verify(frame: OffscreenCanvas, dets: Det[], job: Job, direct = false) {
    if (dets.length === 0) return
    // Batch sizes rounded up, so the GPU compiles a handful of shapes, not one per face count.
    const n = [1, 2, 4, 8, 12].find((b) => b >= dets.length)!
    const S = VERIFY_SIDE, px = S * S
    const input = new Float32Array(n * 3 * px)
    const w = frame.width, h = frame.height
    const ctx = this.crop.getContext('2d', { willReadFrequently: true })!
    dets.forEach((d, k) => {
      const cx = d.cx * w, cy = d.cy * h
      const r = Math.max(d.w * w, d.h * h)
      ctx.fillStyle = '#000'
      ctx.fillRect(0, 0, S, S)
      ctx.drawImage(frame, cx - r, cy - r, 2 * r, 2 * r, 0, 0, S, S)
      fill(input, k * 3 * px, ctx.getImageData(0, 0, S, S).data, px)
    })
    const [loc, conf] = direct ? await this.inferOn(this.gpu ?? await this.cpuSession(job), input, [n, 3, S, S], job) : await this.infer(input, [n, 3, S, S], job)
    const per = loc.length / n
    dets.forEach((d, k) => {
      let best = 0
      const found = this.decode(loc.subarray(k * per, (k + 1) * per), conf.subarray(k * per / 2, (k + 1) * per / 2), S, S, 0.05, 0)
      for (const v of found) {
        if (Math.abs(v.cx * S - S / 2) < S * 0.25 && Math.abs(v.cy * S - S / 2) < S * 0.25 && v.w * S > S * 0.2) best = Math.max(best, v.score)
      }
      d.verify = best
    })
  }

  /**
   * [st] set: the time of each step is added to it (the fine pass; the coarse one is timed whole).
   * [pool] set: also gets the faces from the pool's lower threshold, decoded from the same run (a sensitivity above 0).
   */
  private async run(c: OffscreenCanvas, threshold: number, minBox: number, job: Job, st?: DetectStats, pool?: Det[], tilePx?: Uint8ClampedArray): Promise<Det[]> {
    const w = c.width, h = c.height
    const t0 = performance.now()
    // A tile's pixels were read for its flat check already ([tilePx]); a tile's run never moves the default detection off the GPU (a failure ends the tiles, see tilePass).
    const px = tilePx ?? c.getContext('2d', { willReadFrequently: true })!.getImageData(0, 0, w, h).data
    const input = new Float32Array(3 * w * h)
    fill(input, 0, px, w * h)
    const t1 = performance.now()
    const lw = job.lockWait
    const [loc, conf] = tilePx ? await this.inferOn(this.gpu ?? await this.cpuSession(job), input, [1, 3, h, w], job) : await this.infer(input, [1, 3, h, w], job)
    const t2 = performance.now()
    const dets = this.decode(loc, conf, w, h, threshold, minBox)
    if (pool) {
      const tp = performance.now()
      pool.push(...this.decode(loc, conf, w, h, Math.min(threshold, POOL_RF), minBox))
      job.extraMs += performance.now() - tp
    }
    if (st) {
      st.pre += t1 - t0
      st.inf += t2 - t1 - (job.lockWait - lw)
      st.dec += performance.now() - t2
    }
    return dets
  }

  private async runOn(session: Session, c: OffscreenCanvas, threshold: number, minBox: number, job: Job): Promise<Det[]> {
    const w = c.width, h = c.height
    const px = c.getContext('2d', { willReadFrequently: true })!.getImageData(0, 0, w, h).data
    const input = new Float32Array(3 * w * h)
    fill(input, 0, px, w * h)
    const [loc, conf] = await this.inferOn(session, input, [1, 3, h, w], job)
    return this.decode(loc, conf, w, h, threshold, minBox)
  }

  /** On the GPU while it works; if it fails (a lost device, a driver error), on the CPU. */
  private async infer(input: Float32Array, dims: number[], job: Job): Promise<[Float32Array, Float32Array]> {
    const gpu = this.gpu
    if (gpu) {
      try {
        return await this.inferOn(gpu, input, dims, job)
      } catch (e) {
        // Two detections in flight can both fail on it: the second finds the GPU left already.
        if (this.gpu === gpu) this.leaveGpu(String((e as Error)?.message ?? e).slice(0, 200))
      }
    }
    return this.inferOn(await this.cpuSession(job), input, dims, job)
  }

  /** Waits for [p] without counting the wait as the detection's own time (its synchronous stretch ends here, a new one starts after). */
  private async away<T>(job: Job, p: Promise<T>): Promise<T> {
    const stretch = performance.now() - job.mark
    job.busy += stretch
    this.foreignMs += stretch
    try {
      return await p
    } finally {
      job.mark = performance.now()
    }
  }

  /** A model run ([fn], inside the lock) timed as the detection's own: its wall time less the synchronous work others did meanwhile ([foreignMs]), added to [job]'s busy time. */
  private async timedRun<T>(job: Job, fn: () => Promise<T>): Promise<T> {
    const t0 = performance.now(), f0 = this.foreignMs
    try {
      if (this.simYield) await this.pause()
      const out = await fn()
      if (this.simYield) await this.pause()
      return out
    } finally {
      const foreign = this.foreignMs - f0
      this.foreignLeftOut += foreign
      job.busy += Math.max(0, performance.now() - t0 - foreign)
    }
  }

  private async pause() {
    for (let k = 0; k < 5; k++) await new Promise<void>((r) => setTimeout(r, 2))
  }

  /** [fn] with the model sessions to itself (the wait is counted in [job]). */
  private async locked<T>(job: Job, fn: () => Promise<T>): Promise<T> {
    const t = performance.now()
    const before = this.lock
    let release!: () => void
    this.lock = new Promise<void>((r) => { release = r })
    await before
    job.lockWait += performance.now() - t
    try {
      return await fn()
    } finally {
      release()
    }
  }

  private async inferOn(session: Session, input: Float32Array, dims: number[], job: Job): Promise<[Float32Array, Float32Array]> {
    const t = new ort.Tensor('float32', input, dims)
    // A WebGPU session compiles its shaders for each shape it sees: that first run is far slower than the next ones.
    let first = false
    if (session === this.gpu) {
      const key = dims.join('x')
      if (!this.shapes.has(key)) {
        this.shapes.add(key)
        job.cold = true
        first = true
      }
    }
    try {
      return await this.away(job, this.locked(job, () => this.timedRun(job, async () => {
        const t0 = performance.now()
        const res = await session.run({ input: t }, ['loc', 'conf'])
        if (first && this.gpuDiag && this.gpuDiag.firstRunMs === null) this.gpuDiag.firstRunMs = performance.now() - t0
        return [res.loc.data as Float32Array, res.conf.data as Float32Array] as [Float32Array, Float32Array]
      })))
    } finally {
      t.dispose()
    }
  }

  private decode(loc: Float32Array, conf: Float32Array, iw: number, ih: number, threshold: number, minBox: number): Det[] {
    const pri = this.priors(ih, iw)
    const n = pri.length / 4
    if (loc.length < n * 4 || conf.length < n * 2) return []
    const raw: Det[] = []
    for (let i = 0; i < n; i++) {
      const score = conf[i * 2 + 1]
      if (score < threshold) continue
      const px = pri[i * 4], py = pri[i * 4 + 1], pw = pri[i * 4 + 2], ph = pri[i * 4 + 3]
      const cx = px + loc[i * 4] * 0.1 * pw
      const cy = py + loc[i * 4 + 1] * 0.1 * ph
      const bw = pw * Math.exp(loc[i * 4 + 2] * 0.2)
      const bh = ph * Math.exp(loc[i * 4 + 3] * 0.2)
      if (Math.min(bw * iw, bh * ih) < minBox) continue
      raw.push({ cx, cy, w: bw, h: bh, score, verify: 0 })
    }
    return nmsIou(raw, 0.4)
  }

  /** RetinaFace anchors, order: level, row, column, size. */
  private priors(h: number, w: number): Float32Array {
    const key = `${w}x${h}`
    let p = this.priorCache.get(key)
    if (p) return p
    const list: number[] = []
    for (let k = 0; k < STEPS.length; k++) {
      const step = STEPS[k]
      const fh = Math.ceil(h / step), fw = Math.ceil(w / step)
      for (let i = 0; i < fh; i++) for (let j = 0; j < fw; j++) for (const ms of MIN_SIZES[k]) {
        list.push((j + 0.5) * step / w, (i + 0.5) * step / h, ms / w, ms / h)
      }
    }
    p = new Float32Array(list)
    this.priorCache.set(key, p)
    return p
  }
}

/** RGBA pixels -> the model's planar BGR minus the mean, at [at] in [out]. */
function fill(out: Float32Array, at: number, px: Uint8ClampedArray, n: number) {
  for (let i = 0, j = 0; i < n; i++, j += 4) {
    out[at + i] = px[j + 2] - MEAN_B
    out[at + n + i] = px[j + 1] - MEAN_G
    out[at + 2 * n + i] = px[j] - MEAN_R
  }
}
