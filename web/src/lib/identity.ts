import { decide } from './netrule'
import { net, rule } from './modeldl'
// The person's choice about grouping the faces of one person (the face model, 38.7 MB, fetched once): 'on' (asked and agreed), 'off'
// (asked and declined), or null (never asked). The model is never fetched without 'on'. Kept in this browser only.
const KEY = 'onit.identity'

/** The model's download size, shown where it is asked for (SFace, shared/model-registry.json: 38,696,353 bytes). */
export const IDENTITY_BYTES = 38_696_353

export function identityChoice(): 'on' | 'off' | null {
  try {
    const v = localStorage.getItem(KEY)
    return v === 'on' || v === 'off' ? v : null
  } catch {
    return null
  }
}

export function setIdentityChoice(v: 'on' | 'off') {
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
