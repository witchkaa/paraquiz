import type { Quiz, QuizInput, QuizSummary } from '@paraquiz/shared'

/** Persistence of quizzes (ADR-0006). Implementations: InMemoryQuizStore (tests), FileQuizStore. */
export interface QuizStore {
  list(): Promise<QuizSummary[]>
  get(id: string): Promise<Quiz | undefined>
  /** Input must already be validated with QuizInputSchema. */
  create(input: QuizInput): Promise<Quiz>
}

export function toSummary(quiz: Quiz): QuizSummary {
  return {
    id: quiz.id,
    title: quiz.title,
    questionCount: quiz.questions.length,
    createdAt: quiz.createdAt,
  }
}

export function sortSummaries(summaries: QuizSummary[]): QuizSummary[] {
  return summaries.sort(
    (a, b) => a.createdAt.localeCompare(b.createdAt) || a.title.localeCompare(b.title),
  )
}
