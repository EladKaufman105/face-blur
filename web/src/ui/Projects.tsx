import { useEffect, useLayoutEffect, useRef, useState } from 'preact/hooks'
import type { ComponentChildren } from 'preact'
import { t, duration, lang } from '../i18n'
import { ThumbImg } from './ProjectThumb'
import { deleteBatch, listProjects, renameBatch, renameProject, type ProjectMeta } from '../lib/projects'
import { committed, finishLeftovers, hiddenIds, scheduleDelete, undoable, undoDelete, UNDO_MS } from '../lib/projectdelete'
import { storageKey } from '../lib/channel'
import { current as batchNow, progressOf, version as batchVersion } from '../lib/batch'
import { DeleteIcon, EditIcon, GridViewIcon, ListViewIcon, EditLineIcon, FacesLineIcon, LockIcon, PictureLineIcon, ShieldAlertIcon, MicLineIcon, MusicLineIcon, SubsLineIcon, WaveformIcon } from './icons'
import './templates-en'

/** The locale the text is formatted in: the app's language, not the browser's (a Hebrew app on an English phone is still 24 h, "17 בדצמ׳"). */
const loc = () => (lang.value === 'en' ? 'en-US' : 'he-IL')

/** "Today 18:29", "Yesterday 18:29", else the day ("17 Dec", "17 בדצמ׳"; with the year when it isn't this year). Formatted by Intl, in the app's language. */
export function when(ms: number, now = new Date(), withTime = true): string {
  const d = new Date(ms)
  const en = lang.value === 'en'
  const time = new Intl.DateTimeFormat(loc(), { hour: en ? 'numeric' : '2-digit', minute: '2-digit', hour12: en }).format(d)
  const day = (x: Date) => x.toDateString()
  if (day(d) === day(now)) return withTime ? t('היום') + ' ' + time : t('היום')
  const y = new Date(now)
  y.setDate(now.getDate() - 1)
  if (day(d) === day(y)) return withTime ? t('אתמול') + ' ' + time : t('אתמול')
  return new Intl.DateTimeFormat(loc(), { day: 'numeric', month: 'short', ...(d.getFullYear() !== now.getFullYear() ? { year: 'numeric' } : {}) }).format(d)
}

/** Grid or list, kept on this device. */
type View = 'grid' | 'list'
const readView = (): View => { try { return localStorage.getItem(storageKey('home-view')) === 'list' ? 'list' : 'grid' } catch { return 'grid' } }
const reduced = () => { try { return matchMedia('(prefers-reduced-motion: reduce)').matches } catch { return false } }

/** How many entries show at first (one more when the newest project leads), and how many more each "Show more" brings. */
const FOLDED = 4
const MORE = 10
/** What was opened in the list (the extra entries, the open folders): kept while the editor is open. */
let keptExtra = 0
let keptFolders = new Set<string>()

