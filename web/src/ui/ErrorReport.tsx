// A failure's technical details folded under its message, and the dialog for an error nothing caught, as the app's
// MessageCard details and CrashDialog. The app hands the details to the share sheet; here they are copied, and the
// page itself sends nothing.
import { AskSheet } from './AskSheet'
import { useEffect, useState } from 'preact/hooks'
import { t } from '../i18n'
import { copyText, crashReport } from '../lib/errors'

/** "Technical details" to open, with the text (selectable) and a button that copies it. */
export function ErrorDetails({ details }: { details: string }) {
  const [open, setOpen] = useState(false)
  const [copied, setCopied] = useState(false)
  return (
    <div class="error-details">
      <button class="btn ghost small-btn error-details-toggle" aria-expanded={open} onClick={() => setOpen(!open)}>{open ? t('הסתר פרטים טכניים') : t('פרטים טכניים')}</button>
      {open && <pre class="error-details-text" dir="ltr">{details}</pre>}
      <button class="btn ghost small-btn error-copy" onClick={() => copyText(details).then(() => setCopied(true), () => {})}>{t('העתק את הפרטים')}</button>
      {copied && <span class="small muted error-copied" role="status">{t('הפרטים הועתקו')}</span>}
    </div>
  )
}

/** An error nothing caught: what happened, its details to copy (and send by hand), Close. */
export function CrashDialog() {
  const report = crashReport.value
  const [copied, setCopied] = useState(false)
  useEffect(() => { setCopied(false) }, [report])
  if (report === null) return null
  return (
    <AskSheet
      cls="crash-dialog"
      backCls="crash-back"
      title={t('משהו השתבש')}
      text={t('האפליקציה נתקלה בשגיאה. העתק את הפרטים ושלח אותם כדי שאפשר יהיה לתקן אותה. שום דבר לא נשלח מכאן בעצמו.')}
      leave={{ text: t('סגור'), cls: 'crash-close', onClick: () => { crashReport.value = null } }}
      go={{ text: t('העתק את הפרטים'), cls: 'crash-copy', onClick: () => { void copyText(report).then(() => setCopied(true), () => {}) } }}
    >
      <pre class="error-details-text crash-text" dir="ltr">{report}</pre>
      {copied && <span class="small muted error-copied" role="status">{t('הפרטים הועתקו')}</span>}
    </AskSheet>
  )
}
