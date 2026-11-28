// Fast detection, the hybrid: YuNet on every n-th frame at the frame's full size (the "stream", 15 a second, or every frame of a
// slower video, threshold 0.3), plus the fused pass (RetinaFace + YuNet) at 2.5 a second, both into the one tracker (the app's
// DetectTuning: ynCadence, fusedCadence, hybridReduced). The pure parts, so a Node test can run them: the strides, what counts as
// reduced, and the stream's pace.
//
// Never silent. The stream runs on whole frames only, so a rate is a stride: n = ceil(fps / rate). The stream is reduced when its
// stride is larger than the target's (base = max(1, round(fps / 15))). Its size never shrinks (a frame that is smaller is the
// video's own size, not a lighter pass); a device that can't hold the stream at its full size only gets fewer frames, and says so.
import { BUDGET_MS } from './pace.ts'
// The values: shared/detect/detect.json, shared with the app (generated).
import { FAST_RATE, HYBRID_FUSED_RATE, HYBRID_YUNET_RATE } from '../gen/detect.ts'

export { FAST_RATE, HYBRID_FUSED_RATE, HYBRID_YUNET_RATE }

/** The target stride at [fps]: every max(1, round(fps / rate))-th frame (the app's DetectTuning.ynCadence for the stream, fusedCadence for the fused pass). */
export const baseStride = (fps: number, rate: number = HYBRID_YUNET_RATE) => Math.max(1, Math.round(fps / rate))

/** The real stride for at most [rate] a second: whole frames only, so ceil(fps / rate), never less than 1 (the tiny slack keeps 30 / 15 at 2). */
export const strideFor = (fps: number, rate: number) => Math.max(1, Math.ceil(fps / Math.max(1e-6, rate) - 1e-9))

/** What a stride really gives: frames a second. */
export const strideRate = (fps: number, stride: number) => fps / Math.max(1, stride)

/** The stream (or the fused pass, at [target]) at [stride] is reduced: its stride is larger than the target's. */
export const streamReduced = (fps: number, stride: number, target: number = HYBRID_YUNET_RATE) => stride > baseStride(fps, target)

/** The fused pass's rate: 2.5 a second beside the stream; the old Fast's 5 where the stream is gone (YuNet failed) or its real rate ([streamRealRate], frames a second) is under that 5: Fast is never weaker than the old Fast. A video of under 5 frames a second ([fps]) whose stream runs on every frame keeps 2.5. */
export const fusedRate = (streamAlive: boolean, streamRealRate = Infinity, fps = Infinity) =>
  streamAlive && streamRealRate >= Math.min(FAST_RATE, fps) ? HYBRID_FUSED_RATE : FAST_RATE

/** Whether the frame [i] gets a YuNet stream run: every [stride]-th, and every frame the fused pass runs on (its faces merge with the stream's). */
export const streamFrame = (i: number, stride: number, fused: boolean) => fused || i % Math.max(1, stride) === 0

/** Stream runs in flight at once in the worker (the frames wait for the oldest beyond this: the analysis can take longer than the video, never queue without end); in the analysis thread's fallback they run one at a time. */
export const MAX_IN_FLIGHT = 3

/**
 * The stream's pace from its measured time. A run takes [ms] (warm: the first runs are warm-up and don't count), so [lanes] YuNet
 * runtimes hold BUDGET_MS * lanes / ms runs a second. At or over the target's rate: the target stride. Under it: the stride
 * that the capacity allows (ceil), never below the target's, and reduced. Not on one slow window (a busy core for a moment
 * delays the runs, it doesn't drop any frame: the stride is what drops them): from the target the stride rises only after
 * [SLOW_WINDOWS] windows in a row. Back to the target only with 15% to spare (no back and forth).
 */
/** Windows in a row under the target's capacity before the stride rises from the target's. */
export const SLOW_WINDOWS = 2

export class StreamPace {
  stride: number
  private fps: number
  private slow = 0

  constructor(fps: number) {
    this.fps = fps
    this.stride = baseStride(fps)
  }

  /** The frame rate measured as the frames come (the nominal one is read from the first packets): the stride follows it. */
  setFps(fps: number) {
    const was = this.reduced
    this.fps = fps
    if (!was) this.stride = baseStride(fps)
    else this.stride = Math.max(this.stride, baseStride(fps))
  }

  get reduced() {
    return streamReduced(this.fps, this.stride)
  }

  /** One step from a window's mean run time [ms] (and [lanes] runtimes): the new stride. */
  step(ms: number, lanes = 1): number {
    const capacity = (BUDGET_MS * lanes) / Math.max(1, ms)
    const base = baseStride(this.fps)
    const wanted = strideRate(this.fps, base)
    if (capacity >= wanted * (this.reduced ? 1.15 : 1)) {
      this.stride = base
      this.slow = 0
    } else if (capacity >= wanted && this.reduced) {
      // Reduced and just at the line: the stride stays, no back and forth.
    } else if (this.reduced || ++this.slow >= SLOW_WINDOWS) {
      this.stride = Math.max(base, strideFor(this.fps, capacity))
    }
    return this.stride
  }
}

/** The runs' times (ms) in windows of [WINDOW], the first [warmup] left out (the runtime's memory grows, shaders and caches warm up): each full window gives its median (a spike from a busy core doesn't move it). */
export class StreamTimer {
  static readonly WINDOW = 6
  private seen = 0
  private window: number[] = []
  private warmup: number

  // Plain fields (no parameter properties): tests/hybrid.cjs runs this file in Node as it is.
  constructor(warmup = 3) {
    this.warmup = warmup
  }

  add(ms: number): number | null {
    if (++this.seen <= this.warmup) return null
    this.window.push(ms)
    if (this.window.length < StreamTimer.WINDOW) return null
    const sorted = [...this.window].sort((a, b) => a - b)
    this.window = []
    return (sorted[(sorted.length - 1) >> 1] + sorted[sorted.length >> 1]) / 2
  }
}
