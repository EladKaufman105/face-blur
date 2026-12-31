// The version row's taps (Settings), which open the hidden game (ui/egg/game.ts, loaded only then). Kept apart from the game's
// rules so only these few lines are in the page's first download. Pure. The app's copy is in ui/egg/EggLogic.kt.

/** Taps on the version that open the game, all within [TAP_WINDOW] ms. */
export const TAPS = 5
export const TAP_WINDOW = 4000

/** Which note to play (0 to 4) and whether this tap opens the game. */
export function tapCounter() {
  let times: number[] = []
  return (now: number): { note: number; open: boolean } => {
    times = times.filter((x) => now - x < TAP_WINDOW)
    times.push(now)
    const note = times.length - 1
    const open = times.length >= TAPS
    if (open) times = []
    return { note, open }
  }
}
