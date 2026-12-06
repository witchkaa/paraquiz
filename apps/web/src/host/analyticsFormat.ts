import type { QuestionFlag } from '@paraquiz/shared'

/** Ukrainian labels and explanations for item-analysis flags (ADR-0013). */
export const FLAG_INFO: Record<QuestionFlag, { label: string; description: string }> = {
  TOO_EASY: {
    label: 'Занадто легке',
    description: 'Правильно відповіли понад 90 % учасників — питання майже нічого не перевіряє.',
  },
  TOO_HARD: {
    label: 'Занадто складне',
    description:
      'Правильно відповіли менше 20 % учасників — можливо, тема не пояснена або питання незрозуміле.',
  },
  LOW_DISCRIMINATION: {
    label: 'Слабко розрізняє',
    description:
      'Сильні й слабкі учасники відповідають майже однаково (D < 0,2) — питання погано відрізняє тих, хто знає матеріал.',
  },
  NEGATIVE_DISCRIMINATION: {
    label: 'Перевірте ключ',
    description:
      'Слабша група відповіла краще за сильнішу (D < 0) — найчастіше це помилка у правильній відповіді.',
  },
  STRONG_DISTRACTOR: {
    label: 'Сильний дистрактор',
    description:
      'Неправильний варіант частіше обирає сильніша група, ніж слабша — він може бути двозначним.',
  },
}

export const FLAG_ORDER: readonly QuestionFlag[] = [
  'TOO_EASY',
  'TOO_HARD',
  'LOW_DISCRIMINATION',
  'NEGATIVE_DISCRIMINATION',
  'STRONG_DISTRACTOR',
]

/** Thresholds from ADR-0013: > 0.7 means the quiz measures knowledge consistently. */
export function kr20Interpretation(kr20: number | null): string {
  if (kr20 === null)
    return 'Недостатньо даних, щоб оцінити надійність (потрібно ≥ 2 питань і різні результати).'
  if (kr20 >= 0.8) return 'Висока надійність: квіз узгоджено вимірює знання.'
  if (kr20 >= 0.7) return 'Прийнятна надійність: квіз узгоджено вимірює знання.'
  if (kr20 >= 0.5) return 'Помірна надійність: частина питань, імовірно, вимірює щось інше.'
  return 'Низька надійність: результати квізу слабко узгоджені між собою.'
}

const DASH = '—'

/** 0.854 -> "85 %" */
export function formatPercent(value: number | null): string {
  return value === null ? DASH : `${Math.round(value * 100)} %`
}

/** 0.4 -> "0,40", -0.125 -> "-0,13" (Ukrainian decimal comma). */
export function formatDecimal(value: number | null, digits = 2): string {
  if (value === null) return DASH
  const fixed = value.toFixed(digits)
  // -0.001 -> "-0.00": drop the sign of a value that rounds to zero
  const unsigned = Number(fixed) === 0 ? fixed.replace('-', '') : fixed
  return unsigned.replace('.', ',')
}

/** 3240 ms -> "3,2 с" */
export function formatMs(value: number | null): string {
  return value === null ? DASH : `${(value / 1000).toFixed(1).replace('.', ',')} с`
}

/** Letter of a choice as printed in the analytics table and CSV: 0 -> "A". */
export function choiceLetter(index: number): string {
  return String.fromCharCode(65 + index)
}
