import type { QuizInput } from '@paraquiz/shared'
import { Link, useNavigate } from 'react-router'
import { createQuiz } from '../lib/api.ts'
import { errorMessage } from '../lib/errors.ts'
import { QuizEditor } from './QuizEditor.tsx'
import { useHostKeyPrompt } from './useHostKeyPrompt.tsx'

export function QuizEditorPage() {
  const navigate = useNavigate()
  const hostKey = useHostKeyPrompt()

  async function save(quiz: QuizInput): Promise<string | null> {
    try {
      const res = await hostKey.withHostKey(
        (key) => createQuiz(quiz, key),
        (r) => !r.ok && r.status === 401,
      )
      if (res === null) return 'Без ключа ведучого квіз не зберегти.'
      if (res.ok) {
        navigate('/host')
        return null
      }
      if (res.status === 400) return 'Сервер відхилив квіз — перевір поля.'
      if (res.status === 429) return errorMessage('RATE_LIMITED')
      return `Не вдалося зберегти квіз (HTTP ${res.status}).`
    } catch {
      return 'Немає зв’язку із сервером. Спробуй ще раз.'
    }
  }

  return (
    <main className="screen screen--host">
      <header className="topbar">
        <Link to="/host" className="logo">
          ParaQuiz
        </Link>
        <span className="topbar-title">Новий квіз</span>
        <Link to="/host" className="btn btn--ghost">
          Скасувати
        </Link>
      </header>
      {hostKey.form}
      <QuizEditor onSave={save} />
    </main>
  )
}
