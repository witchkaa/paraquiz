import type { HostView, PlayerView } from '@paraquiz/shared'

export function hostView(overrides: Partial<HostView> = {}): HostView {
  return {
    role: 'host',
    pin: '123456',
    phase: 'lobby',
    quizTitle: 'Демо',
    serverNow: 1_000_000,
    players: [],
    questionIndex: -1,
    totalQuestions: 3,
    question: null,
    answeredCount: 0,
    reveal: null,
    leaderboard: [],
    analytics: null,
    ...overrides,
  }
}

export function playerView(overrides: Partial<PlayerView> = {}): PlayerView {
  return {
    role: 'player',
    pin: '123456',
    phase: 'lobby',
    quizTitle: 'Демо',
    serverNow: 1_000_000,
    playerId: 'p1',
    nickname: 'Оля',
    score: 0,
    rank: null,
    totalPlayers: 4,
    questionIndex: -1,
    totalQuestions: 3,
    question: null,
    myAnswer: null,
    lastResult: null,
    ...overrides,
  }
}

export const playerQuestion = {
  text: 'Скільки буде 2 + 2?',
  choicesCount: 3,
  timeLimitSec: 20,
  startedAt: 1_000_000,
  endsAt: 1_020_000,
}
