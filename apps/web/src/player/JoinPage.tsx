import { Link, useLocation, useSearchParams } from 'react-router'
import { JoinForm } from '../components/JoinForm.tsx'
import type { JoinPageState } from './usePlayerGame.ts'

function readMessage(state: unknown): string | null {
  if (typeof state === 'object' && state !== null && 'message' in state) {
    const { message } = state as JoinPageState
    return typeof message === 'string' ? message : null
  }
  return null
}

export function JoinPage() {
  const [params] = useSearchParams()
  const location = useLocation()
  const pin = (params.get('pin') ?? '').replace(/\D/g, '').slice(0, 6)
  return (
    <main className="screen screen--player center">
      <Link to="/" className="logo logo--big">
        ParaQuiz
      </Link>
      <JoinForm key={pin} initialPin={pin} notice={readMessage(location.state)} />
    </main>
  )
}

export function LandingPage() {
  return (
    <main className="screen screen--landing center">
      <h1 className="logo logo--hero">ParaQuiz</h1>
      <p className="tagline">Швидкий квіз для пари — з телефона, без реєстрації</p>
      <h2 className="landing-cta">Приєднатися до гри</h2>
      <JoinForm />
      <Link className="link-host" to="/host">
        Я викладач
      </Link>
    </main>
  )
}
