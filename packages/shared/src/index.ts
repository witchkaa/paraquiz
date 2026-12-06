export * from './protocol.ts'
export * from './schemas.ts'

/** Scoring constants (FR-13). Implementation lives in apps/server/src/domain/scoring.ts. */
export const SCORING = {
  maxPoints: 1000,
  minCorrectPoints: 500,
  streakBonusStep: 100,
  maxStreakBonus: 500,
  /** grace period for network latency when accepting answers after endsAt (ADR-0005) */
  lateAnswerGraceMs: 250,
} as const
