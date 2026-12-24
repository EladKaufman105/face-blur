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

/**
 * Which of the alerts still waiting to be brought into view is brought now (`waiting`: their places in the strip). A privacy gate (`strong`) ranks
 * before anything else, and a gate that is waiting is not lost to a plain alert that arrives before its turn; among equals the topmost goes first.
 * -1 when none is waiting.
 */
export function pickBring(waiting: number[], strong: boolean[]): number {
  let best = -1
  for (const n of waiting) {
    if (n < 0 || n >= strong.length) continue
    if (best < 0 || (strong[n] && !strong[best]) || (strong[n] === strong[best] && n < best)) best = n
  }
  return best
}

/**
 * The privacy gates that moving the strip by `delta` (the content moves up by it) takes some of out of view, for `moved` (the one that is being brought; it is
 * not counted). `gates` holds each alert's box (null: not a gate). They are told, to be brought back when what pushed them out goes away.
 */
export function pushedOut(gates: (StripBox | null)[], moved: number, delta: number, vpH: number): number[] {
  const out: number[] = []
  gates.forEach((g, n) => {
    if (!g || n === moved) return
    const now = visible(g, vpH)
    if (now > 0 && visible({ top: g.top - delta, bottom: g.bottom - delta }, vpH) < now - 1) out.push(n)
  })
  return out
}

/**
 * The arrivals waiting to be brought into view after the alerts changed (`keys`, by alert; `old`: the keys before; `pending`: those still waiting from before;
 * `strong`: which are privacy gates; `displaced`: the gates an arriving gate pushed out of view). What waits is kept (a gate is not lost to a plain alert
 * that comes in before its turn), what came in is added, and when alerts only went away the first gate that was pushed out of view comes back.
 */
export function nextQueue(pending: string[], old: string[], keys: string[], strong: boolean[], displaced: ReadonlySet<string>): string[] {
  const queue = pending.filter((k) => keys.includes(k))
  for (const k of keys) if (!old.includes(k) && !queue.includes(k)) queue.push(k)
  if (queue.length === 0 && old.some((k) => !keys.includes(k))) {
    const n = keys.findIndex((k, j) => strong[j] && displaced.has(k))
    if (n >= 0) queue.push(keys[n])
  }
  return queue
}
