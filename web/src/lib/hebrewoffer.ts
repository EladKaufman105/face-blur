// The offer of the Hebrew model (ivrit.ai) in Subtitles > Create: when the speech is Hebrew and the phone's default model
// (a small multilingual Whisper) is what would run, a card says the Hebrew model is much more accurate, what it weighs, and
// offers it. "Use the Hebrew model" downloads it with the same pack download Settings > Models uses (lib/modeldl.ts, the same
// cache), and then chooses it; "Not now" hides the card for 14 days (or until Settings > Models is opened). The app does
// the same (app/.../subs/HebrewOffer.kt).
import { effect, signal } from '@preact/signals'
import { storageKey } from './channel'
import { cancel, jobs, question, request, type Job } from './modeldl'
import { ivritOnDevice, packPlan, setHebrewModel } from './speech'

export const SNOOZE_DAYS = 14
const DAY_MS = 86_400_000
const KEY = () => storageKey('subs.hebOfferUntil')

/** What the card needs to decide whether to show. */
export interface OfferState {
  /** The language the speech resolves to is Hebrew (chosen, or "Automatic" in the Hebrew app). */
  hebrew: boolean
  /** The Hebrew model is in the browser. */
  downloaded: boolean
  /** The Hebrew model is the one this run would use. */
  selected: boolean
  /** The card's own download of it is queued, running, waiting or has just failed (the card then shows that, whatever "Not now" said). A download from Settings > Models is not that. */
  inProgress: boolean
  /** "Not now" hides the card until this time (ms since 1970; 0: never said). */
  snoozedUntil: number
  now: number
}

/** Whether the card shows. */
export function showOffer(s: OfferState): boolean {
  if (!s.hebrew || s.downloaded || s.selected) return false
  return s.inProgress || s.snoozedUntil <= s.now
}

/** When "Not now" said at [now] ends. */
export const snoozeEnd = (now: number) => now + SNOOZE_DAYS * DAY_MS

const readUntil = (): number => { try { return Number(localStorage.getItem(KEY())) || 0 } catch { return 0 } }
/** "Not now": the card is hidden until then (kept per channel). */
export const snoozedUntil = signal<number>(readUntil())
export function snoozeOffer(now = Date.now()) {
  snoozedUntil.value = snoozeEnd(now)
  try { localStorage.setItem(KEY(), String(snoozedUntil.value)) } catch {}
}
/** Opening Settings > Models shows the card again (the person is looking at the model there). */
export function clearSnooze() {
  snoozedUntil.value = 0
  try { localStorage.removeItem(KEY()) } catch {}
}

/** The Hebrew pack's download, as the card shows it. */
export const hebrewJob = (): Job | undefined => jobs.value.ivrit
/** The Hebrew model's download size in bytes: what the pack downloads on this device (its files at the pinned commit, as the Hub lists them). */
export const hebrewBytes = () => packPlan('ivrit').bytes

/** "Use the Hebrew model" was tapped: it is chosen (for Hebrew only) as soon as it is on the device. */
export const wantHebrew = signal(false)
export function useHebrewModel() {
  // The request first: a retry after a failure must not see the old failed job as the end of this try.
  request(['ivrit'])
  wantHebrew.value = true
}
/** Cancel on the card (or "Not now" after a failure): the download ends, and the current model stays. */
export function giveUpHebrew() {
  wantHebrew.value = false
  cancel('ivrit')
}
let seenWork = false
effect(() => {
  const j = jobs.value.ivrit
  const asking = !!question.value?.keys.includes('ivrit')
  if (!wantHebrew.value) { seenWork = false; return }
  if (ivritOnDevice.value) {
    wantHebrew.value = false
    seenWork = false
    // Hebrew only: fast / better quality for the other languages are not touched.
    setHebrewModel(true)
    return
  }
  if (j?.kind === 'failed') { wantHebrew.value = false; seenWork = false; return }
  if (j || asking) { seenWork = true; return }
  // It was queued or asked about and now is neither (cancelled here or in Settings > Models, or the mobile-data question dismissed):
  // the wish ends, so a later download from Settings does not switch the model by itself.
  if (seenWork) { wantHebrew.value = false; seenWork = false }
})
