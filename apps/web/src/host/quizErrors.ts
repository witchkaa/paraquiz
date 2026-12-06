import { LIMITS } from '@paraquiz/shared'

/** Minimal structural view of a zod issue — enough to produce a Ukrainian message. */
export interface IssueLike {
  code: string
  path: readonly PropertyKey[]
}

export type FieldErrors = Record<string, string>

export function pathKey(path: readonly PropertyKey[]): string {
  return path.map(String).join('.')
}

/** Translates a QuizInputSchema issue into a Ukrainian message for the field at `issue.path`. */
export function translateIssue(issue: IssueLike): string {
  const { code, path } = issue
  const last = path[path.length - 1]
  const tooBig = code === 'too_big'

  if (typeof last === 'number' && path[path.length - 2] === 'choices') {
    return tooBig
      ? `Варіант задовгий (максимум ${LIMITS.choiceTextMax} символів)`
      : 'Заповніть варіант відповіді'
  }
  switch (last) {
    case 'title':
      return tooBig
        ? `Назва задовга (максимум ${LIMITS.quizTitleMax} символів)`
        : 'Вкажіть назву квізу'
    case 'questions':
      return tooBig ? `Не більше ${LIMITS.maxQuestions} питань` : 'Додайте хоча б одне питання'
    case 'text':
      return tooBig
        ? `Питання задовге (максимум ${LIMITS.questionTextMax} символів)`
        : 'Введіть текст питання'
    case 'choices':
      return tooBig
        ? `Не більше ${LIMITS.maxChoices} варіантів`
        : `Потрібно щонайменше ${LIMITS.minChoices} варіанти`
    case 'correctIndex':
      return 'Позначте правильну відповідь'
    case 'timeLimitSec':
      return `Час — ціле число від ${LIMITS.minTimeLimitSec} до ${LIMITS.maxTimeLimitSec} секунд`
    default:
      return 'Некоректне значення'
  }
}

export function toFieldErrors(issues: readonly IssueLike[]): FieldErrors {
  const errors: FieldErrors = {}
  for (const issue of issues) {
    const key = pathKey(issue.path)
    if (!(key in errors)) errors[key] = translateIssue(issue)
  }
  return errors
}
