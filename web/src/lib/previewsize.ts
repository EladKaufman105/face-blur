/** The preview's long side, at most (a 4K frame is never drawn on canvases of its own size). */
export const PREVIEW_MAX = 1280
/** ...and at least (a small box still shows the faces' shapes). */
export const PREVIEW_MIN = 640
/** The picture is drawn at no more than this many pixels for each CSS pixel it fills: an iPhone's 3x screen would make it a canvas of 2.25x the pixels for no sharper a preview. */
export const PREVIEW_DPR = 2
const STEP = 160

/**
 * The long side (px) the preview's canvases are drawn at: what the picture fills on the screen ([cssLong] CSS px, its longer side) at no more than
 * [PREVIEW_DPR] pixels each, in steps of 160 so a resize does not redraw for every pixel, between [PREVIEW_MIN] and [PREVIEW_MAX]. Unknown (not measured yet): the maximum.
 */
export function previewSide(cssLong: number, dpr: number): number {
  if (!(cssLong > 0)) return PREVIEW_MAX
  const want = cssLong * Math.min(Math.max(dpr || 1, 1), PREVIEW_DPR)
  return Math.max(PREVIEW_MIN, Math.min(PREVIEW_MAX, Math.ceil(want / STEP) * STEP))
}
