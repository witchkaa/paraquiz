export * from './protocol.ts'
export * from './schemas.ts'

/** Scoring constants (FR-13). Implementation lives in server/src/main/java/dev/paraquiz/domain/game/Scoring.java. */
export const SCORING = {
  maxPoints: 1000,
  minCorrectPoints: 500,
  streakBonusStep: 100,
  maxStreakBonus: 500,
  /** grace period for network latency when accepting answers after endsAt (ADR-0005) */
  lateAnswerGraceMs: 250,
} as const
