// "Open-source licences": the models, libraries and fonts ONIT is made of, each with its licence; a tap
// opens its notice and, on request, the full text (served by this site itself). Reached from
// the footer, as the app's Settings entry.
import { useEffect, useState } from 'preact/hooks'
import { addEnglish, t } from '../i18n'
import { loadEntries, type LicenceEntry } from '../lib/licences'
import { Detail } from './LicenceDetail'
import { ArticleIcon, BackIcon, ChevronRightIcon, CloseIcon } from './icons'

addEnglish({
  'רישיונות קוד פתוח': 'Open-source licences',
  'המודלים, הספריות והגופנים ש-ONIT בנוי מהם. נוסחי הרישיונות המלאים מוצגים כאן, והם חלק מהאתר.': 'The models, libraries and fonts ONIT is made of. The full licence texts are shown here and are part of the site.',
  'מודלים': 'Models',
  'ספריות': 'Libraries',
  'גופנים': 'Fonts',
  'לא הצלחתי לטעון את רשימת הרישיונות.': 'Couldn’t load the list of licences.',
})

function Section({ title, items, onOpen }: { title: string; items: LicenceEntry[]; onOpen: (e: LicenceEntry) => void }) {
  if (!items.length) return null
  return (
    <>
      <h4 class="caption">{title}</h4>
      <div class="mc">
        {items.map((e) => (
          <button class="licence-row" data-id={e.id} onClick={() => onOpen(e)}>
            <span class="row-ic"><ArticleIcon size={24} /></span>
            <span class="licence-names">
              <span class="licence-title">{e.info.title}</span>
              <bdi dir="ltr" class="small muted">{e.info.licence}</bdi>
            </span>
            <span class="muted flip chev"><ChevronRightIcon /></span>
          </button>
        ))}
      </div>
    </>
  )
}

export function Licences({ onClose }: { onClose: () => void }) {
  const [entries, setEntries] = useState<LicenceEntry[] | null>(null)
  const [failed, setFailed] = useState(false)
  const [open, setOpen] = useState<LicenceEntry | null>(null)
  useEffect(() => {
    loadEntries().then(setEntries, () => setFailed(true))
    const key = (e: KeyboardEvent) => { if (e.key === 'Escape') onClose() }
    addEventListener('keydown', key)
    return () => removeEventListener('keydown', key)
  }, [])
  const of = (k: LicenceEntry['kind']) => (entries ?? []).filter((e) => e.kind === k)
  return (
    <div class="sheet-back" onClick={(e) => { if (e.target === e.currentTarget) onClose() }}>
      <div class="sheet licences-sheet" role="dialog" aria-modal="true" aria-label={t('רישיונות קוד פתוח')}>
        <div class="row">
          {open && <button class="icon-btn" aria-label={t('חזרה')} onClick={() => setOpen(null)}><BackIcon /></button>}
          <h2 class="grow sheet-title">{t('רישיונות קוד פתוח')}</h2>
          <button class="icon-btn" aria-label={t('סגור')} onClick={onClose}><CloseIcon /></button>
        </div>
        <div class="sheet-body">
          {open ? <Detail e={open} /> : (
            <>
              <p class="small muted" style="margin:0">{t('המודלים, הספריות והגופנים ש-ONIT בנוי מהם. נוסחי הרישיונות המלאים מוצגים כאן, והם חלק מהאתר.')}</p>
              {failed && <p class="small licence-missing">{t('לא הצלחתי לטעון את רשימת הרישיונות.')}</p>}
              <Section title={t('מודלים')} items={of('model')} onOpen={setOpen} />
              <Section title={t('ספריות')} items={of('library')} onOpen={setOpen} />
              <Section title={t('גופנים')} items={of('font')} onOpen={setOpen} />
            </>
          )}
        </div>
      </div>
    </div>
  )
}
