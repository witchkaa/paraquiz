import { z } from 'zod'
import {
  HostAuthPayload,
  HostCreatePayload,
  HostKickPayload,
  HostNextPayload,
  PlayerAnswerPayload,
  PlayerJoinPayload,
  PlayerRejoinPayload,
} from './schemas.ts'

/**
 * Protocol contract v2 between the Java server (server/) and the web client (apps/web).
 *
 * Source of truth: these zod schemas. `npm run contract:export` turns them into JSON Schema files in
 * contract/schemas/, which the Java server loads to validate every inbound message and which its
 * contract tests use to validate every outbound message (ADR-0014).
 *
 * Transport: one plain WebSocket per tab at /ws, JSON text frames (ADR-0010).
 *   client -> server  { type: <command>, id: <int>, payload }      request, answered by an `ack`
 *   client -> server  { type: 'sys:pong', payload: { t } }          reply to a server ping, no ack
 *   server -> client  { type: 'ack', id, result: Ack }
 *   server -> client  { type: 'host:state' | 'player:state' | 'player:removed' | 'sys:ping', payload }
 *
 * Rules:
 * - The server is authoritative and pushes FULL personalised snapshots (ADR-0004).
 * - PlayerView never contains the correct answer while phase === 'question' (NFR-1).
 * - Timestamps are server epoch ms; each view carries serverNow for clock-skew correction.
 */

export const PhaseSchema = z.enum(['lobby', 'question', 'reveal', 'leaderboard', 'finished'])
export type Phase = z.infer<typeof PhaseSchema>

export const ErrorCodeSchema = z.enum([
  'INVALID_PAYLOAD',
  'QUIZ_NOT_FOUND',
  'ROOM_NOT_FOUND',
  'ROOM_FULL',
  'GAME_ALREADY_STARTED',
  'NICKNAME_TAKEN',
  'NOT_AUTHORIZED',
  'INVALID_STATE',
  'NO_PLAYERS',
  'ALREADY_ANSWERED',
  'TOO_LATE',
  'WRONG_QUESTION',
  'KICKED',
  'RATE_LIMITED',
  /** the room was busy (lock not acquired in time): safe to retry with a small backoff (review R5) */
  'ROOM_BUSY',
  'INTERNAL',
])
export type ErrorCode = z.infer<typeof ErrorCodeSchema>

export const AckErrorSchema = z.object({
  ok: z.literal(false),
  error: ErrorCodeSchema,
  message: z.string().optional(),
})

/** Ack with no extra fields on success. */
export const EmptyAckSchema = z.union([z.object({ ok: z.literal(true) }), AckErrorSchema])

export type AckError = z.infer<typeof AckErrorSchema>
/** `Ack` = `{ ok: true }` ; `Ack<{ pin: string }>` = `{ ok: true, pin: string }` ; or an AckError. */
// biome-ignore lint/complexity/noBannedTypes: `{}` is the intended "no extra fields" default
export type Ack<T extends object = {}> = ({ ok: true } & T) | AckError

// ---- Views (server -> client snapshots) ----

export const PlayerSummarySchema = z.object({
  id: z.string(),
  nickname: z.string(),
  score: z.number().int(),
  connected: z.boolean(),
})

export const LeaderboardEntrySchema = z.object({
  playerId: z.string(),
  nickname: z.string(),
  score: z.number().int(),
  rank: z.number().int().min(1),
})

/** Question on the host screen during question/reveal. No correct answer here. */
export const HostQuestionSchema = z.object({
  text: z.string(),
  choices: z.array(z.string()),
  timeLimitSec: z.number().int(),
  startedAt: z.number().int(),
  endsAt: z.number().int(),
})

export const RevealInfoSchema = z.object({
  correctIndex: z.number().int(),
  /** counts[i] = number of players who picked choice i */
  counts: z.array(z.number().int()),
})

export const QuestionFlagSchema = z.enum([
  'TOO_EASY', // difficulty > 0.9
  'TOO_HARD', // difficulty < 0.2
  'LOW_DISCRIMINATION', // 0 <= D < 0.2
  'NEGATIVE_DISCRIMINATION', // D < 0: weak students did better — answer key may be wrong
  'STRONG_DISTRACTOR', // a wrong choice picked by more upper-group than lower-group students
])

