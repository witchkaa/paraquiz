import { describe, expect, it } from 'vitest'
import { remainingMs, remainingSeconds } from '../src/lib/clock.ts'

describe('remainingMs', () => {
  it('returns endsAt - now when clocks are in sync', () => {
    expect(remainingMs(20_000, 10_000, 10_000, 12_000)).toBe(8_000)
  })

  it('compensates a client clock that is behind the server', () => {
    // server is 5s ahead: serverNow 15_000 while local receivedAt 10_000
    expect(remainingMs(20_000, 15_000, 10_000, 11_000)).toBe(4_000)
  })

  it('compensates a client clock that is ahead of the server', () => {
    // client is 3s ahead: local 13_000 while server 10_000
    expect(remainingMs(20_000, 10_000, 13_000, 14_000)).toBe(9_000)
  })

  it('never goes below zero', () => {
    expect(remainingMs(20_000, 10_000, 10_000, 99_000)).toBe(0)
  })
})

describe('remainingSeconds', () => {
  it('rounds up partial seconds and clamps negatives', () => {
    expect(remainingSeconds(4_001)).toBe(5)
    expect(remainingSeconds(4_000)).toBe(4)
    expect(remainingSeconds(1)).toBe(1)
    expect(remainingSeconds(0)).toBe(0)
    expect(remainingSeconds(-50)).toBe(0)
  })
})
