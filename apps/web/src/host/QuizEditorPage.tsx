import type { QuizInput } from '@paraquiz/shared'
import { Link, useNavigate } from 'react-router'
import { createQuiz } from '../lib/api.ts'
import { QuizEditor } from './QuizEditor.tsx'

export function QuizEditorPage() {
  const navigate = useNavigate()

  async function save(quiz: QuizInput): Promise<string | null> {
    try {
      const res = await createQuiz(quiz)
      if (res.ok) {
        navigate('/host')
        return null
      }
      return res.status === 400
        ? 'Сервер відхилив квіз — перевір поля.'
        : `Не вдалося зберегти квіз (HTTP ${res.status}).`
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
      <QuizEditor onSave={save} />
    </main>
  )
}
