import type {
  Ack,
  ClientToServerEvents,
  HostView,
  PlayerView,
  Quiz,
  ServerToClientEvents,
} from '@paraquiz/shared'
import { io as connect, type Socket } from 'socket.io-client'
import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { InMemoryQuizStore } from '../src/quizzes/in-memory-quiz-store.ts'
import { createParaquizServer, type ParaquizServer } from '../src/server.ts'
import { sampleQuiz } from './helpers.ts'

type ClientSocket = Socket<ServerToClientEvents, ClientToServerEvents>

/** Two 2-choice questions, correct answers 0 then 1. */
const duoQuiz: Quiz = {
  id: 'duo',
  title: 'Duo',
  createdAt: '2026-12-06T00:00:00.000Z',
  questions: [
    { text: 'First?', choices: ['right', 'wrong'], correctIndex: 0, timeLimitSec: 30 },
    { text: 'Second?', choices: ['wrong', 'right'], correctIndex: 1, timeLimitSec: 30 },
  ],
}

/** Bypasses schema limits on purpose: a 0.3 s round so the real timer path can be tested quickly. */
const fastQuiz: Quiz = {
  id: 'fast',
  title: 'Fast',
  createdAt: '2026-12-06T00:00:00.000Z',
  questions: [{ text: 'Quick?', choices: ['a', 'b'], correctIndex: 0, timeLimitSec: 0.3 }],
}

/** Records every snapshot a client receives so tests can wait for a specific state. */
class Client {
  readonly socket: ClientSocket
  readonly hostStates: HostView[] = []
  readonly playerStates: PlayerView[] = []
  readonly removed: string[] = []
  private waiters: Array<() => void> = []

  constructor(url: string) {
    this.socket = connect(url, { transports: ['websocket'], forceNew: true, reconnection: false })
    this.socket.on('host:state', (view) => this.push(this.hostStates, view))
    this.socket.on('player:state', (view) => this.push(this.playerStates, view))
    this.socket.on('player:removed', (reason) => this.push(this.removed, reason))
  }

  private push<T>(list: T[], item: T): void {
    list.push(item)
    for (const waiter of this.waiters) waiter()
  }

  async connected(): Promise<this> {
    if (this.socket.connected) return this
    await new Promise<void>((resolve, reject) => {
      this.socket.once('connect', () => resolve())
      this.socket.once('connect_error', reject)
    })
    return this
  }

  /** Resolves with the latest item matching `predicate`, considering only items at index >= `since`. */
  waitFor<T>(list: T[], predicate: (item: T) => boolean, label = 'state', since = 0): Promise<T> {
    return new Promise((resolve, reject) => {
      const check = (): boolean => {
        const found = list.slice(since).findLast(predicate)
        if (found === undefined) return false
        this.waiters = this.waiters.filter((w) => w !== waiter)
        clearTimeout(timeout)
        resolve(found)
        return true
      }
      const waiter = () => {
        check()
      }
      const timeout = setTimeout(() => {
        this.waiters = this.waiters.filter((w) => w !== waiter)
        reject(new Error(`timed out waiting for ${label}`))
      }, 3000)
      if (!check()) this.waiters.push(waiter)
    })
  }

  host(predicate: (v: HostView) => boolean, label?: string, since?: number): Promise<HostView> {
    return this.waitFor(this.hostStates, predicate, label, since)
  }

  player(predicate: (v: PlayerView) => boolean, label?: string): Promise<PlayerView> {
    return this.waitFor(this.playerStates, predicate, label)
  }

  close(): void {
    this.socket.disconnect()
  }
}

/** Untyped emit for sending deliberately malformed payloads. */
function rawEmit(socket: ClientSocket, event: string, ...args: unknown[]): void {
  ;(socket as unknown as { emit(event: string, ...args: unknown[]): void }).emit(event, ...args)
}

function rawEmitWithAck(socket: ClientSocket, event: string, payload: unknown): Promise<Ack> {
  return (
    socket as unknown as { emitWithAck(event: string, payload: unknown): Promise<Ack> }
  ).emitWithAck(event, payload)
}

