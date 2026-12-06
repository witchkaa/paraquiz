import {
  type Ack,
  type ClientToServerEvents,
  type ErrorCode,
  HostAuthPayload,
  HostCreatePayload,
  HostKickPayload,
  PlayerAnswerPayload,
  PlayerJoinPayload,
  PlayerRejoinPayload,
  type ServerToClientEvents,
} from '@paraquiz/shared'
import type { Server, Socket } from 'socket.io'
import type { Clock } from '../domain/clock.ts'
import type { GameRoom } from '../domain/game-room.ts'
import type { Result } from '../domain/result.ts'
import type { QuizStore } from '../quizzes/quiz-store.ts'
import type { RoomManager } from '../rooms/room-manager.ts'

/** What a socket is bound to. Server-local, never sent to clients. */
export type SocketBinding =
  | { role: 'host'; pin: string }
  | { role: 'player'; pin: string; playerId: string }

export interface SocketData {
  binding?: SocketBinding
}

/** Single process (ADR-0003): no inter-server events. */
type InterServerEvents = Record<string, never>

export type GameServer = Server<
  ClientToServerEvents,
  ServerToClientEvents,
  InterServerEvents,
  SocketData
>
type GameSocket = Socket<ClientToServerEvents, ServerToClientEvents, InterServerEvents, SocketData>

export interface SocketGatewayOptions {
  io: GameServer
  rooms: RoomManager
  quizStore: QuizStore
  clock: Clock
  logger?: Pick<Console, 'error'>
}

export interface SocketGateway {
  /** clears all round timers and listeners */
  close(): void
}

/** Transport-only state per room: which sockets to push snapshots to, and the round timer. */
interface RoomTransport {
  hostSockets: Set<string>
  playerSockets: Map<string, string>
  timer: ReturnType<typeof setTimeout> | null
}

type Reply<T> = (response: Ack<T>) => void

const fail = (error: ErrorCode): { ok: false; error: ErrorCode } => ({ ok: false, error })

/**
 * The shared default `Ack` (= Ack<Record<string, never>>) has no value: `{ ok: true }` conflicts with
 * the `never` index signature. Empty acks are therefore typed as Ack<NoFields>; same JSON on the wire.
 */
type NoFields = Record<never, never>

function toAck(result: Result<unknown>): Ack<NoFields> {
  return result.ok ? { ok: true } : fail(result.error)
}

/** Socket.IO may call a handler without an ack (or with garbage); never throw because of it. */
function replyFn<T>(ack: unknown): Reply<T> {
  if (typeof ack !== 'function') return () => {}
  return (response) => {
    ack(response)
  }
}

