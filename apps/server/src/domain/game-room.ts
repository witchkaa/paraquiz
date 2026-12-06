import {
  type AnswerResult,
  type HostView,
  type LeaderboardEntry,
  LIMITS,
  type Phase,
  type PlayerSummary,
  type PlayerView,
  type Question,
  type Quiz,
  SCORING,
} from '@paraquiz/shared'
import type { Clock } from './clock.ts'
import { err, ok, type Result } from './result.ts'
import { computePoints } from './scoring.ts'

export interface GameRoomOptions {
  pin: string
  quiz: Quiz
  clock: Clock
  generateId: () => string
  maxPlayers?: number
}

interface Player {
  id: string
  nickname: string
  score: number
  streak: number
  connected: boolean
  lastResult: AnswerResult | null
}

interface Answer {
  choiceIndex: number
  answeredAt: number
}

interface Round {
  index: number
  startedAt: number
  endsAt: number
  answers: Map<string, Answer>
}

/**
 * Pure game state machine (plan §3): lobby -> question -> reveal -> leaderboard -> ... -> finished.
 * No sockets, no timers: time comes from the injected Clock, the transport calls tick().
 */
export class GameRoom {
  readonly pin: string
  private readonly quiz: Quiz
  private readonly clock: Clock
  private readonly generateId: () => string
  private readonly maxPlayers: number
  private readonly players = new Map<string, Player>()
  private currentPhase: Phase = 'lobby'
  private round: Round | null = null

  constructor(opts: GameRoomOptions) {
    this.pin = opts.pin
    this.quiz = opts.quiz
    this.clock = opts.clock
    this.generateId = opts.generateId
    this.maxPlayers = opts.maxPlayers ?? LIMITS.maxPlayersPerRoom
  }

  get phase(): Phase {
    return this.currentPhase
  }

  get roundEndsAt(): number | null {
    return this.currentPhase === 'question' && this.round ? this.round.endsAt : null
  }

  join(nickname: string): Result<{ playerId: string }> {
    if (this.currentPhase !== 'lobby') return err('GAME_ALREADY_STARTED')
    const trimmed = nickname.trim()
    const key = trimmed.toLowerCase()
    for (const player of this.players.values()) {
      if (player.nickname.toLowerCase() === key) return err('NICKNAME_TAKEN')
    }
    if (this.players.size >= this.maxPlayers) return err('ROOM_FULL')
    const id = this.generateId()
    this.players.set(id, {
      id,
      nickname: trimmed,
      score: 0,
      streak: 0,
      connected: true,
      lastResult: null,
    })
    return ok({ playerId: id })
  }

  kick(playerId: string): Result {
    if (this.currentPhase !== 'lobby') return err('INVALID_STATE')
    if (!this.players.delete(playerId)) return err('INVALID_PAYLOAD')
    return ok()
  }

  hasPlayer(playerId: string): boolean {
    return this.players.has(playerId)
  }

  setConnected(playerId: string, connected: boolean): void {
    const player = this.players.get(playerId)
    if (!player) return
    player.connected = connected
    if (!connected) this.endRoundIfEveryoneAnswered()
  }

  start(): Result {
    if (this.currentPhase !== 'lobby') return err('INVALID_STATE')
    if (this.players.size === 0) return err('NO_PLAYERS')
    this.startQuestion(0)
    return ok()
  }

  answer(playerId: string, questionIndex: number, choiceIndex: number): Result {
    const round = this.round
    if (this.currentPhase !== 'question' || !round) return err('INVALID_STATE')
    const player = this.players.get(playerId)
    if (!player) return err('INVALID_PAYLOAD')
    if (questionIndex !== round.index) return err('WRONG_QUESTION')
    const question = this.questionAt(round.index)
    if (
      !Number.isInteger(choiceIndex) ||
      choiceIndex < 0 ||
      choiceIndex >= question.choices.length
    ) {
      return err('INVALID_PAYLOAD')
    }
    if (round.answers.has(playerId)) return err('ALREADY_ANSWERED')
    const now = this.clock.now()
    if (now > round.endsAt + SCORING.lateAnswerGraceMs) return err('TOO_LATE')
    round.answers.set(playerId, { choiceIndex, answeredAt: now })
    this.endRoundIfEveryoneAnswered()
    return ok()
  }

  next(): Result {
    switch (this.currentPhase) {
      case 'question':
        this.endRound()
        return ok()
      case 'reveal':
        this.currentPhase = this.isLastQuestion() ? 'finished' : 'leaderboard'
        return ok()
      case 'leaderboard':
        this.startQuestion((this.round?.index ?? -1) + 1)
        return ok()
      default:
        return err('INVALID_STATE')
    }
  }

  tick(): boolean {
    const endsAt = this.roundEndsAt
    if (endsAt === null || this.clock.now() < endsAt) return false
    this.endRound()
    return true
  }

