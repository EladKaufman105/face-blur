// All the subtitles earlier or later, and "no gaps" (the app's ui/TimingControls.kt). Both change only when subtitles show (lib/cueshow.ts).
import { CUE_SHIFT_MAX_MS, CUE_SHIFT_STEP_MS } from '../gen/cues.ts'
import { snapShift, type SubTiming } from '../lib/cueshow'
import { t } from '../i18n'

/** A shift in words. */
export const shiftText = (shift: number) => (shift === 0 ? t('ללא שינוי') : t(shift < 0 ? '%s שנ׳ מוקדם יותר' : '%s שנ׳ מאוחר יותר', Math.abs(shift).toFixed(2)))

/** The slider is laid out left to right in both languages, as the timeline is (earlier on the left); its ends say which is which. */
export function ShiftControls({ timing, onTiming }: { timing: SubTiming; onTiming: (x: SubTiming) => void }) {
  const max = CUE_SHIFT_MAX_MS / 1000, step = CUE_SHIFT_STEP_MS / 1000
  const { shift } = timing
  const set = (v: number) => onTiming({ ...timing, shift: snapShift(v) })
  const value = shiftText(shift)
  return (
    <div class="sub-shift">
      <div class="row">
        <div class="grow">
          <span class="small">{t('תזמון הכתוביות')}</span>
          <div class="small muted shift-value">{value}</div>
        </div>
        {shift !== 0 && <button class="btn ghost small-btn shift-reset" onClick={() => set(0)}>{t('איפוס')}</button>}
      </div>
      <div class="shift-row" dir="ltr">
        <button class="btn tonal shift-earlier" aria-label={t('מוקדם יותר')} disabled={shift <= -max} onClick={() => set(shift - step)}>−</button>
        <input type="range" class="shift-slider" min={-max} max={max} step={step} value={shift} aria-label={t('תזמון הכתוביות')} aria-valuetext={value} onInput={(e) => set(Number((e.currentTarget as HTMLInputElement).value))} />
        <button class="btn tonal shift-later" aria-label={t('מאוחר יותר')} disabled={shift >= max} onClick={() => set(shift + step)}>+</button>
      </div>
      <div class="shift-ends small muted" dir="ltr" aria-hidden="true"><span>{t('מוקדם יותר')}</span><span>{t('מאוחר יותר')}</span></div>
    </div>
  )
}
