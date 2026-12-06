// One licence's notice and, on request, its full text (served by this site itself): the Open-source licences screen's detail,
// and the per-model licence in Settings > Models.
import { useEffect, useState } from 'preact/hooks'
import { addEnglish, t } from '../i18n'
import { loadText, type LicenceEntry } from '../lib/licences'

addEnglish({
  'הצג את הרישיון המלא': 'Show the full licence',
  'הסתר את הרישיון המלא': 'Hide the full licence',
  'מקור המידע': 'Source',
  'הנוסח המלא של התנאים נמצא בכתובת המקור.': 'The full text of the terms is at the source address.',
  'נוסח הרישיון לא נמצא באתר.': 'The licence text isn’t on the site.',
})

/** The notice shown above the terms: copyright line, licence name, and the change note. */
function header(e: LicenceEntry) {
  const i = e.info
  return [i.copyright, i.licence, i.note].filter(Boolean).join('\n')
}

export function Detail({ e }: { e: LicenceEntry }) {
  const [open, setOpen] = useState(false)
  const [text, setText] = useState<string | null>(null)
  const i = e.info
  useEffect(() => {
    if (!open || text !== null || !i.licenceFile) return
    loadText(i.licenceFile).then(setText, () => setText(''))
  }, [open])
  return (
    <div class="licence-detail">
      <h3 class="licence-name">{i.title}</h3>
      {/* The notice and the terms are the upstream's own (English) wording: shown as written, left to right. */}
      <pre class="licence-notice" dir="ltr">{header(e)}</pre>
      {i.source && <div class="small muted">{t('מקור המידע')}: <bdi dir="ltr">{i.source}</bdi></div>}
      {i.licenceFile ? (
        <>
          <button class="btn tonal small-btn licence-toggle" onClick={() => setOpen(!open)} aria-expanded={open}>{open ? t('הסתר את הרישיון המלא') : t('הצג את הרישיון המלא')}</button>
          {open && text === '' && <p class="small licence-missing">{t('נוסח הרישיון לא נמצא באתר.')}</p>}
          {open && text && <pre class="licence-text" dir="ltr">{text.trim()}</pre>}
        </>
      ) : (
        <p class="small muted">{t('הנוסח המלא של התנאים נמצא בכתובת המקור.')}</p>
      )}
    </div>
  )
}

