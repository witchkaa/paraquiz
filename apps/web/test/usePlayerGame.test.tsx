import { act, renderHook } from '@testing-library/react'
import type { ReactNode } from 'react'
import { MemoryRouter } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { Connection } from '../src/lib/connection.ts'
import { setPlayerSession } from '../src/lib/session.ts'
import { usePlayerGame } from '../src/player/usePlayerGame.ts'
import { ackLast, FakeWebSocket, latestSocket } from './fakeSocket.ts'
import { playerQuestion, playerView } from './fixtures.ts'

// The hook talks to a real Connection over a fake socket, so the ack/retry/reconnect logic is the real one.
const holder = vi.hoisted(() => ({ connection: null as Connection | null }))
vi.mock('../src/lib/connection.ts', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../src/lib/connection.ts')>()
  const current = () => {
    if (!holder.connection) throw new Error('test connection not set')
    return holder.connection
  }
  return {
    ...actual,
    getConnection: current,
    send: (type: Parameters<Connection['send']>[0], payload: never) =>
      current().send(type, payload),
  }
})

const PIN = '123456'
const wrapper = ({ children }: { children: ReactNode }) => <MemoryRouter>{children}</MemoryRouter>
const questionView = playerView({ phase: 'question', questionIndex: 0, question: playerQuestion })

async function startGame() {
  setPlayerSession(PIN, { sessionToken: 's'.repeat(32), playerId: 'p1' })
  holder.connection = new Connection({
    url: 'ws://test/ws',
    createSocket: (url) => new FakeWebSocket(url),
    random: () => 0.5,
  })
  const hook = renderHook(() => usePlayerGame(PIN), { wrapper })
  await act(async () => latestSocket().open())
  await act(async () => ackLast('player:rejoin', { ok: true, playerId: 'p1' }))
  await act(async () => latestSocket().receive({ type: 'player:state', payload: questionView }))
  return hook
}

const answerFrames = () =>
  latestSocket()
    .frames()
    .filter((f) => f.type === 'player:answer')

describe('usePlayerGame', () => {
  beforeEach(() => {
    FakeWebSocket.instances = []
    vi.useFakeTimers()
  })

  afterEach(() => {
    holder.connection?.close()
    holder.connection = null
    window.sessionStorage.clear()
    vi.useRealTimers()
  })

  it('rejoins with the stored session token when the socket opens', async () => {
    const { result } = await startGame()
    expect(latestSocket().frames()[0]).toMatchObject({
      type: 'player:rejoin',
      payload: { pin: PIN, sessionToken: 's'.repeat(32) },
    })
    expect(result.current.view?.phase).toBe('question')
  })

  it('retries an answer once when it died with the socket (NETWORK), after the rejoin', async () => {
    const { result } = await startGame()
    let done: Promise<void> = Promise.resolve()
    act(() => {
      done = result.current.answer(2)
    })
    expect(answerFrames()).toHaveLength(1)
    await act(async () => latestSocket().drop()) // the answer was on the wire: NETWORK
    await act(async () => vi.advanceTimersByTimeAsync(300)) // reconnect attempt (275 ms with this jitter)
    expect(FakeWebSocket.instances).toHaveLength(2)
    await act(async () => latestSocket().open())
    // rejoin goes first, then the queued retry of the answer
    expect(
      latestSocket()
        .frames()
        .map((f) => f.type),
    ).toEqual(['player:rejoin', 'player:answer'])
    expect(answerFrames()[0]?.payload).toEqual({ pin: PIN, questionIndex: 0, choiceIndex: 2 })
    await act(async () => ackLast('player:rejoin', { ok: true, playerId: 'p1' }))
    await act(async () => ackLast('player:answer', { ok: true }))
    await act(async () => done)
    expect(result.current.error).toBeNull()
    expect(result.current.sentFor).toBe(0)
  })

  it('treats ALREADY_ANSWERED as success (the first copy of the answer was counted)', async () => {
    const { result } = await startGame()
    let done: Promise<void> = Promise.resolve()
    act(() => {
      done = result.current.answer(1)
    })
    await act(async () => ackLast('player:answer', { ok: false, error: 'ALREADY_ANSWERED' }))
    await act(async () => done)
    expect(result.current.error).toBeNull()
    expect(result.current.sentFor).toBe(0)
  })

  it('re-sends an answer that hit a busy room (ROOM_BUSY) and succeeds', async () => {
    const { result } = await startGame()
    let done: Promise<void> = Promise.resolve()
    act(() => {
      done = result.current.answer(1)
    })
    await act(async () => ackLast('player:answer', { ok: false, error: 'ROOM_BUSY' }))
    expect(answerFrames()).toHaveLength(1)
    await act(async () => vi.advanceTimersByTimeAsync(100))
    expect(answerFrames()).toHaveLength(2)
    await act(async () => ackLast('player:answer', { ok: true }))
    await act(async () => done)
    expect(result.current.error).toBeNull()
    expect(result.current.sentFor).toBe(0)
  })

  it('shows a rejected answer and lets the player try again', async () => {
    const { result } = await startGame()
    let done: Promise<void> = Promise.resolve()
    act(() => {
      done = result.current.answer(1)
    })
    await act(async () => ackLast('player:answer', { ok: false, error: 'TOO_LATE' }))
    await act(async () => done)
    expect(result.current.error).toBe('Час вийшов — відповідь не зараховано.')
    expect(result.current.sentFor).toBeNull()
  })
})