/** A folder's videos, grown down from its header: there only while open (or closing). */
function Fold({ id, open, children }: { id: string; open: boolean; children: () => ComponentChildren }) {
  const [there, setThere] = useState(open)
  const [grown, setGrown] = useState(open)
  useEffect(() => {
    if (open) {
      setThere(true)
      // Two frames: the closed size is drawn before the change to the open one, so it moves.
      let second = 0
      const first = requestAnimationFrame(() => { second = requestAnimationFrame(() => setGrown(true)) })
      return () => { cancelAnimationFrame(first); cancelAnimationFrame(second) }
    }
    setGrown(false)
    if (reduced()) { setThere(false); return }
    const timer = setTimeout(() => setThere(false), 260)
    return () => clearTimeout(timer)
  }, [open])
  return (
    <div id={id} class={'folder-fold' + (grown ? ' open' : '')} hidden={!open && !there}>
      <div class="folder-clip">{(open || there) && <div class="folder-items">{children()}</div>}</div>
    </div>
  )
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
    if (p.cues > 0) out.push({ kind: 'subs', icon: SubsLineIcon, text: t('כתוביות בלבד'), color: 'var(--c-subs)' })
  } else {
    if (p.blurs > 0) out.push({ kind: 'blurs', icon: FacesLineIcon, text: count(p.blurs, 'טשטוש אחד', '%d טשטושים'), color: 'var(--c-faces)' })
    if (p.cues > 0) out.push({ kind: 'subs', icon: SubsLineIcon, text: count(p.cues, 'כתובית אחת', '%d כתוביות'), color: 'var(--c-subs)' })
  }
  if (p.bleeped) out.push({ kind: 'bleeped', icon: WaveformIcon, text: count(p.bleeped, 'מילה מצופצפת', '%d מצופצפות'), color: 'var(--c-subs)' })
  // '\u200F' (invisible) keeps these apart from 'שינוי קול' and 'רקע' elsewhere, which read differently in English.
  if (p.voice) out.push({ kind: 'voice', icon: MicLineIcon, text: t('שינוי קול\u200F'), color: 'var(--c-sound)' })
  if (p.sounds) out.push({ kind: 'sounds', icon: MusicLineIcon, text: count(p.sounds, 'צליל אחד', '%d צלילים'), color: 'var(--c-sound)' })
  if (p.background) out.push({ kind: 'background', icon: PictureLineIcon, text: t('רקע\u200F'), color: 'var(--c-picture)' })
  if (p.cuts) out.push({ kind: 'cuts', icon: EditLineIcon, text: count(p.cuts, 'חיתוך אחד', '%d חיתוכים'), color: 'var(--c-edit)' })
  if (!out.length) out.push({ kind: 'none', icon: null, text: t('עדיין בלי עריכות'), color: 'var(--muted)' })
  return out
}

/** How many of the items (from the first) fit in [room]; when not all of them, room is left for the "+N" of [more] pixels. */
export function editsThatFit(widths: number[], gap: number, more: number, room: number): number {
  if (widths.reduce((a, b) => a + b, 0) + gap * (widths.length - 1) <= room) return widths.length
  let used = 0
  let n = 0
  while (n < widths.length && used + widths[n] + gap + more <= room) used += widths[n++] + gap
  return n
}

/**
 * What a project has, on exactly one line, so that every card is as tall as the next: an icon for each edit
 * ([worded]: the large card's words with their numbers). An unfinished face detection is first, in words, and never
 * left out; what doesn't fit is counted in a "+N" (where the warning leaves no room even for that, the warning stays
 * whole and alone). The warning is never cut: it wraps to a second line where it has to; while any row on screen has
 * it, every row keeps its place ([reserve]: the warning's words). The words are the line's tooltip (and in the card
 * button's name, so the line itself is hidden from a screen reader).
 */
function EditsLine({ list, worded, title, reserve }: { list: Pill[]; worded?: boolean; title: string; reserve?: string }) {
  const ref = useRef<HTMLDivElement>(null)
  const fit = () => {
    const el = ref.current
    if (!el) return
    const items = [...el.querySelectorAll<HTMLElement>(':scope > [data-kind]')]
    const more = el.querySelector<HTMLElement>(':scope > .edit-more')!
    items.forEach((x) => { x.hidden = false })
    more.hidden = false
    const widths = items.map((x) => Math.ceil(x.getBoundingClientRect().width))
    const warning = items[0]?.dataset.kind === 'unfinished'
    const moreW = Math.ceil(more.getBoundingClientRect().width)
    const shown = Math.max(warning ? 1 : 0, editsThatFit(widths, 4, moreW, el.clientWidth))
    items.forEach((x, i) => { x.hidden = i >= shown })
    more.hidden = shown >= items.length || widths.slice(0, shown).reduce((a, w) => a + w + 4, 0) + moreW > el.clientWidth
    more.textContent = '+' + (items.length - shown)
  }
  useLayoutEffect(fit)
  useEffect(() => {
    const el = ref.current
    if (!el || typeof ResizeObserver === 'undefined') return
    const seen = new ResizeObserver(fit)
    seen.observe(el)
    document.fonts?.ready.then(fit)
    return () => seen.disconnect()
  }, [])
  const line = (
    <div class="project-pills" title={title} ref={ref} aria-hidden="true">
      {list.map(({ icon: Icon, text, color, kind }) => {
        const style = { '--c': color } as any
        if (kind === 'none') return <span class="edit-none" data-kind={kind} key={kind}>{text}</span>
        if (worded || kind === 'unfinished') return <span class="ppill ic" data-kind={kind} key={kind} style={style}>{Icon && <Icon size={13} />}<span class="edit-words">{text}</span></span>
        return <span class="edit-chip" data-kind={kind} key={kind} style={style}>{Icon && <Icon size={16} />}</span>
      })}
      <span class="edit-more" dir="ltr" hidden />
    </div>
  )
  // A list row: the warning's height is kept by an unseen copy of it, measured at the narrowest row's width, so all rows are one height.
  return (
    <div class="edit-cell">
      {line}
      {reserve && <div class="edit-reserve" aria-hidden="true"><span class="ppill ic"><ShieldAlertIcon size={13} /><span class="edit-words">{reserve}</span></span></div>}
    </div>
  )
}

