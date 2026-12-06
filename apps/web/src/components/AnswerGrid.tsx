import { answerStyle } from './answers.ts'

interface AnswerGridProps {
  choicesCount: number
  onAnswer: (index: number) => void
  disabled?: boolean
}

/** Player's 2x2 grid of big colored shape buttons. Only `choicesCount` buttons are rendered. */
export function AnswerGrid({ choicesCount, onAnswer, disabled = false }: AnswerGridProps) {
  const indexes = Array.from({ length: Math.max(0, Math.min(choicesCount, 4)) }, (_, i) => i)
  return (
    <div className={`answer-grid answer-grid--${indexes.length}`}>
      {indexes.map((i) => {
        const style = answerStyle(i)
        return (
          <button
            key={i}
            type="button"
            className={`answer-btn answer--${style.color}`}
            data-testid={`answer-${i}`}
            aria-label={`Варіант ${i + 1}: ${style.label}`}
            disabled={disabled}
            onClick={() => onAnswer(i)}
          >
            <span className="answer-shape" aria-hidden="true">
              {style.shape}
            </span>
          </button>
        )
      })}
    </div>
  )
}
