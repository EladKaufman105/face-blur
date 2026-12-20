// A test's counter (localhost only, ?leakcount=1): how many ImageBitmaps and VideoFrames a worker has made and not yet closed (or handed to another
// thread, which then owns them), and the most open at one time. A detection that leaves a frame open per frame would show here as a count that grows with
// the video's length; tests/lowmem.cjs asserts it stays small. Counting only: nothing here changes what the worker does.
const open = { bitmap: new Set<object>(), frame: new Set<object>() }
const peak = { bitmap: 0, frame: 0 }
const made = { bitmap: 0, frame: 0 }
let installed = false

const add = (k: 'bitmap' | 'frame', o: object) => { open[k].add(o); made[k]++; peak[k] = Math.max(peak[k], open[k].size) }
const drop = (k: 'bitmap' | 'frame', o: object) => { open[k].delete(o) }

export function installLeakCount(): void {
  if (installed) return
  installed = true
  const g = self as any
  // Bitmaps: made by createImageBitmap, ended by close() or by being transferred.
  const cib = g.createImageBitmap?.bind(g)
  if (cib) g.createImageBitmap = (...a: unknown[]) => cib(...a).then((b: object) => { add('bitmap', b); return b })
  const bp = g.ImageBitmap?.prototype
  if (bp?.close) { const c = bp.close; bp.close = function (this: object) { drop('bitmap', this); return c.call(this) } }
  // Video frames: handed out by a decoder, ended by close() or by being transferred.
  const fp = g.VideoFrame?.prototype
  if (fp?.close) { const c = fp.close; fp.close = function (this: object) { drop('frame', this); return c.call(this) } }
  if (fp?.clone) { const c = fp.clone; fp.clone = function (this: object) { const f = c.call(this); add('frame', f); return f } }
  const VD = g.VideoDecoder
  if (VD) {
    g.VideoDecoder = class extends VD {
      constructor(init: { output: (f: object) => void }) {
        super({ ...init, output: (f: object) => { add('frame', f); init.output(f) } })
      }
    }
  }
  const ours = (list?: Transferable[]) => { for (const t of list ?? []) { drop('bitmap', t as object); drop('frame', t as object) } }
  const post = g.postMessage?.bind(g)
  if (post) g.postMessage = (m: unknown, t?: Transferable[] | { transfer?: Transferable[] }) => { ours(Array.isArray(t) ? t : t?.transfer); return post(m, t as any) }
  const wp = g.Worker?.prototype
  if (wp?.postMessage) { const c = wp.postMessage; wp.postMessage = function (this: Worker, m: unknown, t?: Transferable[] | { transfer?: Transferable[] }) { ours(Array.isArray(t) ? t : t?.transfer); return c.call(this, m, t) } }
}

/** The counters as one log line (what tests/lowmem.cjs reads). */
export function leakText(): string {
  return `leak: bitmaps open ${open.bitmap.size} (peak ${peak.bitmap}, made ${made.bitmap}), frames open ${open.frame.size} (peak ${peak.frame}, made ${made.frame})`
}
