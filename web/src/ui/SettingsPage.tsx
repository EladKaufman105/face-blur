// Settings, one flat page in sections (General, Editor, Privacy and data, Templates, About). "Models" is the one sub-page (ui/Models.tsx),
// the licences and the remembered choices open over it. A full page on a phone, a centred panel on a wide screen.
import { useEffect, useRef, useState } from 'preact/hooks'
import type { ComponentType } from 'preact'
import { lang, setLang, t } from '../i18n'
import { palette, PALETTES, setPalette, setTheme, theme, type Theme } from '../theme'
import { BackIcon, CheckIcon, LockIcon } from './icons'
import { SwitchRow } from './EditorTabs'
import { setSheetFlag, sheetFlag } from '../lib/sheet'
import { TemplatesManager } from './TemplateEditor'
import { RememberedChoicesRow } from './RememberedChoices'
import { ModelsRow } from './Models'
import { BETA } from '../lib/channel'
import { BetaAboutRows, ImportFromRelease } from './Beta'
import { installed } from '../lib/share'
import './home-en'

declare const __BUILD__: string

export const RELEASES = 'https://github.com/EladKaufman105/face-blur/releases/latest'

/** The phone editor's new layout (the tool sheet): on in the beta, off in the release; this turns it off or on (from the next video opened). */
function SheetSwitch() {
  const [on, setOn] = useState(sheetFlag)
  return <SwitchRow cls="sheet-switch" title={t('עורך חדש בטלפון')} text={t('לוח כלים שמשנה את גודלו, ועל המסך תמיד הסרטון וציר הזמן. כבו כדי לחזור לעורך הקודם. נכנס לתוקף כשפותחים סרטון.')} on={on} onChange={(v) => { setSheetFlag(v); setOn(v) }} />
}

/** Language, light / dark mode and the color palette, the editor's switch, models, remembered choices, templates, and About. */
export function Settings({ onClose }: { onClose: () => void }) {
  // The licences open over the settings, as in the app.
  const [licences, setLicences] = useState<ComponentType<{ onClose: () => void }> | null>(null)
  // Escape with the licences open closes the licences alone (their own handler); the settings stay.
  const licencesOpen = useRef(false)
  licencesOpen.current = licences !== null
  const back = useRef<HTMLButtonElement>(null)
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
    <div class="page-back settings-back" onClick={(e) => { if (e.target === e.currentTarget) onClose() }}>
      <div class="page settings-sheet" role="dialog" aria-modal="true" aria-label={t('הגדרות')}>
        <div class="page-bar">
          <button ref={back} class="icon-btn settings-close" aria-label={t('חזרה')} title={t('חזרה')} onClick={onClose}><span class="flip"><BackIcon /></span></button>
          <h2 class="grow sheet-title">{t('הגדרות')}</h2>
        </div>
        <div class="page-body sheet-body settings-body">
          <section class="set-sec" aria-labelledby="set-general">
            <h3 class="set-h" id="set-general">{t('כללי')}</h3>
            <h4 class="caption">{t('שפה')}</h4>
            <div class="seg seg2 lang-seg" role="radiogroup" aria-label={t('שפה')}>
              {([['he', 'עברית'], ['en', 'English']] as const).map(([l, label]) => (
                <button class={lang.value === l ? 'on' : ''} role="radio" aria-checked={lang.value === l} lang={l} onClick={() => setLang(l)}>{label}</button>
              ))}
            </div>
            <h4 class="caption">{t('מצב תצוגה')}</h4>
            <div class="seg theme-seg" role="radiogroup" aria-label={t('מצב תצוגה')}>
              {themes.map(([v, label]) => (
                <button class={theme.value === v ? 'on' : ''} role="radio" aria-checked={theme.value === v} onClick={() => setTheme(v)}>{label}</button>
              ))}
            </div>
            <h4 class="caption">{t('ערכת צבעים')}</h4>
            <div class="palettes" role="radiogroup" aria-label={t('ערכת צבעים')}>
              {PALETTES.map(([p, label, fill]) => (
                <button class={'palette' + (palette.value === p ? ' on' : '')} role="radio" aria-checked={palette.value === p} data-p={p} onClick={() => setPalette(p)}>
                  <span class="palette-dot" style={{ background: fill }}>{palette.value === p && <CheckIcon size={18} />}</span>
                  <span>{p === 'onit' ? label : t(label)}</span>
                </button>
              ))}
            </div>
          </section>
          <section class="set-sec" aria-labelledby="set-editor">
            <h3 class="set-h" id="set-editor">{t('עורך')}</h3>
            <SheetSwitch />
          </section>
          <section class="set-sec" aria-labelledby="set-data">
            <h3 class="set-h" id="set-data">{t('נתונים ופרטיות')}</h3>
            <div class="set-list">
              <ModelsRow />
              <RememberedChoicesRow />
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
              <div class="settings-row about-version">
                <span class="grow"><strong>{t('גרסת ווב')}</strong></span>
                <bdi dir="ltr" class="num muted">2.0 ({__BUILD__})</bdi>
              </div>
            </div>
          </section>
          <p class="privacy-line settings-privacy"><LockIcon size={16} /> {t('הכל מעובד על המכשיר. שום דבר לא עולה לרשת.')}</p>
        </div>
        {licences && (() => { const L = licences; return <L onClose={() => setLicences(null)} /> })()}
      </div>
    </div>
  )
}