/**
 * The warning on a card's picture, in words, never cut: where the full words don't fit the picture (very large
 * text on a narrow phone), the list's shorter ones without the icon.
 */
function PictureWarning({ pill }: { pill: Pill }) {
  const ref = useRef<HTMLSpanElement>(null)
  const fit = () => {
    const el = ref.current
    const box = el?.parentElement
    if (!el || !box) return
    el.classList.remove('short')
    el.querySelector('.st-words')!.textContent = pill.text
    if (el.offsetHeight + 12 <= box.clientHeight && el.scrollWidth <= el.clientWidth && el.offsetWidth + 12 <= box.clientWidth) return
    el.classList.add('short')
    el.querySelector('.st-words')!.textContent = t('הפנים לא טושטשו')
  }
  useLayoutEffect(fit)
  useEffect(() => {
    const box = ref.current?.parentElement
    if (!box || typeof ResizeObserver === 'undefined') return
    // The picture's size, and the words' own (a change of text size).
    const seen = new ResizeObserver(fit)
    seen.observe(box)
    seen.observe(ref.current!)
    document.fonts?.ready.then(fit)
    return () => seen.disconnect()
  }, [])
  return <span ref={ref} class="ppill st ic" data-kind={pill.kind} style={{ '--c': pill.color } as any}><ShieldAlertIcon size={14} /><span class="st-words" /></span>
}

/** Element ids of a project's rename and delete controls (for focus and aria-controls). */
const ids = (id: string) => ({ card: `project-card-${id}`, pencil: `project-rename-btn-${id}`, input: `project-rename-in-${id}`, trash: `project-delete-btn-${id}`, confirm: `project-confirm-${id}`, yes: `project-confirm-yes-${id}` })

const size = (bytes: number) => (bytes >= 1e9 ? `${(bytes / 1e9).toFixed(1)} GB` : `${Math.max(1, Math.round(bytes / 1e6))} MB`)

/** The delete question, a bottom sheet (a dialog on a wide screen): whole on the screen, over the bottom bar, never squeezed into a card. */
function DeleteSheet({ p, onCancel, onConfirm }: { p: ProjectMeta; onCancel: () => void; onConfirm: () => void }) {
  const sheet = useRef<HTMLDivElement>(null)
  const cancel = useRef<HTMLButtonElement>(null)
  const closed = useRef(false)
  const pushed = useRef(false)
  const close = (how: 'cancel' | 'back') => {
    if (closed.current) return
    closed.current = true
    if (pushed.current && how !== 'back') { pushed.current = false; try { history.back() } catch {} }
    onCancel()
  }
  const yes = () => {
    if (closed.current) return
    closed.current = true
    if (pushed.current) { pushed.current = false; try { history.back() } catch {} }
    onConfirm()
  }
  useEffect(() => {
    cancel.current?.focus({ preventScroll: true })
    try { history.pushState({ onitDelete: 1 }, ''); pushed.current = true } catch {}
    const pop = () => { pushed.current = false; close('back') }
    const key = (e: KeyboardEvent) => {
      if (e.key === 'Escape') { e.stopPropagation(); e.preventDefault(); close('cancel') }
      else if (e.key === 'Tab' && sheet.current) {
        const b = [...sheet.current.querySelectorAll<HTMLElement>('button')]
        if (!b.length) return
        const i = b.indexOf(document.activeElement as HTMLElement)
        if (e.shiftKey && i <= 0) { e.preventDefault(); b[b.length - 1].focus() }
        else if (!e.shiftKey && i === b.length - 1) { e.preventDefault(); b[0].focus() }
        else if (i < 0) { e.preventDefault(); b[0].focus() }
      }
    }
    addEventListener('popstate', pop)
    addEventListener('keydown', key, true)
    return () => { removeEventListener('popstate', pop); removeEventListener('keydown', key, true) }
  }, [])
  return (
    <div class="sheet-back bottom-back delete-back" onClick={(e) => { if (e.target === e.currentTarget) close('cancel') }}>
      <div class="sheet delete-sheet" ref={sheet} role="alertdialog" aria-modal="true" aria-labelledby="del-title" aria-describedby="del-body" tabIndex={-1}>
        <h2 id="del-title" class="sheet-title">{t('למחוק את הפרויקט?')}</h2>
        <p class="delete-name"><bdi>{p.name}</bdi></p>
        <p id="del-body" class="delete-body">{t('יפונו %s. הסרטון המקורי לא יימחק.', size(p.bytes))}</p>
        <p class="small muted delete-hint">{t('אפשר לבטל כמה שניות אחרי המחיקה.')}</p>
        <div class="delete-actions">
          <button class="btn danger-btn delete-yes" onClick={yes}>{t('מחק')}</button>
          <button class="btn ghost delete-no" ref={cancel} onClick={() => close('cancel')}>{t('ביטול')}</button>
        </div>
      </div>
    </div>
  )
}

