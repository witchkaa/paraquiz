import type { Quiz, QuizInput, QuizSummary } from '@paraquiz/shared'

export async function fetchQuizzes(): Promise<QuizSummary[]> {
  const res = await fetch('/api/quizzes')
  if (!res.ok) throw new Error(`HTTP ${res.status}`)
  return (await res.json()) as QuizSummary[]
}

export type CreateQuizResult = { ok: true; quiz: Quiz } | { ok: false; status: number }

/**
 * POST /api/quizzes. `hostKey` goes into X-Host-Key; the server requires it only when it runs with HOST_KEY
 * (401 without it). 429 = rate limited.
 */
export async function createQuiz(input: QuizInput, hostKey?: string): Promise<CreateQuizResult> {
  const headers: Record<string, string> = { 'Content-Type': 'application/json' }
  if (hostKey) headers['X-Host-Key'] = hostKey
  const res = await fetch('/api/quizzes', {
    method: 'POST',
    headers,
    body: JSON.stringify(input),
  })
  if (!res.ok) return { ok: false, status: res.status }
  return { ok: true, quiz: (await res.json()) as Quiz }
}
