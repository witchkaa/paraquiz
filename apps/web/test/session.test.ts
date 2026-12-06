import { afterEach, describe, expect, it } from 'vitest'
import {
  clearHostToken,
  clearPlayerSession,
  getHostToken,
  getPlayerSession,
  setHostToken,
  setPlayerSession,
} from '../src/lib/session.ts'

afterEach(() => {
  window.sessionStorage.clear()
})

describe('session storage helpers', () => {
  it('stores host tokens per PIN', () => {
    setHostToken('111111', 'host-token-aaaaaaaa')
    expect(getHostToken('111111')).toBe('host-token-aaaaaaaa')
    expect(getHostToken('222222')).toBeNull()
    clearHostToken('111111')
    expect(getHostToken('111111')).toBeNull()
  })

  it('stores player sessions per PIN', () => {
    setPlayerSession('111111', { sessionToken: 'session-token-bbbbbb', playerId: 'p1' })
    expect(getPlayerSession('111111')).toEqual({
      sessionToken: 'session-token-bbbbbb',
      playerId: 'p1',
    })
    clearPlayerSession('111111')
    expect(getPlayerSession('111111')).toBeNull()
  })

  it('treats a corrupted player entry as missing', () => {
    window.sessionStorage.setItem('paraquiz:player:111111', '{not json')
    expect(getPlayerSession('111111')).toBeNull()
    window.sessionStorage.setItem('paraquiz:player:111111', JSON.stringify({ playerId: 1 }))
    expect(getPlayerSession('111111')).toBeNull()
  })
})
