import { describe, expect, it } from 'vitest'
import {
  NicknameSchema,
  PlayerAnswerPayload,
  QuestionSchema,
  QuizInputSchema,
} from '../src/index.ts'

describe('QuestionSchema', () => {
  const base = { text: 'Q?', choices: ['a', 'b'], correctIndex: 1, timeLimitSec: 20 }

  it('accepts a valid question', () => {
    expect(QuestionSchema.safeParse(base).success).toBe(true)
  })

  it('rejects correctIndex outside of choices', () => {
    expect(QuestionSchema.safeParse({ ...base, correctIndex: 2 }).success).toBe(false)
  })

  it('rejects more than 4 choices and fewer than 2', () => {
    expect(QuestionSchema.safeParse({ ...base, choices: ['a'] }).success).toBe(false)
    expect(QuestionSchema.safeParse({ ...base, choices: ['a', 'b', 'c', 'd', 'e'] }).success).toBe(
      false,
    )
  })

  it('enforces time limit bounds', () => {
    expect(QuestionSchema.safeParse({ ...base, timeLimitSec: 4 }).success).toBe(false)
    expect(QuestionSchema.safeParse({ ...base, timeLimitSec: 121 }).success).toBe(false)
  })
})

describe('QuizInputSchema', () => {
  it('requires at least one question', () => {
    expect(QuizInputSchema.safeParse({ title: 'T', questions: [] }).success).toBe(false)
  })
})

describe('NicknameSchema', () => {
  it('trims and limits length', () => {
    expect(NicknameSchema.parse('  Bob  ')).toBe('Bob')
    expect(NicknameSchema.safeParse('   ').success).toBe(false)
    expect(NicknameSchema.safeParse('x'.repeat(21)).success).toBe(false)
  })
})

describe('PlayerAnswerPayload', () => {
  it('rejects non-integer and out-of-range choices', () => {
    expect(
      PlayerAnswerPayload.safeParse({ pin: '123456', questionIndex: 0, choiceIndex: 1.5 }).success,
    ).toBe(false)
    expect(
      PlayerAnswerPayload.safeParse({ pin: '123456', questionIndex: 0, choiceIndex: 4 }).success,
    ).toBe(false)
    expect(
      PlayerAnswerPayload.safeParse({ pin: '12345', questionIndex: 0, choiceIndex: 0 }).success,
    ).toBe(false)
  })
})
