import { useEffect, useLayoutEffect, useRef, useState } from 'preact/hooks'
import type { ComponentChildren } from 'preact'
import { t, duration } from '../i18n'
import { deleteBatch, deleteProject, listProjects, renameBatch, renameProject, type ProjectMeta } from '../lib/projects'
import { BETA } from '../lib/channel'
import { current as batchNow, version as batchVersion } from '../lib/batch'
import { ImportFromRelease } from './Beta'
import { DeleteIcon, EditIcon, EditLineIcon, FacesLineIcon, PictureLineIcon, ShieldAlertIcon, SoundLineIcon, SubsLineIcon, WaveformIcon } from './icons'
import './templates-en'

/** "Today 14:05", "Yesterday 09:12" or a date. */
function when(ms: number): string {
  const d = new Date(ms)
  const now = new Date()
  const time = d.toLocaleTimeString(undefined, { hour: '2-digit', minute: '2-digit' })
  const day = (x: Date) => x.toDateString()
  if (day(d) === day(now)) return t('היום') + ' ' + time
  const y = new Date(now)
  y.setDate(now.getDate() - 1)
  if (day(d) === day(y)) return t('אתמול') + ' ' + time
  return d.toLocaleDateString()
}

type Pill = { icon: ((p: { size?: number }) => any) | null; text: string; color: string; kind: string }

/**
 * What a project has, as in the app: blurs, subtitles (or "subtitles only"), bleeped words, a
 * changed voice, sound effects, a background, cuts, each in its tool's color; "no edits yet" if none.
 */
function pills(p: ProjectMeta): Pill[] {
  const out: Pill[] = []
  const count = (n: number, one: string, many: string) => (n === 1 ? t(one) : t(many, n))
  // Face blur was asked for and never finished: the faces are NOT blurred, said first (never listed as an ordinary edit).
  if (p.unfinished) out.push({ kind: 'unfinished', icon: ShieldAlertIcon, text: t('זיהוי הפנים לא הסתיים'), color: 'var(--warn)' })
  // Without face detection (a tool from the home screen) and no blur added by hand: "subtitles
  // only" when it has subtitles, else just what else it has.
  if (!p.detected && p.blurs === 0) {
    if (p.cues > 0) out.push({ kind: 'subs', icon: SubsLineIcon, text: t('כתוביות בלבד · %d', p.cues), color: 'var(--c-subs)' })
  } else {
    if (p.blurs > 0) out.push({ kind: 'blurs', icon: FacesLineIcon, text: count(p.blurs, 'טשטוש אחד', '%d טשטושים'), color: 'var(--c-faces)' })
    if (p.cues > 0) out.push({ kind: 'subs', icon: SubsLineIcon, text: count(p.cues, 'כתובית אחת', '%d כתוביות'), color: 'var(--c-subs)' })
  }
  if (p.bleeped) out.push({ kind: 'bleeped', icon: WaveformIcon, text: count(p.bleeped, 'מילה מצופצפת', '%d מצופצפות'), color: 'var(--c-subs)' })
  // '\u200F' (invisible) keeps these apart from 'שינוי קול' and 'רקע' elsewhere, which read differently in English.
  if (p.voice) out.push({ kind: 'voice', icon: SoundLineIcon, text: t('שינוי קול\u200F'), color: 'var(--c-sound)' })
  if (p.sounds) out.push({ kind: 'sounds', icon: SoundLineIcon, text: count(p.sounds, 'צליל אחד', '%d צלילים'), color: 'var(--c-sound)' })
  if (p.background) out.push({ kind: 'background', icon: PictureLineIcon, text: t('רקע\u200F'), color: 'var(--c-picture)' })
  if (p.cuts) out.push({ kind: 'cuts', icon: EditLineIcon, text: count(p.cuts, 'חיתוך אחד', '%d חיתוכים'), color: 'var(--c-edit)' })
  if (!out.length) out.push({ kind: 'none', icon: null, text: t('עדיין בלי עריכות'), color: 'var(--muted)' })
  return out
}

/** Element ids of a project's rename and delete controls (for focus and aria-controls). */
const ids = (id: string) => ({ pencil: `project-rename-btn-${id}`, input: `project-rename-in-${id}`, trash: `project-delete-btn-${id}`, confirm: `project-confirm-${id}`, yes: `project-confirm-yes-${id}` })

