// Face re-identification's embedding step, in the browser (docs/face-reid.md): a face crop -> YuNet's five landmarks in it -> the face
// aligned on SFace's template -> SFace's 128 numbers. Both models run on WebAssembly in the thread that asks (the analysis worker), on
// the device: no frame or crop is sent anywhere. The grouping itself is lib/reid.ts.
import { cpuOpts } from './ort-lean'
import { loadOrt, ort, type InferenceSession } from './ort-api'
import { iou } from './fusion'
import { alignTransform, usable } from './reid'
import type { Det } from './types'
import { REID_CROP_PAD, REID_DIM, REID_LANDMARK_SCORE, REID_SIZE } from '../gen/reid'

/** SFace's file in the web app's models folder (the Zoo's file, fetched at build time from the registry's pinned URL). */
export const SFACE_MODEL = 'sface.onnx'

/** A YuNet face with its five landmarks (right eye, left eye, nose, right and left mouth corner), in pixels of the picture it ran on. */
export interface FaceKps { det: Det; kps: number[] }

/** The crop YuNet finds the landmarks in, in pixels (a multiple of 32). */
const CROP = 160
const STRIDES = [8, 16, 32]
const NMS = 0.3

/**
 * YuNet's faces with their landmarks, decoded as OpenCV's FaceDetectorYN does (lib/fusion.ts decodeYunet has the boxes alone): the
 * picture is [w] x [h] px in the top left corner of a [side] x [sideH] input. Score = sqrt(class x objectness), from [threshold];
 * boxes as fractions of the picture, landmarks in its pixels; NMS at 0.3.
 */
export function decodeYunetKps(o: { cls: ArrayLike<number>[]; obj: ArrayLike<number>[]; bbox: ArrayLike<number>[]; kps: ArrayLike<number>[] }, w: number, h: number, threshold: number, side: number, sideH: number): FaceKps[] {
  const raw: FaceKps[] = []
  STRIDES.forEach((stride, k) => {
    const cols = Math.floor(side / stride)
    const n = cols * Math.floor(sideH / stride)
    const cls = o.cls[k], obj = o.obj[k], bb = o.bbox[k], kp = o.kps[k]
    for (let i = 0; i < n; i++) {
      const c1 = Math.min(1, Math.max(0, cls[i])), o1 = Math.min(1, Math.max(0, obj[i]))
      const score = Math.sqrt(c1 * o1)
      if (score < threshold) continue
      const r = Math.floor(i / cols), c = i % cols
      const cx = (c + bb[i * 4]) * stride, cy = (r + bb[i * 4 + 1]) * stride
      const bw = Math.exp(bb[i * 4 + 2]) * stride, bh = Math.exp(bb[i * 4 + 3]) * stride
      if (bw <= 1 || bh <= 1) continue
      const x1 = Math.max(0, cx - bw / 2), x2 = Math.min(w, cx + bw / 2)
      const y1 = Math.max(0, cy - bh / 2), y2 = Math.min(h, cy + bh / 2)
      if (x2 - x1 <= 1 || y2 - y1 <= 1) continue
      const pts: number[] = []
      for (let j = 0; j < 5; j++) pts.push((c + kp[i * 10 + 2 * j]) * stride, (r + kp[i * 10 + 2 * j + 1]) * stride)
      raw.push({ det: { cx: (x1 + x2) / 2 / w, cy: (y1 + y2) / 2 / h, w: (x2 - x1) / w, h: (y2 - y1) / h, score, verify: 0 }, kps: pts })
    }
  })
  const keep: FaceKps[] = []
  for (const f of raw.sort((a, b) => b.det.score - a.det.score)) if (keep.every((k) => iou(k.det, f.det) < NMS)) keep.push(f)
  return keep
}

const rgbPlanar = (out: Float32Array, px: Uint8ClampedArray, n: number) => {
  for (let i = 0, j = 0; i < n; i++, j += 4) {
    out[i] = px[j]
    out[n + i] = px[j + 1]
    out[2 * n + i] = px[j + 2]
  }
}

export class FaceEmbedder {
  private crop = new OffscreenCanvas(CROP, CROP)
  private aligned = new OffscreenCanvas(REID_SIZE, REID_SIZE)
  private input = new Float32Array(3 * REID_SIZE * REID_SIZE)
  /** Crops tried, embedded, and the time spent (ms) in YuNet and in SFace: for the log line. */
  readonly stats = { tried: 0, embedded: 0, yunetMs: 0, sfaceMs: 0 }

  private constructor(private sface: InferenceSession, private yunet: InferenceSession, private fixed: boolean) {}

  /**
   * [sface]: SFace's bytes. [yunet]: YuNet's, the one with the input's size open (yunet_full.onnx: a 160 px crop costs a few ms) or,
   * when that is not there, the 640 x 640 one ([fixed]: the crop in its top left corner).
   */
  static async create(sface: Uint8Array, yunet: Uint8Array, fixed: boolean): Promise<FaceEmbedder> {
    await loadOrt()
    ort.env.wasm.numThreads = 1
    ort.env.logLevel = 'error'
    const opts = cpuOpts({ executionProviders: ['wasm'] as ['wasm'], graphOptimizationLevel: 'all' as const })
    return new FaceEmbedder(await ort.InferenceSession.create(sface, opts), await ort.InferenceSession.create(yunet, opts), fixed)
  }