describe('socket gateway (integration)', () => {
  let server: ParaquizServer
  let url: string
  const clients: Client[] = []

  async function client(): Promise<Client> {
    const c = new Client(url)
    clients.push(c)
    return c.connected()
  }

  async function createRoom(quizId = duoQuiz.id) {
    const host = await client()
    const ack = await host.socket.emitWithAck('host:create', { quizId })
    if (!ack.ok) throw new Error(`host:create failed: ${ack.error}`)
    return { host, pin: ack.pin, hostToken: ack.hostToken }
  }

  async function joinPlayer(pin: string, nickname: string) {
    const player = await client()
    const ack = await player.socket.emitWithAck('player:join', { pin, nickname })
    if (!ack.ok) throw new Error(`player:join failed: ${ack.error}`)
    return { player, playerId: ack.playerId, sessionToken: ack.sessionToken }
  }

  beforeEach(async () => {
    server = createParaquizServer({
      quizStore: new InMemoryQuizStore([duoQuiz, fastQuiz, sampleQuiz]),
    })
    const address = await server.listen(0, '127.0.0.1')
    url = `http://127.0.0.1:${address.port}`
  })

  afterEach(async () => {
    for (const c of clients.splice(0)) c.close()
    await server.close()
  })

  it('plays a full game: create -> join x2 -> start -> answers -> reveal -> leaderboard -> finished', async () => {
    const { host, pin, hostToken } = await createRoom()
    expect(pin).toMatch(/^\d{6}$/)
    expect(hostToken.length).toBeGreaterThanOrEqual(32)
    await host.host((v) => v.phase === 'lobby', 'empty lobby')

    const alice = await joinPlayer(pin, 'Alice')
    const bob = await joinPlayer(pin, 'Bob')
    const lobby = await host.host((v) => v.players.length === 2, 'lobby with 2 players')
    expect(lobby.players.map((p) => p.nickname)).toEqual(['Alice', 'Bob'])
    await alice.player.player((v) => v.phase === 'lobby' && v.totalPlayers === 2)

    expect(await host.socket.emitWithAck('host:start', { pin, hostToken })).toEqual({ ok: true })
    const q0 = await alice.player.player((v) => v.phase === 'question', 'question 0')
    expect(q0.question?.text).toBe('First?')
    expect(q0.question?.choicesCount).toBe(2)
    const hostQ0 = await host.host((v) => v.phase === 'question')
    expect(hostQ0.question?.choices).toEqual(['right', 'wrong'])

    expect(
      await alice.player.socket.emitWithAck('player:answer', {
        pin,
        questionIndex: 0,
        choiceIndex: 0,
      }),
    ).toEqual({ ok: true })
    await host.host((v) => v.phase === 'question' && v.answeredCount === 1, 'answeredCount 1')
    expect(
      await alice.player.socket.emitWithAck('player:answer', {
        pin,
        questionIndex: 0,
        choiceIndex: 1,
      }),
    ).toEqual({ ok: false, error: 'ALREADY_ANSWERED' })
    expect(
      await bob.player.socket.emitWithAck('player:answer', {
        pin,
        questionIndex: 0,
        choiceIndex: 1,
      }),
    ).toEqual({ ok: true })

    // everyone answered -> reveal without host:next
    const reveal = await host.host((v) => v.phase === 'reveal', 'reveal')
    expect(reveal.reveal).toEqual({ correctIndex: 0, counts: [1, 1] })
    const aliceReveal = await alice.player.player((v) => v.phase === 'reveal')
    expect(aliceReveal.lastResult?.correct).toBe(true)
    expect(aliceReveal.score).toBeGreaterThanOrEqual(500)
    expect(aliceReveal.rank).toBe(1)
    const bobReveal = await bob.player.player((v) => v.phase === 'reveal')
    expect(bobReveal.lastResult).toMatchObject({ correct: false, pointsGained: 0, correctIndex: 0 })
    expect(bobReveal.rank).toBe(2)

    expect(await host.socket.emitWithAck('host:next', { pin, hostToken })).toEqual({ ok: true })
    const board = await host.host((v) => v.phase === 'leaderboard', 'leaderboard')
    expect(board.leaderboard.map((e) => [e.nickname, e.rank])).toEqual([
      ['Alice', 1],
      ['Bob', 2],
    ])

    expect(await host.socket.emitWithAck('host:next', { pin, hostToken })).toEqual({ ok: true })
    await bob.player.player((v) => v.phase === 'question' && v.questionIndex === 1, 'question 1')
    await alice.player.socket.emitWithAck('player:answer', {
      pin,
      questionIndex: 1,
      choiceIndex: 1,
    })
    await bob.player.socket.emitWithAck('player:answer', { pin, questionIndex: 1, choiceIndex: 1 })
    await host.host((v) => v.phase === 'reveal' && v.questionIndex === 1, 'reveal 1')

    expect(await host.socket.emitWithAck('host:next', { pin, hostToken })).toEqual({ ok: true })
    const finished = await host.host((v) => v.phase === 'finished', 'finished')
    expect(finished.leaderboard[0]?.nickname).toBe('Alice')
    const aliceFinal = await alice.player.player((v) => v.phase === 'finished')
    expect(aliceFinal.rank).toBe(1)
    expect(aliceFinal.lastResult?.streak).toBe(2)
    expect(await host.socket.emitWithAck('host:next', { pin, hostToken })).toEqual({
      ok: false,
      error: 'INVALID_STATE',
    })
  })

  it('never sends correctIndex to a player during question (NFR-1)', async () => {
    const { host, pin, hostToken } = await createRoom()
    const alice = await joinPlayer(pin, 'Alice')
    await joinPlayer(pin, 'Bob')
    await host.socket.emitWithAck('host:start', { pin, hostToken })
    await alice.player.player((v) => v.phase === 'question')
    await alice.player.socket.emitWithAck('player:answer', {
      pin,
      questionIndex: 0,
      choiceIndex: 0,
    })
    await host.socket.emitWithAck('host:next', { pin, hostToken }) // reveal
    await host.socket.emitWithAck('host:next', { pin, hostToken }) // leaderboard
    await host.socket.emitWithAck('host:next', { pin, hostToken }) // question 1
    await alice.player.player((v) => v.phase === 'question' && v.questionIndex === 1)

    const duringQuestion = alice.player.playerStates.filter((v) => v.phase === 'question')
    expect(duringQuestion.length).toBeGreaterThanOrEqual(2)
    for (const view of duringQuestion) expect(JSON.stringify(view)).not.toContain('correctIndex')
    for (const view of host.hostStates.filter((v) => v.phase === 'question')) {
      expect(JSON.stringify(view)).not.toContain('correctIndex')
    }
  })

  it('never includes host or session tokens in any snapshot', async () => {
    const { host, pin, hostToken } = await createRoom()
    const alice = await joinPlayer(pin, 'Alice')
    await host.socket.emitWithAck('host:start', { pin, hostToken })
    await alice.player.player((v) => v.phase === 'question')
    const all = JSON.stringify([host.hostStates, alice.player.playerStates])
    expect(all).not.toContain(hostToken)
    expect(all).not.toContain(alice.sessionToken)
  })

  it('rejects host actions with a wrong host token (NOT_AUTHORIZED)', async () => {
    const { pin, hostToken } = await createRoom()
    const { playerId } = await joinPlayer(pin, 'Alice')
    const other = await createRoom()
    const intruder = await client()
    const wrong = { pin, hostToken: other.hostToken }
    const denied = { ok: false, error: 'NOT_AUTHORIZED' }
    expect(await intruder.socket.emitWithAck('host:start', wrong)).toEqual(denied)
    expect(await intruder.socket.emitWithAck('host:next', wrong)).toEqual(denied)
    expect(await intruder.socket.emitWithAck('host:resume', wrong)).toEqual(denied)
    expect(await intruder.socket.emitWithAck('host:kick', { ...wrong, playerId })).toEqual(denied)
    expect(
      await intruder.socket.emitWithAck('host:start', { pin, hostToken: 'x'.repeat(32) }),
    ).toEqual(denied)
    expect(server.rooms.get(pin)?.phase).toBe('lobby')
    expect(intruder.hostStates).toHaveLength(0)
    expect(hostToken).not.toBe(other.hostToken)
  })

  it('returns ROOM_NOT_FOUND / QUIZ_NOT_FOUND for unknown rooms and quizzes', async () => {
    const c = await client()
    expect(await c.socket.emitWithAck('host:create', { quizId: 'missing' })).toEqual({
      ok: false,
      error: 'QUIZ_NOT_FOUND',
    })
    expect(await c.socket.emitWithAck('player:join', { pin: '000000', nickname: 'A' })).toEqual({
      ok: false,
      error: 'ROOM_NOT_FOUND',
    })
  })

  it('answers garbage payloads with INVALID_PAYLOAD and keeps running (NFR-3)', async () => {
    const { host, pin, hostToken } = await createRoom()
    const c = await client()
    const invalid = { ok: false, error: 'INVALID_PAYLOAD' }
    const garbage: unknown[] = [null, undefined, 42, 'text', [], {}, { pin: 'abc' }]
    const events = [
      'host:create',
      'host:resume',
      'host:start',
      'host:next',
      'host:kick',
      'player:join',
      'player:rejoin',
      'player:answer',
    ]
    for (const event of events) {
      for (const payload of garbage) {
        expect(await rawEmitWithAck(c.socket, event, payload)).toEqual(invalid)
      }
    }
    expect(await c.socket.emitWithAck('player:join', { pin, nickname: 'x'.repeat(21) })).toEqual(
      invalid,
    )
    expect(
      await c.socket.emitWithAck('player:answer', { pin, questionIndex: -1, choiceIndex: 0 }),
    ).toEqual(invalid)
    expect(
      await rawEmitWithAck(c.socket, 'host:start', { pin, hostToken, extra: { deep: [1, 2] } }),
    ).toEqual({ ok: false, error: 'NO_PLAYERS' })

    // missing or non-function acks must not crash the server
    rawEmit(c.socket, 'player:join', { pin, nickname: 'NoAck' })
    rawEmit(c.socket, 'host:next', { pin, hostToken }, 'not a function')
    rawEmit(c.socket, 'player:answer')
    rawEmit(c.socket, 'unknown:event', { a: 1 })
    await host.host((v) => v.players.some((p) => p.nickname === 'NoAck'), 'join without ack')

    const health = await fetch(`${url}/api/health`)
    expect(await health.json()).toEqual({ ok: true })
    const later = await joinPlayer(pin, 'StillWorks')
    expect(later.playerId).toBeTruthy()
  })

  it('rejects answers from a socket that is not a player of the room', async () => {
    const { host, pin, hostToken } = await createRoom()
    await joinPlayer(pin, 'Alice')
    await host.socket.emitWithAck('host:start', { pin, hostToken })
    const stranger = await client()
    expect(
      await stranger.socket.emitWithAck('player:answer', { pin, questionIndex: 0, choiceIndex: 0 }),
    ).toEqual({ ok: false, error: 'NOT_AUTHORIZED' })
    expect(
      await host.socket.emitWithAck('player:answer', { pin, questionIndex: 0, choiceIndex: 0 }),
    ).toEqual({ ok: false, error: 'NOT_AUTHORIZED' })
  })

  it('maps domain errors to acks (NICKNAME_TAKEN, GAME_ALREADY_STARTED, WRONG_QUESTION)', async () => {
    const { host, pin, hostToken } = await createRoom()
    const alice = await joinPlayer(pin, 'Alice')
    const c = await client()
    expect(await c.socket.emitWithAck('player:join', { pin, nickname: ' alice ' })).toEqual({
      ok: false,
      error: 'NICKNAME_TAKEN',
    })
    await host.socket.emitWithAck('host:start', { pin, hostToken })
    expect(await c.socket.emitWithAck('player:join', { pin, nickname: 'Late' })).toEqual({
      ok: false,
      error: 'GAME_ALREADY_STARTED',
    })
    expect(
      await alice.player.socket.emitWithAck('player:answer', {
        pin,
        questionIndex: 1,
        choiceIndex: 0,
      }),
    ).toEqual({ ok: false, error: 'WRONG_QUESTION' })
  })

  it('rejoin with the session token keeps the score and re-binds the socket (FR-16)', async () => {
    const { host, pin, hostToken } = await createRoom()
    const alice = await joinPlayer(pin, 'Alice')
    const bob = await joinPlayer(pin, 'Bob')
    await host.socket.emitWithAck('host:start', { pin, hostToken })
    await alice.player.socket.emitWithAck('player:answer', {
      pin,
      questionIndex: 0,
      choiceIndex: 0,
    })
    await bob.player.socket.emitWithAck('player:answer', { pin, questionIndex: 0, choiceIndex: 1 })
    const scored = await alice.player.player((v) => v.phase === 'reveal')
    expect(scored.score).toBeGreaterThan(0)
    await host.socket.emitWithAck('host:next', { pin, hostToken }) // leaderboard
    await host.socket.emitWithAck('host:next', { pin, hostToken }) // question 1

    alice.player.close()
    await host.host(
      (v) => v.players.find((p) => p.nickname === 'Alice')?.connected === false,
      'alice disconnected',
    )

    const beforeRejoin = host.hostStates.length
    const again = await client()
    expect(
      await again.socket.emitWithAck('player:rejoin', { pin, sessionToken: alice.sessionToken }),
    ).toEqual({ ok: true, playerId: alice.playerId })
    const view = await again.player((v) => v.phase === 'question', 'state after rejoin')
    expect(view.playerId).toBe(alice.playerId)
    expect(view.score).toBe(scored.score)
    await host.host(
      (v) => v.players.find((p) => p.nickname === 'Alice')?.connected === true,
      'alice reconnected',
      beforeRejoin,
    )
    expect(
      await again.socket.emitWithAck('player:answer', { pin, questionIndex: 1, choiceIndex: 1 }),
    ).toEqual({ ok: true })
  })

  it('rejects rejoin with an unknown token or for another room', async () => {
    const { pin } = await createRoom()
    const alice = await joinPlayer(pin, 'Alice')
    const other = await createRoom()
    const c = await client()
    const denied = { ok: false, error: 'NOT_AUTHORIZED' }
    expect(
      await c.socket.emitWithAck('player:rejoin', { pin, sessionToken: 'y'.repeat(32) }),
    ).toEqual(denied)
    expect(
      await c.socket.emitWithAck('player:rejoin', {
        pin: other.pin,
        sessionToken: alice.sessionToken,
      }),
    ).toEqual(denied)
  })

  it('host:resume re-binds a new host socket (FR-17)', async () => {
    const { host, pin, hostToken } = await createRoom()
    await joinPlayer(pin, 'Alice')
    host.close()
    const again = await client()
    expect(await again.socket.emitWithAck('host:resume', { pin, hostToken })).toEqual({ ok: true })
    const view = await again.host((v) => v.players.length === 1, 'resumed host state')
    expect(view.pin).toBe(pin)
    await joinPlayer(pin, 'Bob')
    await again.host((v) => v.players.length === 2, 'live updates after resume')
  })

  it('kick sends player:removed KICKED and revokes the session', async () => {
    const { host, pin, hostToken } = await createRoom()
    const alice = await joinPlayer(pin, 'Alice')
    await joinPlayer(pin, 'Bob')
    expect(
      await host.socket.emitWithAck('host:kick', { pin, hostToken, playerId: alice.playerId }),
    ).toEqual({ ok: true })
    await alice.player.waitFor(alice.player.removed, (r) => r === 'KICKED', 'kicked')
    const lobby = await host.host(
      (v) => v.players.length === 1 && v.players[0]?.nickname === 'Bob',
      'lobby without Alice',
    )
    expect(lobby.players.map((p) => p.connected)).toEqual([true])
    expect(
      await alice.player.socket.emitWithAck('player:rejoin', {
        pin,
        sessionToken: alice.sessionToken,
      }),
    ).toEqual({ ok: false, error: 'NOT_AUTHORIZED' })
    expect(
      await host.socket.emitWithAck('host:kick', { pin, hostToken, playerId: 'nobody' }),
    ).toEqual({ ok: false, error: 'INVALID_PAYLOAD' })
  })

  it('ends the round when the only unanswered player disconnects', async () => {
    const { host, pin, hostToken } = await createRoom()
    const alice = await joinPlayer(pin, 'Alice')
    const bob = await joinPlayer(pin, 'Bob')
    await host.socket.emitWithAck('host:start', { pin, hostToken })
    await alice.player.socket.emitWithAck('player:answer', {
      pin,
      questionIndex: 0,
      choiceIndex: 0,
    })
    bob.player.close()
    await host.host((v) => v.phase === 'reveal', 'reveal after disconnect')
  })

  it('ends the round when the timer runs out', async () => {
    const { host, pin, hostToken } = await createRoom(fastQuiz.id)
    const alice = await joinPlayer(pin, 'Alice')
    await host.socket.emitWithAck('host:start', { pin, hostToken })
    const view = await alice.player.player((v) => v.phase === 'reveal', 'reveal after timeout')
    expect(view.lastResult).toMatchObject({ correct: false, pointsGained: 0 })
    await host.host((v) => v.phase === 'reveal')
  })

  it('notifies players with ROOM_CLOSED when a room is removed', async () => {
    const { pin } = await createRoom()
    const alice = await joinPlayer(pin, 'Alice')
    server.rooms.remove(pin)
    await alice.player.waitFor(alice.player.removed, (r) => r === 'ROOM_CLOSED', 'room closed')
  })
})
