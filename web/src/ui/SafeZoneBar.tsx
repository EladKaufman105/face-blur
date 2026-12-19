import { t } from '../i18n'
import { PLATFORMS, PLATFORM_ICON, type Platform } from '../lib/safezone'
import { CloseIcon } from './icons'

/** What each platform is called (for screen readers: the buttons show the logos alone). */
const NAME: Record<Platform, string> = { tiktok: 'TikTok', reels: 'Instagram Reels', shorts: 'YouTube Shorts' }

/** From the video's top edge to the menu's bottom edge (CSS px): the mock's own top row (its tabs) starts below it. */
export const SAFE_PILL_RESERVED = 56

/**
 * The safe zone's menu: one rounded dark group floating over the top of the video (the video keeps its whole size): the three platforms'
 * logos (no text), the mirror switch for an app in a right-to-left language and a close button, all equal round buttons with room around
 * them. The chosen platform is a filled light circle inside the group, never touching its edge. Closing the menu leaves the guides on
 * (only the grid button turns them off). It is the video's own overlay, so it is dark glass with light icons whatever the theme, and it is
 * centred on the stage (the black area the video is in), so it fits even where the video itself is narrow.
 */
export function SafeZoneBar({ open, platform, mirrored, onPick, onMirror, onClose }: { open: boolean; platform: Platform; mirrored: boolean; onPick: (p: Platform) => void; onMirror: (on: boolean) => void; onClose: () => void }) {
  return (
    <div class={'safe-float' + (open ? ' open' : '')} aria-hidden={!open} {...(open ? {} : ({ inert: true } as any))} onPointerDown={(e) => e.stopPropagation()}>
      <div class="safe-wrap" role="group" aria-label={t('אזור בטוח')}>
        <div class="safe-pill" role="radiogroup" aria-label={t('אזור בטוח')}>
          {PLATFORMS.map((p) => (
            <button class={'safe-seg' + (p === platform ? ' on' : '')} data-platform={p} role="radio" aria-checked={p === platform} aria-label={NAME[p]} title={NAME[p]} onClick={() => onPick(p)}>
              <svg viewBox="0 0 24 24" width="20" height="20" fill="currentColor" aria-hidden="true"><path d={PLATFORM_ICON[p]} /></svg>
            </button>
          ))}
        </div>
        <span class="safe-sep" aria-hidden="true" />
        <button class={'safe-mirror' + (mirrored ? ' on' : '')} aria-pressed={mirrored} aria-label={t('מראה: אפליקציה מימין לשמאל')} title={t('מראה: אפליקציה מימין לשמאל')} onClick={() => onMirror(!mirrored)}>
          <svg viewBox="0 0 24 24" width="20" height="20" fill="currentColor" aria-hidden="true"><path d="M15 21h2v-2h-2v2zm4-12h2V7h-2v2zM3 5v14c0 1.1.9 2 2 2h4v-2H5V5h4V3H5c-1.1 0-2 .9-2 2zm16-2v2h2c0-1.1-.9-2-2-2zm-8 20h2V1h-2v22zm8-6h2v-2h-2v2zM15 5h2V3h-2v2zm4 8h2v-2h-2v2zm0 8c1.1 0 2-.9 2-2h-2v2z" /></svg>
        </button>
        <button class="safe-close" aria-label={t('סגור')} title={t('סגור')} onClick={onClose}><CloseIcon size={20} /></button>
      </div>
    </div>
  )
}
