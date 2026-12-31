import { render } from 'preact'
import { RotateGate } from './ui/RotateGate'
import { App } from './app'
import { lang, setLang } from './i18n'
import { applyTheme, theme } from './theme'
import './styles.css'
import './cards.css'

// The app's font (Allo Hebrew, with weight and roundness axes), from the same file as Android.
const font = new FontFace('Allo Hebrew', `url(${new URL('fonts/allo_hebrew.ttf', document.baseURI)})`, { weight: '100 900', display: 'swap' })
font.load().then((f) => document.fonts.add(f)).catch(() => {})
// Arabic letters (Allo has none), the same file as Android: fetched only when the page has Arabic text to draw.
document.fonts.add(new FontFace('ONIT Arabic', `url(${new URL('fonts/rubik_arabic.ttf', document.baseURI)})`, { weight: '300 900', display: 'swap', unicodeRange: 'U+0600-06FF, U+0750-077F, U+0870-08FF, U+FB50-FDFF, U+FE70-FEFF' }))

import { startServiceWorker } from './lib/isolation'
import { announceBuild, keepApp, refreshShell, watchShell } from './lib/offline'
import { resumeShell } from './lib/modeldl'
import { loadLogo } from './lib/logostore'
import { installCrashReport } from './lib/errors'
import { watchKeyboard } from './lib/keyboard'
import { captureInstall, scheduleInstallOffer } from './lib/install'

// An error nothing caught is shown with its details to copy (as the app's crash report); nothing is sent.
installCrashReport()
// The keyboard's height as --kb (see lib/keyboard.ts); nothing depends on it yet.
watchKeyboard()
// The browser's own "install" prompt is kept from the start, for the home screen offer (lib/install.ts).
captureInstall()

// The service worker (public/sw.js) receives videos shared to the installed app and makes the page
// cross-origin isolated (WebAssembly threads); see lib/isolation.ts. The first visit reloads once,
// before anything is drawn. The beta's own worker (under beta/, scoped to it) keeps what it
// receives apart from the release's.
startServiceWorker().catch(() => false).then((reloading) => {
  if (reloading) return
  // The saved logo is read first, so the watermark that opens with an editor has it (a moment at most).
  // The language's strings too (Arabic and Russian are files of their own).
  return Promise.all([Promise.race([loadLogo(), new Promise((r) => setTimeout(r, 1500))]), setLang(lang.value)]).then(() => {
    applyTheme(theme.value)
    render(<App />, document.getElementById('app')!)
    // The "turn your phone" screen is its own root beside the app (so the app can be made inert under it).
    const gate = document.createElement('div')
    gate.id = 'rotate-root'
    document.body.appendChild(gate)
    render(<RotateGate />, gate)
    // Only when the person chose "Keep the app for offline": this build's files are kept too (the worker keeps nothing otherwise).
    // (Also when a newer version of the worker takes over while the page is open: its build's files are then kept too.)
    announceBuild()
    // The offer to add the app to the home screen (phones and tablets in a browser tab only); its own root, its code loaded only when it shows.
    scheduleInstallOffer((mode) => {
      const host = document.createElement('div')
      host.id = 'install-root'
      document.body.appendChild(host)
      import('./ui/InstallPrompt').then((m) => render(<m.InstallPrompt mode={mode} onGone={() => { render(null, host); host.remove() }} />, host)).catch(() => host.remove())
    })
    if ('serviceWorker' in navigator) {
      const resume = () => { if (keepApp.value) void refreshShell().then((s) => { if (!s) return; if (s.current === 'filling') watchShell(); resumeShell(s) }) }
      resume()
      navigator.serviceWorker.addEventListener('controllerchange', resume)
    }
  })
})
