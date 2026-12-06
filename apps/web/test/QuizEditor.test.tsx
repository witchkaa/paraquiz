import { fireEvent, render, screen, waitFor } from '@testing-library/react'
import { describe, expect, it, vi } from 'vitest'
import { QuizEditor } from '../src/host/QuizEditor.tsx'

function type(testId: string, value: string) {
  fireEvent.change(screen.getByTestId(testId), { target: { value } })
}

describe('QuizEditor', () => {
  it('shows field errors and does not save an empty quiz', () => {
    const onSave = vi.fn(async () => null)
    render(<QuizEditor onSave={onSave} />)
    fireEvent.click(screen.getByTestId('save-quiz'))

    expect(screen.getByTestId('editor-errors')).toBeTruthy()
    expect(screen.getByTestId('error-title').textContent).toBe('Вкажіть назву квізу')
    expect(screen.getByTestId('error-questions.0.text').textContent).toBe('Введіть текст питання')
    expect(screen.getByTestId('error-questions.0.choices.0')).toBeTruthy()
    expect(screen.getByTestId('error-questions.0.choices.1')).toBeTruthy()
    expect(onSave).not.toHaveBeenCalled()
  })

  it('rejects a time limit outside 5-120 seconds', () => {
    const onSave = vi.fn(async () => null)
    render(<QuizEditor onSave={onSave} />)
    type('quiz-title', 'Квіз')
    type('question-text-0', 'Питання?')
    type('choice-0-0', 'Так')
    type('choice-0-1', 'Ні')
    type('time-limit-0', '3')
    fireEvent.click(screen.getByTestId('save-quiz'))

    expect(screen.getByTestId('error-questions.0.timeLimitSec').textContent).toContain('5')
    expect(onSave).not.toHaveBeenCalled()
  })

  it('saves a valid quiz with the chosen correct answer', async () => {
    const onSave = vi.fn(async () => null)
    render(<QuizEditor onSave={onSave} />)
    type('quiz-title', '  Столиці  ')
    type('question-text-0', 'Столиця України?')
    fireEvent.click(screen.getByTestId('add-choice-0'))
    type('choice-0-0', 'Львів')
    type('choice-0-1', 'Київ')
    type('choice-0-2', 'Одеса')
    fireEvent.click(screen.getByTestId('correct-0-1'))
    type('time-limit-0', '30')
    fireEvent.click(screen.getByTestId('add-question'))
    type('question-text-1', '2 + 2?')
    type('choice-1-0', '4')
    type('choice-1-1', '5')
    fireEvent.click(screen.getByTestId('save-quiz'))

    await waitFor(() => expect(onSave).toHaveBeenCalledTimes(1))
    expect(onSave).toHaveBeenCalledWith({
      title: 'Столиці',
      questions: [
        {
          text: 'Столиця України?',
          choices: ['Львів', 'Київ', 'Одеса'],
          correctIndex: 1,
          timeLimitSec: 30,
        },
        { text: '2 + 2?', choices: ['4', '5'], correctIndex: 0, timeLimitSec: 20 },
      ],
    })
    expect(screen.queryByTestId('editor-errors')).toBeNull()
  })

  it('shows the error returned by onSave', async () => {
    render(<QuizEditor onSave={async () => 'Сервер недоступний'} />)
    type('quiz-title', 'Квіз')
    type('question-text-0', 'Питання?')
    type('choice-0-0', 'Так')
    type('choice-0-1', 'Ні')
    fireEvent.click(screen.getByTestId('save-quiz'))
    expect(await screen.findByText('Сервер недоступний')).toBeTruthy()
  })
})
