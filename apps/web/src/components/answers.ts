/** Visual identity of the four answer slots: shape + color + label (never color alone, a11y). */
export interface AnswerStyle {
  shape: string
  color: 'red' | 'blue' | 'yellow' | 'green'
  label: string
}

export const ANSWER_STYLES: readonly AnswerStyle[] = [
  { shape: '▲', color: 'red', label: 'Червоний трикутник' },
  { shape: '◆', color: 'blue', label: 'Синій ромб' },
  { shape: '●', color: 'yellow', label: 'Жовте коло' },
  { shape: '■', color: 'green', label: 'Зелений квадрат' },
]

export function answerStyle(index: number): AnswerStyle {
  return ANSWER_STYLES[index % ANSWER_STYLES.length] ?? { shape: '?', color: 'red', label: '' }
}
