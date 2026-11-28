/**
 * The on-screen keyboard's height as `--kb` (px) on the root, from the visual viewport. Where the viewport meta's
 * `interactive-widget=resizes-content` is honoured (Chrome on Android) the layout viewport shrinks by itself and `--kb`
 * stays 0 (the keyboard is already out of `100dvh`); where it isn't (iOS Safari, a tablet, see [interactiveWidget]) the layout
 * viewport stays whole and `--kb` is what the keyboard covers. Nothing reads it yet: the layout that needs it comes with the editor's tool sheet.
 */
export function kbHeight(layoutH: number, vv: { height: number; offsetTop: number } | null | undefined): number {
  if (!vv) return 0
  const covered = Math.round(layoutH - vv.height - vv.offsetTop)
  // Under 80 px is a browser bar or a pinch, not a keyboard.
  return covered >= 80 ? covered : 0
}

/**
 * How the keyboard affects the layout viewport. A phone's layout rules do not depend on the viewport's height or orientation,
 * so the keyboard may shrink it ('resizes-content'). A tablet (a screen 600 px or more both ways, held either way) picks its
 * layout by the viewport's height and orientation (PHONE_QUERY / TABLET_QUERY in ui/panels.tsx): with the keyboard up a shrunken viewport
 * would flip the editor between its layouts (and a portrait tablet would count as landscape), so it keeps the default
 * ('resizes-visual': the layout stays, the keyboard covers it, `--kb` says by how much).
 */
export function interactiveWidget(screenW: number, screenH: number): 'resizes-content' | 'resizes-visual' {
  return Math.min(screenW, screenH) >= 600 ? 'resizes-visual' : 'resizes-content'
}

/** Sets the viewport meta's `interactive-widget` for this screen (see [interactiveWidget]). */
export function applyViewportMode(): void {
  try {
    const meta = document.querySelector('meta[name=viewport]')
    if (!meta) return
    const mode = interactiveWidget(screen.width, screen.height)
    const parts = (meta.getAttribute('content') ?? '').split(',').map((p) => p.trim()).filter((p) => p && !p.startsWith('interactive-widget'))
    parts.push('interactive-widget=' + mode)
    meta.setAttribute('content', parts.join(', '))
  } catch {}
}

export function watchKeyboard(): void {
  applyViewportMode()
  const vv = window.visualViewport
  if (!vv) return
  const root = document.documentElement
  const set = () => {
    // The layout viewport's height: what the page lays out in (100dvh follows the browser's own resizing; the root's box is the layout's).
    const layoutH = Math.max(root.clientHeight, window.innerHeight)
    root.style.setProperty('--kb', kbHeight(layoutH, vv) + 'px')
  }
  // Only a resize changes the keyboard (a scroll of the visual viewport, a pan while it is up, does not).
  vv.addEventListener('resize', set)
  set()
}
