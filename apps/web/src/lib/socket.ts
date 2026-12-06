import type { Ack, ClientToServerEvents, ServerToClientEvents } from '@paraquiz/shared'
import { io, type Socket } from 'socket.io-client'

export type GameSocket = Socket<ServerToClientEvents, ClientToServerEvents>

let instance: GameSocket | null = null

/** One socket per tab (see .claude/rules/web.md). Created lazily so tests never open a connection. */
export function getSocket(): GameSocket {
  if (!instance) {
    instance = io({ autoConnect: true })
  }
  return instance
}

/** Commands that are acknowledged with an `Ack` callback. */
type CommandEvent = keyof ClientToServerEvents
type PayloadOf<E extends CommandEvent> = Parameters<ClientToServerEvents[E]>[0]
type AckCallbackOf<E extends CommandEvent> = Parameters<ClientToServerEvents[E]>[1]
export type AckOf<E extends CommandEvent> = Parameters<AckCallbackOf<E>>[0]

/** Client-side failure that never reaches the server (no ack within the timeout). */
export type NetworkFailure = { ok: false; error: 'NETWORK'; message?: string }

export type AckResult<E extends CommandEvent> = AckOf<E> | NetworkFailure

const ACK_TIMEOUT_MS = 5000

type LooseEmitter = {
  timeout(ms: number): {
    emit(event: string, payload: unknown, cb: (err: Error | null, res: unknown) => void): void
  }
}

/**
 * Emits a command and resolves with the server's `Ack`.
 * Resolves (never rejects) with `{ ok: false, error: 'NETWORK' }` if the server did not answer in time.
 */
export function emitWithAck<E extends CommandEvent>(
  event: E,
  payload: PayloadOf<E>,
  socket: GameSocket = getSocket(),
): Promise<AckResult<E>> {
  // Socket.IO's typed overloads cannot be resolved for a generic event name, so we go through
  // a structurally-typed view of the same method; the result type is restored from the contract.
  const emitter = socket as unknown as LooseEmitter
  return new Promise((resolve) => {
    emitter.timeout(ACK_TIMEOUT_MS).emit(event, payload, (err, res) => {
      if (err || !isAck(res)) {
        resolve({ ok: false, error: 'NETWORK' })
        return
      }
      resolve(res as AckOf<E>)
    })
  })
}

function isAck(value: unknown): value is Ack<Record<string, unknown>> {
  return typeof value === 'object' && value !== null && 'ok' in value
}
