// The user's rule for mobile data, the app's NetworkRule / NetworkPolicy, as pure functions (no browser: tests/netrule.cjs checks them).
// lib/modeldl.ts uses them for the models' downloads and for keeping the app offline.

/** The network now: none, a metered one (mobile data, or the browser's "save data"), or an unmetered one (Wi-Fi; also what a browser that can't tell is taken for). */
export type Net = 'none' | 'metered' | 'unmetered'
/** What to do with a download, now. */
export type Decision = 'start' | 'ask' | 'wait-wifi' | 'wait-net'
export type Rule = { wifiOnly: boolean; askOverMb: number }
/** The sizes the person picks from (0: always ask on mobile data), as the app's. */
export const RULE_CHOICES_MB = [0, 25, 50, 100, 250]
export const DEFAULT_RULE: Rule = { wifiOnly: false, askOverMb: 50 }

/** A size is known (not the "unknown yet" of a status that hasn't come: infinity). */
export const sizeKnown = (bytes: number) => Number.isFinite(bytes)

/** The app's NetworkPolicy.decide, as it is. An unknown size (infinity) is over any limit: on mobile data it asks or waits, never starts. */
export function decide(rule: Rule, net: Net, bytes: number, o: { mobileOk?: boolean; asking?: boolean; wifiWait?: boolean } = {}): Decision {
  if (net === 'none') return 'wait-net'
  if (net === 'unmetered') return 'start'
  if (o.mobileOk) return 'start'
  if (o.wifiWait) return 'wait-wifi'
  if (rule.wifiOnly) return 'wait-wifi'
  if (bytes <= rule.askOverMb * 1e6 && rule.askOverMb > 0) return 'start'
  return o.asking ? 'ask' : 'wait-wifi'
}

