import type { Quiz } from '@paraquiz/shared'
import type { Clock } from '../src/domain/clock.ts'
import { GameRoom } from '../src/domain/game-room.ts'
import type { Result } from '../src/domain/result.ts'

export const START_TIME = 1_700_000_000_000

/** Deterministic clock: time only moves when a test calls advance(). */
export class FakeClock implements Clock {
  private current: number

  constructor(start: number = START_TIME) {
    this.current = start
  }

  now(): number {
    return this.current
  }

  advance(ms: number): void {
    this.current += ms
  }
}

/**
 * 3 questions with different shapes so index mix-ups show up:
 * Q0: 4 choices, correct 1, 10 s · Q1: 2 choices, correct 0, 20 s · Q2: 3 choices, correct 2, 10 s
 */
export const sampleQuiz: Quiz = {
  id: 'quiz-1',
  title: 'Sample quiz',
  createdAt: '2026-12-06T00:00:00.000Z',
  questions: [
    { text: 'Q0?', choices: ['a', 'b', 'c', 'd'], correctIndex: 1, timeLimitSec: 10 },
    { text: 'Q1?', choices: ['yes', 'no'], correctIndex: 0, timeLimitSec: 20 },
    { text: 'Q2?', choices: ['x', 'y', 'z'], correctIndex: 2, timeLimitSec: 10 },
  ],
}

/** Quiz with `count` questions, all 4 choices, correct answer is always index 0, 10 s each. */
export function makeQuiz(count: number): Quiz {
  return {
    id: `quiz-${count}`,
    title: `Quiz of ${count}`,
    createdAt: '2026-12-06T00:00:00.000Z',
    questions: Array.from({ length: count }, (_, i) => ({
      text: `Question ${i}?`,
      choices: ['right', 'wrong 1', 'wrong 2', 'wrong 3'],
      correctIndex: 0,
      timeLimitSec: 10,
    })),
  }
}

export function expectOk<T>(result: Result<T>): T {
  if (!result.ok) throw new Error(`expected ok result, got error ${result.error}`)
  return result.value
}

export interface Game {
  room: GameRoom
  clock: FakeClock
  /** player ids in join order */
  ids: string[]
}

export interface GameOptions {
  quiz?: Quiz
  maxPlayers?: number
  /** nicknames to join in the lobby; default none */
  players?: string[]
  pin?: string
}

/** Creates a room with a fake clock and sequential ids (`id-1`, `id-2`, ...), joins `players`. */
export function createGame(options: GameOptions = {}): Game {
  const clock = new FakeClock()
  let counter = 0
  const room = new GameRoom({
    pin: options.pin ?? '123456',
    quiz: options.quiz ?? sampleQuiz,
    clock,
    generateId: () => `id-${++counter}`,
    ...(options.maxPlayers === undefined ? {} : { maxPlayers: options.maxPlayers }),
  })
  const ids = (options.players ?? []).map((nickname) => expectOk(room.join(nickname)).playerId)
  return { room, clock, ids }
}

/** Creates a game with `players` joined and the first question running. */
export function startedGame(options: GameOptions = {}): Game {
  const game = createGame({ players: ['Alice', 'Bob'], ...options })
  expectOk(game.room.start())
  return game
}

/** reveal -> leaderboard -> next question (two host:next presses). */
export function nextQuestion(room: GameRoom): void {
  expectOk(room.next())
  expectOk(room.next())
}