/** "Project deleted" with Undo, over the bottom bar (never under it). Gone when the time is up. */
function UndoToast({ onUndo }: { onUndo: () => void }) {
  const ref = useRef<HTMLDivElement>(null)
  useLayoutEffect(() => {
    const place = () => {
      const el = ref.current
      if (!el) return
      // On a phone the pick button's bar is fixed to the bottom: the toast sits right above it.
      const bar = document.querySelector('.home-start')
      let b = 8
      if (bar && innerWidth < 900) { const r = bar.getBoundingClientRect(); if (r.height > 0 && r.top < innerHeight) b = Math.round(innerHeight - r.top + 8) }
      el.style.bottom = `max(${b}px, env(safe-area-inset-bottom))`
    }
    place()
    addEventListener('resize', place)
    return () => removeEventListener('resize', place)
  }, [])
  return (
    <div class="snack undo-toast" ref={ref} role="status" aria-live="polite" style={{ '--undo-ms': `${UNDO_MS}ms` } as any}>
      <span class="snack-text">{t('הפרויקט נמחק')}</span>
      <button class="undo-btn" onClick={onUndo}>{t('בטל')}</button>
      <span class="undo-bar" aria-hidden="true" />
    </div>
  )
}

/**
 * The projects, as in the app: every video opened is kept in the browser as it's edited, to be
 * opened again where it was left. Renamed or deleted from here.
 */