const size = (bytes: number) => (bytes >= 1e9 ? `${(bytes / 1e9).toFixed(1)} GB` : `${Math.max(1, Math.round(bytes / 1e6))} MB`)

/**
 * The projects, as in the app: every video opened is kept in the browser as it's edited, to be
 * opened again where it was left. Renamed or deleted from here.
 */
export function ProjectsSection({ onOpen, emptyExtra }: { onOpen: (id: string) => void; /** Under the empty state (the first-launch model card). */ emptyExtra?: ComponentChildren }) {
  const [list, setList] = useState<ProjectMeta[] | null>(null)
  const [all, setAll] = useState(false)
  const [renaming, setRenaming] = useState<{ id: string; name: string } | null>(null)
  const [deleting, setDeleting] = useState<string | null>(null)
  // A batch's folder: which are open, its rename and its delete confirmation.
  const [openFolders, setOpenFolders] = useState<Set<string>>(new Set())
  const [folderRename, setFolderRename] = useState<{ id: string; name: string } | null>(null)
  const [folderDelete, setFolderDelete] = useState<string | null>(null)
  const reload = () => listProjects().then(setList)
  // The folder of the batch working now can't be renamed or deleted from under it.
  void batchVersion.value
  const working = batchNow.value && !batchNow.value.finished ? batchNow.value.id : null
  useEffect(() => { reload() }, [])
  // Renaming and the delete confirm, one open at a time; focus goes into what opens and back to
  // its button when it closes (a second tap or Escape).
  const focusNext = useRef<string | null>(null)
  useLayoutEffect(() => {
    const id = focusNext.current
    if (!id) return
    focusNext.current = null
    document.getElementById(id)?.focus()
  })
  const toggleRename = (p: ProjectMeta) => {
    const open = renaming?.id !== p.id
    setDeleting(null)
    setRenaming(open ? { id: p.id, name: p.name } : null)
    focusNext.current = open ? ids(p.id).input : ids(p.id).pencil
  }
  const toggleDelete = (p: ProjectMeta) => {
    const open = deleting !== p.id
    setRenaming(null)
    setDeleting(open ? p.id : null)
    focusNext.current = open ? ids(p.id).yes : ids(p.id).trash
  }
  if (!list) return null
  // The projects of a batch are one folder (by the batch's id), among the projects, by when it was last changed.
  type Folder = { kind: 'folder'; id: string; at: number; name?: string; items: ProjectMeta[]; updated: number }
  const folders = new Map<string, Folder>()
  const entries: ({ kind: 'project'; p: ProjectMeta; updated: number } | Folder)[] = []
  for (const p of list) {
    if (!p.batch) { entries.push({ kind: 'project', p, updated: p.updated }); continue }
    let f = folders.get(p.batch.id)
    if (!f) { f = { kind: 'folder', id: p.batch.id, at: p.batch.at, name: p.batch.name, items: [], updated: 0 }; folders.set(f.id, f); entries.push(f) }
    f.items.push(p)
    f.updated = Math.max(f.updated, p.updated)
  }
  entries.sort((a, b) => b.updated - a.updated)
  // The newest project (not a batch's folder) leads the list as the "continue" card, wide; the rest are a grid.
  const lead = entries[0]?.kind === 'project' ? entries[0].p : null
  const limit = lead ? 5 : 4
  const shown = all ? entries : entries.slice(0, limit)
  // Face blur asked for and never finished: the faces are NOT blurred, said at the top (the newest such project).
  const unfinished = list.find((p) => p.unfinished) ?? null
  const folderName = (f: Folder) => f.name ?? new Date(f.at).toLocaleString(undefined, { dateStyle: 'medium', timeStyle: 'short' })
  const folder = (f: Folder) => {
    const isOpen = openFolders.has(f.id)
    const bytes = f.items.reduce((n, p) => n + p.bytes, 0)
    return (
      <div class="project card batch-folder" data-batch={f.id}>
        <div class="project-top">
          <button class="folder-open" aria-expanded={isOpen} aria-label={folderName(f)} onClick={() => setOpenFolders((s) => { const n = new Set(s); if (n.has(f.id)) n.delete(f.id); else n.add(f.id); return n })}>
            <div class="folder-thumbs">
              {f.items.slice(0, 4).map((p) => (p.thumb ? <img src={p.thumb} alt="" /> : <div class="ph" />))}
            </div>
          </button>
          <div class="grow project-info">
            {folderRename?.id === f.id ? (
              <div class="row">
                <input class="text-in folder-rename-in" style="margin:0;padding:8px 10px" dir="auto" value={folderRename.name} aria-label={t('שם התיקייה')} onKeyDown={(e) => { if (e.key === 'Escape') { e.preventDefault(); setFolderRename(null) } }} onInput={(e) => setFolderRename({ id: f.id, name: (e.currentTarget as HTMLInputElement).value })} />
                <button class="btn tonal small-btn folder-rename-ok" disabled={!folderRename.name.trim()} onClick={async () => { await renameBatch(f.id, folderRename.name.trim()); setFolderRename(null); reload() }}>{t('שמור')}</button>
              </div>
            ) : (
              <button class="project-name folder-name" onClick={() => setOpenFolders((s) => { const n = new Set(s); if (n.has(f.id)) n.delete(f.id); else n.add(f.id); return n })}><bdi>{folderName(f)}</bdi></button>
            )}
            <div class="small muted">{t('%d סרטונים', f.items.length)} · <bdi>{when(f.updated)}</bdi></div>
            {folderDelete === f.id && working !== f.id && (
              <div class="confirm folder-confirm">
                <strong class="small">{t('למחוק את התיקייה?')}</strong>
                <span class="small">{t('%d פרויקטים יימחקו (יפונו %s). הסרטונים ששמורים במכשיר, והסרטונים המקוריים, לא יימחקו.', f.items.length, size(bytes))}</span>
                <div class="row">
                  <button class="btn small-btn danger-btn folder-delete-yes" onClick={async () => { await deleteBatch(f.id); setFolderDelete(null); reload() }}>{t('מחק')}</button>
                  <button class="btn ghost small-btn" onClick={() => setFolderDelete(null)}>{t('ביטול')}</button>
                </div>
              </div>
            )}
          </div>
          <div class="project-acts">
            {working !== f.id && <>
            <button class="icon-btn folder-rename" aria-label={`${t('שנה שם')}: ${folderName(f)}`} title={t('שנה שם')} aria-pressed={folderRename?.id === f.id} onClick={() => { setFolderDelete(null); setFolderRename(folderRename?.id === f.id ? null : { id: f.id, name: folderName(f) }) }}><EditIcon size={20} /></button>
            <button class="icon-btn danger folder-delete" aria-label={`${t('מחק')}: ${folderName(f)}`} title={t('מחק')} aria-expanded={folderDelete === f.id} onClick={() => { setFolderRename(null); setFolderDelete(folderDelete === f.id ? null : f.id) }}><DeleteIcon size={20} /></button>
            </>}
          </div>
        </div>
        {isOpen && <div class="folder-items">{f.items.sort((a, b) => a.created - b.created).map((p) => card(p))}</div>}
      </div>
    )
  }
  return (
    <section class="projects">
      {unfinished && (
        <div class="home-alert" role="alert">
          <span class="home-alert-ic" aria-hidden="true"><ShieldAlertIcon size={24} /></span>
          <span class="grow">
            <strong class="home-alert-title">{t('זיהוי הפנים לא הסתיים')}</strong>
            <span class="small home-alert-text"><bdi>{unfinished.name}</bdi> · {t('הפנים עוד לא טושטשו')}</span>
          </span>
          <button class="btn sec home-alert-open" onClick={() => onOpen(unfinished.id)}>{t('פתח והמשך')}</button>
        </div>
      )}
      {(list.length > 0 || BETA) && (
      <div class="row proj-head">
        {list.length > 0 ? <h3 class="section-title grow" style="margin:4px 0">{t('הפרויקטים שלי')}</h3> : <span class="grow" />}
        {entries.length > limit && <button class="btn ghost small-btn" onClick={() => setAll(!all)}>{all ? t('הצג פחות') : t('הצג הכל (%d)', entries.length)}</button>}
        {BETA && <ImportFromRelease onDone={reload} />}
      </div>
      )}
      {list.length === 0 ? (
        <div class="home-empty">
          <span class="home-empty-art" aria-hidden="true"><FacesLineIcon size={40} /></span>
          <strong class="home-empty-title">{t('עדיין אין פרויקטים')}</strong>
          <p class="home-empty-lead">{t('ONIT הוא עורך וידאו פרטי: טשטוש פנים, כתוביות, שינוי קול ותמונה, ישר במכשיר. בחר סרטון כדי להתחיל.')}</p>
          <p class="small muted" style="margin:0">{t('כל סרטון שתפתח נשמר כאן תוך כדי עריכה, ואפשר לחזור אליו ולהמשיך מאיפה שעצרת.')}</p>
          {emptyExtra}
        </div>
      ) : (
        <>
          <p class="small muted" style="margin:0 0 10px">{t('נשמרים תוך כדי עריכה, בדפדפן הזה בלבד')}</p>
          <div class="project-list">
            {shown.map((e) => (e.kind === 'folder' ? folder(e) : card(e.p, e.p === lead)))}
          </div>
        </>
      )}
    </section>
  )

  /** One project's card: its picture with its main status on it (icon and word), the name, when, and its actions. */
  function card(p: ProjectMeta, isLead = false) {
    const [main, ...rest] = pills(p)
    const Main = main.icon
    return (
      <div class={'project card with-pills' + (isLead ? ' lead' : '')}>
        <button class="project-open" onClick={() => onOpen(p.id)} aria-label={`${p.name}, ${main.text}`}>
          <span class="pthumb">
            {p.thumb ? <img src={p.thumb} alt="" /> : <span class="ph" />}
            <span class={'ppill st' + (Main ? ' ic' : '')} data-kind={main.kind} style={{ '--c': main.color } as any}>{Main && <Main size={14} />}{main.text}</span>
          </span>
        </button>
        <div class="project-top">
          <div class="grow project-info">
            {isLead && <span class="small muted">{t('המשך מאיפה שעצרת')}</span>}
            {renaming?.id === p.id ? (
              <div class="row">
                <input id={ids(p.id).input} class="text-in rename-in" style="margin:0;padding:8px 10px" dir="auto" value={renaming.name} onKeyDown={(e) => { if (e.key === 'Escape') { e.preventDefault(); toggleRename(p) } }} aria-label={t('שם הפרויקט')} onInput={(e) => setRenaming({ id: p.id, name: (e.currentTarget as HTMLInputElement).value })} />
                <button class="btn tonal small-btn" disabled={!renaming.name.trim()} onClick={async () => { await renameProject(p.id, renaming.name.trim()); setRenaming(null); focusNext.current = ids(p.id).pencil; reload() }}>{t('שמור')}</button>
              </div>
            ) : (
              <button class="project-name" onClick={() => onOpen(p.id)}><bdi>{p.name}</bdi></button>
            )}
            <div class="project-meta">
              <div class="small muted project-when grow"><bdi>{when(p.updated)}</bdi> · <bdi dir="ltr">{duration(p.duration)}</bdi></div>
              {/* Rename toward the name, delete at the card's outer edge; a second tap closes either. */}
              <div class="project-acts">
                <button id={ids(p.id).pencil} class="icon-btn project-rename" aria-label={`${t('שנה שם')}: ${p.name}`} title={t('שנה שם')} aria-pressed={renaming?.id === p.id} aria-controls={ids(p.id).input} onClick={() => toggleRename(p)}><EditIcon size={20} /></button>
                <button id={ids(p.id).trash} class="icon-btn danger project-delete" aria-label={`${t('מחק')}: ${p.name}`} title={t('מחק')} aria-expanded={deleting === p.id} aria-controls={ids(p.id).confirm} onClick={() => toggleDelete(p)}><DeleteIcon size={20} /></button>
              </div>
            </div>
            {deleting === p.id && (
              <div id={ids(p.id).confirm} class="confirm" onKeyDown={(e) => { if (e.key === 'Escape') { e.preventDefault(); toggleDelete(p) } }}>
                <span class="small">{t('למחוק את הפרויקט? יפונו %s. הסרטון המקורי לא יימחק.', size(p.bytes))}</span>
                <div class="row">
                  <button id={ids(p.id).yes} class="btn small-btn danger-btn project-delete-yes" onClick={async () => { await deleteProject(p.id); setDeleting(null); reload() }}>{t('מחק')}</button>
                  <button class="btn ghost small-btn" onClick={() => toggleDelete(p)}>{t('ביטול')}</button>
                </div>
              </div>
            )}
          </div>
        </div>
        {/* What else it has, on a line of its own across the card. */}
        {rest.length > 0 && (
          <div class="project-pills">
            {rest.map(({ icon: Icon, text, color, kind }) => (
              <span class={Icon ? 'ppill ic' : 'ppill'} data-kind={kind} style={{ '--c': color } as any}>{Icon && <Icon size={13} />}{text}</span>
            ))}
          </div>
        )}
      </div>
    )
  }
}
