import type { QuizSummary } from '@paraquiz/shared'
import { useEffect, useState } from 'react'
import { Link, useNavigate } from 'react-router'
import { fetchQuizzes } from '../lib/api.ts'
import { send } from '../lib/connection.ts'
import { errorMessage } from '../lib/errors.ts'
import { setHostToken } from '../lib/session.ts'
import { useHostKeyPrompt } from './useHostKeyPrompt.tsx'

type LoadState =
  | { status: 'loading' }
  | { status: 'error' }
  | { status: 'ready'; quizzes: QuizSummary[] }

export function QuizListPage() {
  const navigate = useNavigate()
  const [load, setLoad] = useState<LoadState>({ status: 'loading' })
  const [starting, setStarting] = useState<string | null>(null)
  const [error, setError] = useState<string | null>(null)
  const hostKey = useHostKeyPrompt()

  useEffect(() => {
    let cancelled = false
    fetchQuizzes()
      .then((quizzes) => {
        if (!cancelled) setLoad({ status: 'ready', quizzes })
      })
      .catch(() => {
        if (!cancelled) setLoad({ status: 'error' })
      })
    return () => {
      cancelled = true
    }
  }, [])

  async function start(quizId: string) {
    setStarting(quizId)
    setError(null)
    const res = await hostKey.withHostKey(
      (key) => send('host:create', key ? { quizId, hostKey: key } : { quizId }),
      (r) => !r.ok && r.error === 'NOT_AUTHORIZED',
    )
    setStarting(null)
    if (res === null) return // the teacher closed the host-key form
    if (!res.ok) {
      setError(errorMessage(res.error))
      return
    }
    setHostToken(res.pin, res.hostToken)
    navigate(`/host/game/${res.pin}`)
  }

  return (
    <main className="screen screen--host">
      <header className="topbar">
        <Link to="/" className="logo">
          ParaQuiz
        </Link>
        <span className="topbar-title">Мої квізи</span>
        <Link className="btn btn--primary" to="/host/new" data-testid="create-quiz">
          + Створити квіз
        </Link>
      </header>
      {hostKey.form}
      {error && (
        <p className="toast" role="alert">
          {error}
        </p>
      )}
      {load.status === 'loading' && <p className="muted center">Завантаження…</p>}
      {load.status === 'error' && (
        <p className="form-error center" role="alert">
          Не вдалося завантажити квізи. Перевір, чи запущено сервер.
        </p>
      )}
      {load.status === 'ready' && load.quizzes.length === 0 && (
        <p className="muted center">Квізів ще немає — створи перший!</p>
      )}
      {load.status === 'ready' && (
        <ul className="quiz-list">
          {load.quizzes.map((q) => (
            <li key={q.id} className="quiz-item card" data-testid={`quiz-item-${q.id}`}>
              <div>
                <h2 className="quiz-item__title">{q.title}</h2>
                <p className="muted">{questionsLabel(q.questionCount)}</p>
              </div>
              <button
                type="button"
                className="btn btn--primary btn--big"
                data-testid={`start-quiz-${q.id}`}
                disabled={starting !== null}
                onClick={() => void start(q.id)}
              >
                {starting === q.id ? 'Запуск…' : 'Запустити'}
              </button>
            </li>
          ))}
        </ul>
      )}
    </main>
  )
}

/** Ukrainian plural for "питання" is invariant, but keep the count readable. */
function questionsLabel(n: number): string {
  return `${n} питань`.replace(/^1 питань$/, '1 питання').replace(/^([234]) питань$/, '$1 питання')
}
