import { useParams } from 'react-router'
import { PlayerScreen } from './PlayerScreen.tsx'
import { usePlayerGame } from './usePlayerGame.ts'

export function PlayerGamePage() {
  const { pin = '' } = useParams()
  const game = usePlayerGame(pin)
  const { view } = game

  return (
    <main className="screen screen--player">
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
