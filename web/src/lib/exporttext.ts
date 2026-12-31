// The words about a quality: that it makes no difference for the video at hand (the export sheet) and what it does (the template
// editor): the app's `sameText` and `qualityNoteText`; tests/quality.cjs and the app's QualityTextTest have the same table. Pure: [t] is passed in.
import { SAME_RATE, outputFps, outputSize, videoBitrate, type ExportOptions, type ExportQuality } from './exportopts.ts'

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

/** Whether what comes out differs from the source in more than its compression: its size is then not compared with "the original". */
export const changesTheSource = (x: TextInput) =>
  Math.min(...outputSize(x.srcW, x.srcH, x.o.shortSide, x.o.aspect)) < Math.min(x.srcW, x.srcH) - 1 ||
  outputFps(x.srcFps, x.o.fps) < x.srcFps - 0.5 || x.o.aspect !== 'original' || x.cut || x.hevc !== x.sourceHevc

/** Whether "as the original" is the source's own file in all but name, so the others may be compared with "the original". */
export const comparesWithSource = (x: TextInput) => !changesTheSource(x) && x.srcBitrate > 0 &&
  Math.abs(videoBitrate({ ...x.o, quality: 'original' }, x.srcW, x.srcH, x.srcFps, x.srcBitrate, x.hevc) - x.srcBitrate) <= x.srcBitrate * (1 - SAME_RATE)

/** What a quality does (the template editor); [scaled]: "as the original" with a smaller picture, fewer frames or another shape. */
export function qualityNoteText(t: T, quality: ExportQuality, scaled = false): string {
  const what = quality === 'original' ? (scaled ? t('קצב המקור, מוקטן לפי הגודל ומספר הפריימים.') : t('דוחס בקצב של המקור, כך שהאיכות כמעט זהה.'))
    : quality === 'high' ? t('אם הסרטון המקורי כבד, הוא נדחס יותר והקובץ קטן יותר.')
    : t('חצי מהקצב של "מאוזנת": פרטים קטנים ותנועה מהירה עלולים להיראות פחות חדים.')
  return `${what} ${t('הרזולוציה לא משתנה כאן, היא נבחרת למעלה.')}`
}

/** Said when a quality comes out as "as the original" does. */
export const sameText = (t: T, x: TextInput) =>
  comparesWithSource(x) ? t('הסרטון כבר דחוס, אז אין הבדל מהמקור') : t('הסרטון כבר דחוס, אז אין הבדל מ"כמו המקור"')
