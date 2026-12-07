import type { HostView, LeaderboardEntry } from '@paraquiz/shared'
import { QRCodeSVG } from 'qrcode.react'
import { useState } from 'react'
import { answerStyle } from '../components/answers.ts'
import { Countdown } from '../components/Countdown.tsx'
import { downloadText } from '../lib/download.ts'
import { analyticsFileName, analyticsToCsv } from './analyticsCsv.ts'
import { HostAnalytics } from './HostAnalytics.tsx'

interface LobbyProps {
  view: HostView
  joinUrl: string
  onStart: () => void
  onKick: (playerId: string) => void
}

export function HostLobby({ view, joinUrl, onStart, onKick }: LobbyProps) {
  const noPlayers = view.players.length === 0
  return (
    <section className="host-lobby">
      <div className="host-lobby__join card">
        <p className="eyebrow">Заходь на</p>
        <p className="join-url">{joinUrl.replace(/^https?:\/\//, '').replace(/\?.*$/, '')}</p>
        <p className="eyebrow">PIN гри</p>
        <p className="pin" data-testid="pin">
          {view.pin}
        </p>
        <div className="qr">
          <QRCodeSVG value={joinUrl} size={220} marginSize={2} title="QR-код для входу в гру" />
        </div>
        <p className="muted join-url-full">{joinUrl}</p>
      </div>
      <div className="host-lobby__players card">
        <div className="row row--between">
          <h2>
            Гравці <span className="badge">{view.players.length}</span>
          </h2>
          <button
            type="button"
            className="btn btn--primary btn--big"
            data-testid="start-game"
            disabled={noPlayers}
            onClick={onStart}
          >
            Почати
          </button>
        </div>
        {noPlayers && <p className="muted">Чекаємо на перших гравців…</p>}
        <ul className="player-list" data-testid="player-list">
          {view.players.map((p) => (
            <li
              key={p.id}
              className={`player-chip${p.connected ? '' : ' player-chip--offline'}`}
              data-testid={`player-${p.nickname}`}
            >
              <span>{p.nickname}</span>
              <button
                type="button"
                className="chip-kick"
                data-testid={`kick-${p.nickname}`}
                aria-label={`Вигнати ${p.nickname}`}
                onClick={() => onKick(p.id)}
              >
                ✕
              </button>
            </li>
          ))}
        </ul>
      </div>
    </section>
  )
}

function QuestionHeader({ view }: { view: HostView }) {
  return (
    <p className="eyebrow">
      Питання {view.questionIndex + 1} з {view.totalQuestions}
    </p>
  )
}

interface NextProps {
  onNext: () => void
  /** true while the previous "Далі" is still on the wire (review R8) */
  nextDisabled?: boolean
}

interface QuestionProps extends NextProps {
  view: HostView
  receivedAt: number
}

export function HostQuestion({ view, receivedAt, onNext, nextDisabled = false }: QuestionProps) {
  const q = view.question
  if (!q) return null
  return (
    <section className="host-question">
      <QuestionHeader view={view} />
      <h1 className="question-text" data-testid="question-text">
        {q.text}
      </h1>
      <div className="row row--between host-question__meta">
        <Countdown endsAt={q.endsAt} serverNow={view.serverNow} receivedAt={receivedAt} />
        <p className="answered" data-testid="answered-count">
          Відповіли {view.answeredCount}/{view.players.length}
        </p>
        <button
          type="button"
          className="btn btn--secondary"
          data-testid="next"
          disabled={nextDisabled}
          onClick={onNext}
        >
          Далі
        </button>
      </div>
      <ChoiceTiles choices={q.choices} />
    </section>
  )
}

function ChoiceTiles({ choices, correctIndex }: { choices: string[]; correctIndex?: number }) {
  return (
    <ul className="choice-tiles">
      {choices.map((text, i) => {
        const style = answerStyle(i)
        const state =
          correctIndex === undefined ? '' : i === correctIndex ? ' tile--correct' : ' tile--dim'
        return (
          // biome-ignore lint/suspicious/noArrayIndexKey: choices are positional and never reorder
          <li key={i} className={`tile answer--${style.color}${state}`}>
            <span className="answer-shape" aria-hidden="true">
              {style.shape}
            </span>
            <span className="sr-only">{style.label}: </span>
            <span className="tile-text">{text}</span>
            {correctIndex === i && (
              <span className="tile-check">
                <span aria-hidden="true">✔</span>
                <span className="sr-only">Правильна відповідь</span>
              </span>
            )}
          </li>
        )
      })}
    </ul>
  )
}

export function HostReveal({ view, onNext, nextDisabled = false }: NextProps & { view: HostView }) {
  const q = view.question
  const reveal = view.reveal
  if (!q || !reveal) return null
  const max = Math.max(1, ...reveal.counts)
  return (
    <section className="host-reveal" data-testid="reveal">
      <QuestionHeader view={view} />
      <h1 className="question-text">{q.text}</h1>
      <div className="bar-chart" role="img" aria-label="Розподіл відповідей">
        {q.choices.map((_, i) => {
          const style = answerStyle(i)
          const count = reveal.counts[i] ?? 0
          return (
            <div
              // biome-ignore lint/suspicious/noArrayIndexKey: choices are positional and never reorder
              key={i}
              className={`bar-col${i === reveal.correctIndex ? ' bar-col--correct' : ''}`}
            >
              <span className="bar-count">{count}</span>
              <div
                className={`bar answer--${style.color}`}
                style={{ height: `${Math.round((count / max) * 100)}%` }}
              />
              <span className="bar-label" aria-hidden="true">
                {style.shape}
                {i === reveal.correctIndex ? ' ✔' : ''}
              </span>
            </div>
          )
        })}
      </div>
      <ChoiceTiles choices={q.choices} correctIndex={reveal.correctIndex} />
      <div className="row row--end">
        <button
          type="button"
          className="btn btn--primary btn--big"
          data-testid="next"
          disabled={nextDisabled}
          onClick={onNext}
        >
          Далі
        </button>
      </div>
    </section>
  )
}

export function HostLeaderboard({
  view,
  onNext,
  nextDisabled = false,
}: NextProps & { view: HostView }) {
  const isLast = view.questionIndex + 1 >= view.totalQuestions
  return (
    <section className="host-leaderboard">
      <h1>Таблиця лідерів</h1>
      <ol className="leaderboard" data-testid="leaderboard">
        {view.leaderboard.slice(0, 5).map((e) => (
          <LeaderRow key={e.playerId} entry={e} />
        ))}
      </ol>
      <div className="row row--end">
        <button
          type="button"
          className="btn btn--primary btn--big"
          data-testid="next"
          disabled={nextDisabled}
          onClick={onNext}
        >
          {isLast ? 'До фіналу' : 'Далі'}
        </button>
      </div>
    </section>
  )
}

function LeaderRow({ entry }: { entry: LeaderboardEntry }) {
  return (
    <li className="leader-row">
      <span className="leader-rank">{entry.rank}</span>
      <span className="leader-name">{entry.nickname}</span>
      <span className="leader-score">{entry.score}</span>
    </li>
  )
}

const PODIUM_ORDER = [1, 0, 2] as const // 2nd, 1st, 3rd — classic podium layout
const PODIUM_PLACE = ['first', 'second', 'third'] as const

type FinishedTab = 'podium' | 'analytics'

export function HostFinished({ view }: { view: HostView }) {
  const [tab, setTab] = useState<FinishedTab>('podium')
  const { analytics } = view
  const exportCsv = () => {
    if (!analytics) return
    downloadText(analyticsFileName(view.pin), analyticsToCsv(analytics), 'text/csv;charset=utf-8')
  }
  return (
    <section className="host-finished">
      <div className="tabs" role="tablist" aria-label="Результати гри">
        <button
          type="button"
          role="tab"
          id="tab-podium"
          aria-selected={tab === 'podium'}
          aria-controls="panel-podium"
          className={`tab${tab === 'podium' ? ' tab--active' : ''}`}
          data-testid="tab-podium"
          onClick={() => setTab('podium')}
        >
          Подіум
        </button>
        <button
          type="button"
          role="tab"
          id="tab-analytics"
          aria-selected={tab === 'analytics'}
          aria-controls="panel-analytics"
          className={`tab${tab === 'analytics' ? ' tab--active' : ''}`}
          data-testid="tab-analytics"
          onClick={() => setTab('analytics')}
        >
          Аналітика питань
        </button>
      </div>
      {tab === 'podium' ? (
        <div
          className="host-finished__panel"
          role="tabpanel"
          id="panel-podium"
          aria-labelledby="tab-podium"
        >
          <Podium view={view} />
        </div>
      ) : (
        <div
          className="host-finished__panel"
          role="tabpanel"
          id="panel-analytics"
          aria-labelledby="tab-analytics"
        >
          {analytics ? (
            <HostAnalytics analytics={analytics} onExportCsv={exportCsv} />
          ) : (
            <p className="muted" data-testid="analytics-empty">
              Аналітика ще готується або недоступна для цієї гри.
            </p>
          )}
        </div>
      )}
    </section>
  )
}

function Podium({ view }: { view: HostView }) {
  const top = view.leaderboard.slice(0, 3)
  return (
    <>
      <h1>Переможці</h1>
      <div className="podium" data-testid="podium">
        {PODIUM_ORDER.map((idx) => {
          const entry = top[idx]
          if (!entry) return <div key={idx} className="podium-slot podium-slot--empty" />
          return (
            <div key={entry.playerId} className={`podium-slot podium-slot--${PODIUM_PLACE[idx]}`}>
              <span className="podium-name">{entry.nickname}</span>
              <span className="podium-score">{entry.score}</span>
              <div className="podium-step">{entry.rank}</div>
            </div>
          )
        })}
      </div>
      <h2>Усі результати</h2>
      <ol className="leaderboard leaderboard--full">
        {view.leaderboard.map((e) => (
          <LeaderRow key={e.playerId} entry={e} />
        ))}
      </ol>
    </>
  )
}
