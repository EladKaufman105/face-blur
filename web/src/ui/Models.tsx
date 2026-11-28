// Settings > Models, as the app's: the AI models this browser has downloaded, each with its size and Delete (after a
// question), "Delete all", and an empty state. A model a job is using is not deleted. Deleted models download again when needed.
import { useEffect, useState } from 'preact/hooks'
import { addEnglish, t } from '../i18n'
import { deleteAllStoredModels, deleteStoredModel, listStoredModels, modelSize, siteStorage, type StoredModel } from '../lib/modelstore'
import { busyRepos, modelName, modelsVersion } from '../lib/speech'
import { CloseIcon, DeleteIcon } from './icons'

addEnglish({
  'מודלים': 'Models',
  'מודלי הדיבור שהורדו לדפדפן הזה. אפשר למחוק אותם כדי לפנות מקום.': 'The speech models downloaded to this browser. You can delete them to free space.',
  'המודלים בדפדפן: %s': 'Models in this browser: %s',
  'האתר שומר בסך הכל %s מתוך %s': 'This site stores %s of %s in all',
  'כתוביות בעברית': 'Hebrew subtitles',
  'כתוביות בכל שפה': 'Subtitles in any language',
  'בשימוש עכשיו': 'In use now',
  'למחוק את "%s"?': 'Delete "%s"?',
  'יתפנו %s. כדי להשתמש בכלי שוב צריך להוריד את המודל מחדש.': 'Frees %s. To use the feature again you download the model again.',
  'נמחק: %s': 'Deleted: %s',
  'המודל בשימוש עכשיו. אפשר למחוק אותו כשהעבודה תסתיים.': 'The model is in use right now. You can delete it when the work is done.',
  'מחק הכל': 'Delete all',
  'למחוק את כל המודלים?': 'Delete all the models?',
  'יתפנו %s. מודל שנמחק יורד שוב בפעם הבאה שצריך אותו.': 'Frees %s. A deleted model downloads again the next time it is needed.',
  'יתפנו %s (המודל שבשימוש יישאר). מודל שנמחק יורד שוב בפעם הבאה שצריך אותו.': 'Frees %s (the model in use is kept). A deleted model downloads again the next time it is needed.',
  'נמחקו כל המודלים': 'All the models were deleted',
  'נמחקו המודלים שלא בשימוש. את האחרים אפשר למחוק כשהעבודה תסתיים.': 'The models that are not in use were deleted. You can delete the others when the work is done.',
  'אין מודלים בדפדפן': 'No models in this browser',
  'מודל יורד בפעם הראשונה שצריך אותו (למשל לכתוביות), ויופיע כאן.': 'A model downloads the first time it is needed (for subtitles, for example) and then shows here.',
  'מודלי הזיהוי (פנים, סלפי, אנשים, דוברים) באים עם האתר עצמו ואין מה למחוק.': 'The detection models (faces, selfie, people, speakers) come with the site itself, so there is nothing to delete.',
  'המודלים משותפים לגרסה הרגילה ולגרסת הבטא של האתר, ומחיקה כאן מוחקת גם משם.': 'The models are shared by the site’s regular and beta versions, so deleting here deletes for both.',
  'לא הצלחתי לקרוא את המודלים שבדפדפן.': 'Couldn’t read the models in this browser.',
  'מחק את %s': 'Delete %s',
})

/** Settings: one row, "Models", that opens the list. */
export function ModelsRow() {
  const [open, setOpen] = useState(false)
  return (
    <>
      <button class="settings-row models-row" onClick={() => setOpen(true)} aria-haspopup="dialog">
        <span class="grow">
          <strong>{t('מודלים')}</strong>
          <span class="small muted">{t('מודלי הדיבור שהורדו לדפדפן הזה. אפשר למחוק אותם כדי לפנות מקום.')}</span>
        </span>
        <span class="muted flip" aria-hidden="true">›</span>
      </button>
      {open && <ModelsSheet onClose={() => setOpen(false)} />}
    </>
  )
}

const ltr = (s: string) => `⁦${s}⁩`

function nameOf(repo: string) {
  const n = modelName(repo)
  return { title: n?.label ?? repo, desc: n ? t(n.hebrew ? 'כתוביות בעברית' : 'כתוביות בכל שפה') : '' }
}

