/**
 * The on-screen keyboard's height as `--kb` (px) on the root, from the visual viewport. Where the viewport meta's
 * `interactive-widget=resizes-content` is honoured (Chrome on Android) the layout viewport shrinks by itself and `--kb`
 * stays 0 (the keyboard is already out of `100dvh`); where it isn't (iOS Safari) the layout viewport stays whole and
 * `--kb` is what the keyboard covers. Nothing reads it yet: the layout that needs it comes with the editor's tool sheet.
 */
export function kbHeight(layoutH: number, vv: { height: number; offsetTop: number } | null | undefined): number {
  if (!vv) return 0
  const covered = Math.round(layoutH - vv.height - vv.offsetTop)
  // Under 80 px is a browser bar or a pinch, not a keyboard.
  return covered >= 80 ? covered : 0
}

export function watchKeyboard(): void {
  const vv = window.visualViewport
  if (!vv) return
  const root = document.documentElement
  const set = () => {
    // The layout viewport's height: what the page lays out in (100dvh follows the browser's own resizing; the root's box is the layout's).
    const layoutH = Math.max(root.clientHeight, window.innerHeight)
    root.style.setProperty('--kb', kbHeight(layoutH, vv) + 'px')
  }
  vv.addEventListener('resize', set)
  vv.addEventListener('scroll', set)
  set()
}
