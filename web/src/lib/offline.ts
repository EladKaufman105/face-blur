// The web app itself offline: public/sw.js keeps the build's files (the app shell) in Cache Storage, in a cache named
// for the build ("onit-shell-<version>", "onit-beta-shell-<version>" in the beta), and writes a marker into it when
// every file is there. This is the page's side: ask the worker to finish the job, and read the marker for the
// "Ready offline" line in Settings > Models.
import { signal } from '@preact/signals'
import { BETA } from './channel'

const PREFIX = BETA ? 'onit-beta-shell-' : 'onit-shell-'

/** Whether every file of the app is in this browser's cache, so the page opens with no connection. */
export async function shellCached(): Promise<boolean> {
  try {
    if (!('caches' in self)) return false
    const marker = new URL('shell-complete', new URL('./', location.href)).href
    for (const name of await caches.keys()) {
      if (name.startsWith(PREFIX) && (await (await caches.open(name)).match(marker))) return true
    }
  } catch {}
  return false
}

/** True once the shell is whole (set by [watchShell], read by the models sheet). */
export const shellReady = signal(false)

/** Asks the service worker to finish caching the app (it also does it by itself), and checks until it has. */
export function watchShell() {
  if (!('serviceWorker' in navigator)) return
  // A few seconds after the page is up, so keeping the app does not compete with the page's own loading (the models and the runtime are about 100 MB).
  const ask = () => setTimeout(() => navigator.serviceWorker.ready.then((reg) => reg.active?.postMessage('onit-shell')).catch(() => {}), 4000)
  if (document.readyState === 'complete') ask(); else addEventListener('load', ask, { once: true })
  let tries = 0
  const check = async () => {
    shellReady.value = await shellCached()
    if (!shellReady.value && ++tries < 120) setTimeout(check, 2000)
  }
  void check()
}
