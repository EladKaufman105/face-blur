import { t } from '../i18n'
import { fontWeight, isRounded, snapRound, SUB_FONTS, type FontChoice } from '../lib/substyle'
import { AmountRow } from './controls'

/** A variable font's own controls, as the app's: its weight, and Allo's roundness. */
export function FontAxes({ choice, onChange }: { choice: FontChoice; onChange: (weight: number, round: number) => void }) {
  if (choice.customFont) return null
  const f = SUB_FONTS.find((x) => x.id === choice.font)
  if (!f?.weight) return null
  const w = fontWeight(choice)
  const r = snapRound(choice.round)
  return (
    <div class="font-axes">
      <AmountRow label={t('עובי')} valueClass="axis-value" value={<bdi dir="ltr">{w}</bdi>}>
        <input type="range" class="weight-slider" min={f.min ?? 100} max={f.max ?? 900} step={50} aria-label={t('עובי')} value={w} onInput={(e) => onChange(Number((e.currentTarget as HTMLInputElement).value), r)} />
      </AmountRow>
      {isRounded(choice.font) && (
        <AmountRow label={t('עיגול')} valueClass="axis-value" value={<bdi dir="ltr">{r}%</bdi>}>
          <input type="range" class="round-slider" min={0} max={100} step={25} aria-label={t('עיגול')} value={r} onInput={(e) => onChange(w, Number((e.currentTarget as HTMLInputElement).value))} />
        </AmountRow>
      )}
    </div>
  )
}
