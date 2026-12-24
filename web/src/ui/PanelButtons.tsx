import { type ComponentChildren } from 'preact'
import { ChevronRightIcon } from './icons'

/**
 * The buttons inside a tool's panel, as the app's PanelButtons.kt: at most one primary (the panel's main job), two equal
 * alternatives side by side, and every other action a row of one grouped card.
 */
export function PanelPrimary({ cls = '', onClick, disabled, children }: { cls?: string; onClick: () => void; disabled?: boolean; children: ComponentChildren }) {
  return <button class={'btn primary p-primary ' + cls} disabled={disabled} onClick={onClick}>{children}</button>
}

/** Two equal alternatives, side by side (one under the other where a name does not fit). Its children are buttons with the class "btn". */
export function PanelPair({ cls = '', children }: { cls?: string; children: ComponentChildren }) {
  return <div class={'p-pair ' + cls}>{children}</div>
}

/** The grouped card of action rows ([ActionItem]). */
export function PanelActions({ cls = '', children }: { cls?: string; children: ComponentChildren }) {
  return <div class={'p-actions ' + cls}>{children}</div>
}

type ItemProps = {
  icon: ComponentChildren
  label: ComponentChildren
  note?: ComponentChildren
  noteCls?: string
  onClick?: () => void
  disabled?: boolean
  /** It opens something (a page, a sheet, a mode): a chevron. An action that acts at once has none. */
  opens?: boolean
  pressed?: boolean
  expanded?: boolean
  danger?: boolean
  cls?: string
  title?: string
  /** A file to pick: the row is the file input's label. */
  file?: { accept: string; cls?: string; onFile: (f: File) => void }
}

export function ActionItem(p: ItemProps) {
  const cls = 'p-row ' + (p.pressed ? 'on ' : '') + (p.danger ? 'danger ' : '') + (p.cls ?? '')
  const body = (
    <>
      <span class="p-ic" aria-hidden="true">{p.icon}</span>
      <span class="p-txt">
        <span class="p-label">{p.label}</span>
        {p.note && <span class={'p-note ' + (p.noteCls ?? '')}>{p.note}</span>}
      </span>
      {p.opens && <span class="p-chev flip" aria-hidden="true"><ChevronRightIcon size={20} /></span>}
    </>
  )
  if (p.file) {
    const file = p.file
    return (
      <label class={cls} title={p.title}>
        {body}
        <input
          type="file"
          class={file.cls}
          accept={file.accept}
          hidden
          onChange={(e) => {
            const f = (e.currentTarget as HTMLInputElement).files?.[0]
            ;(e.currentTarget as HTMLInputElement).value = ''
            if (f) file.onFile(f)
          }}
        />
      </label>
    )
  }
  return <button type="button" class={cls} title={p.title} disabled={p.disabled} aria-pressed={p.pressed} aria-expanded={p.expanded} onClick={p.onClick}>{body}</button>
}