  toHostView(): HostView {
    const round = this.round
    const question = round && this.showsQuestion() ? this.questionAt(round.index) : null
    return {
      role: 'host',
      pin: this.pin,
      phase: this.currentPhase,
      quizTitle: this.quiz.title,
      serverNow: this.clock.now(),
      players: [...this.players.values()].map(toSummary),
      questionIndex: round?.index ?? -1,
      totalQuestions: this.quiz.questions.length,
      question:
        round && question
          ? {
              text: question.text,
              choices: [...question.choices],
              timeLimitSec: question.timeLimitSec,
              startedAt: round.startedAt,
              endsAt: round.endsAt,
            }
          : null,
      answeredCount: round ? round.answers.size : 0,
      reveal:
        this.currentPhase === 'reveal' && round && question
          ? { correctIndex: question.correctIndex, counts: countChoices(round, question) }
          : null,
      leaderboard: this.leaderboard(),
    }
  }

  toPlayerView(playerId: string): PlayerView {
    const player = this.players.get(playerId)
    if (!player) throw new Error(`Unknown player ${playerId}`)
    const round = this.round
    const question = round && this.showsQuestion() ? this.questionAt(round.index) : null
    const showsResult =
      this.currentPhase === 'reveal' ||
      this.currentPhase === 'leaderboard' ||
      this.currentPhase === 'finished'
    const rank =
      this.currentPhase === 'lobby'
        ? null
        : (this.leaderboard().find((e) => e.playerId === playerId)?.rank ?? null)
    return {
      role: 'player',
      pin: this.pin,
      phase: this.currentPhase,
      quizTitle: this.quiz.title,
      serverNow: this.clock.now(),
      playerId: player.id,
      nickname: player.nickname,
      score: player.score,
      rank,
      totalPlayers: this.players.size,
      questionIndex: round?.index ?? -1,
      totalQuestions: this.quiz.questions.length,
      // NFR-1: built field by field so the correct answer can never leak through a spread.
      question:
        round && question
          ? {
              text: question.text,
              choicesCount: question.choices.length,
              timeLimitSec: question.timeLimitSec,
              startedAt: round.startedAt,
              endsAt: round.endsAt,
            }
          : null,
      myAnswer: round?.answers.get(playerId)?.choiceIndex ?? null,
      lastResult: showsResult && player.lastResult ? { ...player.lastResult } : null,
    }
  }

  private showsQuestion(): boolean {
    return this.currentPhase === 'question' || this.currentPhase === 'reveal'
  }

  private questionAt(index: number): Question {
    const question = this.quiz.questions[index]
    if (!question) throw new Error(`Question ${index} does not exist`)
    return question
  }

  private isLastQuestion(): boolean {
    return (this.round?.index ?? -1) >= this.quiz.questions.length - 1
  }

  private startQuestion(index: number): void {
    const question = this.questionAt(index)
    const startedAt = this.clock.now()
    this.round = {
      index,
      startedAt,
      endsAt: startedAt + question.timeLimitSec * 1000,
      answers: new Map(),
    }
    for (const player of this.players.values()) player.lastResult = null
    this.currentPhase = 'question'
  }

  private endRoundIfEveryoneAnswered(): void {
    const round = this.round
    if (this.currentPhase !== 'question' || !round) return
    const connected = [...this.players.values()].filter((p) => p.connected)
    if (connected.length === 0) return
    if (connected.every((p) => round.answers.has(p.id))) this.endRound()
  }

  /** Awards points (FR-13) and moves to reveal. */
  private endRound(): void {
    const round = this.round
    if (this.currentPhase !== 'question' || !round) return
    const question = this.questionAt(round.index)
    const timeLimitMs = question.timeLimitSec * 1000
    for (const player of this.players.values()) {
      const answer = round.answers.get(player.id)
      const correct = answer !== undefined && answer.choiceIndex === question.correctIndex
      player.streak = correct ? player.streak + 1 : 0
      const pointsGained = answer
        ? computePoints({
            correct,
            elapsedMs: answer.answeredAt - round.startedAt,
            timeLimitMs,
            streak: player.streak,
          })
        : 0
      player.score += pointsGained
      player.lastResult = {
        correct,
        pointsGained,
        streak: player.streak,
        correctIndex: question.correctIndex,
      }
    }
    this.currentPhase = 'reveal'
  }

  private leaderboard(): LeaderboardEntry[] {
    const sorted = [...this.players.values()].sort(
      (a, b) => b.score - a.score || compareNicknames(a.nickname, b.nickname),
    )
    const entries: LeaderboardEntry[] = []
    sorted.forEach((player, i) => {
      const previous = entries[i - 1]
      const rank = previous && previous.score === player.score ? previous.rank : i + 1
      entries.push({ playerId: player.id, nickname: player.nickname, score: player.score, rank })
    })
    return entries
  }
}

function toSummary(p: Player): PlayerSummary {
  return { id: p.id, nickname: p.nickname, score: p.score, connected: p.connected }
}

function compareNicknames(a: string, b: string): number {
  if (a === b) return 0
  return a < b ? -1 : 1
}

function countChoices(round: Round, question: Question): number[] {
  const counts = question.choices.map(() => 0)
  for (const answer of round.answers.values()) {
    counts[answer.choiceIndex] = (counts[answer.choiceIndex] ?? 0) + 1
  }
  return counts
}
