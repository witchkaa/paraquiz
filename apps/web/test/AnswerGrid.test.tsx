import { fireEvent, render, screen } from '@testing-library/react'
import { describe, expect, it, vi } from 'vitest'
import { AnswerGrid } from '../src/components/AnswerGrid.tsx'

describe('AnswerGrid', () => {
  it.each([2, 3, 4])('renders exactly %i buttons', (count) => {
    render(<AnswerGrid choicesCount={count} onAnswer={() => {}} />)
    expect(screen.getAllByRole('button')).toHaveLength(count)
    for (let i = 0; i < 4; i++) {
      expect(screen.queryByTestId(`answer-${i}`) !== null).toBe(i < count)
    }
  })

  it('calls onAnswer with the clicked index', () => {
    const onAnswer = vi.fn()
    render(<AnswerGrid choicesCount={4} onAnswer={onAnswer} />)
    fireEvent.click(screen.getByTestId('answer-2'))
    expect(onAnswer).toHaveBeenCalledTimes(1)
    expect(onAnswer).toHaveBeenCalledWith(2)
  })

  it('labels each button with shape and color, not color only', () => {
    render(<AnswerGrid choicesCount={2} onAnswer={() => {}} />)
    expect(screen.getByTestId('answer-0').getAttribute('aria-label')).toContain('трикутник')
    expect(screen.getByTestId('answer-1').textContent).toContain('◆')
  })
})