/** Classical test theory item analysis for one question (ADR-0013, FR-18). */
export const QuestionAnalyticsSchema = z.object({
  questionIndex: z.number().int(),
  text: z.string(),
  choices: z.array(z.string()),
  correctIndex: z.number().int(),
  /** players who answered at all */
  responses: z.number().int(),
  /** p-value: share of ALL participants who answered correctly (no answer = incorrect) */
  difficulty: z.number().nullable(),
  /** D = p(upper 27%) - p(lower 27%), groups formed by number of correct answers */
  discrimination: z.number().nullable(),
  /** corrected item-total correlation (item excluded from the total) */
  pointBiserial: z.number().nullable(),
  choiceCounts: z.array(z.number().int()),
  upperChoiceCounts: z.array(z.number().int()),
  lowerChoiceCounts: z.array(z.number().int()),
  /** size of each of the upper / lower groups (g = max(1, round(0.27 N))); null when N < 2 */
  groupSize: z.number().int().nullable(),
  /** mean effective response time of correct answers, ms */
  meanCorrectTimeMs: z.number().nullable(),
  flags: z.array(QuestionFlagSchema),
})

export const GameAnalyticsSchema = z.object({
  participants: z.number().int(),
  /** false when participants < 10: statistics are shown with a warning */
  reliableSample: z.boolean(),
  /** mean share of correct answers per participant, 0..1 */
  meanCorrectRate: z.number().nullable(),
  /** KR-20 internal consistency of the whole quiz, null if undefined (< 2 questions or zero variance) */
  kr20: z.number().nullable(),
  questions: z.array(QuestionAnalyticsSchema),
})

export const HostViewSchema = z.object({
  role: z.literal('host'),
  pin: z.string(),
  phase: PhaseSchema,
  quizTitle: z.string(),
  serverNow: z.number().int(),
  players: z.array(PlayerSummarySchema),
  questionIndex: z.number().int(), // -1 in lobby
  totalQuestions: z.number().int(),
  question: HostQuestionSchema.nullable(), // question / reveal
  answeredCount: z.number().int(),
  reveal: RevealInfoSchema.nullable(), // reveal
  leaderboard: z.array(LeaderboardEntrySchema), // full, sorted
  analytics: GameAnalyticsSchema.nullable(), // finished
})

/** What a phone sees about the current question: never the correct answer before reveal. */
export const PlayerQuestionSchema = z.object({
  text: z.string(),
  choicesCount: z.number().int(),
  timeLimitSec: z.number().int(),
  startedAt: z.number().int(),
  endsAt: z.number().int(),
})

export const AnswerResultSchema = z.object({
  correct: z.boolean(),
  pointsGained: z.number().int(),
  streak: z.number().int(),
  correctIndex: z.number().int(),
  /** response time after latency compensation (ADR-0012); null if no answer */
  responseTimeMs: z.number().int().nullable(),
})

export const PlayerViewSchema = z.object({
  role: z.literal('player'),
  pin: z.string(),
  phase: PhaseSchema,
  quizTitle: z.string(),
  serverNow: z.number().int(),
  playerId: z.string(),
  nickname: z.string(),
  score: z.number().int(),
  rank: z.number().int().nullable(), // null in lobby
  totalPlayers: z.number().int(),
  questionIndex: z.number().int(),
  totalQuestions: z.number().int(),
  question: PlayerQuestionSchema.nullable(),
  myAnswer: z.number().int().nullable(),
  lastResult: AnswerResultSchema.nullable(), // reveal / leaderboard / finished
})

export type PlayerSummary = z.infer<typeof PlayerSummarySchema>
export type LeaderboardEntry = z.infer<typeof LeaderboardEntrySchema>
export type HostQuestion = z.infer<typeof HostQuestionSchema>
export type RevealInfo = z.infer<typeof RevealInfoSchema>
export type QuestionFlag = z.infer<typeof QuestionFlagSchema>
export type QuestionAnalytics = z.infer<typeof QuestionAnalyticsSchema>
export type GameAnalytics = z.infer<typeof GameAnalyticsSchema>
export type HostView = z.infer<typeof HostViewSchema>
export type PlayerQuestion = z.infer<typeof PlayerQuestionSchema>
export type AnswerResult = z.infer<typeof AnswerResultSchema>
export type PlayerView = z.infer<typeof PlayerViewSchema>

