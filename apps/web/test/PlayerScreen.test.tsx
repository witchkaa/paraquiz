import type { PlayerView } from '@paraquiz/shared'
import { fireEvent, render, screen } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { PlayerScreen } from '../src/player/PlayerScreen.tsx'
import { playerQuestion, playerView } from './fixtures.ts'

const SCREEN_IDS = [
  'lobby-wait',
  'player-question',
  'answer-sent',
  'result-correct',
  'result-wrong',
  'rank',
  'final-rank',
] as const

function renderView(view: PlayerView, extra: { answerSent?: boolean; onAnswer?: () => void } = {}) {
  render(
    <PlayerScreen
      view={view}
      receivedAt={Date.now()}
      answerSent={extra.answerSent ?? false}
      onAnswer={extra.onAnswer ?? (() => {})}
    />,
  )
}

function visibleScreens(): string[] {
  return SCREEN_IDS.filter((id) => screen.queryByTestId(id) !== null)
}

describe('PlayerScreen', () => {
  // Local clock deliberately 7s behind the server: the countdown must still show the full limit.
  beforeEach(() => {
    vi.useFakeTimers({ now: 993_000, toFake: ['Date', 'setInterval', 'clearInterval'] })
  })
  afterEach(() => {
    vi.useRealTimers()
  })

  it('lobby: waiting screen with nickname', () => {
    renderView(playerView())
    expect(visibleScreens()).toEqual(['lobby-wait'])
    expect(screen.getByTestId('lobby-wait').textContent).toContain('Оля')
  })

  it('question: text, skew-corrected countdown and only choicesCount buttons', () => {
    const onAnswer = vi.fn()
    renderView(
      playerView({ phase: 'question', questionIndex: 0, question: playerQuestion, rank: 1 }),
      { onAnswer },
    )
    expect(visibleScreens()).toEqual(['player-question'])
    expect(screen.getByTestId('player-question').textContent).toContain('Скільки буде 2 + 2?')
    expect(screen.getByTestId('countdown').textContent).toBe('20')
    expect(screen.queryByTestId('answer-3')).toBeNull()
    fireEvent.click(screen.getByTestId('answer-1'))
    expect(onAnswer).toHaveBeenCalledWith(1)
  })

  it('question: shows "answer accepted" once myAnswer is set', () => {
    renderView(
      playerView({ phase: 'question', questionIndex: 0, question: playerQuestion, myAnswer: 2 }),
    )
    expect(visibleScreens()).toEqual(['answer-sent'])
    expect(screen.getByTestId('answer-sent').textContent).toContain('Відповідь прийнято')
  })

  it('question: shows "answer accepted" right after sending, before the snapshot', () => {
    renderView(playerView({ phase: 'question', questionIndex: 0, question: playerQuestion }), {
      answerSent: true,
    })
    expect(visibleScreens()).toEqual(['answer-sent'])
  })

  it('reveal (correct): check mark, points and streak', () => {
    renderView(
      playerView({
        phase: 'reveal',
        questionIndex: 1,
        question: playerQuestion,
        myAnswer: 1,
        score: 1850,
        lastResult: {
          correct: true,
          pointsGained: 950,
          streak: 2,
          correctIndex: 1,
          responseTimeMs: 3240,
        },
      }),
    )
    expect(visibleScreens()).toEqual(['result-correct'])
    expect(screen.getByTestId('points-gained').textContent).toBe('+950')
    expect(screen.getByTestId('result-correct').textContent).toContain('🔥')
    expect(screen.getByTestId('score').textContent).toBe('1850')
    expect(screen.getByTestId('response-time').textContent).toBe('Відповідь за 3,2 с')
  })

  it('reveal (wrong): cross and +0', () => {
    renderView(
      playerView({
        phase: 'reveal',
        questionIndex: 0,
        question: playerQuestion,
        myAnswer: 0,
        lastResult: {
          correct: false,
          pointsGained: 0,
          streak: 0,
          correctIndex: 1,
          responseTimeMs: null,
        },
      }),
    )
    expect(visibleScreens()).toEqual(['result-wrong'])
    expect(screen.getByTestId('points-gained').textContent).toBe('+0')
    expect(screen.queryByTestId('response-time')).toBeNull()
  })

  it('leaderboard: own score and rank', () => {
    renderView(playerView({ phase: 'leaderboard', questionIndex: 0, score: 900, rank: 2 }))
    expect(visibleScreens()).toEqual(['rank'])
    expect(screen.getByTestId('rank').textContent).toBe('2')
    expect(screen.getByTestId('score').textContent).toBe('900')
  })

  it('finished: final rank out of total players', () => {
    renderView(playerView({ phase: 'finished', questionIndex: 2, score: 2400, rank: 3 }))
    expect(visibleScreens()).toEqual(['final-rank'])
    expect(screen.getByTestId('final-rank').textContent).toBe('Ти 3-й із 4')
  })
})
