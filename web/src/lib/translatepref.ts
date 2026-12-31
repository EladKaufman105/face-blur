// The language the user chose last to translate into, kept in this browser (the app's AppPrefs.translateTarget).
import { storageKey } from './channel'
import { targetLang } from './translate'

/** Null: never chosen, and nothing is chosen for them. */
export function savedTarget(): string | null {
  try { return targetLang(localStorage.getItem(storageKey('translate.to'))) ?? null } catch { return last }
}
/** For a browser that keeps nothing: the pick still holds while the page is open. */
let last: string | null = null
export function saveTarget(code: string) {
  last = code
  try { localStorage.setItem(storageKey('translate.to'), code) } catch {}
}
