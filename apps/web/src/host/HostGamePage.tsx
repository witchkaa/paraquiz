import { Link, useParams } from 'react-router'
import { ConnectionIndicator } from '../components/ConnectionIndicator.tsx'
import { useConnectionStatus } from '../lib/useConnectionStatus.ts'
import {
  HostFinished,
  HostLeaderboard,
  HostLobby,
  HostQuestion,
  HostReveal,
} from './HostScreens.tsx'
import { useHostGame } from './useHostGame.ts'

export function HostGamePage() {
  const { pin = '' } = useParams()
  const game = useHostGame(pin)
  const status = useConnectionStatus()
  const { view } = game

  if (game.unauthorized && !view) {
    return (
      <main className="screen screen--host center">
        <div className="card">
          <h1>Немає доступу до гри {pin}</h1>
          <p className="muted">{game.error ?? 'Цю гру запущено в іншій вкладці або браузері.'}</p>
          <Link className="btn btn--primary" to="/host">
            До списку квізів
          </Link>
        </div>
      </main>
    )
  }

  const joinUrl = `${window.location.origin}/play?pin=${pin}`

  return (
    <main className="screen screen--host">
      <header className="topbar">
        <Link to="/host" className="logo">
          ParaQuiz
        </Link>
        {view && <span className="topbar-title">{view.quizTitle}</span>}
        {view && view.phase !== 'lobby' && <span className="topbar-pin">PIN {view.pin}</span>}
      </header>
      <ConnectionIndicator status={status} />
      {game.error && (
        <div className="toast" role="alert">
          {game.error}
          <button
            type="button"
            className="toast-close"
            onClick={game.clearError}
            aria-label="Закрити"
          >
            ✕
          </button>
        </div>
      )}
      {!view && <p className="center muted">Завантаження гри…</p>}
      {view?.phase === 'lobby' && (
        <HostLobby
          view={view}
          joinUrl={joinUrl}
          onStart={() => void game.start()}
          onKick={(id) => void game.kick(id)}
        />
      )}
      {view?.phase === 'question' && (
        <HostQuestion
          view={view}
          receivedAt={game.receivedAt}
          onNext={() => void game.next()}
          nextDisabled={game.nextPending}
        />
      )}
      {view?.phase === 'reveal' && (
        <HostReveal view={view} onNext={() => void game.next()} nextDisabled={game.nextPending} />
      )}
      {view?.phase === 'leaderboard' && (
        <HostLeaderboard
          view={view}
          onNext={() => void game.next()}
          nextDisabled={game.nextPending}
        />
      )}
      {view?.phase === 'finished' && <HostFinished view={view} />}
    </main>
  )
}
