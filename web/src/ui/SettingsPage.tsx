// Settings, one flat page in sections (General, Privacy and data, Templates, About). "Models" is the one sub-page (ui/Models.tsx),
// the licences and the remembered choices open over it. A full page on a phone, a centred panel on a wide screen.
import { useEffect, useRef, useState } from 'preact/hooks'
import type { ComponentType } from 'preact'
import { LANGS, lang, language, setLang, t, type Lang } from '../i18n'
import { setTheme, theme, type Theme } from '../theme'
import { BackIcon, LockIcon } from './icons'
import { TemplatesManager } from './TemplateEditor'
import { RememberedChoicesRow } from './RememberedChoices'
import { ModelsRow } from './Models'
import { BETA } from '../lib/channel'
import { BetaAboutRows, ImportFromRelease } from './Beta'
import { installed } from '../lib/share'
import { tapCounter } from '../lib/egg-taps'
import './home-en'

declare const __BUILD__: string

export const RELEASES = 'https://github.com/EladKaufman105/face-blur/releases/latest'

/** Language, light / dark mode, models, remembered choices, templates, and About. */
export function Settings({ onClose }: { onClose: () => void }) {
  // The licences open over the settings, as in the app.
  const [licences, setLicences] = useState<ComponentType<{ onClose: () => void }> | null>(null)
  // Escape with the licences open closes the licences alone (their own handler); the settings stay.
  const licencesOpen = useRef(false)
  licencesOpen.current = licences !== null
  const back = useRef<HTMLButtonElement>(null)
  // Five taps on the version open the hidden game (ui/egg/), loaded only then. Each tap plays the next note.
  const page = useRef<HTMLDivElement>(null)
  const egg = useRef<{ tap: ReturnType<typeof tapCounter>; ac: AudioContext | null; close?: () => void }>()
  egg.current ??= { tap: tapCounter(), ac: null }
  useEffect(() => () => { egg.current!.close?.(); egg.current!.ac?.close().catch(() => {}) }, [])
  const versionTap = () => {
    const e = egg.current!, { note, open } = e.tap(performance.now())
    // Inside the tap, where a browser lets sound start.
    try { e.ac ??= new AudioContext(); e.ac.resume().catch(() => {}) } catch {}
    import('./egg/game').then((m) => {
      if (!page.current) return
      m.tapNote(e.ac, note)
      if (!open) return
      // The game takes the sound over, and lets it go when it closes.
      const ac = e.ac
      e.ac = null
      e.close = m.openEgg({ ac, under: page.current, onClose: () => { e.close = undefined } })
    }).catch(() => {})
  }
  useEffect(() => {
    // Focus goes into the page and returns to what opened it.
    const from = document.activeElement
    back.current?.focus({ preventScroll: true })
    const key = (e: KeyboardEvent) => { if (e.key === 'Escape' && !licencesOpen.current && !document.querySelector('.models-sheet, .import-sheet')) onClose() }
    addEventListener('keydown', key)
    return () => {
      removeEventListener('keydown', key)
      if (from instanceof HTMLElement && from.isConnected) { try { from.focus({ preventScroll: true }) } catch {} }
    }
  }, [])
  const themes: [Theme, string][] = [['dark', t('כהה')], ['light', t('בהיר')], ['system', t('לפי המכשיר')]]
  return (
    <div ref={page} class="page-back settings-back" onClick={(e) => { if (e.target === e.currentTarget) onClose() }}>
      <div class="page settings-sheet" role="dialog" aria-modal="true" aria-label={t('הגדרות')}>
        <div class="page-bar">
          <button ref={back} class="icon-btn settings-close" aria-label={t('חזרה')} title={t('חזרה')} onClick={onClose}><span class="flip"><BackIcon /></span></button>
          <h2 class="grow sheet-title">{t('הגדרות')}</h2>
        </div>
        <div class="page-body sheet-body settings-body">
          <section class="set-sec" aria-labelledby="set-general">
            <h3 class="set-h" id="set-general">{t('כללי')}</h3>
            <h4 class="caption">{t('שפה')}</h4>
            <div class="seg lang-seg" role="radiogroup" aria-label={t('שפה')}>
              {(Object.keys(LANGS) as Lang[]).map((l) => (
                <button class={lang.value === l ? 'on' : ''} role="radio" aria-checked={lang.value === l} lang={l} onClick={() => setLang(l)}>{LANGS[l].name}</button>
              ))}
            </div>
            <h4 class="caption">{t('מצב תצוגה')}</h4>
            <div class="seg theme-seg" role="radiogroup" aria-label={t('מצב תצוגה')}>
              {themes.map(([v, label]) => (
                <button class={theme.value === v ? 'on' : ''} role="radio" aria-checked={theme.value === v} onClick={() => setTheme(v)}>{label}</button>
              ))}
            </div>
          </section>
          <section class="set-sec" aria-labelledby="set-data">
            <h3 class="set-h" id="set-data">{t('נתונים ופרטיות')}</h3>
            <div class="set-list">
              <ModelsRow />
              <RememberedChoicesRow />
              <a class="settings-row privacy-row" href={language().privacy} target="_blank" rel="noopener">
                <span class="grow">
                  <strong>{t('מדיניות פרטיות')}</strong>
                  <span class="small muted">{t('מה נשמר במכשיר ומה נשלח ברשת')}</span>
                </span>
                <span class="muted flip" aria-hidden="true">›</span>
              </a>
              {BETA && <ImportFromRelease onDone={() => dispatchEvent(new Event('onit:projects'))} />}
            </div>
          </section>
          <section class="set-sec" aria-labelledby="set-templates">
            <TemplatesManager headingId="set-templates" />
          </section>
          <section class="set-sec" aria-labelledby="set-about">
            <h3 class="set-h" id="set-about">{t('אודות ONIT')}</h3>
            {(installed() || matchMedia('(pointer: coarse)').matches) && <p class="small muted share-hint">{installed() ? t('אפשר גם לשתף סרטון מהגלריה ישירות לאפליקציה') : t('אחרי הוספת האתר למסך הבית אפשר לשתף אליו סרטונים ישירות מהגלריה.')}</p>}
            <div class="set-list">
              {BETA && <BetaAboutRows />}
              <button class="settings-row licences-row" onClick={() => { import('./Licences').then((m) => setLicences(() => m.Licences)) }}>
                <span class="grow">
                  <strong>{t('רישיונות קוד פתוח')}</strong>
                  <span class="small muted">{t('המודלים, הספריות והגופנים ש-ONIT בנוי מהם')}</span>
                </span>
                <span class="muted flip" aria-hidden="true">›</span>
              </button>
              <a class="settings-row about-link" href={RELEASES} target="_blank" rel="noopener">
                <span class="grow"><strong>{t('האפליקציה המלאה לאנדרואיד')}</strong></span>
              </a>
              <a class="settings-row about-link" href="home/">
                <span class="grow"><strong>{t('על ONIT')}</strong></span>
              </a>
              <div class="settings-row about-version" onClick={versionTap}>
                <span class="grow"><strong>{t('גרסת ווב')}</strong></span>
                <bdi dir="ltr" class="num muted">2.0 ({__BUILD__})</bdi>
              </div>
            </div>
          </section>
          <p class="privacy-line settings-privacy"><LockIcon size={16} /> {t('הסרטונים שלך מעובדים על המכשיר ולא עולים לרשת.')}</p>
        </div>
        {licences && (() => { const L = licences; return <L onClose={() => setLicences(null)} /> })()}
      </div>
    </div>
  )
}
