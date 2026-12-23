// What the export makes, as the app's export options: a video (its frame, resolution, frame
// rate, quality and codec) or only its sound as MP3, and the subtitles as an SRT file too.
import { ASPECT_RATIO, cropFraction, type Aspect } from './camera.ts'
import { storageKey } from './channel.ts'

export type ExportFormat = 'mp4' | 'mp3'
export type ExportQuality = 'original' | 'high' | 'saver'
export type ExportCodec = 'same' | 'avc' | 'hevc'

export type ExportOptions = {
  format: ExportFormat
  /** The short side in pixels (0: the source's). */
  shortSide: number
  /** Frames per second (0: the source's). */
  fps: number
  quality: ExportQuality
  codec: ExportCodec
  /** Save the subtitles as an SRT file too. */
  srt: boolean
  /** Burn the subtitles into the picture (false: only the SRT, if asked for). */
  burn?: boolean
  /** As shot, or a vertical, square or 4:5 frame that follows the faces. */
  aspect: Aspect
}

/**
 * The app's defaults (`ExportOptions` in the app): quality "like the source", the source's codec, and the subtitles
 * also saved as .srt (a template's or a batch's choice; the editor's export has no such switch and the done screen offers the file).
 */
export const DEFAULT_EXPORT: ExportOptions = { format: 'mp4', shortSide: 0, fps: 0, quality: 'original', codec: 'same', srt: true, aspect: 'original' }

/** The saved choices' version: 2 is the app's defaults. Choices saved before it only held the old defaults (high quality, no .srt), so those two start from the new defaults. */
const SAVED_VERSION = 2

export function loadExportOptions(): ExportOptions {
  try {
    const o = JSON.parse(localStorage.getItem(storageKey('export')) ?? 'null')
    // The frame is the video's own choice: each video starts as shot.
    if (o && typeof o === 'object') {
      const { v, ...rest } = o
      if (v !== SAVED_VERSION) { delete rest.quality; delete rest.srt }
      return { ...DEFAULT_EXPORT, ...rest, format: 'mp4', aspect: 'original' }
    }
  } catch {}
  return DEFAULT_EXPORT
}

export function saveExportOptions(o: ExportOptions) {
  try { localStorage.setItem(storageKey('export'), JSON.stringify({ ...o, v: SAVED_VERSION })) } catch {}
}

/** Smaller sizes offered for a source (the short side, below the source's). */
export const resolutionChoices = (w: number, h: number) => [2160, 1440, 1080, 720, 480].filter((s) => s < Math.min(w, h) - 8)

/** Lower frame rates offered for a source. */
export const fpsChoices = (fps: number) => [60, 50, 30, 25, 24].filter((f) => f < fps - 0.5)

const even = (v: number) => Math.max(2, Math.round(v / 2) * 2)

/** The exported picture's size (even): the frame's crop of [w] x [h], then the resolution asked for. */
export function outputSize(w: number, h: number, shortSide: number, aspect: Aspect = 'original'): [number, number] {
  const [cw, ch] = cropFraction(w, h, ASPECT_RATIO[aspect])
  w = w * cw
  h = h * ch
  const short = Math.min(w, h)
  if (shortSide <= 0 || shortSide >= short || short <= 0) return [even(w), even(h)]
  const s = shortSide / short
  return [even(w * s), even(h * s)]
}

export const outputFps = (fps: number, wanted: number) => (wanted <= 0 || wanted >= fps - 0.5 ? fps : wanted)

/**
 * The video bitrate to ask for (bits per second), as in the app: about YouTube's recommended
 * rates (1080p30 ≈ 8 Mbps), never more than the source's scaled to the new size.
 */
export function videoBitrate(o: ExportOptions, srcW: number, srcH: number, srcFps: number, srcBitrate: number, hevc: boolean): number {
  return Math.round(Math.min(150e6, Math.max(MIN_BITRATE, rawBitrate(o, srcW, srcH, srcFps, srcBitrate, hevc))))
}

/** The lowest video bitrate asked for. */
export const MIN_BITRATE = 500_000

