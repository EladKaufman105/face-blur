// The export sheet's words about the chosen quality, true for the video at hand (the app's `qualityLine`, `sameText` and
// `qualityNoteText`; tests/quality.cjs and the app's QualityTextTest have the same table). Pure: [t] is passed in.
import { cropFraction, ASPECT_RATIO } from './camera.ts'
import { MIN_BITRATE, SAME_RATE, outputFps, outputSize, rawBitrate, sizeText, videoBitrate, type ExportOptions, type ExportQuality, type QualityEstimate } from './exportopts.ts'

type T = (s: string, ...args: (string | number)[]) => string

export type TextInput = {
  o: ExportOptions
  srcW: number
  srcH: number
  srcFps: number
  /** The source's video bitrate (0: unknown). */
  srcBitrate: number
  sourceHevc: boolean
  /** The export comes out in HEVC (the browser's own answer, not only the choice). */
  hevc: boolean
  /** Parts are cut out: the result is shorter than the source. */
  cut: boolean
}

export type QualityCase = 'plain' | 'scaled' | 'otherCodec' | 'unknown' | 'floor'

const ltr = (s: string) => `\u2066${s}\u2069`

/** Whether what comes out differs from the source in more than its compression: its size is then not compared with "the original". */
export const changesTheSource = (x: TextInput) =>
  Math.min(...outputSize(x.srcW, x.srcH, x.o.shortSide, x.o.aspect)) < Math.min(x.srcW, x.srcH) - 1 ||
  outputFps(x.srcFps, x.o.fps) < x.srcFps - 0.5 || x.o.aspect !== 'original' || x.cut || x.hevc !== x.sourceHevc

/** Whether "as the original" is the source's own file in all but name, so the others may be compared with "the original". */
export const comparesWithSource = (x: TextInput) => !changesTheSource(x) && x.srcBitrate > 0 &&
  Math.abs(videoBitrate({ ...x.o, quality: 'original' }, x.srcW, x.srcH, x.srcFps, x.srcBitrate, x.hevc) - x.srcBitrate) <= x.srcBitrate * (1 - SAME_RATE)

export function qualityCase(x: TextInput): QualityCase {
  const args = [x.o, x.srcW, x.srcH, x.srcFps, x.srcBitrate, x.hevc] as const
  if (rawBitrate(...args) < MIN_BITRATE) return 'floor'
  if (x.srcBitrate <= 0 && x.o.quality !== 'saver') return 'unknown'
  if (x.o.quality !== 'original') return 'plain'
  if (videoBitrate(...args) < x.srcBitrate * SAME_RATE) return 'scaled'
  return x.sourceHevc && !x.hevc ? 'otherCodec' : 'plain'
}

/** What a quality does; [same]: it comes out as the original, so what it would do is not said. */
export function qualityNoteText(t: T, quality: ExportQuality, kind: QualityCase, same: boolean): string {
  const what = same ? null
    : kind === 'floor' ? t('זה הקצב הנמוך ביותר שמקודדים בו.')
    : kind === 'unknown' ? (quality === 'original' ? t('קצב המקור לא ידוע, אז נבחר קצב גבוה.') : t('קצב המקור לא ידוע, אז נבחר קצב מומלץ.'))
    : kind === 'scaled' ? t('קצב המקור, מוקטן לפי הגודל ומספר הפריימים.')
    : kind === 'otherCodec' ? t('דוחס בקצב של המקור.')
    : quality === 'original' ? t('דוחס בקצב של המקור, כך שהאיכות כמעט זהה.')
    : quality === 'high' ? t('אם הסרטון המקורי כבד, הוא נדחס יותר והקובץ קטן יותר.')
    : t('חצי מהקצב של "גבוהה": פרטים קטנים ותנועה מהירה עלולים להיראות פחות חדים.')
  return [what, t('הרזולוציה לא משתנה כאן, היא נבחרת למעלה.')].filter(Boolean).join(' ')
}

/** The chosen quality in real numbers: "2160p as the source · 10.5 Mbps · about 64 MB (half the original)". */
export function qualityLine(t: T, x: TextInput, chosen: QualityEstimate): string {
  const [w, h] = outputSize(x.srcW, x.srcH, x.o.shortSide, x.o.aspect)
  const short = Math.min(w, h)
  const source = Math.min(x.srcW, x.srcH)
  const fps = outputFps(x.srcFps, x.o.fps)
  const size = t('בערך %s', ltr(sizeText(chosen.bytes)))
  const half = chosen.percentOfOriginal >= 45 && chosen.percentOfOriginal <= 55
  // "The original" is said only of the source's own file: else it is the "as the original" option, by its name.
  const ofSource = comparesWithSource(x)
  const compared = chosen.quality === 'original' || chosen.sameAsOriginal ? null
    : half ? (ofSource ? t('חצי מהמקור') : t('חצי מ"כמו המקור"'))
    : (ofSource ? t('%d%% מהמקור', chosen.percentOfOriginal) : t('%d%% מ"כמו המקור"', chosen.percentOfOriginal)).replace('%%', '%')
  const [cw, ch] = cropFraction(x.srcW, x.srcH, ASPECT_RATIO[x.o.aspect])
  return [
    short < source - 1 ? t('%s (במקור %s)', ltr(`${short}p`), ltr(`${source}p`))
      // Cropped with the short side kept: not the source's picture.
      : cw < 0.999 || ch < 0.999 ? ltr(`${short}p`)
      : t('%s כמו במקור', ltr(`${short}p`)),
    fps < x.srcFps - 0.5 ? ltr(`${Math.round(fps)} fps`) : null,
    ltr(`${(chosen.bitrate / 1e6).toFixed(1)} Mbps`),
    // The percentage stays with its next word when the line wraps.
    compared ? `${size} (${compared.replace('% ', '%\u00a0')})` : size,
  ].filter(Boolean).join(' · ')
}

/** Said when a quality comes out as "as the original" does. */
export const sameText = (t: T, x: TextInput) =>
  comparesWithSource(x) ? t('הסרטון כבר דחוס, אז אין הבדל מהמקור') : t('הסרטון כבר דחוס, אז אין הבדל מ"כמו המקור"')