function ModelsSheet({ onClose }: { onClose: () => void }) {
  // Escape closes this sheet alone (the settings stay), as the licences' does.
  useEffect(() => {
    const key = (e: KeyboardEvent) => { if (e.key === 'Escape') { e.stopPropagation(); onClose() } }
    addEventListener('keydown', key, true)
    return () => removeEventListener('keydown', key, true)
  }, [])
  const [list, setList] = useState<StoredModel[] | null>(null)
  const [failed, setFailed] = useState(false)
  const [site, setSite] = useState<{ usage: number; quota: number } | null>(null)
  const [asking, setAsking] = useState<string | 'all' | null>(null)
  const [note, setNote] = useState('')
  const refresh = () => listStoredModels().then((l) => { setList(l); setFailed(false) }, () => { setList([]); setFailed(true) }).then(() => siteStorage().then(setSite))
  // A job starting or ending, or a model deleted elsewhere, changes what can be deleted and what is there.
  const busy = busyRepos.value
  useEffect(() => { refresh() }, [modelsVersion.value, busy.join('|')])
  const total = (list ?? []).reduce((n, m) => n + m.bytes, 0)
  // What Delete all frees: the listed models no job is using.
  const freed = (list ?? []).filter((m) => !busy.includes(m.repo)).reduce((n, m) => n + m.bytes, 0)
  const keptBusy = (list ?? []).some((m) => busy.includes(m.repo))

  const del = async (m: StoredModel) => {
    setAsking(null)
    const r = await deleteStoredModel(m.repo)
    setNote(r === 'busy' ? t('המודל בשימוש עכשיו. אפשר למחוק אותו כשהעבודה תסתיים.') : t('נמחק: %s', ltr(nameOf(m.repo).title)))
    refresh()
  }
  const delAll = async () => {
    setAsking(null)
    const r = await deleteAllStoredModels()
    setNote(r.busy.length ? t('נמחקו המודלים שלא בשימוש. את האחרים אפשר למחוק כשהעבודה תסתיים.') : t('נמחקו כל המודלים'))
    refresh()
  }

  return (
    <div class="sheet-back models-back" onClick={(e) => { if (e.target === e.currentTarget) onClose() }}>
      <div class="sheet models-sheet" role="dialog" aria-modal="true" aria-label={t('מודלים')}>
        <div class="row">
          <h2 class="grow sheet-title">{t('מודלים')}</h2>
          <button class="icon-btn" aria-label={t('סגור')} onClick={onClose}><CloseIcon /></button>
        </div>
        <div class="sheet-body">
          {list === null ? null : list.length === 0 ? (
            <div class="models-empty">
              <strong>{t('אין מודלים בדפדפן')}</strong>
              <p class="small muted" style="margin:4px 0 0">{failed ? t('לא הצלחתי לקרוא את המודלים שבדפדפן.') : t('מודל יורד בפעם הראשונה שצריך אותו (למשל לכתוביות), ויופיע כאן.')}</p>
            </div>
          ) : (
            <>
              <strong class="models-total">{t('המודלים בדפדפן: %s', ltr(modelSize(total)))}</strong>
              {list.map((m) => {
                const { title, desc } = nameOf(m.repo)
                const used = busy.includes(m.repo)
                return (
                  <div class="model-item" data-repo={m.repo}>
                    <div class="model-line">
                      <span class="grow model-text">
                        <strong class="model-name">{title}</strong>
                        {desc && <span class="small muted">{desc}</span>}
                        <span class="small"><bdi dir="ltr" class="model-size">{modelSize(m.bytes)}</bdi> · <span class={'model-state' + (used ? ' used' : '')}>{used ? t('בשימוש עכשיו') : t('במכשיר')}</span></span>
                      </span>
                      <button class="icon-btn danger model-delete" aria-label={t('מחק את %s', title)} title={t('מחק')} aria-expanded={asking === m.repo} onClick={() => setAsking(asking === m.repo ? null : m.repo)}><DeleteIcon size={20} /></button>
                    </div>
                    {asking === m.repo && (
                      <div class="confirm model-confirm" role="group" aria-label={t('למחוק את "%s"?', ltr(title))}>
                        <strong>{t('למחוק את "%s"?', ltr(title))}</strong>
                        <span class="small muted">{used ? t('המודל בשימוש עכשיו. אפשר למחוק אותו כשהעבודה תסתיים.') : t('יתפנו %s. כדי להשתמש בכלי שוב צריך להוריד את המודל מחדש.', ltr(modelSize(m.bytes)))}</span>
                        <div class="row" style="gap:8px">
                          <button class="btn danger-btn small-btn model-confirm-yes" disabled={used} onClick={() => del(m)}>{t('מחק')}</button>
                          <button class="btn ghost small-btn" onClick={() => setAsking(null)}>{t('ביטול')}</button>
                        </div>
                      </div>
                    )}
                  </div>
                )
              })}
              {asking === 'all' && (
                <div class="confirm model-confirm model-confirm-all" role="group" aria-label={t('למחוק את כל המודלים?')}>
                  <strong>{t('למחוק את כל המודלים?')}</strong>
                  <span class="small muted">{keptBusy ? t('יתפנו %s (המודל שבשימוש יישאר). מודל שנמחק יורד שוב בפעם הבאה שצריך אותו.', ltr(modelSize(freed))) : t('יתפנו %s. מודל שנמחק יורד שוב בפעם הבאה שצריך אותו.', ltr(modelSize(freed)))}</span>
                  <div class="row" style="gap:8px">
                    <button class="btn danger-btn small-btn model-confirm-yes" onClick={delAll}>{t('מחק הכל')}</button>
                    <button class="btn ghost small-btn" onClick={() => setAsking(null)}>{t('ביטול')}</button>
                  </div>
                </div>
              )}
            </>
          )}
          {note && <p class="small models-note" role="status">{note}</p>}
          {site && <p class="small muted models-site" style="margin:0">{t('האתר שומר בסך הכל %s מתוך %s', ltr(modelSize(site.usage)), ltr(modelSize(site.quota)))}</p>}
          <p class="small muted" style="margin:0">{t('מודלי הזיהוי (פנים, סלפי, אנשים, דוברים) באים עם האתר עצמו ואין מה למחוק.')}</p>
          <p class="small muted" style="margin:0">{t('המודלים משותפים לגרסה הרגילה ולגרסת הבטא של האתר, ומחיקה כאן מוחקת גם משם.')}</p>
        </div>
        {list && list.length > 0 && (
          <div class="actions"><button class="btn ghost models-delete-all" onClick={() => setAsking(asking === 'all' ? null : 'all')}>{t('מחק הכל')}</button></div>
        )}
      </div>
    </div>
  )
}
