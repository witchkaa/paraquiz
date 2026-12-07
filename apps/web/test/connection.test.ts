import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import {
  Connection,
  type ConnectionStatus,
  reconnectDelay,
  roomBusyDelay,
} from '../src/lib/connection.ts'
import { FakeWebSocket } from './fakeSocket.ts'
import { hostView } from './fixtures.ts'

function latest(): FakeWebSocket {
  const ws = FakeWebSocket.instances.at(-1)
  if (!ws) throw new Error('no socket created')
  return ws
}

function connect(random = () => 0): Connection {
  return new Connection({
    url: 'ws://test/ws',
    createSocket: (url) => new FakeWebSocket(url),
    random,
  })
}

const AUTH = { pin: '123456', hostToken: 'h'.repeat(32) }
const NEXT = { ...AUTH, expectedPhase: 'question', expectedQuestionIndex: 0 } as const

describe('Connection', () => {
  let connection: Connection | null = null

  beforeEach(() => {
    FakeWebSocket.instances = []
    vi.useFakeTimers()
  })

  afterEach(() => {
    connection?.close()
    connection = null
    vi.useRealTimers()
    vi.restoreAllMocks()
  })

  it('sends {type, id, payload} envelopes and resolves the ack with the same id', async () => {
    connection = connect()
    latest().open()
    const first = connection.send('host:start', AUTH)
    const second = connection.send('host:create', { quizId: 'demo' })

    const [a, b] = latest().frames()
    expect(a).toEqual({ type: 'host:start', id: expect.any(Number), payload: AUTH })
    expect(b?.type).toBe('host:create')
    expect(a?.id).not.toBe(b?.id)

    // answered out of order: matching is by id, not by arrival
    latest().receive({
      type: 'ack',
      id: b?.id,
      result: { ok: true, pin: '654321', hostToken: 'x'.repeat(32) },
    })
    latest().receive({ type: 'ack', id: a?.id, result: { ok: false, error: 'NO_PLAYERS' } })

    await expect(second).resolves.toEqual({ ok: true, pin: '654321', hostToken: 'x'.repeat(32) })
    await expect(first).resolves.toEqual({ ok: false, error: 'NO_PLAYERS' })
  })

  it('resolves NETWORK when no ack arrives within 5 s', async () => {
    connection = connect()
    latest().open()
    const result = connection.send('host:next', NEXT)
    vi.advanceTimersByTime(4999)
    let settled = false
    void result.then(() => {
      settled = true
    })
    await Promise.resolve()
    expect(settled).toBe(false)
    vi.advanceTimersByTime(1)
    await expect(result).resolves.toEqual({ ok: false, error: 'NETWORK' })
  })

  it('ignores a late ack after the timeout', async () => {
    connection = connect()
    latest().open()
    const result = connection.send('host:next', NEXT)
    vi.advanceTimersByTime(5000)
    const id = latest().frames()[0]?.id
    latest().receive({ type: 'ack', id, result: { ok: true } })
    await expect(result).resolves.toEqual({ ok: false, error: 'NETWORK' })
  })

  it('answers sys:ping immediately with sys:pong carrying the same t', () => {
    connection = connect()
    latest().open()
    latest().receive({ type: 'sys:ping', payload: { t: 1733500000000 } })
    expect(latest().frames()).toEqual([{ type: 'sys:pong', payload: { t: 1733500000000 } }])
  })

  it('drops invalid frames with a warning and keeps delivering valid ones', () => {
    const warn = vi.spyOn(console, 'warn').mockImplementation(() => {})
    connection = connect()
    latest().open()
    const states: unknown[] = []
    connection.on('host:state', (view) => states.push(view))

    latest().receive('not json')
    latest().receive({ type: 'host:state', payload: { role: 'host' } })
    latest().receive({ type: 'unknown:event', payload: {} })
    expect(states).toEqual([])
    expect(warn).toHaveBeenCalledTimes(3)

    const view = hostView()
    latest().receive({ type: 'host:state', payload: view })
    expect(states).toEqual([view])
  })

  it('delivers player:removed payloads to subscribers until they unsubscribe', () => {
    connection = connect()
    latest().open()
    const reasons: string[] = []
    const off = connection.on('player:removed', (p) => reasons.push(p.reason))
    latest().receive({ type: 'player:removed', payload: { reason: 'KICKED' } })
    off()
    latest().receive({ type: 'player:removed', payload: { reason: 'ROOM_CLOSED' } })
    expect(reasons).toEqual(['KICKED'])
  })

  it('queues commands until open and flushes them after the onOpen hooks', () => {
    connection = connect()
    const order: string[] = []
    connection.onOpen(() => {
      order.push('open')
      void connection?.send('host:resume', AUTH)
    })
    void connection.send('host:start', AUTH)
    expect(latest().sent).toEqual([])

    latest().open()
    expect(order).toEqual(['open'])
    expect(
      latest()
        .frames()
        .map((f) => f.type),
    ).toEqual(['host:resume', 'host:start'])
  })

  it('fails in-flight commands with NETWORK when the socket drops', async () => {
    connection = connect()
    latest().open()
    const result = connection.send('player:answer', {
      pin: '123456',
      questionIndex: 0,
      choiceIndex: 1,
    })
    latest().drop()
    await expect(result).resolves.toEqual({ ok: false, error: 'NETWORK' })
  })

  it('reconnects with exponential backoff 250 ms -> 5 s and resets after a successful open', () => {
    connection = connect(() => 0)
    const statuses: ConnectionStatus[] = []
    connection.onStatus((s) => statuses.push(s))
    const opens = vi.fn()
    connection.onOpen(opens)

    expect(connection.status).toBe('connecting')
    latest().open()
    expect(connection.status).toBe('open')
    expect(opens).toHaveBeenCalledTimes(1)

    const delays: number[] = []
    for (let i = 0; i < 7; i++) {
      const before = FakeWebSocket.instances.length
      latest().drop()
      let waited = 0
      while (FakeWebSocket.instances.length === before) {
        vi.advanceTimersByTime(1)
        waited++
      }
      delays.push(waited)
    }
    expect(delays).toEqual([250, 500, 1000, 2000, 4000, 5000, 5000])
    expect(connection.status).toBe('reconnecting')

    latest().open()
    expect(connection.status).toBe('open')
    expect(opens).toHaveBeenCalledTimes(2)
    expect(statuses).toEqual(['open', 'reconnecting', 'open'])

    // backoff starts from 250 ms again after a successful connection
    const before = FakeWebSocket.instances.length
    latest().drop()
    vi.advanceTimersByTime(249)
    expect(FakeWebSocket.instances.length).toBe(before)
    vi.advanceTimersByTime(1)
    expect(FakeWebSocket.instances.length).toBe(before + 1)
  })

  it('adds up to 20 % jitter to the backoff delay', () => {
    expect(reconnectDelay(0, () => 0)).toBe(250)
    expect(reconnectDelay(0, () => 1)).toBe(300)
    expect(reconnectDelay(10, () => 0.5)).toBe(5500)
    for (let attempt = 0; attempt < 12; attempt++) {
      const d = reconnectDelay(attempt)
      expect(d).toBeGreaterThanOrEqual(Math.min(5000, 250 * 2 ** attempt))
      expect(d).toBeLessThanOrEqual(Math.min(5000, 250 * 2 ** attempt) * 1.2)
    }
  })

  it('close() stops reconnecting and fails pending commands', async () => {
    connection = connect()
    const result = connection.send('host:start', AUTH)
    connection.close()
    await expect(result).resolves.toEqual({ ok: false, error: 'NETWORK' })
    const count = FakeWebSocket.instances.length
    vi.advanceTimersByTime(60_000)
    expect(FakeWebSocket.instances.length).toBe(count)
  })

  describe('idle watchdog (failover: a dead server never sends close)', () => {
    const watched = () =>
      new Connection({
        url: 'ws://test/ws',
        createSocket: (url) => new FakeWebSocket(url),
        random: () => 0,
        idleTimeoutMs: 4500,
      })

    it('keeps a socket that receives server pings', () => {
      connection = watched()
      latest().open()
      for (let i = 0; i < 5; i++) {
        vi.advanceTimersByTime(2000)
        latest().receive({ type: 'sys:ping', payload: { t: i } })
      }
      expect(FakeWebSocket.instances).toHaveLength(1)
      expect(connection.status).toBe('open')
    })

    it('reconnects after 4.5 s of silence and replays the answer that died with the old socket', async () => {
      connection = watched()
      latest().open()
      const ack = connection.send('host:next', NEXT)
      vi.advanceTimersByTime(4500) // silent server: the watchdog drops the half-open socket
      expect(connection.status).toBe('reconnecting')
      expect(await ack).toEqual({ ok: false, error: 'NETWORK' })
      vi.advanceTimersByTime(250) // first reconnect attempt
      expect(FakeWebSocket.instances).toHaveLength(2)
    })
  })
  describe('ROOM_BUSY retry (review R5)', () => {
    const busy = (id: number | undefined) =>
      latest().receive({ type: 'ack', id, result: { ok: false, error: 'ROOM_BUSY' } })

    it('re-sends a busy command with a new id after the jittered backoff', async () => {
      connection = connect(() => 0.5) // no jitter: exactly 100 ms
      latest().open()
      const result = connection.send('host:next', NEXT)
      busy(latest().frames()[0]?.id)
      await vi.advanceTimersByTimeAsync(99)
      expect(latest().frames()).toHaveLength(1)
      await vi.advanceTimersByTimeAsync(1)
      const frames = latest().frames()
      expect(frames).toHaveLength(2)
      expect(frames[1]).toEqual({ type: 'host:next', id: expect.any(Number), payload: NEXT })
      expect(frames[1]?.id).not.toBe(frames[0]?.id)
      latest().receive({ type: 'ack', id: frames[1]?.id, result: { ok: true } })
      await expect(result).resolves.toEqual({ ok: true })
    })

    it('gives up after 3 retries and returns ROOM_BUSY to the caller', async () => {
      connection = connect(() => 0.5)
      latest().open()
      const result = connection.send('player:join', { pin: '123456', nickname: 'Оля' })
      for (const wait of [100, 250, 500]) {
        busy(latest().frames().at(-1)?.id)
        await vi.advanceTimersByTimeAsync(wait)
      }
      expect(latest().frames()).toHaveLength(4)
      busy(latest().frames().at(-1)?.id)
      await expect(result).resolves.toEqual({ ok: false, error: 'ROOM_BUSY' })
      await vi.advanceTimersByTimeAsync(5000)
      expect(latest().frames()).toHaveLength(4)
    })

    it('does not retry other errors', async () => {
      connection = connect()
      latest().open()
      const result = connection.send('host:start', AUTH)
      const id = latest().frames()[0]?.id
      latest().receive({ type: 'ack', id, result: { ok: false, error: 'INTERNAL' } })
      await expect(result).resolves.toEqual({ ok: false, error: 'INTERNAL' })
      await vi.advanceTimersByTimeAsync(1000)
      expect(latest().frames()).toHaveLength(1)
    })

    it('spreads each delay by ±30 %', () => {
      expect(roomBusyDelay(0, () => 0)).toBe(70)
      expect(roomBusyDelay(0, () => 0.5)).toBe(100)
      expect(roomBusyDelay(0, () => 1)).toBe(130)
      expect(roomBusyDelay(1, () => 0.5)).toBe(250)
      expect(roomBusyDelay(2, () => 0)).toBe(350)
      expect(roomBusyDelay(2, () => 1)).toBe(650)
    })
  })
})
