/**
 * The alert strip's rule for what may move it (the app's `AlertStrip.kt` has the same): an alert that is not a privacy gate must not take
 * any of a gate out of view. All numbers are relative to the strip's top; `vpH` is the strip's height.
 */
export type StripBox = { top: number; bottom: number }

/** How much of a box is in view in a strip `vpH` high. */
export const visible = (b: StripBox, vpH: number): number => Math.max(0, Math.min(b.bottom, vpH) - Math.max(b.top, 0))

/** Whether the strip may move by `delta` (the content moves up by it) for what is not a gate: no gate that is in view at all ends up less in view. */
export function gatesStayVisible(gates: StripBox[], delta: number, vpH: number): boolean {
  for (const g of gates) {
    const now = visible(g, vpH)
    if (now > 0 && visible({ top: g.top - delta, bottom: g.bottom - delta }, vpH) < now - 1) return false
  }
  return true
}
