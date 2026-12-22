import { useEffect, useRef, useState } from 'preact/hooks'
import { lang, t } from '../i18n'
import { BETA } from '../lib/channel'
import { markDone, promptInstall, snooze, type InstallMode } from '../lib/install'

// The share icon of iOS Safari (a box with an arrow up) and the "add to home screen" one (a plus in a square), and the browser menu's dots.
const Share = () => <svg class="inst-ic" viewBox="0 0 24 24" width="20" height="20" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M12 15V3M8 7l4-4 4 4M7 10H6a2 2 0 0 0-2 2v7a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-7a2 2 0 0 0-2-2h-1" /></svg>
const PlusSquare = () => <svg class="inst-ic" viewBox="0 0 24 24" width="20" height="20" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><rect x="4" y="4" width="16" height="16" rx="3" /><path d="M12 8v8M8 12h8" /></svg>
const Dots = () => <svg class="inst-ic" viewBox="0 0 24 24" width="20" height="20" fill="currentColor" aria-hidden="true"><circle cx="12" cy="5.5" r="1.8" /><circle cx="12" cy="12" r="1.8" /><circle cx="12" cy="18.5" r="1.8" /></svg>

/** The bottom sheet that offers the home screen (lib/install.ts decides when). */
export function InstallPrompt({ mode, onGone }: { mode: InstallMode; onGone: () => void }) {
  const [out, setOut] = useState(false)
  const sheet = useRef<HTMLDivElement>(null)
  const from = useRef<Element | null>(document.activeElement)
  const pushed = useRef(false)
  const closed = useRef(false)
  const name = BETA ? 'ONIT Beta' : 'ONIT'
  void lang.value

  const close = (how: 'later' | 'ok' | 'back') => {
    if (closed.current) return
    closed.current = true
    // "Not now" (and Escape, a tap outside, back) asks again after 14 days; "Got it" and an install never do.
    if (how === 'ok') markDone(); else snooze()
    if (pushed.current && how !== 'back') { pushed.current = false; try { history.back() } catch {} }
    const f = from.current
    if (f instanceof HTMLElement && f.isConnected) { try { f.focus({ preventScroll: true }) } catch {} }
    if (matchMedia('(prefers-reduced-motion: reduce)').matches) return onGone()
    setOut(true)
    setTimeout(onGone, 220)
  }

  useEffect(() => {
    sheet.current?.focus({ preventScroll: true })
    try { history.pushState({ onitInstall: 1 }, ''); pushed.current = true } catch {}
    const pop = () => { pushed.current = false; close('back') }
    const key = (e: KeyboardEvent) => {
      if (e.key === 'Escape') { e.stopPropagation(); e.preventDefault(); close('later') }
      else if (e.key === 'Tab' && sheet.current) {
        const b = [...sheet.current.querySelectorAll<HTMLElement>('button')]
        if (!b.length) return
        const i = b.indexOf(document.activeElement as HTMLElement)
        if (e.shiftKey && i <= 0) { e.preventDefault(); b[b.length - 1].focus() }
        else if (!e.shiftKey && i === b.length - 1) { e.preventDefault(); b[0].focus() }
      }
    }
    addEventListener('popstate', pop)
    addEventListener('keydown', key, true)
    return () => { removeEventListener('popstate', pop); removeEventListener('keydown', key, true) }
  }, [])

  const add = async () => {
    const ok = await promptInstall()
    if (ok) close('ok'); else close('later')
  }

  return (
    <div class={'sheet-back install-back' + (out ? ' out' : '')} onClick={(e) => { if (e.target === e.currentTarget) close('later') }}>
      <div class="sheet install-sheet" ref={sheet} role="dialog" aria-modal="true" aria-labelledby="inst-title" aria-describedby="inst-body" tabIndex={-1}>
        <div class="inst-head">
          <img class="inst-icon" src={new URL('icons/icon-192.png', document.baseURI).href} alt="" width="56" height="56" />
          <div class="inst-text">
            <h2 id="inst-title" class="sheet-title">{t('הוסיפו את %s למסך הבית', name)}</h2>
            <p id="inst-body" class="inst-benefit">{t('נפתח מהר כמו אפליקציה ומופיע בתפריט השיתוף של הגלריה')}</p>
          </div>
        </div>
        {mode === 'ios' && (
          <ol class="inst-steps">
            <li><span class="inst-n">1</span><span>{t('לחצו על כפתור השיתוף')} <Share /></span></li>
            <li><span class="inst-n">2</span><span>{t('בחרו "הוספה למסך הבית"')} <PlusSquare /></span></li>
          </ol>
        )}
        {mode === 'manual' && (
          <ol class="inst-steps">
            <li><span class="inst-n">1</span><span>{t('פתחו את תפריט הדפדפן')} <Dots /></span></li>
            <li><span class="inst-n">2</span><span>{t('בחרו "הוספה למסך הבית" או "התקנה"')} <PlusSquare /></span></li>
          </ol>
        )}
        <div class="actions inst-actions">
          {mode === 'native' ? (
            <>
              <button class="btn tonal" onClick={() => close('later')}>{t('לא עכשיו')}</button>
              <button class="btn primary" onClick={add}>{t('הוספה')}</button>
            </>
          ) : (
            <button class="btn primary" onClick={() => close('later')}>{t('הבנתי')}</button>
          )}
        </div>
      </div>
    </div>
  )
}
