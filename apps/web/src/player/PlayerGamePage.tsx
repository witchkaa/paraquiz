import { useParams } from 'react-router'
import { ConnectionIndicator } from '../components/ConnectionIndicator.tsx'
import { useConnectionStatus } from '../lib/useConnectionStatus.ts'
import { PlayerScreen } from './PlayerScreen.tsx'
import { usePlayerGame } from './usePlayerGame.ts'

export function PlayerGamePage() {
  const { pin = '' } = useParams()
  const game = usePlayerGame(pin)
  const status = useConnectionStatus()
  const { view } = game

  return (
    <main className="screen screen--player">
      <ConnectionIndicator status={status} />
      {view ? (
        <PlayerScreen
          view={view}
          receivedAt={game.receivedAt}
          answerSent={game.sentFor !== null && game.sentFor === view.questionIndex}
          error={game.error}
          onAnswer={(i) => void game.answer(i)}
        />
      ) : (
        <p className="center muted">{game.error ?? 'Підключення до гри…'}</p>
      )}
    </main>
  )
}
