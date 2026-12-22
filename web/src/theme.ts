import { signal } from '@preact/signals'
import { storageKey } from './lib/channel'

// Dark first, like a video editor (and like the app); light, or the system's choice, on request.
export type Theme = 'dark' | 'light' | 'system'
function read<T extends string>(key: string, allowed: readonly T[], fallback: T): T {
  try {
    const saved = localStorage.getItem(key)
    if (saved && (allowed as readonly string[]).includes(saved)) return saved as T
  } catch {}
  return fallback
}

export const theme = signal<Theme>(read(storageKey('theme'), ['dark', 'light', 'system'] as const, 'dark'))

export function applyTheme(v: Theme) {
  document.documentElement.dataset.theme = v
  const dark = v === 'dark' || (v === 'system' && !matchMedia('(prefers-color-scheme: light)').matches)
  document.querySelector('meta[name=theme-color]')?.setAttribute('content', dark ? '#0B0D1C' : '#F7F6FB')
}

export function setTheme(v: Theme) {
  theme.value = v
  try { localStorage.setItem(storageKey('theme'), v) } catch {}
  applyTheme(v)
}
