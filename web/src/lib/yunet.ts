// YuNet (OpenCV Zoo, 2023mar; the app's own file), the second face detector, on WebAssembly: in
// the detector's thread, or in a worker of its own (lib/yunet-worker.ts) so that it runs while
// RetinaFace works.
import { cpuOpts } from './ort-lean'
import { loadOrt, ort, type InferenceSession, type Tensor } from './ort-api'
import type { Det } from './types'
import { YUNET_SIDE, decodeYunet } from './fusion'

/** The model's outputs as decodeYunet reads them. */
const levels = (r: Record<string, Tensor>) => {
  const get = (k: string) => r[k].data as Float32Array
  return { cls: [get('cls_8'), get('cls_16'), get('cls_32')], obj: [get('obj_8'), get('obj_16'), get('obj_32')], bbox: [get('bbox_8'), get('bbox_16'), get('bbox_32')] }
}

/** The model's BGR input, 0..255 as they are (no mean), from [px]'s RGBA, [n] pixels, planar. */
function fillBgr(input: Float32Array, px: Uint8ClampedArray, n: number) {
  for (let i = 0, j = 0; i < n; i++, j += 4) {
    input[i] = px[j + 2]
    input[n + i] = px[j + 1]
    input[2 * n + i] = px[j]
  }
}

export class Yunet {
  private canvas = new OffscreenCanvas(YUNET_SIDE, YUNET_SIDE)
  private input = new Float32Array(3 * YUNET_SIDE * YUNET_SIDE)

  private constructor(private session: InferenceSession) {}

  static async create(model: Uint8Array): Promise<Yunet> {
    await loadOrt()
    ort.env.wasm.numThreads = 1
    ort.env.logLevel = 'error'
    return new Yunet(await ort.InferenceSession.create(model, cpuOpts({ executionProviders: ['wasm'], graphOptimizationLevel: 'all' as const })))
  }

  /** Its faces on [frame] (the app runs it at 640 px at most), as fractions of the frame; scores from [threshold]. Throws if the model fails to run. */
  async detect(frame: OffscreenCanvas | ImageBitmap, threshold: number): Promise<Det[]> {
    const S = YUNET_SIDE
    const s = Math.min(1, S / Math.max(frame.width, frame.height))
    const w = Math.max(16, Math.round(frame.width * s)), h = Math.max(16, Math.round(frame.height * s))
    const ctx = this.canvas.getContext('2d', { willReadFrequently: true })!
    // The model's input is a fixed 640 x 640: the frame in its top left corner, black around it.
    ctx.fillStyle = '#000'
    ctx.fillRect(0, 0, S, S)
    ctx.imageSmoothingQuality = 'high'
    ctx.drawImage(frame, 0, 0, w, h)
    const px = ctx.getImageData(0, 0, S, S).data
    const n = S * S
    const input = this.input
    fillBgr(input, px, n)
    const t = new ort.Tensor('float32', input, [1, 3, S, S])
    try {
      return decodeYunet(levels(await this.session.run({ input: t })), w, h, threshold)
    } finally {
      t.dispose()
    }
  }

  release() {
    this.session.release().catch(() => {})
  }
}

/**
 * YuNet at the frame's full size (Fast detection's stream): the same model and weights as [Yunet], with the input's height and width
 * left open (scripts/yunet_dynamic.py makes yunet_full.onnx from the app's file; OpenCV's FaceDetectorYN relies on the same freedom
 * with setInputSize). The frame is drawn as it is in the top left corner of an input padded to a multiple of 32 with black, as
 * FaceDetectorYN pads it, and nothing is scaled: a face the frame has at 20 px is 20 px to the model. Measured against OpenCV on
 * test frames: the same faces (docs/web-detection.md).
 */
export class YunetFull {
  private canvas: OffscreenCanvas | null = null
  /** The input tensor's data, kept per size (about 11 MB at 1280 x 736). */
  private input: Float32Array | null = null

  private constructor(private session: InferenceSession) {}

  static async create(model: Uint8Array): Promise<YunetFull> {
    await loadOrt()
    ort.env.wasm.numThreads = 1
    ort.env.logLevel = 'error'
    return new YunetFull(await ort.InferenceSession.create(model, cpuOpts({ executionProviders: ['wasm'], graphOptimizationLevel: 'all' as const })))
  }

  /** Its faces on [frame] at its own size, as fractions of the frame; scores from [threshold]. Throws if the model fails to run. */
  async detect(frame: OffscreenCanvas | ImageBitmap, threshold: number): Promise<Det[]> {
    const w = frame.width, h = frame.height
    const pw = Math.max(32, Math.ceil(w / 32) * 32), ph = Math.max(32, Math.ceil(h / 32) * 32)
    if (!this.canvas || this.canvas.width !== pw || this.canvas.height !== ph) this.canvas = new OffscreenCanvas(pw, ph)
    const ctx = this.canvas.getContext('2d', { willReadFrequently: true })!
    ctx.fillStyle = '#000'
    ctx.fillRect(0, 0, pw, ph)
    ctx.imageSmoothingEnabled = false
    ctx.drawImage(frame, 0, 0, w, h)
    const px = ctx.getImageData(0, 0, pw, ph).data
    if (!this.input || this.input.length !== 3 * pw * ph) this.input = new Float32Array(3 * pw * ph)
    const input = this.input
    fillBgr(input, px, pw * ph)
    const t = new ort.Tensor('float32', input, [1, 3, ph, pw])
    try {
      return decodeYunet(levels(await this.session.run({ input: t })), w, h, threshold, pw, ph)
    } finally {
      t.dispose()
    }
  }

  release() {
    this.session.release().catch(() => {})
  }
}