// ---- Commands (client -> server), each answered with an ack ----

export const PinAckSchema = z.union([
  z.object({ ok: z.literal(true), pin: z.string(), hostToken: z.string() }),
  AckErrorSchema,
])
export const JoinAckSchema = z.union([
  z.object({ ok: z.literal(true), playerId: z.string(), sessionToken: z.string() }),
  AckErrorSchema,
])
export const RejoinAckSchema = z.union([
  z.object({ ok: z.literal(true), playerId: z.string() }),
  AckErrorSchema,
])

/** Every command: its payload schema and its ack schema. Single table used by both sides. */
export const COMMANDS = {
  'host:create': { payload: HostCreatePayload, ack: PinAckSchema },
  'host:resume': { payload: HostAuthPayload, ack: EmptyAckSchema },
  'host:start': { payload: HostAuthPayload, ack: EmptyAckSchema },
  /** Advance: question -> reveal -> leaderboard -> next question | finished */
  'host:next': { payload: HostNextPayload, ack: EmptyAckSchema },
  'host:kick': { payload: HostKickPayload, ack: EmptyAckSchema },
  'player:join': { payload: PlayerJoinPayload, ack: JoinAckSchema },
  'player:rejoin': { payload: PlayerRejoinPayload, ack: RejoinAckSchema },
  'player:answer': { payload: PlayerAnswerPayload, ack: EmptyAckSchema },
} as const

export type CommandType = keyof typeof COMMANDS
export type CommandPayload<C extends CommandType> = z.infer<(typeof COMMANDS)[C]['payload']>
export type CommandAck<C extends CommandType> = z.infer<(typeof COMMANDS)[C]['ack']>

// ---- Envelopes on the wire ----

export const SysPingSchema = z.object({ t: z.number().int() })
export const RemovedReasonSchema = z.enum(['KICKED', 'ROOM_CLOSED'])

export const ClientMessageSchema = z.discriminatedUnion('type', [
  ...(Object.keys(COMMANDS) as CommandType[]).map((type) =>
    z.object({
      type: z.literal(type),
      id: z.number().int().min(0),
      payload: COMMANDS[type].payload,
    }),
  ),
  z.object({ type: z.literal('sys:pong'), payload: SysPingSchema }),
] as unknown as [z.ZodObject, ...z.ZodObject[]])

export const ServerMessageSchema = z.discriminatedUnion('type', [
  z.object({
    type: z.literal('ack'),
    id: z.number().int(),
    result: z.looseObject({ ok: z.boolean() }),
  }),
  z.object({ type: z.literal('host:state'), payload: HostViewSchema }),
  z.object({ type: z.literal('player:state'), payload: PlayerViewSchema }),
  z.object({
    type: z.literal('player:removed'),
    payload: z.object({ reason: RemovedReasonSchema }),
  }),
  z.object({ type: z.literal('sys:ping'), payload: SysPingSchema }),
])

export type ServerMessage =
  | { type: 'ack'; id: number; result: { ok: boolean } & Record<string, unknown> }
  | { type: 'host:state'; payload: HostView }
  | { type: 'player:state'; payload: PlayerView }
  | { type: 'player:removed'; payload: { reason: z.infer<typeof RemovedReasonSchema> } }
  | { type: 'sys:ping'; payload: { t: number } }

// ---- REST API (server/, prefix /api) ----
// GET  /api/quizzes        -> QuizSummary[]
// (no GET /api/quizzes/{id}: it exposed the answer key to anyone with DevTools — review R1)
// POST /api/quizzes        -> Content-Type: application/json, body QuizInput, header X-Host-Key when the server has
//                             HOST_KEY set; 201 Quiz | 400 { error: 'INVALID_PAYLOAD', issues } | 401 NOT_AUTHORIZED
//                             | 415 non-JSON | 429 RATE_LIMITED
// GET  /api/health         -> { ok: true, instance: string }

export const QuizSummarySchema = z.object({
  id: z.string(),
  title: z.string(),
  questionCount: z.number().int(),
  createdAt: z.string(),
})
export type QuizSummary = z.infer<typeof QuizSummarySchema>
