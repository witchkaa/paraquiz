import { SCORING } from '@paraquiz/shared'

export interface PointsInput {
  correct: boolean
  elapsedMs: number
  timeLimitMs: number
  /** number of consecutive correct answers INCLUDING this one (1 for a first correct answer) */
  streak: number
}

function clamp(value: number, min: number, max: number): number {
  return Math.min(max, Math.max(min, value))
}

/** FR-13: 500..1000 points for speed plus a streak bonus of +100 per extra correct answer, max +500. */
export function computePoints(p: PointsInput): number {
  if (!p.correct) return 0
  const fraction = p.timeLimitMs > 0 ? clamp(p.elapsedMs / p.timeLimitMs, 0, 1) : 1
  const speedRange = SCORING.maxPoints - SCORING.minCorrectPoints
  const speedPoints = Math.round(SCORING.maxPoints - fraction * speedRange)
  const bonus = Math.min(
    Math.max(p.streak - 1, 0) * SCORING.streakBonusStep,
    SCORING.maxStreakBonus,
  )
  return speedPoints + bonus
}
