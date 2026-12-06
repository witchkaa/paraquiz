import type { GameAnalytics } from '@paraquiz/shared'
import { choiceLetter, FLAG_INFO } from './analyticsFormat.ts'

/**
 * CSV export of the item analysis (ADR-0013: built on the client from `HostView.analytics`).
 * RFC 4180: comma separator, CRLF line ends, fields quoted when needed, quotes doubled.
 * Starts with a UTF-8 BOM so Excel opens Ukrainian text correctly. Numbers use a dot decimal
 * separator (machine-readable); null values become empty cells.
 */

export const CSV_BOM = '﻿'

const HEADER = [
  'Номер',
  'Питання',
  'Правильний варіант',
  'Відповідей',
  'Складність (p)',
  'Дискримінація (D)',
  'Точково-бісеріальна (r)',
  'Середній час правильної відповіді (мс)',
  'Усі відповіді',
  'Верхня група',
  'Нижня група',
  'Прапорці',
] as const

type Cell = string | number | null

/** Quotes a field if it contains a separator, quote, line break or edge whitespace. */
export function csvField(value: Cell): string {
  if (value === null) return ''
  if (typeof value === 'number') return Number.isFinite(value) ? String(value) : ''
  // Spreadsheet formula injection: a text cell starting with = + - @ (or tab/CR) would be executed
  const text = /^[=+\-@\t\r]/.test(value) ? `'${value}` : value
  return /[",\r\n]|^\s|\s$/.test(text) ? `"${text.replaceAll('"', '""')}"` : text
}

function round(value: number | null, digits: number): number | null {
  if (value === null) return null
  const factor = 10 ** digits
  return Math.round(value * factor) / factor
}

/** "A:3 B:1 C:0" — counts per choice letter */
function counts(values: readonly number[]): string {
  return values.map((n, i) => `${choiceLetter(i)}:${n}`).join(' ')
}

export function analyticsToCsv(analytics: GameAnalytics): string {
  const rows: Cell[][] = [[...HEADER]]
  for (const q of analytics.questions) {
    rows.push([
      q.questionIndex + 1,
      q.text,
      choiceLetter(q.correctIndex),
      q.responses,
      round(q.difficulty, 3),
      round(q.discrimination, 3),
      round(q.pointBiserial, 3),
      q.meanCorrectTimeMs === null ? null : Math.round(q.meanCorrectTimeMs),
      counts(q.choiceCounts),
      counts(q.upperChoiceCounts),
      counts(q.lowerChoiceCounts),
      q.flags.map((f) => FLAG_INFO[f].label).join('; '),
    ])
  }
  const body = rows.map((row) => row.map(csvField).join(',')).join('\r\n')
  return `${CSV_BOM}${body}\r\n`
}

export function analyticsFileName(pin: string): string {
  return `paraquiz-${pin}-analytics.csv`
}
