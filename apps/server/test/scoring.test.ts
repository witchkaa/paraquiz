import { describe, expect, it } from 'vitest'
import { computePoints } from '../src/domain/scoring.ts'

const LIMIT = 10_000

function correct(elapsedMs: number, streak = 1, timeLimitMs = LIMIT): number {
  return computePoints({ correct: true, elapsedMs, timeLimitMs, streak })
}

describe('FR-13 points for speed', () => {
  it('gives the maximum 1000 for an instant correct answer', () => {
    expect(correct(0)).toBe(1000)
  })

  it('gives the minimum 500 for a correct answer at the very end of the time limit', () => {
    expect(correct(LIMIT)).toBe(500)
  })

  it('gives 750 at half of the time limit', () => {
    expect(correct(LIMIT / 2)).toBe(750)
  })

  it('decreases linearly: a quarter of the time gives 875', () => {
    expect(correct(LIMIT / 4)).toBe(875)
  })

  it('never goes below 500 when elapsed exceeds the limit (late-answer grace)', () => {
    expect(correct(LIMIT + 250)).toBe(500)
    expect(correct(LIMIT * 100)).toBe(500)
  })

  it('never exceeds 1000 when elapsed is negative', () => {
    expect(correct(-500)).toBe(1000)
  })

  it('rounds to the nearest integer', () => {
    // 1000 * (1 - 0.3333 / 2) = 833.35
    expect(correct(3333)).toBe(833)
    // 1000 * (1 - 0.0001 / 2) = 999.95
    expect(correct(1)).toBe(1000)
    // 1000 * (1 - 0.6667 / 2) = 666.65
    expect(correct(6667)).toBe(667)
  })

  it('scales with the time limit, not with absolute milliseconds', () => {
    expect(correct(10_000, 1, 20_000)).toBe(750)
    expect(correct(2_500, 1, 5_000)).toBe(750)
  })

  it('always returns an integer', () => {
    for (const elapsed of [1, 7, 123, 999, 4567, 9999]) {
      expect(Number.isInteger(correct(elapsed))).toBe(true)
    }
  })

  it('is monotonically non-increasing in elapsed time', () => {
    let previous = Number.POSITIVE_INFINITY
    for (let elapsed = 0; elapsed <= LIMIT; elapsed += 250) {
      const points = correct(elapsed)
      expect(points).toBeLessThanOrEqual(previous)
      previous = points
    }
  })
})

describe('FR-13 incorrect answers', () => {
  it('gives 0 for an incorrect answer', () => {
    expect(computePoints({ correct: false, elapsedMs: 0, timeLimitMs: LIMIT, streak: 0 })).toBe(0)
  })

  it('gives 0 for an incorrect answer even if a streak value is passed', () => {
    expect(computePoints({ correct: false, elapsedMs: 0, timeLimitMs: LIMIT, streak: 6 })).toBe(0)
    expect(computePoints({ correct: false, elapsedMs: LIMIT, timeLimitMs: LIMIT, streak: 1 })).toBe(
      0,
    )
  })
})

describe('FR-13 streak bonus', () => {
  it('gives no bonus for the first correct answer (streak 1)', () => {
    expect(correct(0, 1)).toBe(1000)
  })

  it('gives +100 for the second correct answer in a row', () => {
    expect(correct(0, 2)).toBe(1100)
  })

  it('grows by 100 for every extra correct answer in a row', () => {
    expect([1, 2, 3, 4, 5, 6].map((streak) => correct(0, streak))).toEqual([
      1000, 1100, 1200, 1300, 1400, 1500,
    ])
  })

  it('caps the bonus at +500', () => {
    expect(correct(0, 6)).toBe(1500)
    expect(correct(0, 7)).toBe(1500)
    expect(correct(0, 50)).toBe(1500)
  })

  it('adds the bonus on top of the speed points', () => {
    expect(correct(LIMIT / 2, 3)).toBe(750 + 200)
    expect(correct(LIMIT, 6)).toBe(500 + 500)
  })
})
