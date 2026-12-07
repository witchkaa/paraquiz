import type { QuestionFlag } from '@paraquiz/shared'

/**
 * Thresholds of ADR-0013, in one place. The flags themselves are computed by the server
 * (ItemAnalysis.java: TOO_EASY_ABOVE, TOO_HARD_BELOW, LOW_DISCRIMINATION_BELOW); these copies only feed the
 * explanations, so a change on the server needs a change here and ADR-0013 (review R13).
 */
export const ANALYTICS_THRESHOLDS = {
  /** difficulty p > 0.9 -> TOO_EASY */
  tooEasyAbove: 0.9,
  /** difficulty p < 0.2 -> TOO_HARD */
  tooHardBelow: 0.2,
  /** 0 <= D < 0.2 -> LOW_DISCRIMINATION; D < 0 -> NEGATIVE_DISCRIMINATION */
  lowDiscriminationBelow: 0.2,
  /** KR-20 > 0.7: the quiz measures knowledge consistently (ADR-0013) */
  kr20ConsistentAbove: 0.7,
  /**
   * KR-20 above this (and <= 0.7) is "moderate". ADR-0013 names only the 0.7 line; this one only splits
   * the "not consistent" side into two messages and never calls such a quiz consistent.
   */
  kr20ModerateAbove: 0.5,
} as const

const T = ANALYTICS_THRESHOLDS
const percent = (share: number) => `${Math.round(share * 100)} %`
const decimal = (value: number) => String(value).replace('.', ',')

/** Ukrainian labels and explanations for item-analysis flags (ADR-0013). */
export const FLAG_INFO: Record<QuestionFlag, { label: string; description: string }> = {
  TOO_EASY: {
    label: 'Занадто легке',
    description: `Правильно відповіли понад ${percent(T.tooEasyAbove)} учасників — питання майже нічого не перевіряє.`,
  },
  TOO_HARD: {
    label: 'Занадто складне',
    description: `Правильно відповіли менше ${percent(T.tooHardBelow)} учасників — можливо, тема не пояснена або питання незрозуміле.`,
  },
  LOW_DISCRIMINATION: {
    label: 'Слабко розрізняє',
    description: `Сильні й слабкі учасники відповідають майже однаково (D < ${decimal(T.lowDiscriminationBelow)}) — питання погано відрізняє тих, хто знає матеріал.`,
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

/**
 * KR-20 bands. ADR-0013: "> 0.7 — квіз узгоджено вимірює знання", so exactly 0.7 is NOT consistent.
 * Below that line the text only grades how far the quiz is from it.
 */
export function kr20Interpretation(kr20: number | null): string {
  if (kr20 === null)
    return 'Недостатньо даних, щоб оцінити надійність (потрібно ≥ 2 питань і різні результати).'
  if (kr20 > T.kr20ConsistentAbove) return 'Достатня надійність: квіз узгоджено вимірює знання.'
  if (kr20 > T.kr20ModerateAbove)
    return `Помірна надійність (не вище ${decimal(T.kr20ConsistentAbove)}): частина питань, імовірно, вимірює щось інше.`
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
