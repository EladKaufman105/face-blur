// YuNet in a worker of its own (see lib/yunet-worker.ts).
import { Yunet, YunetFull } from '../lib/yunet'
import type { YunetReply, YunetRequest } from '../lib/yunet-worker'

const post = (m: YunetReply) => (self as unknown as Worker).postMessage(m)
let yunet: Yunet | YunetFull | null = null

// Messages are handled one at a time: one ONNX Runtime session never runs two inputs at once (and the full-size input's buffer is reused).
let turn: Promise<void> = Promise.resolve()
self.onmessage = (e: MessageEvent<YunetRequest>) => {
  turn = turn.then(() => handle(e.data))
}

async function handle(m: YunetRequest) {
  try {
    if (m.type === 'init') {
      yunet = m.full ? await YunetFull.create(m.model) : await Yunet.create(m.model)
      post({ type: 'ready' })
    } else if (yunet) {
      try {
        const t = performance.now()
        const dets = await yunet.detect(m.frame, m.threshold)
        post({ type: 'dets', id: m.id, dets, ms: performance.now() - t })
      } finally {
        m.frame.close()
      }
    } else {
      m.frame.close()
      post({ type: 'error', id: m.id, message: 'not started' })
    }
  } catch (err) {
    post({ type: 'error', id: m.type === 'frame' ? m.id : undefined, message: String((err as Error)?.message ?? err) })
  }
}
