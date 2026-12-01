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
