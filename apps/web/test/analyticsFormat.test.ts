import { describe, expect, it } from 'vitest'
import { ANALYTICS_THRESHOLDS, FLAG_INFO, kr20Interpretation } from '../src/host/analyticsFormat.ts'

const CONSISTENT = 'квіз узгоджено вимірює знання'

describe('kr20Interpretation (ADR-0013, review R13)', () => {
  it('calls a quiz consistent only strictly above 0.7', () => {
    expect(kr20Interpretation(0.7)).not.toContain(CONSISTENT)
    expect(kr20Interpretation(0.7)).toContain('Помірна')
    expect(kr20Interpretation(0.7001)).toContain(CONSISTENT)
    expect(kr20Interpretation(0.95)).toContain(CONSISTENT)
  })

  it('grades the rest as moderate (0.5, 0.7] or low', () => {
    expect(kr20Interpretation(0.51)).toContain('Помірна')
    expect(kr20Interpretation(0.5)).toContain('Низька')
    expect(kr20Interpretation(-0.3)).toContain('Низька')
  })

  it('explains a missing value', () => {
    expect(kr20Interpretation(null)).toContain('Недостатньо даних')
  })

  it('uses the ADR-0013 line', () => {
    expect(ANALYTICS_THRESHOLDS.kr20ConsistentAbove).toBe(0.7)
  })
})

describe('FLAG_INFO texts come from the thresholds', () => {
  it('names the same numbers the server uses', () => {
    expect(FLAG_INFO.TOO_EASY.description).toContain('понад 90 %')
    expect(FLAG_INFO.TOO_HARD.description).toContain('менше 20 %')
    expect(FLAG_INFO.LOW_DISCRIMINATION.description).toContain('D < 0,2')
  })
})
