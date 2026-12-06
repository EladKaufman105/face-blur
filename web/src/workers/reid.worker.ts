// Grouping the faces into people after the detection, when it is asked for later (the person agrees to the face model once, with its
// size shown): the crops come from the detection's own plan (lib/reid-run.ts planOf), so the result is the one the detection would have
// given. On the device only.
import { ALL_FORMATS, BlobSource, Input } from 'mediabunny'
import { groupFromPlan, type ReidPick, type ReidTrack } from '../lib/reid-run'

export type ReidRequest = { file: File; tracks: ReidTrack[]; plan: ReidPick[]; times: Float64Array; width: number; height: number; base: string }
export type ReidMessage = { type: 'progress'; done: number; total: number } | { type: 'done'; groups: number[][]; line: string } | { type: 'error'; message: string }

const post = (m: ReidMessage) => (self as unknown as Worker).postMessage(m)

self.onmessage = async (e: MessageEvent<ReidRequest>) => {
  try {
    const { file, tracks, plan, times, width, height, base } = e.data
    const input = new Input({ source: new BlobSource(file), formats: ALL_FORMATS })
    const video = await input.getPrimaryVideoTrack()
    if (!video) throw new Error('no video')
    const r = await groupFromPlan(video, tracks, plan, times, width, height, base, (done, total) => post({ type: 'progress', done, total }))
    if (!r) throw new Error('the face model is not there')
    post({ type: 'done', groups: r.groups, line: r.line })
  } catch (err) {
    post({ type: 'error', message: String((err as Error)?.message ?? err) })
  }
}