export function attachSocketGateway(opts: SocketGatewayOptions): SocketGateway {
  const { io, rooms, quizStore, clock } = opts
  const logger = opts.logger ?? console
  const transports = new Map<string, RoomTransport>()

  function transportFor(pin: string): RoomTransport {
    let transport = transports.get(pin)
    if (!transport) {
      transport = { hostSockets: new Set(), playerSockets: new Map(), timer: null }
      transports.set(pin, transport)
    }
    return transport
  }

  function clearTimer(transport: RoomTransport): void {
    if (transport.timer) clearTimeout(transport.timer)
    transport.timer = null
  }

  /** Keeps exactly one timer per room aimed at the current round's endsAt. */
  function syncTimer(pin: string, room: GameRoom): void {
    const transport = transportFor(pin)
    clearTimer(transport)
    const endsAt = room.roundEndsAt
    if (endsAt === null) return
    transport.timer = setTimeout(
      () => {
        transport.timer = null
        if (rooms.get(pin) !== room) return
        if (room.tick()) {
          changed(pin, room)
        } else {
          syncTimer(pin, room)
        }
      },
      Math.max(0, endsAt - clock.now()),
    )
  }

  /** Pushes full personalised snapshots to everyone in the room (ADR-0004). */
  function broadcast(pin: string, room: GameRoom): void {
    const transport = transportFor(pin)
    if (transport.hostSockets.size > 0) {
      io.to([...transport.hostSockets]).emit('host:state', room.toHostView())
    }
    for (const [playerId, socketId] of transport.playerSockets) {
      if (room.hasPlayer(playerId))
        io.to(socketId).emit('player:state', room.toPlayerView(playerId))
    }
  }

  /** Call after every state change. */
  function changed(pin: string, room: GameRoom): void {
    rooms.touch(pin)
    syncTimer(pin, room)
    broadcast(pin, room)
  }

  /** Removes the socket's binding. Returns the player binding if this socket was that player's live one. */
  function unbind(socket: GameSocket): { pin: string; playerId: string } | undefined {
    const binding = socket.data.binding
    if (!binding) return undefined
    socket.data.binding = undefined
    const transport = transports.get(binding.pin)
    if (!transport) return undefined
    if (binding.role === 'host') {
      transport.hostSockets.delete(socket.id)
      return undefined
    }
    // a newer socket may already own this player (rejoin from another tab)
    if (transport.playerSockets.get(binding.playerId) !== socket.id) return undefined
    transport.playerSockets.delete(binding.playerId)
    return { pin: binding.pin, playerId: binding.playerId }
  }

  /** Unbinds the socket; if it was the live socket of a player, marks that player disconnected. */
  function unbindAndUpdate(socket: GameSocket): void {
    const player = unbind(socket)
    if (!player) return
    const room = rooms.get(player.pin)
    if (!room) return
    room.setConnected(player.playerId, false)
    changed(player.pin, room)
  }

  function bindHost(socket: GameSocket, pin: string): void {
    const current = socket.data.binding
    if (current?.role === 'host' && current.pin === pin) return
    unbindAndUpdate(socket)
    socket.data.binding = { role: 'host', pin }
    transportFor(pin).hostSockets.add(socket.id)
  }

  function bindPlayer(socket: GameSocket, pin: string, playerId: string): void {
    const current = socket.data.binding
    const alreadyBound =
      current?.role === 'player' && current.pin === pin && current.playerId === playerId
    if (!alreadyBound) unbindAndUpdate(socket)
    const transport = transportFor(pin)
    const previous = transport.playerSockets.get(playerId)
    if (previous && previous !== socket.id) {
      const old = io.sockets.sockets.get(previous)
      if (old) old.data.binding = undefined
    }
    socket.data.binding = { role: 'player', pin, playerId }
    transport.playerSockets.set(playerId, socket.id)
  }

  function authorizeHost(payload: { pin: string; hostToken: string }): GameRoom | ErrorCode {
    const room = rooms.get(payload.pin)
    if (!room) return 'ROOM_NOT_FOUND'
    if (!rooms.isHost(payload.pin, payload.hostToken)) return 'NOT_AUTHORIZED'
    return room
  }

  const unsubscribe = rooms.onRemoved((pin) => {
    const transport = transports.get(pin)
    if (!transport) return
    clearTimer(transport)
    for (const socketId of transport.playerSockets.values()) {
      io.to(socketId).emit('player:removed', 'ROOM_CLOSED')
      const socket = io.sockets.sockets.get(socketId)
      if (socket) socket.data.binding = undefined
    }
    for (const socketId of transport.hostSockets) {
      const socket = io.sockets.sockets.get(socketId)
      if (socket) socket.data.binding = undefined
    }
    transports.delete(pin)
  })

  function guarded<T = NoFields>(
    name: string,
    handler: (payload: unknown, reply: Reply<T>) => void | Promise<void>,
  ): (payload: unknown, ack: unknown) => void {
    return (payload, ack) => {
      const reply = replyFn<T>(ack)
      const onError = (error: unknown) => {
        logger.error(`socket handler ${name} failed`, error)
        reply(fail('INVALID_STATE'))
      }
      try {
        const pending = handler(payload, reply)
        if (pending) pending.catch(onError)
      } catch (error) {
        onError(error)
      }
    }
  }

  io.on('connection', (socket) => {
    socket.on(
      'host:create',
      guarded<{ pin: string; hostToken: string }>('host:create', async (payload, reply) => {
        const parsed = HostCreatePayload.safeParse(payload)
        if (!parsed.success) return reply(fail('INVALID_PAYLOAD'))
        const quiz = await quizStore.get(parsed.data.quizId)
        if (!quiz) return reply(fail('QUIZ_NOT_FOUND'))
        if (!socket.connected) return
        const { pin, hostToken, room } = rooms.create(quiz)
        bindHost(socket, pin)
        reply({ ok: true, pin, hostToken })
        changed(pin, room)
      }),
    )

    socket.on(
      'host:resume',
      guarded('host:resume', (payload, reply) => {
        const parsed = HostAuthPayload.safeParse(payload)
        if (!parsed.success) return reply(fail('INVALID_PAYLOAD'))
        const room = authorizeHost(parsed.data)
        if (typeof room === 'string') return reply(fail(room))
        bindHost(socket, parsed.data.pin)
        reply({ ok: true })
        socket.emit('host:state', room.toHostView())
      }),
    )

    socket.on(
      'host:start',
      guarded('host:start', (payload, reply) => {
        const parsed = HostAuthPayload.safeParse(payload)
        if (!parsed.success) return reply(fail('INVALID_PAYLOAD'))
        const room = authorizeHost(parsed.data)
        if (typeof room === 'string') return reply(fail(room))
        const result = room.start()
        reply(toAck(result))
        if (result.ok) changed(parsed.data.pin, room)
      }),
    )

    socket.on(
      'host:next',
      guarded('host:next', (payload, reply) => {
        const parsed = HostAuthPayload.safeParse(payload)
        if (!parsed.success) return reply(fail('INVALID_PAYLOAD'))
        const room = authorizeHost(parsed.data)
        if (typeof room === 'string') return reply(fail(room))
        const result = room.next()
        reply(toAck(result))
        if (result.ok) changed(parsed.data.pin, room)
      }),
    )

    socket.on(
      'host:kick',
      guarded('host:kick', (payload, reply) => {
        const parsed = HostKickPayload.safeParse(payload)
        if (!parsed.success) return reply(fail('INVALID_PAYLOAD'))
        const { pin, playerId } = parsed.data
        const room = authorizeHost(parsed.data)
        if (typeof room === 'string') return reply(fail(room))
        const result = room.kick(playerId)
        reply(toAck(result))
        if (!result.ok) return
        rooms.revokePlayerSessions(pin, playerId)
        const transport = transportFor(pin)
        const socketId = transport.playerSockets.get(playerId)
        transport.playerSockets.delete(playerId)
        if (socketId) {
          io.to(socketId).emit('player:removed', 'KICKED')
          const kicked = io.sockets.sockets.get(socketId)
          if (kicked) kicked.data.binding = undefined
        }
        changed(pin, room)
      }),
    )

    socket.on(
      'player:join',
      guarded<{ playerId: string; sessionToken: string }>('player:join', (payload, reply) => {
        const parsed = PlayerJoinPayload.safeParse(payload)
        if (!parsed.success) return reply(fail('INVALID_PAYLOAD'))
        const { pin, nickname } = parsed.data
        const room = rooms.get(pin)
        if (!room) return reply(fail('ROOM_NOT_FOUND'))
        const result = room.join(nickname)
        if (!result.ok) return reply(fail(result.error))
        const { playerId } = result.value
        const sessionToken = rooms.createSession(pin, playerId)
        bindPlayer(socket, pin, playerId)
        reply({ ok: true, playerId, sessionToken })
        changed(pin, room)
      }),
    )

    socket.on(
      'player:rejoin',
      guarded<{ playerId: string }>('player:rejoin', (payload, reply) => {
        const parsed = PlayerRejoinPayload.safeParse(payload)
        if (!parsed.success) return reply(fail('INVALID_PAYLOAD'))
        const { pin, sessionToken } = parsed.data
        const room = rooms.get(pin)
        if (!room) return reply(fail('ROOM_NOT_FOUND'))
        const session = rooms.resolveSession(sessionToken)
        if (!session || session.pin !== pin || !room.hasPlayer(session.playerId)) {
          return reply(fail('NOT_AUTHORIZED'))
        }
        bindPlayer(socket, pin, session.playerId)
        room.setConnected(session.playerId, true)
        reply({ ok: true, playerId: session.playerId })
        changed(pin, room)
      }),
    )

    socket.on(
      'player:answer',
      guarded('player:answer', (payload, reply) => {
        const parsed = PlayerAnswerPayload.safeParse(payload)
        if (!parsed.success) return reply(fail('INVALID_PAYLOAD'))
        const { pin, questionIndex, choiceIndex } = parsed.data
        const room = rooms.get(pin)
        if (!room) return reply(fail('ROOM_NOT_FOUND'))
        const binding = socket.data.binding
        if (binding?.role !== 'player' || binding.pin !== pin) return reply(fail('NOT_AUTHORIZED'))
        const result = room.answer(binding.playerId, questionIndex, choiceIndex)
        reply(toAck(result))
        if (result.ok) changed(pin, room)
      }),
    )

    socket.on('disconnect', () => {
      try {
        unbindAndUpdate(socket)
      } catch (error) {
        logger.error('socket disconnect handling failed', error)
      }
    })
  })

  return {
    close() {
      unsubscribe()
      for (const transport of transports.values()) clearTimer(transport)
      transports.clear()
    },
  }
}
