import { fireEvent, render, screen } from '@testing-library/react'
import { describe, expect, it, vi } from 'vitest'
import { HostLeaderboard, HostQuestion, HostReveal } from '../src/host/HostScreens.tsx'
import { hostView } from './fixtures.ts'

const question = {
  text: 'Питання?',
  choices: ['Так', 'Ні'],
  timeLimitSec: 20,
  startedAt: 1_000_000,
  endsAt: 1_020_000,
}

describe('"Далі" while a host:next is in flight (review R8)', () => {
  it.each([
    [
      'question',
      (onNext: () => void, nextDisabled: boolean) => (
        <HostQuestion
          view={hostView({ phase: 'question', questionIndex: 0, question })}
          receivedAt={1_000_000}
          onNext={onNext}
          nextDisabled={nextDisabled}
        />
      ),
    ],
    [
      'reveal',
      (onNext: () => void, nextDisabled: boolean) => (
        <HostReveal
          view={hostView({
            phase: 'reveal',
            questionIndex: 0,
            question,
            reveal: { correctIndex: 0, counts: [1, 0] },
          })}
          onNext={onNext}
          nextDisabled={nextDisabled}
        />
      ),
    ],
    [
      'leaderboard',
      (onNext: () => void, nextDisabled: boolean) => (
        <HostLeaderboard
          view={hostView({ phase: 'leaderboard', questionIndex: 0 })}
          onNext={onNext}
          nextDisabled={nextDisabled}
        />
      ),
    ],
  ])('%s: disabled while pending, enabled otherwise', (_phase, screenFor) => {
    const onNext = vi.fn()
    const { rerender } = render(screenFor(onNext, true))
    const button = () => screen.getByTestId('next') as HTMLButtonElement
    expect(button().disabled).toBe(true)
    fireEvent.click(button())
    expect(onNext).not.toHaveBeenCalled()
    rerender(screenFor(onNext, false))
    expect(button().disabled).toBe(false)
    fireEvent.click(button())
    expect(onNext).toHaveBeenCalledTimes(1)
  })
})
