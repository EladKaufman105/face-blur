import { t } from '../i18n'

/**
 * Face detection ran lighter than the app's on this device (a smaller frame, fewer detections
 * per second): faces may be missed. Shown for as long as the video is open, as lines under the status strip (never a pill over the picture).
 */
/**
 * [fast]: fast detection ran (its own words; the full warning where there's room); [selfie]: selfie detection ran (the same);
 * [reduced] (by default, unless [fast] or [selfie]): detection ran lighter.
 */
export function DetectionNotice({ fast, selfie, reduced = !fast && !selfie }: { fast?: boolean; selfie?: boolean; reduced?: boolean }) {
  const text = t('הזיהוי הופחת במכשיר הזה; כדאי לבדוק את הפנים.')
  if (fast && !reduced && !selfie) return <FastNotice />
  if (selfie && !reduced && !fast) return <SelfieNotice />
  return (
    <>
      {reduced && <p class="small detect-reduced" role="status" style="margin:0;padding:6px 12px;color:var(--primary);font-weight:700">{text}</p>}
      {fast && <FastNotice />}
      {selfie && <SelfieNotice />}
    </>
  )
}

/** What fast detection may miss: where it is chosen, after the analysis and in the editor (for as long as the video is open). */
export function FastNotice() {
  return <p class="small detect-fast" role="status" style="margin:0;padding:6px 12px;color:var(--primary);font-weight:700">{t('זיהוי מהיר מפספס פחות פנים מבעבר, אבל עלול לטשטש גם כמה דברים שאינם פנים. בקהל כדאי לבדוק את התוצאה בעורך לפני ששומרים או משתפים.')}</p>
}

/** What selfie detection may miss: where it is chosen, after the analysis and in the editor (for as long as the video is open). */
export function SelfieNotice() {
  return <p class="small detect-selfie" role="status" style="margin:0;padding:6px 12px;color:var(--primary);font-weight:700">{t('מצב סלפי מהיר מאוד, אבל מיועד לאדם אחד קרוב למצלמה. פנים קטנות או רחוקות ברקע עלולות לא להיטשטש. צפו בתוצאה לפני שמשתפים.')}</p>
}
