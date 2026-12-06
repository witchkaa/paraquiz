import { LIMITS, type QuizInput, QuizInputSchema } from '@paraquiz/shared'
import { type FormEvent, useRef, useState } from 'react'
import { answerStyle } from '../components/answers.ts'
import { type FieldErrors, toFieldErrors } from './quizErrors.ts'

interface DraftQuestion {
  uid: number
  text: string
  choices: string[]
  correctIndex: number
  timeLimitSec: string
}

interface QuizEditorProps {
  /** Persists a valid quiz. Resolves with an error message, or null on success. */
  onSave: (quiz: QuizInput) => Promise<string | null>
}

const DEFAULT_TIME = '20'

export function QuizEditor({ onSave }: QuizEditorProps) {
  const nextUid = useRef(1)
  const newQuestion = (): DraftQuestion => ({
    uid: nextUid.current++,
    text: '',
    choices: ['', ''],
    correctIndex: 0,
    timeLimitSec: DEFAULT_TIME,
  })

  const [title, setTitle] = useState('')
  const [questions, setQuestions] = useState<DraftQuestion[]>(() => [newQuestion()])
  const [errors, setErrors] = useState<FieldErrors>({})
  const [saveError, setSaveError] = useState<string | null>(null)
  const [saving, setSaving] = useState(false)

  const update = (uid: number, patch: (q: DraftQuestion) => DraftQuestion) =>
    setQuestions((qs) => qs.map((q) => (q.uid === uid ? patch(q) : q)))

  function removeChoice(q: DraftQuestion, index: number): DraftQuestion {
    const choices = q.choices.filter((_, i) => i !== index)
    let correctIndex = q.correctIndex
    if (index === q.correctIndex) correctIndex = 0
    else if (index < q.correctIndex) correctIndex = q.correctIndex - 1
    return { ...q, choices, correctIndex }
  }

  async function onSubmit(e: FormEvent<HTMLFormElement>) {
    e.preventDefault()
    const candidate = {
      title,
      questions: questions.map((q) => ({
        text: q.text,
        choices: q.choices,
        correctIndex: q.correctIndex,
        timeLimitSec: q.timeLimitSec.trim() === '' ? Number.NaN : Number(q.timeLimitSec),
      })),
    }
    const parsed = QuizInputSchema.safeParse(candidate)
    if (!parsed.success) {
      setErrors(toFieldErrors(parsed.error.issues))
      setSaveError(null)
      return
    }
    setErrors({})
    setSaving(true)
    const message = await onSave(parsed.data)
    setSaving(false)
    setSaveError(message)
  }

  const hasErrors = Object.keys(errors).length > 0

  return (
    <form className="editor" onSubmit={onSubmit} noValidate>
      {hasErrors && (
        <p className="form-error" role="alert" data-testid="editor-errors">
          Виправте помилки у формі.
        </p>
      )}
      <label className="field">
        <span className="field-label">Назва квізу</span>
        <input
          className="input"
          data-testid="quiz-title"
          maxLength={LIMITS.quizTitleMax}
          value={title}
          aria-invalid={errors.title ? true : undefined}
          onChange={(e) => setTitle(e.target.value)}
        />
        <FieldError path="title" errors={errors} />
      </label>
      <FieldError path="questions" errors={errors} />

      <ol className="editor-questions">
        {questions.map((q, qi) => (
          <li key={q.uid} className="editor-question card">
            <div className="row row--between">
              <h2>Питання {qi + 1}</h2>
              <button
                type="button"
                className="btn btn--ghost"
                disabled={questions.length <= LIMITS.minQuestions}
                onClick={() => setQuestions((qs) => qs.filter((x) => x.uid !== q.uid))}
              >
                Видалити
              </button>
            </div>
            <label className="field">
              <span className="field-label">Текст питання</span>
              <textarea
                className="input"
                data-testid={`question-text-${qi}`}
                maxLength={LIMITS.questionTextMax}
                rows={2}
                value={q.text}
                aria-invalid={errors[`questions.${qi}.text`] ? true : undefined}
                onChange={(e) => update(q.uid, (d) => ({ ...d, text: e.target.value }))}
              />
              <FieldError path={`questions.${qi}.text`} errors={errors} />
            </label>

            <fieldset className="editor-choices">
              <legend className="field-label">Варіанти (позначте правильний)</legend>
              {q.choices.map((choice, ci) => {
                const style = answerStyle(ci)
                return (
                  // biome-ignore lint/suspicious/noArrayIndexKey: choices are positional slots
                  <div key={ci} className={`editor-choice answer-edge--${style.color}`}>
                    <input
                      type="radio"
                      name={`correct-${q.uid}`}
                      data-testid={`correct-${qi}-${ci}`}
                      aria-label={`Варіант ${ci + 1} правильний`}
                      checked={q.correctIndex === ci}
                      onChange={() => update(q.uid, (d) => ({ ...d, correctIndex: ci }))}
                    />
                    <span className="answer-shape" aria-hidden="true">
                      {style.shape}
                    </span>
                    <input
                      className="input"
                      data-testid={`choice-${qi}-${ci}`}
                      aria-label={`Варіант ${ci + 1}`}
                      maxLength={LIMITS.choiceTextMax}
                      value={choice}
                      aria-invalid={errors[`questions.${qi}.choices.${ci}`] ? true : undefined}
                      onChange={(e) =>
                        update(q.uid, (d) => ({
                          ...d,
                          choices: d.choices.map((c, i) => (i === ci ? e.target.value : c)),
                        }))
                      }
                    />
                    <button
                      type="button"
                      className="btn btn--ghost"
                      aria-label={`Прибрати варіант ${ci + 1}`}
                      disabled={q.choices.length <= LIMITS.minChoices}
                      onClick={() => update(q.uid, (d) => removeChoice(d, ci))}
                    >
                      ✕
                    </button>
                    <FieldError path={`questions.${qi}.choices.${ci}`} errors={errors} />
                  </div>
                )
              })}
              <FieldError path={`questions.${qi}.choices`} errors={errors} />
              <FieldError path={`questions.${qi}.correctIndex`} errors={errors} />
              {q.choices.length < LIMITS.maxChoices && (
                <button
                  type="button"
                  className="btn btn--ghost"
                  data-testid={`add-choice-${qi}`}
                  onClick={() => update(q.uid, (d) => ({ ...d, choices: [...d.choices, ''] }))}
                >
                  + Варіант
                </button>
              )}
            </fieldset>

            <label className="field field--inline">
              <span className="field-label">Час на відповідь, с</span>
              <input
                className="input input--short"
                type="number"
                data-testid={`time-limit-${qi}`}
                min={LIMITS.minTimeLimitSec}
                max={LIMITS.maxTimeLimitSec}
                value={q.timeLimitSec}
                aria-invalid={errors[`questions.${qi}.timeLimitSec`] ? true : undefined}
                onChange={(e) => update(q.uid, (d) => ({ ...d, timeLimitSec: e.target.value }))}
              />
            </label>
            <FieldError path={`questions.${qi}.timeLimitSec`} errors={errors} />
          </li>
        ))}
      </ol>

      <div className="row row--between editor-actions">
        <button
          type="button"
          className="btn btn--secondary"
          data-testid="add-question"
          disabled={questions.length >= LIMITS.maxQuestions}
          onClick={() => setQuestions((qs) => [...qs, newQuestion()])}
        >
          + Питання
        </button>
        <button
          type="submit"
          className="btn btn--primary btn--big"
          data-testid="save-quiz"
          disabled={saving}
        >
          {saving ? 'Збереження…' : 'Зберегти квіз'}
        </button>
      </div>
      {saveError && (
        <p className="form-error" role="alert">
          {saveError}
        </p>
      )}
    </form>
  )
}

function FieldError({ path, errors }: { path: string; errors: FieldErrors }) {
  const message = errors[path]
  if (!message) return null
  return (
    <span className="field-error" data-testid={`error-${path}`}>
      {message}
    </span>
  )
}
