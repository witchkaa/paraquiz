import type { PlayerView } from '@paraquiz/shared'
import { AnswerGrid } from '../components/AnswerGrid.tsx'
import { Countdown } from '../components/Countdown.tsx'

interface PlayerScreenProps {
  view: PlayerView
  receivedAt: number
  /** true once this tab sent an answer for the current question (before the snapshot confirms it) */
  answerSent?: boolean
  error?: string | null
  onAnswer: (choiceIndex: number) => void
}

/** Pure rendering of a PlayerView: one screen per phase, no game logic. */
export function PlayerScreen({
  view,
  receivedAt,
  answerSent = false,
  error = null,
  onAnswer,
}: PlayerScreenProps) {
  return (
    <div className={`player-screen player-screen--${view.phase}`}>
      {view.phase !== 'lobby' && (
        <header className="player-bar">
          <bdi className="player-bar__name">{view.nickname}</bdi>
          {view.question && view.phase === 'question' && (
            <span className="player-bar__q">
              {view.questionIndex + 1}/{view.totalQuestions}
            </span>
          )}
          <span className="player-bar__score" data-testid="score">
            {view.score}
          </span>
        </header>
      )}
      {error && (
        <p className="toast" role="alert">
          {error}
        </p>
      )}
      <PhaseBody view={view} receivedAt={receivedAt} answerSent={answerSent} onAnswer={onAnswer} />
    </div>
  )
}

function PhaseBody({
  view,
  receivedAt,
  answerSent,
  onAnswer,
}: Required<Omit<PlayerScreenProps, 'error'>>) {
  switch (view.phase) {
    case 'lobby':
      return (
        <section className="player-center" data-testid="lobby-wait">
          <p className="big-emoji" aria-hidden="true">
            🎉
          </p>
          <h1>Ти в грі!</h1>
          <p className="player-nick">
            <bdi>{view.nickname}</bdi>
          </p>
          <p className="muted">Чекаємо на викладача…</p>
        </section>
      )
    case 'question': {
      const q = view.question
      if (!q) return <Waiting />
      if (view.myAnswer !== null || answerSent) {
        return (
          <section className="player-center" data-testid="answer-sent">
            <p className="big-emoji pulse" aria-hidden="true">
              ⏳
            </p>
            <h1>Відповідь прийнято</h1>
            <p className="muted">Чекаємо на інших…</p>
          </section>
        )
      }
      return (
        <section className="player-question" data-testid="player-question">
          <div className="player-question__head">
            <h1 className="player-question__text">{q.text}</h1>
            <Countdown endsAt={q.endsAt} serverNow={view.serverNow} receivedAt={receivedAt} />
          </div>
          <AnswerGrid choicesCount={q.choicesCount} onAnswer={onAnswer} />
        </section>
      )
    }
    case 'reveal': {
      const r = view.lastResult
      const correct = r?.correct === true
      return (
        <section
          className={`player-center result ${correct ? 'result--correct' : 'result--wrong'}`}
          data-testid={correct ? 'result-correct' : 'result-wrong'}
        >
          <p className="result-mark" aria-hidden="true">
            {correct ? '✔' : '✘'}
          </p>
          <h1>{correct ? 'Правильно!' : r ? 'Неправильно' : 'Без відповіді'}</h1>
          <p className="points" data-testid="points-gained">
            +{r?.pointsGained ?? 0}
          </p>
          {r && r.responseTimeMs !== null && (
            <p className="muted" data-testid="response-time">
              Відповідь за {formatSeconds(r.responseTimeMs)} с
            </p>
          )}
          {r && r.streak >= 2 && (
            <p className="streak">
              <span aria-hidden="true">🔥</span> Серія: {r.streak}
            </p>
          )}
        </section>
      )
    }
    case 'leaderboard':
      return (
        <section className="player-center">
          <p className="muted">Твоє місце</p>
          <p className="rank" data-testid="rank">
            {view.rank ?? '—'}
          </p>
          <p className="muted">
            із {view.totalPlayers} · {view.score} балів
          </p>
        </section>
      )
    case 'finished':
      return (
        <section className="player-center">
          <p className="big-emoji" aria-hidden="true">
            {view.rank !== null && view.rank <= 3 ? '🏆' : '🎓'}
          </p>
          <h1 data-testid="final-rank">
            Ти {view.rank ?? '—'}-й із {view.totalPlayers}
          </h1>
          <p className="muted">Фінальний рахунок: {view.score}</p>
        </section>
      )
  }
}

const SECONDS = new Intl.NumberFormat('uk-UA', {
  minimumFractionDigits: 1,
  maximumFractionDigits: 1,
})

/** 3240 ms -> "3,2" (Ukrainian decimal comma). */
export function formatSeconds(ms: number): string {
  return SECONDS.format(ms / 1000)
}

function Waiting() {
  return (
    <section className="player-center">
      <p className="muted">Зачекай…</p>
    </section>
  )
}
