// The language the user chose last to translate into, kept in this browser (the app's AppPrefs.translateTarget).
import { storageKey } from './channel'
import { targetLang } from './translate'

/** Null: never chosen, and nothing is chosen for them. */
export function savedTarget(): string | null {
  try { return targetLang(localStorage.getItem(storageKey('translate.to'))) ?? null } catch { return null }
}
export function saveTarget(code: string) {
  try { localStorage.setItem(storageKey('translate.to'), code) } catch {}
}
