import type { Quiz } from '@paraquiz/shared'
import type { Clock } from '../domain/clock.ts'
import { GameRoom } from '../domain/game-room.ts'
import {
  generateId as defaultGenerateId,
  generateToken as defaultGenerateToken,
  tokensEqual,
} from './tokens.ts'

export const ROOM_TTL_MS = 30 * 60 * 1000
const MAX_PIN_ATTEMPTS = 1000

export interface RoomManagerOptions {
  clock: Clock
  /** uniform random number in [0, 1); used for PINs */
  rng?: () => number
  generateId?: () => string
  generateToken?: () => string
  /** idle / finished time after which gc() removes a room */
  ttlMs?: number
  maxPlayersPerRoom?: number
}

export interface CreatedRoom {
  room: GameRoom
  pin: string
  hostToken: string
}

export interface PlayerSession {
  pin: string
  playerId: string
}

interface RoomEntry {
  room: GameRoom
  hostToken: string
  lastActivityAt: number
  finishedAt: number | null
}

export type RoomRemovedListener = (pin: string) => void

/**
 * Owns live rooms (PIN -> GameRoom) and the secrets that authorize hosts and players.
 * Tokens are kept only here and are never part of any view.
 */
export class RoomManager {
  private readonly clock: Clock
  private readonly rng: () => number
  private readonly generateId: () => string
  private readonly generateToken: () => string
  private readonly ttlMs: number
  private readonly maxPlayersPerRoom: number | undefined
  private readonly rooms = new Map<string, RoomEntry>()
  private readonly sessions = new Map<string, PlayerSession>()
  private readonly listeners = new Set<RoomRemovedListener>()

  constructor(opts: RoomManagerOptions) {
    this.clock = opts.clock
    this.rng = opts.rng ?? Math.random
    this.generateId = opts.generateId ?? defaultGenerateId
    this.generateToken = opts.generateToken ?? defaultGenerateToken
    this.ttlMs = opts.ttlMs ?? ROOM_TTL_MS
    this.maxPlayersPerRoom = opts.maxPlayersPerRoom
  }

  get size(): number {
    return this.rooms.size
  }

  create(quiz: Quiz): CreatedRoom {
    const pin = this.uniquePin()
    const room = new GameRoom({
      pin,
      quiz,
      clock: this.clock,
      generateId: this.generateId,
      ...(this.maxPlayersPerRoom === undefined ? {} : { maxPlayers: this.maxPlayersPerRoom }),
    })
    const hostToken = this.generateToken()
    this.rooms.set(pin, { room, hostToken, lastActivityAt: this.clock.now(), finishedAt: null })
    return { room, pin, hostToken }
  }

  get(pin: string): GameRoom | undefined {
    return this.rooms.get(pin)?.room
  }

  isHost(pin: string, hostToken: string): boolean {
    const entry = this.rooms.get(pin)
    return entry !== undefined && tokensEqual(entry.hostToken, hostToken)
  }

  /** Records activity (call after every state change); used by gc(). */
  touch(pin: string): void {
    const entry = this.rooms.get(pin)
    if (!entry) return
    const now = this.clock.now()
    entry.lastActivityAt = now
    if (entry.room.phase === 'finished' && entry.finishedAt === null) entry.finishedAt = now
  }

  createSession(pin: string, playerId: string): string {
    const token = this.generateToken()
    this.sessions.set(token, { pin, playerId })
    return token
  }

  resolveSession(token: string): PlayerSession | undefined {
    const session = this.sessions.get(token)
    return session ? { ...session } : undefined
  }

  revokePlayerSessions(pin: string, playerId: string): void {
    for (const [token, session] of this.sessions) {
      if (session.pin === pin && session.playerId === playerId) this.sessions.delete(token)
    }
  }

  remove(pin: string): boolean {
    if (!this.rooms.delete(pin)) return false
    for (const [token, session] of this.sessions) {
      if (session.pin === pin) this.sessions.delete(token)
    }
    for (const listener of this.listeners) listener(pin)
    return true
  }

  onRemoved(listener: RoomRemovedListener): () => void {
    this.listeners.add(listener)
    return () => this.listeners.delete(listener)
  }

  /** Removes rooms idle for longer than the TTL or finished longer than the TTL ago. */
  gc(): string[] {
    const now = this.clock.now()
    const expired: string[] = []
    for (const [pin, entry] of this.rooms) {
      const idle = now - entry.lastActivityAt > this.ttlMs
      const finished = entry.finishedAt !== null && now - entry.finishedAt > this.ttlMs
      if (idle || finished) expired.push(pin)
    }
    for (const pin of expired) this.remove(pin)
    return expired
  }

  private uniquePin(): string {
    for (let attempt = 0; attempt < MAX_PIN_ATTEMPTS; attempt++) {
      const pin = Math.floor(this.rng() * 1_000_000)
        .toString()
        .padStart(6, '0')
      if (/^\d{6}$/.test(pin) && !this.rooms.has(pin)) return pin
    }
    throw new Error('Could not allocate a unique room PIN')
  }
}