export function ProjectsSection({ onOpen, emptyExtra }: { onOpen: (id: string) => void; /** Under the empty state (the first-launch model card). */ emptyExtra?: ComponentChildren }) {
  const [list, setList] = useState<ProjectMeta[] | null>(null)
  // How many entries "Show more" brought, and what a screen reader is told about it.
  const [extra, setExtraState] = useState(keptExtra)
  const setExtra = (n: number) => { keptExtra = n; setExtraState(n) }
  const [said, setSaid] = useState('')
  const [renaming, setRenaming] = useState<{ id: string; name: string } | null>(null)
  const [deleting, setDeleting] = useState<ProjectMeta | null>(null)
  const [view, setViewState] = useState<View>(readView)
  const setView = (v: View) => { setViewState(v); try { localStorage.setItem(storageKey('home-view'), v) } catch {} }
  // Cards on their way out (fade and collapse) and the one just brought back.
  const [leaving, setLeaving] = useState<Map<string, number>>(new Map())
  const [restored, setRestored] = useState<string | null>(null)
  const hidden = hiddenIds.value
  const doneTick = committed.value
  void lang.value
  // A batch's folder: which are open, its rename and its delete confirmation.
  const [openFolders, setOpenFolders] = useState<Set<string>>(keptFolders)
  const toggleFolder = (id: string) => setOpenFolders((s) => { const n = new Set(s); if (n.has(id)) n.delete(id); else n.add(id); keptFolders = n; return n })
  // After "Show more": the first new entry gets the focus. After "Show less": the heading, in view.
  const afterMore = useRef<{ entry: number } | 'head' | null>(null)
  const listRef = useRef<HTMLDivElement>(null)
  const head = useRef<HTMLHeadingElement>(null)
  const [folderRename, setFolderRename] = useState<{ id: string; name: string } | null>(null)
  const [folderDelete, setFolderDelete] = useState<string | null>(null)
  const reload = () => listProjects().then(setList)
  // The folder of the batch working now can't be renamed or deleted from under it.
  void batchVersion.value
  const working = batchNow.value && !batchNow.value.finished ? batchNow.value.id : null
  useEffect(() => {
    // What an earlier page left waiting to be deleted is finished before the list is read: no half-deleted project shows.
    finishLeftovers().then(reload, reload)
    // Projects copied in from Settings (Import from ONIT in the beta).
    addEventListener('onit:projects', reload)
    return () => removeEventListener('onit:projects', reload)
  }, [])
  // A delete finished (its records are gone): read the list again, so the project is not listed from the old read.
  useEffect(() => { if (doneTick) reload() }, [doneTick])
  // Renaming and the delete confirm, one open at a time; focus goes into what opens and back to
  // its button when it closes (a second tap or Escape).
  const focusNext = useRef<string | null>(null)
  useLayoutEffect(() => {
    const next = afterMore.current
    if (!next) return
    afterMore.current = null
    if (next === 'head') {
      head.current?.focus({ preventScroll: true })
      head.current?.parentElement?.scrollIntoView({ block: 'nearest' })
    } else {
      listRef.current?.children[next.entry]?.querySelector<HTMLElement>('.project-open, .folder-name')?.focus({ preventScroll: true })
    }
  }, [extra])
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
  const askDelete = (p: ProjectMeta) => { setRenaming(null); setDeleting(p) }
  const cancelDelete = (p: ProjectMeta) => { setDeleting(null); focusNext.current = ids(p.id).trash }
  const doDelete = (p: ProjectMeta) => {
    setDeleting(null)
    const h = document.getElementById(ids(p.id).card)?.getBoundingClientRect().height ?? 0
    scheduleDelete(p)
    if (reduced() || !h) return
    setLeaving((m) => new Map(m).set(p.id, h))
    setTimeout(() => setLeaving((m) => { const n = new Map(m); n.delete(p.id); return n }), 280)
  }
  const doUndo = (id: string) => {
    undoDelete(id)
    setRestored(id)
    setTimeout(() => setRestored((r) => (r === id ? null : r)), 400)
  }
  // A project waiting to be deleted is out of the list (its card is still drawn while it fades out).
  const visible = list?.filter((p) => !hidden.has(p.id) || leaving.has(p.id)) ?? null
  // What "Show more" announced holds no longer once a project is added or deleted.
  const count = list?.filter((p) => !hidden.has(p.id)).length
  useEffect(() => setSaid(''), [count])
  if (!list || !visible) return null
  // The projects of a batch are one folder (by the batch's id), among the projects, by when it was last changed.
  type Folder = { kind: 'folder'; id: string; at: number; name?: string; items: ProjectMeta[]; updated: number }
  const folders = new Map<string, Folder>()
  const entries: ({ kind: 'project'; p: ProjectMeta; updated: number } | Folder)[] = []
  for (const p of visible) {
    if (!p.batch) { entries.push({ kind: 'project', p, updated: p.updated }); continue }
    let f = folders.get(p.batch.id)
    if (!f) { f = { kind: 'folder', id: p.batch.id, at: p.batch.at, name: p.batch.name, items: [], updated: 0 }; folders.set(f.id, f); entries.push(f) }
    f.items.push(p)
    f.updated = Math.max(f.updated, p.updated)
  }
  entries.sort((a, b) => b.updated - a.updated)
  // The newest project (not a batch's folder) leads the list as the "continue" card, large, in the grid and in the list; the rest are square pictures in a grid or rows.
  const lead = entries[0]?.kind === 'project' ? entries[0].p : null
  const limit = lead ? FOLDED + 1 : FOLDED
  const shown = entries.slice(0, limit + extra)
  const hiddenCount = entries.length - shown.length
  const more = () => {
    const next = hiddenCount > 0 ? extra + MORE : 0
    afterMore.current = hiddenCount > 0 ? { entry: shown.length } : 'head'
    setExtra(next)
    setSaid(t('מוצגים %d מתוך %d', Math.min(entries.length, limit + next), entries.length))
  }
  // While any list row on screen has the warning, every row keeps its place.
  const warned = shown.some((e) => (e.kind === 'folder' ? openFolders.has(e.id) && e.items.some((p) => p.unfinished) : e.p !== lead && e.p.unfinished))
  // Face blur asked for and never finished: the faces are NOT blurred, said at the top (the newest such project).
  const unfinished = visible.find((p) => p.unfinished) ?? null
  // The name a folder was given, or the batch's day and time, written as in the app: short enough for one line, the year only when it isn't this one.
  const two = (n: number) => String(n).padStart(2, '0')
  const thisYear = (ms: number) => new Date(ms).getFullYear() === new Date().getFullYear()
  const folderName = (f: Folder) => {
    if (f.name) return f.name
    const d = new Date(f.at)
    const day = lang.value === 'en'
      ? new Intl.DateTimeFormat('en-US', { month: 'short', day: 'numeric', ...(thisYear(f.at) ? {} : { year: 'numeric' }) }).format(d)
      : `${d.getDate()}.${d.getMonth() + 1}` + (thisYear(f.at) ? '' : `.${two(d.getFullYear() % 100)}`)
    return t('עיבוד %s', `${day} · ${two(d.getHours())}:${two(d.getMinutes())}`)
  }
  // The day alone (the name has the time); an earlier year's as numbers, to stay short.
  const folderDay = (ms: number) => {
    const d = new Date(ms)
    return thisYear(ms) ? when(ms, new Date(), false) : `${d.getDate()}.${d.getMonth() + 1}.${two(d.getFullYear() % 100)}`
  }
  const folder = (f: Folder) => {
    const isOpen = openFolders.has(f.id)
    const bytes = f.items.reduce((n, p) => n + p.bytes, 0)
    const items = `folder-items-${f.id}`
    const pct = working === f.id && batchNow.value ? Math.floor(progressOf(batchNow.value) * 100) : 0
    return (
      <div key={f.id} class={'project card batch-folder' + (isOpen ? ' open' : '')} data-batch={f.id}>
        {/* The whole header opens and closes (the name's button is stretched over it); rename and delete are buttons of their own over it. */}
        <div class="folder-head">
          <div class="folder-thumbs" aria-hidden="true">
            {f.items.slice(0, 4).map((p) => <ThumbImg p={p} div />)}
          </div>
          {/* Two lines: the name across, then how many and when, beside the actions. */}
          <div class="grow project-info">
            {folderRename?.id === f.id ? (
              <div class="row folder-rename-row">
                <input class="text-in folder-rename-in" style="margin:0;padding:8px 10px" dir="auto" value={folderRename.name} aria-label={t('שם התיקייה')} onKeyDown={(e) => { if (e.key === 'Escape') { e.preventDefault(); setFolderRename(null) } }} onInput={(e) => setFolderRename({ id: f.id, name: (e.currentTarget as HTMLInputElement).value })} />
                <button class="btn tonal small-btn folder-rename-ok" disabled={!folderRename.name.trim()} onClick={async () => { await renameBatch(f.id, folderRename.name.trim()); setFolderRename(null); reload() }}>{t('שמור')}</button>
              </div>
            ) : (
              <button class={'project-name folder-name' + (f.name ? ' given' : '')} aria-expanded={isOpen} aria-controls={items} aria-describedby={`folder-meta-${f.id}`} onClick={() => toggleFolder(f.id)}><bdi>{folderName(f)}</bdi></button>
            )}
            <div class="folder-line">
              <div class="small muted folder-meta" id={`folder-meta-${f.id}`}>
                <span class="folder-count">{f.items.length === 1 ? t('סרטון אחד') : t('%d סרטונים', f.items.length)}</span>
                <span class="folder-sep">{' · '}</span>
                <bdi class="folder-date">{folderDay(f.updated)}</bdi>
              </div>
              {working !== f.id && (
                <div class="project-acts">
                  <button class="icon-btn folder-rename" aria-label={`${t('שנה שם')}: ${folderName(f)}`} title={t('שנה שם')} aria-pressed={folderRename?.id === f.id} onClick={() => { setFolderDelete(null); setFolderRename(folderRename?.id === f.id ? null : { id: f.id, name: folderName(f) }) }}><EditIcon size={20} /></button>
                  <button class="icon-btn danger folder-delete" aria-label={`${t('מחק')}: ${folderName(f)}`} title={t('מחק')} aria-expanded={folderDelete === f.id} onClick={() => { setFolderRename(null); setFolderDelete(folderDelete === f.id ? null : f.id) }}><DeleteIcon size={20} /></button>
                </div>
              )}
            </div>
          </div>
          <span class="folder-chevron" aria-hidden="true" />
        </div>
        {working === f.id && (
          <div class="folder-locked">
            <div class="progress" role="progressbar" aria-label={t('עיבוד סרטונים')} aria-valuemin={0} aria-valuemax={100} aria-valuenow={pct}><div style={{ width: `${Math.max(2, pct)}%` }} /></div>
            <p class="small muted">{t('אי אפשר לשנות שם או למחוק בזמן שהעיבוד רץ')}</p>
          </div>
        )}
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
        <Fold id={items} open={isOpen}>{() => [...f.items].sort((a, b) => a.created - b.created).map((p) => card(p))}</Fold>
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
      {visible.length > 0 && (
      <div class="row proj-head">
        <h3 ref={head} tabIndex={-1} class="section-title grow" style="margin:4px 0">{t('הפרויקטים שלי')}</h3>
        <div class="view-toggle" role="group" aria-label={t('תצוגת הפרויקטים')}>
          <button class="view-btn view-grid" aria-pressed={view === 'grid'} aria-label={t('תצוגת רשת')} title={t('תצוגת רשת')} onClick={() => setView('grid')}><GridViewIcon size={20} /></button>
          <button class="view-btn view-list" aria-pressed={view === 'list'} aria-label={t('תצוגת רשימה')} title={t('תצוגת רשימה')} onClick={() => setView('list')}><ListViewIcon size={20} /></button>
        </div>
      </div>
      )}
      {visible.length === 0 ? (
        <div class="home-empty">
          <strong class="home-empty-title">{t('עורך וידאו פרטי')}</strong>
          <p class="home-empty-lead">{t('הסרטונים שלך מעובדים על המכשיר ולא עולים לרשת.')}</p>
          {emptyExtra}
        </div>
      ) : (
        <>
          <div ref={listRef} class={'project-list' + (view === 'list' ? ' as-list' : '')}>
            {shown.map((e) => (e.kind === 'folder' ? folder(e) : card(e.p, e.p === lead)))}
          </div>
          {entries.length > limit && (
            <div class="show-more-row">
              <button class="btn sec show-more" onClick={more}>{hiddenCount > 0 ? t('הצג עוד (%d)', hiddenCount) : t('הצג פחות')}</button>
              <span class="sr-only" role="status">{said}</span>
            </div>
          )}
          <p class="privacy-line privacy-note"><LockIcon size={14} /> {t('הסרטונים שלך מעובדים על המכשיר ולא עולים לרשת.')}</p>
        </>
      )}
      {deleting && <DeleteSheet p={deleting} onCancel={() => cancelDelete(deleting)} onConfirm={() => doDelete(deleting)} />}
      {undoable.value && <UndoToast onUndo={() => doUndo(undoable.value!.id)} />}
    </section>
  )

  /** One project's card: its picture with its main status on it (icon and word), the name, when, and its actions. In the list the status is a badge beside the name. */
  function card(p: ProjectMeta, isLead = false) {
    const [main, ...rest] = pills(p)
    const Main = main.icon
    const asList = view === 'list' && !isLead
    // What lies on the picture, in words: the large card's main status, and on any other card only the warning (the edits are the line's icons, said once).
    const onPicture = !asList && (isLead || main.kind === 'unfinished')
    const badges = isLead || (!asList && main.kind === 'unfinished') ? rest : [main, ...rest]
    const words = [main, ...rest].map((x) => x.text).join(', ')
    // A list row says the warning shorter; its name and tooltip keep the full words.
    const short = t('הפנים לא טושטשו')
    const line = asList ? badges.map((x) => (x.kind === 'unfinished' ? { ...x, text: short } : x)) : badges
    // A small card of the grid: the actions are a row of their own at its foot, always in the same place.
    const foot = !isLead && !asList
    // The actions: rename toward the name, delete at the card's outer edge. A project of the batch being processed can't be renamed or deleted yet (their place is kept).
    const acts = (
      <div class="project-acts">
        {!(working && p.batch?.id === working) && <>
          <button id={ids(p.id).pencil} class="icon-btn project-rename" aria-label={`${t('שנה שם')}: ${p.name}`} title={t('שנה שם')} aria-pressed={renaming?.id === p.id} aria-controls={ids(p.id).input} onClick={() => toggleRename(p)}><EditIcon size={20} /></button>
          <button id={ids(p.id).trash} class="icon-btn danger project-delete" aria-label={`${t('מחק')}: ${p.name}`} title={t('מחק')} aria-haspopup="dialog" onClick={() => askDelete(p)}><DeleteIcon size={20} /></button>
        </>}
      </div>
    )
    const cls = 'project card with-pills' + (isLead ? ' lead' : '') + (leaving.has(p.id) ? ' leaving' : '') + (restored === p.id ? ' back' : '')
    return (
      <div key={p.id} id={ids(p.id).card} class={cls} style={leaving.has(p.id) ? ({ '--h': `${leaving.get(p.id)}px` } as any) : undefined}>
        <button class="project-open" onClick={() => onOpen(p.id)} aria-label={`${p.name}, ${words}`}>
          <span class="pthumb">
            <ThumbImg p={p} />
            {onPicture && (main.kind === 'unfinished' ? <PictureWarning pill={main} /> : <span class={'ppill st' + (Main ? ' ic' : '')} data-kind={main.kind} style={{ '--c': main.color } as any}>{Main && <Main size={14} />}{main.text}</span>)}
          </span>
        </button>
        <div class="project-top">
          <div class="grow project-info">
            {isLead && <span class="small muted">{t('המשך מאיפה שעצרת')}</span>}
            {renaming?.id === p.id ? (
              <div class="row rename-row">
                <input id={ids(p.id).input} class="text-in rename-in" style="margin:0;padding:8px 10px" dir="auto" value={renaming.name} onKeyDown={(e) => { if (e.key === 'Escape') { e.preventDefault(); toggleRename(p) } }} aria-label={t('שם הפרויקט')} onInput={(e) => setRenaming({ id: p.id, name: (e.currentTarget as HTMLInputElement).value })} />
                <button class="btn tonal small-btn" disabled={!renaming.name.trim()} onClick={async () => { await renameProject(p.id, renaming.name.trim()); setRenaming(null); focusNext.current = ids(p.id).pencil; reload() }}>{t('שמור')}</button>
              </div>
            ) : (
              <button class="project-name" onClick={() => onOpen(p.id)}><bdi>{p.name}</bdi></button>
            )}
            <div class="project-meta">
              {/* When and how long: each in its own isolate (the time reads 18:29 whatever the language around it), one tidy line, or two short lines in a half-width card; a part that does not fit is left out, never cut in the middle. */}
              <div class="small muted project-when"><bdi class="pw-date">{when(p.updated, new Date(), isLead)}</bdi><span class="pw-tail"><span class="pw-sep" aria-hidden="true"> · </span><bdi class="pw-dur" dir="ltr">{duration(p.duration)}</bdi></span></div>
              {!foot && acts}
            </div>
          </div>
        </div>
        {/* What else it has, on a line of its own across the card (a small card keeps the line also when there is nothing on it). */}
        {(badges.length > 0 || foot) && <EditsLine list={line} worded={isLead} title={words} reserve={asList && warned ? short : undefined} />}
        {foot && <div class="project-foot">{acts}</div>}
      </div>
    )
  }
}