  /** The five landmarks of the face at [box] (cx, cy, w, h, fractions of [frame]) in [frame]'s pixels, from YuNet run on a padded crop, and the face's width there in pixels; null if it finds no sure face. */
  private async landmarks(frame: OffscreenCanvas, box: readonly number[]): Promise<{ kps: number[]; score: number; widthPx: number } | null> {
    const fw = frame.width, fh = frame.height
    const side = Math.max(box[2] * fw, box[3] * fh) * (1 + 2 * REID_CROP_PAD)
    const x0 = box[0] * fw - side / 2, y0 = box[1] * fh - side / 2
    // The crop is drawn at CROP px square: in the model's input as it is, or (the 640 x 640 model) in its top left corner.
    const cv = this.fixed ? (this.pad640 ??= new OffscreenCanvas(640, 640)) : this.crop
    const ctx = cv.getContext('2d', { willReadFrequently: true })!
    ctx.fillStyle = '#000'
    ctx.fillRect(0, 0, cv.width, cv.height)
    ctx.imageSmoothingQuality = 'high'
    ctx.drawImage(frame, x0, y0, side, side, 0, 0, CROP, CROP)
    const px = ctx.getImageData(0, 0, cv.width, cv.height).data
    const n = cv.width * cv.height
    const data = new Float32Array(3 * n)
    for (let i = 0, j = 0; i < n; i++, j += 4) { data[i] = px[j + 2]; data[n + i] = px[j + 1]; data[2 * n + i] = px[j] }
    const t = new ort.Tensor('float32', data, [1, 3, cv.height, cv.width])
    const t0 = performance.now()
    let faces: FaceKps[]
    try {
      const r = await this.yunet.run({ input: t })
      const get = (k: string) => r[k].data as Float32Array
      faces = decodeYunetKps({ cls: [get('cls_8'), get('cls_16'), get('cls_32')], obj: [get('obj_8'), get('obj_16'), get('obj_32')], bbox: [get('bbox_8'), get('bbox_16'), get('bbox_32')], kps: [get('kps_8'), get('kps_16'), get('kps_32')] }, CROP, CROP, REID_LANDMARK_SCORE, cv.width, cv.height)
    } finally {
      t.dispose()
    }
    this.stats.yunetMs += performance.now() - t0
    // The face the crop is about is the one nearest its middle (where the padded box's centre is) among the sure ones.
    let best: FaceKps | null = null, bd = Infinity
    for (const f of faces) {
      const d = Math.hypot(f.det.cx - 0.5, f.det.cy - 0.5)
      if (d < bd && d < 0.3) { bd = d; best = f }
    }
    if (!best) return null
    const k = side / CROP
    return { kps: best.kps.map((v, i) => (i % 2 === 0 ? x0 + v * k : y0 + v * k)), score: best.det.score, widthPx: best.det.w * side }
  }

  private pad640: OffscreenCanvas | null = null

  /**
   * The embedding (REID_DIM numbers, unit length) of the face at [box] in [frame]; null when there is none to take: YuNet finds no sure
   * face in the crop, the face is turned away, or too small.
   */
  async embed(frame: OffscreenCanvas, box: readonly number[]): Promise<Float32Array | null> {
    this.stats.tried++
    const f = await this.landmarks(frame, box)
    if (!f || !usable(f.score, f.widthPx, f.kps)) return null
    const m = alignTransform(f.kps)
    const ctx = this.aligned.getContext('2d', { willReadFrequently: true })!
    ctx.setTransform(1, 0, 0, 1, 0, 0)
    ctx.fillStyle = '#000'
    ctx.fillRect(0, 0, REID_SIZE, REID_SIZE)
    ctx.imageSmoothingQuality = 'high'
    ctx.setTransform(m[0], m[1], m[2], m[3], m[4], m[5])
    ctx.drawImage(frame, 0, 0)
    ctx.setTransform(1, 0, 0, 1, 0, 0)
    rgbPlanar(this.input, ctx.getImageData(0, 0, REID_SIZE, REID_SIZE).data, REID_SIZE * REID_SIZE)
    const t = new ort.Tensor('float32', this.input, [1, 3, REID_SIZE, REID_SIZE])
    const t0 = performance.now()
    try {
      const out = (await this.sface.run({ data: t })).fc1.data as Float32Array
      if (out.length !== REID_DIM) throw new Error(`the face model gave ${out.length} numbers, not ${REID_DIM}`)
      let n = 0
      for (let i = 0; i < REID_DIM; i++) n += out[i] * out[i]
      n = Math.sqrt(n)
      if (!(n > 0)) return null
      this.stats.embedded++
      return Float32Array.from(out, (v) => v / n)
    } finally {
      t.dispose()
      this.stats.sfaceMs += performance.now() - t0
    }
  }

  release() {
    this.sface.release().catch(() => {})
    this.yunet.release().catch(() => {})
  }
}
