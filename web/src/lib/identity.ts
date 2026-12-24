import { decide } from './netrule'
import { signal } from '@preact/signals'
import { net, rule } from './modeldl'
// Grouping the faces of one person is part of face detection: on unless the person turned it off (Settings > Models). The stored value:
// 'off' (turned off or declined before: stays off), 'on', or null (never chosen: on). The model (SFace, 38.7 MB, fetched once beside the
// face models) is never fetched when it is off. Kept in this browser only.
const KEY = 'onit.identity'

/** The model's download size, shown where it is asked for (SFace, shared/model-registry.json: 38,696,353 bytes). */
export const IDENTITY_BYTES = 38_696_353

const read = (): 'on' | 'off' | null => {
  try {
    const v = localStorage.getItem(KEY)
    return v === 'on' || v === 'off' ? v : null
  } catch {
    return null
  }
}
/** The choice as a signal: a run's watch (lib/templaterun.ts) sees the Settings switch turned off while it goes. */
const choice = signal(read())
export const identityChoice = (): 'on' | 'off' | null => choice.value

/** Automatic grouping is on: the person did not turn it off (never chosen counts as on). */
export const identityWanted = () => identityChoice() !== 'off'

export function setIdentityChoice(v: 'on' | 'off') {
  choice.value = v
  try { localStorage.setItem(KEY, v) } catch { /* the choice lasts until the page is closed */ }
}

/**
 * Whether the model may be fetched now under the person's rule for mobile data (the Models settings' rule, as every model download):
 * false only when the rule says Wi-Fi only (or over its limit with no tap) and the network is metered. An explicit tap on the button,
 * with the size shown, is the yes for a size over the limit; offline is let through (a model the browser kept still loads).
 */
export function mayFetchIdentity(tapped: boolean): boolean {
  const d = decide(rule.value, net.value, IDENTITY_BYTES, { asking: tapped })
  return d === 'start' || d === 'wait-net' || (tapped && d === 'ask')
}

/**
 * Whether the faces may be grouped into people by themselves now: automatic grouping is on, the network is there (offline waits like
 * Wi-Fi only: it is tried again when the network returns) and the mobile-data rule lets the model be fetched. Asked again when the
 * model is about to be fetched, and watched while a grouping runs. When it is not, detection runs without grouping, exactly as it did before, and the Faces panel says why.
 */
export const groupWithDetection = () => identityWanted() && net.value !== 'none' && mayFetchIdentity(false)
