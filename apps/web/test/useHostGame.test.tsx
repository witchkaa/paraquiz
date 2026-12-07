import { act, renderHook } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { useHostGame } from '../src/host/useHostGame.ts'
import { Connection } from '../src/lib/connection.ts'
import { setHostToken } from '../src/lib/session.ts'
import { ackLast, FakeWebSocket, latestSocket } from './fakeSocket.ts'
import { hostView } from './fixtures.ts'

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
const TOKEN = 'h'.repeat(32)

function connect() {
  holder.connection = new Connection({
    url: 'ws://test/ws',
    createSocket: (url) => new FakeWebSocket(url),
    random: () => 0.5,
  })
}

const commands = (type: string) =>
  FakeWebSocket.instances.flatMap((ws) => ws.frames()).filter((f) => f.type === type)

async function resumedHost(view = hostView({ phase: 'reveal', questionIndex: 1 })) {
  setHostToken(PIN, TOKEN)
  connect()
  const hook = renderHook(() => useHostGame(PIN))
  await act(async () => latestSocket().open())
  await act(async () => ackLast('host:resume', { ok: true }))
  await act(async () => latestSocket().receive({ type: 'host:state', payload: view }))
  return hook
}

describe('useHostGame', () => {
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

  describe('resume (FR-17)', () => {
    it('sends host:resume with the stored token on open and again after a reconnect', async () => {
      const { result } = await resumedHost()
      expect(commands('host:resume')[0]?.payload).toEqual({ pin: PIN, hostToken: TOKEN })
      expect(result.current.view?.phase).toBe('reveal')
      expect(result.current.unauthorized).toBe(false)

      await act(async () => latestSocket().drop())
      await act(async () => vi.advanceTimersByTimeAsync(300))
      await act(async () => latestSocket().open())
      expect(commands('host:resume')).toHaveLength(2)
    })

    it('is unauthorized without a stored token and sends nothing', async () => {
      connect()
      const { result } = renderHook(() => useHostGame(PIN))
      await act(async () => latestSocket().open())
      expect(result.current.unauthorized).toBe(true)
      expect(latestSocket().frames()).toEqual([])
    })

    it('is unauthorized when the server rejects the token (NOT_AUTHORIZED)', async () => {
      setHostToken(PIN, TOKEN)
      connect()
      const { result } = renderHook(() => useHostGame(PIN))
      await act(async () => latestSocket().open())
      await act(async () => ackLast('host:resume', { ok: false, error: 'NOT_AUTHORIZED' }))
      expect(result.current.unauthorized).toBe(true)
      expect(result.current.error).toBe('Немає доступу до цієї гри.')
    })

    it('ignores snapshots of another room', async () => {
      const { result } = await resumedHost()
      await act(async () =>
        latestSocket().receive({ type: 'host:state', payload: hostView({ pin: '999999' }) }),
      )
      expect(result.current.view?.pin).toBe(PIN)
    })
  })

  describe('next (review R8)', () => {
    it('names the screen on display and is pending until the ack', async () => {
      const { result } = await resumedHost(hostView({ phase: 'reveal', questionIndex: 1 }))
      let done: Promise<void> = Promise.resolve()
      act(() => {
        done = result.current.next()
      })
      expect(result.current.nextPending).toBe(true)
      expect(commands('host:next')[0]?.payload).toEqual({
        pin: PIN,
        hostToken: TOKEN,
        expectedPhase: 'reveal',
        expectedQuestionIndex: 1,
      })
      await act(async () => ackLast('host:next', { ok: true }))
      await act(async () => done)
      expect(result.current.nextPending).toBe(false)
    })

    it('sends nothing for a second click while the first is in flight', async () => {
      const { result } = await resumedHost()
      act(() => {
        void result.current.next()
        void result.current.next()
      })
      expect(commands('host:next')).toHaveLength(1)
    })

    it('ignores INVALID_STATE from a click that raced the server', async () => {
      const { result } = await resumedHost(hostView({ phase: 'question', questionIndex: 0 }))
      let done: Promise<void> = Promise.resolve()
      act(() => {
        done = result.current.next()
      })
      await act(async () => ackLast('host:next', { ok: false, error: 'INVALID_STATE' }))
      await act(async () => done)
      expect(result.current.error).toBeNull()
      expect(result.current.nextPending).toBe(false)
    })

    it('shows other errors', async () => {
      const { result } = await resumedHost()
      let done: Promise<void> = Promise.resolve()
      act(() => {
        done = result.current.next()
      })
      await act(async () => ackLast('host:next', { ok: false, error: 'INTERNAL' }))
      await act(async () => done)
      expect(result.current.error).toBe('Сталася помилка на сервері. Спробуй ще раз.')
    })

    it('does nothing in the lobby or after the game', async () => {
      const { result } = await resumedHost(hostView({ phase: 'lobby' }))
      await act(async () => result.current.next())
      expect(commands('host:next')).toHaveLength(0)
    })
  })
})
