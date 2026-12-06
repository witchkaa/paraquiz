import type { GameAnalytics, HostView, PlayerView, QuestionAnalytics } from '@paraquiz/shared'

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

export function questionAnalytics(overrides: Partial<QuestionAnalytics> = {}): QuestionAnalytics {
  return {
    questionIndex: 0,
    text: 'Скільки буде 2 + 2?',
    choices: ['3', '4', '5', '22'],
    correctIndex: 1,
    responses: 12,
    difficulty: 0.75,
    discrimination: 0.4,
    pointBiserial: 0.3456,
    choiceCounts: [2, 9, 1, 0],
    upperChoiceCounts: [0, 3, 0, 0],
    lowerChoiceCounts: [2, 1, 0, 0],
    groupSize: 3,
    meanCorrectTimeMs: 3240,
    flags: [],
    ...overrides,
  }
}

export function gameAnalytics(overrides: Partial<GameAnalytics> = {}): GameAnalytics {
  return {
    participants: 12,
    reliableSample: true,
    meanCorrectRate: 0.62,
    kr20: 0.74,
    questions: [questionAnalytics()],
    ...overrides,
  }
}
