import { z } from 'zod'

/**
 * Runtime schemas for everything a client can send to the server (NFR-3).
 * The server validates every inbound payload with these; the web app reuses them for form validation.
 */

export const LIMITS = {
  nicknameMax: 20,
  quizTitleMax: 80,
  questionTextMax: 200,
  choiceTextMax: 80,
  minChoices: 2,
  maxChoices: 4,
  minQuestions: 1,
  maxQuestions: 50,
  minTimeLimitSec: 5,
  maxTimeLimitSec: 120,
  maxPlayersPerRoom: 1000,
} as const

export const PinSchema = z.string().regex(/^\d{6}$/, 'PIN must be 6 digits')
export const TokenSchema = z.string().min(16).max(128)

export const NicknameSchema = z
  .string()
  .trim()
  .min(1, 'Nickname is required')
  .max(LIMITS.nicknameMax, `Nickname must be at most ${LIMITS.nicknameMax} characters`)

export const QuestionSchema = z
  .object({
    text: z.string().trim().min(1).max(LIMITS.questionTextMax),
    choices: z
      .array(z.string().trim().min(1).max(LIMITS.choiceTextMax))
      .min(LIMITS.minChoices)
      .max(LIMITS.maxChoices),
    correctIndex: z.number().int().min(0),
    timeLimitSec: z.number().int().min(LIMITS.minTimeLimitSec).max(LIMITS.maxTimeLimitSec),
  })
  .refine((q) => q.correctIndex < q.choices.length, {
    message: 'correctIndex must point to an existing choice',
    path: ['correctIndex'],
  })

export const QuizInputSchema = z.object({
  title: z.string().trim().min(1).max(LIMITS.quizTitleMax),
  questions: z.array(QuestionSchema).min(LIMITS.minQuestions).max(LIMITS.maxQuestions),
})

export const QuizSchema = QuizInputSchema.extend({
  id: z.string().min(1),
  createdAt: z.string(),
})

// ---- Socket command payloads (client -> server) ----

/** hostKey is required only when the server runs with HOST_KEY set (ADR-0017). */
export const HostCreatePayload = z.object({
  quizId: z.string().min(1),
  hostKey: z.string().min(1).max(200).optional(),
})
export const HostAuthPayload = z.object({ pin: PinSchema, hostToken: TokenSchema })
export const HostKickPayload = HostAuthPayload.extend({ playerId: z.string().min(1) })
/**
 * host:next names the screen the host is looking at. A click that raced an auto-reveal or a deadline
 * is then rejected with INVALID_STATE instead of skipping the reveal screen (review R8).
 */
export const HostNextPayload = HostAuthPayload.extend({
  expectedPhase: z.enum(['question', 'reveal', 'leaderboard']),
  expectedQuestionIndex: z
    .number()
    .int()
    .min(0)
    .max(LIMITS.maxQuestions - 1),
})

export const PlayerJoinPayload = z.object({ pin: PinSchema, nickname: NicknameSchema })
export const PlayerRejoinPayload = z.object({ pin: PinSchema, sessionToken: TokenSchema })
export const PlayerAnswerPayload = z.object({
  pin: PinSchema,
  questionIndex: z
    .number()
    .int()
    .min(0)
    .max(LIMITS.maxQuestions - 1),
  choiceIndex: z
    .number()
    .int()
    .min(0)
    .max(LIMITS.maxChoices - 1),
})

export type Question = z.infer<typeof QuestionSchema>
export type QuizInput = z.infer<typeof QuizInputSchema>
export type Quiz = z.infer<typeof QuizSchema>
export type HostCreate = z.infer<typeof HostCreatePayload>
export type HostAuth = z.infer<typeof HostAuthPayload>
export type HostNext = z.infer<typeof HostNextPayload>
export type HostKick = z.infer<typeof HostKickPayload>
export type PlayerJoin = z.infer<typeof PlayerJoinPayload>
export type PlayerRejoin = z.infer<typeof PlayerRejoinPayload>
export type PlayerAnswer = z.infer<typeof PlayerAnswerPayload>
