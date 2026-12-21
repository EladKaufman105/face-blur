// The timeline's filmstrip: small frames at regular times, decoded in one pass.
import { ALL_FORMATS, BlobSource, CanvasSink, EncodedPacketSink, Input } from 'mediabunny'

/** [keyframes] (a low-memory device): only the video's key frames are decoded (each frame of the strip shows the key frame before it), not every frame of the stretch up to each time. */
export type ThumbsRequest = { file: File; step: number; height: number; keyframes?: boolean }
export type ThumbsMessage = { type: 'thumb'; t: number; blob: Blob } | { type: 'done' }

self.onmessage = async (e: MessageEvent<ThumbsRequest>) => {
  const { file, step, height, keyframes } = e.data
  try {
    const input = new Input({ source: new BlobSource(file), formats: ALL_FORMATS })
    const video = await input.getPrimaryVideoTrack()
    if (!video) return
    const end = await video.computeDuration()
    const times: number[] = []
    for (let t = 0; t < end; t += step) times.push(t)
    const sink = new CanvasSink(video, { height, poolSize: 2 })
    if (keyframes) {
      // The key frame at or before each time: a time that shares its key frame with the one before takes that picture again (no second decode).
      const packets = new EncodedPacketSink(video)
      const keyOf: number[] = []
      for (const t of times) {
        const kp = await packets.getKeyPacket(t, { metadataOnly: true }).catch(() => null)
        keyOf.push(kp ? kp.timestamp : t)
      }
      const uniq = [...new Set(keyOf)]
      const blobs = new Map<number, Blob>()
      let u = 0
      for await (const wc of sink.canvasesAtTimestamps(uniq)) {
        const kt = uniq[u++]
        if (wc) blobs.set(kt, await (wc.canvas as OffscreenCanvas).convertToBlob({ type: 'image/jpeg', quality: 0.7 }))
        // Every slot of this key frame is posted as soon as its picture is there (in time order).
        for (let i = 0; i < times.length; i++) {
          if (keyOf[i] !== kt) continue
          const blob = blobs.get(kt)
          if (blob) (self as unknown as Worker).postMessage({ type: 'thumb', t: times[i], blob } satisfies ThumbsMessage)
        }
      }
      return
    }
    let k = 0
    for await (const wc of sink.canvasesAtTimestamps(times)) {
      const t = times[k++]
      if (!wc) continue
      const blob = await (wc.canvas as OffscreenCanvas).convertToBlob({ type: 'image/jpeg', quality: 0.7 })
      ;(self as unknown as Worker).postMessage({ type: 'thumb', t, blob } satisfies ThumbsMessage)
    }
  } finally {
    ;(self as unknown as Worker).postMessage({ type: 'done' } satisfies ThumbsMessage)
  }
}
