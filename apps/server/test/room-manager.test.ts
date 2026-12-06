import { describe, expect, it } from 'vitest'
import { ROOM_TTL_MS, RoomManager } from '../src/rooms/room-manager.ts'
import { FakeClock, sampleQuiz } from './helpers.ts'

function sequenceRng(values: number[]): () => number {
  let i = 0
  return () => values[i++ % values.length] ?? 0
}

function makeManager(rng: () => number = Math.random) {
  const clock = new FakeClock()
  let id = 0
  const manager = new RoomManager({ clock, rng, generateId: () => `p-${++id}` })
  return { clock, manager }
}

describe('RoomManager', () => {
  it('creates a room with a 6-digit PIN and a base64url host token', () => {
    const { manager } = makeManager()
    const { pin, hostToken, room } = manager.create(sampleQuiz)
    expect(pin).toMatch(/^\d{6}$/)
    expect(hostToken).toMatch(/^[A-Za-z0-9_-]{32}$/)
    expect(room.pin).toBe(pin)
    expect(manager.get(pin)).toBe(room)
  })

  it('pads small random numbers to 6 digits', () => {
    const { manager } = makeManager(() => 0.000042)
    expect(manager.create(sampleQuiz).pin).toBe('000042')
  })

  it('retries until the PIN is unique among live rooms', () => {
    const { manager } = makeManager(sequenceRng([0.123456, 0.123456, 0.654321]))
    expect(manager.create(sampleQuiz).pin).toBe('123456')
    expect(manager.create(sampleQuiz).pin).toBe('654321')
    expect(manager.size).toBe(2)
  })

  it('throws when no unique PIN can be found', () => {
    const { manager } = makeManager(() => 0.5)
    manager.create(sampleQuiz)
    expect(() => manager.create(sampleQuiz)).toThrow()
  })

  it('gives every room its own host token', () => {
    const { manager } = makeManager()
    const a = manager.create(sampleQuiz)
    const b = manager.create(sampleQuiz)
    expect(a.hostToken).not.toBe(b.hostToken)
    expect(manager.isHost(a.pin, a.hostToken)).toBe(true)
    expect(manager.isHost(a.pin, b.hostToken)).toBe(false)
    expect(manager.isHost('000000', a.hostToken)).toBe(false)
  })

  it('returns undefined for an unknown pin', () => {
    const { manager } = makeManager()
    expect(manager.get('999999')).toBeUndefined()
  })

  it('creates player sessions that resolve to pin and player id', () => {
    const { manager } = makeManager()
    const { pin } = manager.create(sampleQuiz)
    const token = manager.createSession(pin, 'p-1')
    expect(token).toMatch(/^[A-Za-z0-9_-]{32}$/)
    expect(manager.resolveSession(token)).toEqual({ pin, playerId: 'p-1' })
    expect(manager.resolveSession('unknown-token-123')).toBeUndefined()
  })

  it('revokes the sessions of one player', () => {
    const { manager } = makeManager()
    const { pin } = manager.create(sampleQuiz)
    const a = manager.createSession(pin, 'p-1')
    const b = manager.createSession(pin, 'p-2')
    manager.revokePlayerSessions(pin, 'p-1')
    expect(manager.resolveSession(a)).toBeUndefined()
    expect(manager.resolveSession(b)).toBeDefined()
  })

  it('remove() deletes the room and its sessions and notifies listeners', () => {
    const { manager } = makeManager()
    const { pin } = manager.create(sampleQuiz)
    const token = manager.createSession(pin, 'p-1')
    const removed: string[] = []
    manager.onRemoved((p) => removed.push(p))
    expect(manager.remove(pin)).toBe(true)
    expect(manager.get(pin)).toBeUndefined()
    expect(manager.resolveSession(token)).toBeUndefined()
    expect(removed).toEqual([pin])
    expect(manager.remove(pin)).toBe(false)
  })

  it('gc removes rooms idle for more than 30 minutes', () => {
    const { manager, clock } = makeManager()
    const idle = manager.create(sampleQuiz)
    clock.advance(ROOM_TTL_MS - 1000)
    const active = manager.create(sampleQuiz)
    clock.advance(1000)
    expect(manager.gc()).toEqual([])
    clock.advance(1)
    expect(manager.gc()).toEqual([idle.pin])
    expect(manager.get(active.pin)).toBeDefined()
  })

  it('touch() keeps a room alive', () => {
    const { manager, clock } = makeManager()
    const { pin } = manager.create(sampleQuiz)
    clock.advance(ROOM_TTL_MS)
    manager.touch(pin)
    clock.advance(ROOM_TTL_MS)
    expect(manager.gc()).toEqual([])
  })

  it('gc removes rooms finished more than 30 minutes ago even if they were touched since', () => {
    const { manager, clock } = makeManager()
    const { pin, room } = manager.create(sampleQuiz)
    room.join('Alice')
    room.start()
    room.next() // reveal
    room.next() // leaderboard
    room.next() // q1
    room.next() // reveal
    room.next() // leaderboard
    room.next() // q2
    room.next() // reveal
    room.next() // finished
    expect(room.phase).toBe('finished')
    manager.touch(pin)
    clock.advance(ROOM_TTL_MS / 2)
    manager.touch(pin)
    clock.advance(ROOM_TTL_MS / 2 + 1)
    manager.touch(pin)
    expect(manager.gc()).toEqual([pin])
  })
})