/** [videoBitrate] before its floor and ceiling. */
export function rawBitrate(o: ExportOptions, srcW: number, srcH: number, srcFps: number, srcBitrate: number, hevc: boolean): number {
  const [w, h] = outputSize(srcW, srcH, o.shortSide, o.aspect)
  const f = outputFps(srcFps, o.fps)
  const recommended = w * h * 30 * 0.13 * Math.pow(f / 30, 0.6) * (hevc ? 0.65 : 1)
  const scaled = srcBitrate * ((w * h) / Math.max(1, srcW * srcH)) * Math.pow(f / Math.max(1, srcFps), 0.6)
  const b = o.quality === 'original'
    ? (srcBitrate > 0 ? scaled : recommended * 1.4)
    : (srcBitrate > 0 ? Math.min(recommended, scaled) : recommended) * (o.quality === 'saver' ? 0.5 : 1)
  return b
}

/** The sound's bitrate in the estimate (bits per second), as the app's. */
const AUDIO_BITRATE = 128_000

/** The exported file's size (bytes), estimated as the app's: the video bitrate asked for plus the sound's ([audioBitrate]: the source's, which is copied; 0 without sound), over the result's length. */
export function estimatedBytes(o: ExportOptions, srcW: number, srcH: number, srcFps: number, srcBitrate: number, hevc: boolean, seconds: number, audioBitrate = AUDIO_BITRATE): number {
  return ((videoBitrate(o, srcW, srcH, srcFps, srcBitrate, hevc) + audioBitrate) * Math.max(0, seconds)) / 8
}

/** A file size as the app's export sheet says it: GB with one decimal from 1 GB, whole MB from 10, else one decimal. */
export const sizeText = (bytes: number) => (bytes >= 1e9 ? `${(bytes / 1e9).toFixed(1)} GB` : bytes >= 9.95e6 ? `${Math.round(bytes / 1e6)} MB` : `${Math.max(0.1, bytes / 1e6).toFixed(1)} MB`)

/** One quality's result: the video bitrate asked for, the estimated size, that size as a percentage of "as the original"'s, and whether it comes out the same as it (the source is already compressed below the recommended rate). The app's `QualityEstimate`. */
export type QualityEstimate = { quality: ExportQuality; bitrate: number; bytes: number; percentOfOriginal: number; sameAsOriginal: boolean }

/** Within a few percent of "as the original": no smaller file is promised. */
export const SAME_RATE = 0.97

/** The codec the export is written in: the one asked for where the browser can encode it at this size, else the other (null: neither). The worker's and the sheet's one check. */
export async function chooseCodec(codec: ExportCodec, sourceHevc: boolean, width: number, height: number, can: (c: 'avc' | 'hevc', size: { width: number; height: number }) => Promise<boolean>): Promise<'avc' | 'hevc' | null> {
  const wanted = wantedCodec(codec, sourceHevc)
  const other = wanted === 'hevc' ? 'avc' : 'hevc'
  return (await can(wanted, { width, height })) ? wanted : (await can(other, { width, height })) ? other : null
}

export const wantedCodec = (codec: ExportCodec, sourceHevc: boolean): 'avc' | 'hevc' => (codec === 'hevc' || (codec === 'same' && sourceHevc) ? 'hevc' : 'avc')

/** What each quality really gives with everything else as chosen, in the order of the choices; [seconds]: how long the result is (the source less the cuts). */
export function qualityEstimates(o: ExportOptions, srcW: number, srcH: number, srcFps: number, srcBitrate: number, hevc: boolean, seconds: number, audioBitrate = AUDIO_BITRATE): QualityEstimate[] {
  const at = (quality: ExportQuality) => ({ ...o, quality })
  const originalRate = videoBitrate(at('original'), srcW, srcH, srcFps, srcBitrate, hevc)
  const originalBytes = estimatedBytes(at('original'), srcW, srcH, srcFps, srcBitrate, hevc, seconds, audioBitrate)
  return (['original', 'high', 'saver'] as ExportQuality[]).map((quality) => {
    const bitrate = videoBitrate(at(quality), srcW, srcH, srcFps, srcBitrate, hevc)
    const bytes = estimatedBytes(at(quality), srcW, srcH, srcFps, srcBitrate, hevc, seconds, audioBitrate)
    return {
      quality, bitrate, bytes,
      percentOfOriginal: originalBytes > 0 ? Math.round((bytes * 100) / originalBytes) : 100,
      sameAsOriginal: quality !== 'original' && bitrate >= originalRate * SAME_RATE,
    }
  })
}
