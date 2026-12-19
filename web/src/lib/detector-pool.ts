import type { DetectReply } from '../workers/detect.worker'
import type { DetectStats } from './detector'
import type { Det } from './types'

/**
 * CPU detection spread over a few workers. A WebAssembly inference runs on one thread and takes
 * most of a detection's time, so while one worker detects a frame the others take the next ones.
 */
const FAILED = 'face detector worker failed'

export class DetectorPool {
  private idle: Worker[] = []
  private waiting: (() => void)[] = []
  private running = 0
  private drained: (() => void)[] = []
  private last = new Map<Worker, DetectStats>()
  private failed: string | null = null
  precision = 'fp32'
  /** A detector's tiles failed (Extended): the analysis stops them for the clip. */
  tilesFailed = false
  /** Every worker has YuNet. */
  yunet = true

  private constructor(private all: Worker[]) {}

  /** [modelBytes], [yunet]: the fp32 RetinaFace's and YuNet's bytes, fetched once by the caller (the model's may still be on its way) (the workers each build sessions from them; [yunet] null if it couldn't be had). */
  static async create(modelBytes: Uint8Array | Promise<Uint8Array>, yunet: Uint8Array | null, n: number): Promise<DetectorPool> {
    // The workers start first: their scripts and the runtime load while the model's bytes are still coming.
    const workers = Array.from({ length: n }, () => new Worker(new URL('../workers/detect.worker.ts', import.meta.url), { type: 'module' }))
    const pool = new DetectorPool(workers)
    try {
      const model = await modelBytes
      await Promise.all(workers.map((w) => new Promise<void>((ok, fail) => {
        w.onmessage = (e: MessageEvent<DetectReply>) => {
          if (e.data.type === 'ready') {
            pool.precision = e.data.precision
            if (!e.data.yunet) pool.yunet = false
            ok()
          } else if (e.data.type === 'error') fail(new Error(e.data.message || FAILED))
        }
        w.onerror = (e) => { e.preventDefault(); fail(new Error(e.message || FAILED)) }
        w.onmessageerror = () => fail(new Error(FAILED))
        w.postMessage({ type: 'init', model, yunet })
      })))
    } catch (err) {
      pool.close()
      throw err
    }
    pool.idle = [...workers]
    return pool
  }

  get size() {
    return this.all.length
  }

  /** Waits until a worker is free. */
  async free(): Promise<void> {
    if (this.failed) throw new Error(this.failed)
    if (this.idle.length === 0) await new Promise<void>((r) => this.waiting.push(r))
    if (this.failed) throw new Error(this.failed)
  }

  /** Hands [frame] (copied here, so the canvas can be reused at once) to a free worker; call [free] first. */
  async detect(canvas: OffscreenCanvas, id: number, done: (id: number, dets: Det[], t: { ms: number; rfMs: number; fineMs: number; extraMs?: number }, yunet: boolean, extras: Det[]) => void, side: number, reduced: boolean, sensitivity = 0, tiles = false, native?: OffscreenCanvas) {
    const frame = await createImageBitmap(canvas)
    // Extended: the frame at its own size, for the tiles, beside the one the default detection reads.
    // If that copy can't be made (memory) the frame goes without tiles; the default detection is untouched.
    const wantBig = tiles && !!native && native !== canvas
    const big = wantBig ? await createImageBitmap(native!).catch(() => null) : null
    if (wantBig && !big) tiles = false
    const w = this.idle.pop()
    if (!w) {
      frame.close()
      big?.close()
      throw new Error(this.failed || FAILED)
    }
    this.running++
    w.onmessage = (e: MessageEvent<DetectReply>) => {
      const m = e.data
      if (m.type === 'dets') {
        this.last.set(w, m.stats)
        if (m.tilesFailed) this.tilesFailed = true
        done(m.id, m.dets, { ms: m.ms, rfMs: m.rfMs, fineMs: m.fineMs, extraMs: m.extraMs }, m.yunet, m.extras ?? [])
        this.idle.push(w)
        this.waiting.shift()?.()
        if (--this.running === 0) this.drained.splice(0).forEach((r) => r())
      } else if (m.type === 'error') this.fail(m.message)
    }
    w.onerror = (e) => { e.preventDefault(); this.fail(e.message) }
    w.onmessageerror = () => this.fail(FAILED)
    w.postMessage({ type: 'frame', id, frame, side, reduced, sensitivity, tiles, big }, big ? [frame, big] : [frame])
  }

  /** Resolves when every frame handed over has come back. */
  async drain(): Promise<void> {
    if (this.running > 0 && !this.failed) await new Promise<void>((r) => this.drained.push(r))
    if (this.failed) throw new Error(this.failed)
  }

  /** The workers' timings added up. */
  stats(): DetectStats {
    const sum: DetectStats = { detections: 0, pre: 0, inf: 0, dec: 0, coarse: 0, coarseRuns: 0, check: 0, verify: 0, nms: 0, yunetFaces: 0, tiles: 0, tileMs: 0 }
    for (const s of this.last.values()) for (const k of Object.keys(sum) as (keyof DetectStats)[]) sum[k] += s[k]
    return sum
  }

  close() {
    this.all.forEach((w) => w.terminate())
  }

  private fail(message: string | undefined) {
    this.failed = message || FAILED
    this.waiting.splice(0).forEach((r) => r())
    this.drained.splice(0).forEach((r) => r())
  }
}
