import type { Quiz, QuizInput, QuizSummary } from '@paraquiz/shared'
import { generateId as defaultGenerateId } from '../rooms/tokens.ts'
import { type QuizStore, sortSummaries, toSummary } from './quiz-store.ts'

export interface InMemoryQuizStoreOptions {
  generateId?: () => string
  now?: () => Date
}

export class InMemoryQuizStore implements QuizStore {
  private readonly quizzes = new Map<string, Quiz>()
  private readonly generateId: () => string
  private readonly now: () => Date

  constructor(initial: Quiz[] = [], opts: InMemoryQuizStoreOptions = {}) {
    for (const quiz of initial) this.quizzes.set(quiz.id, structuredClone(quiz))
    this.generateId = opts.generateId ?? defaultGenerateId
    this.now = opts.now ?? (() => new Date())
  }

  async list(): Promise<QuizSummary[]> {
    return sortSummaries([...this.quizzes.values()].map(toSummary))
  }

  async get(id: string): Promise<Quiz | undefined> {
    const quiz = this.quizzes.get(id)
    return quiz ? structuredClone(quiz) : undefined
  }

  async create(input: QuizInput): Promise<Quiz> {
    const quiz: Quiz = {
      ...structuredClone(input),
      id: this.generateId(),
      createdAt: this.now().toISOString(),
    }
    this.quizzes.set(quiz.id, quiz)
    return structuredClone(quiz)
  }
}
