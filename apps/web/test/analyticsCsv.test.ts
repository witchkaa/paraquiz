import { describe, expect, it } from 'vitest'
import { analyticsFileName, analyticsToCsv, CSV_BOM, csvField } from '../src/host/analyticsCsv.ts'
import { gameAnalytics, questionAnalytics } from './fixtures.ts'

function lines(csv: string): string[] {
  return csv.slice(CSV_BOM.length).split('\r\n')
}

describe('csvField', () => {
  it('leaves plain text and numbers as they are', () => {
    expect(csvField('Питання')).toBe('Питання')
    expect(csvField(0.75)).toBe('0.75')
    expect(csvField(-0.2)).toBe('-0.2')
  })

  it('quotes commas, quotes and line breaks, doubling inner quotes', () => {
    expect(csvField('a,b')).toBe('"a,b"')
    expect(csvField('він сказав "так"')).toBe('"він сказав ""так"""')
    expect(csvField('рядок 1\nрядок 2')).toBe('"рядок 1\nрядок 2"')
    expect(csvField(' пробіл')).toBe('" пробіл"')
  })

  it('turns null into an empty cell', () => {
    expect(csvField(null)).toBe('')
    expect(csvField(Number.NaN)).toBe('')
  })

  it('neutralises spreadsheet formulas in text cells', () => {
    expect(csvField('=HYPERLINK("x")')).toBe('"\'=HYPERLINK(""x"")"')
    expect(csvField('+1')).toBe("'+1")
    expect(csvField('@cmd')).toBe("'@cmd")
  })
})

describe('analyticsToCsv', () => {
  it('starts with a UTF-8 BOM, uses CRLF and one row per question', () => {
    const csv = analyticsToCsv(
      gameAnalytics({
        questions: [questionAnalytics(), questionAnalytics({ questionIndex: 1, text: 'Друге' })],
      }),
    )
    expect(csv.startsWith(CSV_BOM)).toBe(true)
    expect(csv.charCodeAt(0)).toBe(0xfeff)
    expect(csv.endsWith('\r\n')).toBe(true)
    const rows = lines(csv)
    expect(rows).toHaveLength(4) // header + 2 questions + trailing empty
    expect(rows[0]?.startsWith('Номер,Питання,Правильний варіант,')).toBe(true)
    expect(rows[3]).toBe('')
  })

  it('writes numbers with a dot, choice letters, counts and Ukrainian flag labels', () => {
    const csv = analyticsToCsv(
      gameAnalytics({
        questions: [
          questionAnalytics({
            text: 'Столиця, України?',
            flags: ['LOW_DISCRIMINATION', 'STRONG_DISTRACTOR'],
          }),
        ],
      }),
    )
    expect(lines(csv)[1]).toBe(
      '1,"Столиця, України?",B,12,0.75,0.4,0.346,3240,A:2 B:9 C:1 D:0,A:0 B:3 C:0 D:0,A:2 B:1 C:0 D:0,Слабко розрізняє; Сильний дистрактор',
    )
  })

  it('leaves null statistics empty', () => {
    const csv = analyticsToCsv(
      gameAnalytics({
        questions: [
          questionAnalytics({
            difficulty: null,
            discrimination: null,
            pointBiserial: null,
            meanCorrectTimeMs: null,
            responses: 0,
          }),
        ],
      }),
    )
    const cells = lines(csv)[1]?.split(',') ?? []
    expect(cells.slice(3, 8)).toEqual(['0', '', '', '', ''])
  })

  it('names the file after the PIN', () => {
    expect(analyticsFileName('123456')).toBe('paraquiz-123456-analytics.csv')
  })
})
