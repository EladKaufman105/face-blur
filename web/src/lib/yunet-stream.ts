// Fast detection's YuNet stream (lib/hybrid.ts): YuNet at the frame's full size, on frames the analysis hands over, in a worker of its
// own (it runs beside the fused pass) or, if that can't start or fails, in the analysis thread. A run that fails ends the worker's
// path (the next runs are in the thread) and is reported (`failed`), so the analysis marks the video reduced at once; if the thread
// can't run YuNet either, the stream is dead and every later answer is null.
import type { Det } from './types'
import { MAX_IN_FLIGHT } from './hybrid'
import { HYBRID_YUNET_THRESHOLD } from './fusion'
import { YunetFull } from './yunet'
import { YunetWorker } from './yunet-worker'

/** A run's answer: [dets] null when YuNet couldn't run (then [failed] is set too, and the stream may be dead); [ms]: the run's own time. */
export type StreamAnswer = (dets: Det[] | null, ms: number, failed: boolean) => void

export class YunetStream {
  /** Runs that found their answer, and the faces in them (before the stream's scoring): 0 runs means the stream never ran. */
  runs = 0
  faces = 0
  /** No YuNet runtime left: every run answers null. */
  dead = false
  private inFlight: Promise<void>[] = []
  private worker: YunetWorker | null
  private local: YunetFull | null = null
  private localTried = false
  /** The thread's runs one after another (one ORT session never runs two at once). */
  private localChain: Promise<unknown> = Promise.resolve()

  private constructor(private model: Uint8Array, worker: YunetWorker | null, local: YunetFull | null) {
    this.worker = worker
    this.local = local
    this.localTried = local !== null
  }

  /** The stream from the full-size model's bytes, or null if no runtime for it can be made (the analysis says so: reduced). */
  static async create(model: Uint8Array, inThread = false): Promise<YunetStream | null> {
    // [inThread] (the low-memory profile): no worker of its own, which is a second WebAssembly runtime and heap; the thread's runs take turns (the fallback below).
    const w = inThread ? null : await YunetWorker.create(model, true)
    if (w) return new YunetStream(model, w, null)
    try {
      return new YunetStream(model, null, await YunetFull.create(model))
    } catch (e) {
      console.warn('ONIT: no full-size YuNet', e)
      return null
    }
  }

  /** Starts YuNet on [canvas] (copied now: the canvas is free to reuse); [answer] gets the result. Waits for the oldest run first when [MAX_IN_FLIGHT] are in flight. */
  async submit(canvas: OffscreenCanvas, answer: StreamAnswer): Promise<void> {
    while (this.inFlight.length >= MAX_IN_FLIGHT) await this.inFlight[0]
    const w = this.worker
    // The copy is taken here, before the caller moves on (a worker run's own bitmap; the thread's run reads the canvas, so it is copied too).
    const frame = await createImageBitmap(canvas)
    const job = this.run(frame, w).then(({ dets, ms, failed }) => {
      if (dets) {
        this.runs++
        this.faces += dets.length
      }
      answer(dets, ms, failed)
    }).finally(() => { this.inFlight.splice(this.inFlight.indexOf(job), 1) })
    this.inFlight.push(job)
  }

  private async run(frame: ImageBitmap, w: YunetWorker | null): Promise<{ dets: Det[] | null; ms: number; failed: boolean }> {
    if (w && this.worker === w) {
      const r = await w.runTimed(frame, HYBRID_YUNET_THRESHOLD)
      if (r) return { dets: r.dets, ms: r.ms, failed: false }
      // The worker failed: this frame is lost (its bitmap went with it), the next ones run here. Reported, never silent.
      if (this.worker === w) {
        this.worker = null
        w.close()
      }
      return { dets: null, ms: 0, failed: true }
    }
    const turn = this.localChain
    let done!: () => void
    this.localChain = new Promise<void>((r) => { done = r })
    await turn
    try {
      if (!this.local && !this.localTried) {
        this.localTried = true
        this.local = await YunetFull.create(this.model)
      }
      if (!this.local) throw new Error('no YuNet runtime')
      const t = performance.now()
      const dets = await this.local.detect(frame, HYBRID_YUNET_THRESHOLD)
      return { dets, ms: performance.now() - t, failed: false }
    } catch (e) {
      console.warn('ONIT: YuNet stream failed', e)
      this.dead = true
      return { dets: null, ms: 0, failed: true }
    } finally {
      frame.close()
      done()
    }
  }

  /** Resolves when every run started has answered. */
  async drain(): Promise<void> {
    while (this.inFlight.length > 0) await Promise.all([...this.inFlight])
  }

  close() {
    this.dead = true
    this.worker?.close()
    this.worker = null
    this.local?.release()
    this.local = null
  }
}
