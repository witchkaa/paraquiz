import type {
  HostAuth,
  HostCreate,
  HostKick,
  PlayerAnswer,
  PlayerJoin,
  PlayerRejoin,
} from './schemas.ts'

/**
 * Socket.IO protocol contract between apps/server and apps/web.
 *
 * Rules (see ADR-0004, ADR-0005):
 * - The server is authoritative. After every state change it pushes a FULL snapshot:
 *   `host:state` to the host, `player:state` to each player individually.
 * - Commands from clients are acknowledged via Socket.IO ack callbacks with `Ack<T>`.
 * - `PlayerView` never contains the correct answer while phase === 'question' (NFR-1).
 * - All timestamps are server epoch milliseconds; every view carries `serverNow`
 *   so clients can compensate for clock skew when rendering countdowns.
 */

export type Phase = 'lobby' | 'question' | 'reveal' | 'leaderboard' | 'finished'

export type ErrorCode =
  | 'INVALID_PAYLOAD'
  | 'QUIZ_NOT_FOUND'
  | 'ROOM_NOT_FOUND'
  | 'ROOM_FULL'
  | 'GAME_ALREADY_STARTED'
  | 'NICKNAME_TAKEN'
  | 'NOT_AUTHORIZED'
  | 'INVALID_STATE'
  | 'NO_PLAYERS'
  | 'ALREADY_ANSWERED'
  | 'TOO_LATE'
  | 'WRONG_QUESTION'
  | 'KICKED'

export type Ack<T = Record<string, never>> =
  | ({ ok: true } & T)
  | { ok: false; error: ErrorCode; message?: string }

export interface PlayerSummary {
  id: string
  nickname: string
  score: number
  connected: boolean
}

export interface LeaderboardEntry {
  playerId: string
  nickname: string
  score: number
  rank: number
}

/** Question as shown on the host screen during `question` (no correct answer yet). */
export interface HostQuestion {
  text: string
  choices: string[]
  timeLimitSec: number
  startedAt: number
  endsAt: number
}

export interface RevealInfo {
  correctIndex: number
  /** counts[i] = number of players who picked choice i */
  counts: number[]
}

export interface HostView {
  role: 'host'
  pin: string
  phase: Phase
  quizTitle: string
  serverNow: number
  players: PlayerSummary[]
  questionIndex: number // -1 in lobby
  totalQuestions: number
  question: HostQuestion | null // present in question / reveal
  answeredCount: number
  reveal: RevealInfo | null // present in reveal
  leaderboard: LeaderboardEntry[] // full sorted list; UI shows top-5 / podium
}

/** What a player's phone sees about the current question: no correct answer, ever, before reveal. */
export interface PlayerQuestion {
  text: string
  choicesCount: number
  timeLimitSec: number
  startedAt: number
  endsAt: number
}

export interface AnswerResult {
  correct: boolean
  pointsGained: number
  streak: number
  correctIndex: number
}

export interface PlayerView {
  role: 'player'
  pin: string
  phase: Phase
  quizTitle: string
  serverNow: number
  playerId: string
  nickname: string
  score: number
  rank: number | null // null in lobby
  totalPlayers: number
  questionIndex: number
  totalQuestions: number
  question: PlayerQuestion | null // present in question / reveal
  myAnswer: number | null // choice picked for the current question
  lastResult: AnswerResult | null // present in reveal / leaderboard / finished
}

export interface ClientToServerEvents {
  'host:create': (p: HostCreate, ack: (r: Ack<{ pin: string; hostToken: string }>) => void) => void
  'host:resume': (p: HostAuth, ack: (r: Ack) => void) => void
  'host:start': (p: HostAuth, ack: (r: Ack) => void) => void
  /** Advance: question -> reveal -> leaderboard -> next question | finished */
  'host:next': (p: HostAuth, ack: (r: Ack) => void) => void
  'host:kick': (p: HostKick, ack: (r: Ack) => void) => void

  'player:join': (
    p: PlayerJoin,
    ack: (r: Ack<{ playerId: string; sessionToken: string }>) => void,
  ) => void
  'player:rejoin': (p: PlayerRejoin, ack: (r: Ack<{ playerId: string }>) => void) => void
  'player:answer': (p: PlayerAnswer, ack: (r: Ack) => void) => void
}

export interface ServerToClientEvents {
  'host:state': (view: HostView) => void
  'player:state': (view: PlayerView) => void
  /** Sent to a player who was kicked or whose room closed. Client should return to the join page. */
  'player:removed': (reason: 'KICKED' | 'ROOM_CLOSED') => void
}

// ---- REST API (apps/server, prefix /api) ----
// GET  /api/quizzes        -> QuizSummary[]
// GET  /api/quizzes/:id    -> Quiz (includes correct answers; host-side only)
// POST /api/quizzes        -> body QuizInput, 201 Quiz | 400 { error: 'INVALID_PAYLOAD', issues }
// GET  /api/health         -> { ok: true }

export interface QuizSummary {
  id: string
  title: string
  questionCount: number
  createdAt: string
}
