import type { Quiz, QuizInput, QuizSummary } from '@paraquiz/shared'

export async function fetchQuizzes(): Promise<QuizSummary[]> {
  const res = await fetch('/api/quizzes')
  if (!res.ok) throw new Error(`HTTP ${res.status}`)
  return (await res.json()) as QuizSummary[]
}

export type CreateQuizResult = { ok: true; quiz: Quiz } | { ok: false; status: number }

export async function createQuiz(input: QuizInput): Promise<CreateQuizResult> {
  const res = await fetch('/api/quizzes', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(input),
  })
  if (!res.ok) return { ok: false, status: res.status }
  return { ok: true, quiz: (await res.json()) as Quiz }
}
