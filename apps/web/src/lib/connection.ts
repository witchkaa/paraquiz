import {
  COMMANDS,
  type CommandAck,
  type CommandPayload,
  type CommandType,
  type ServerMessage,
  ServerMessageSchema,
} from '@paraquiz/shared'

/**
 * One plain WebSocket per tab (ADR-0010).
 *
 *   send()      -> { type, id, payload }, resolved by the server's { type: 'ack', id, result }
 *   sys:ping    -> answered immediately with { type: 'sys:pong', payload: { t } }
 *   host:state / player:state / player:removed -> delivered to `on()` subscribers
 *
 * Every inbound frame is validated with the shared `ServerMessageSchema`; invalid frames are dropped.
 * On close the socket reconnects with exponential backoff (250 ms -> 5 s, plus jitter); `onOpen`
 * subscribers run on every (re)connect so the game hooks can send `host:resume` / `player:rejoin`.
 * A command answered with `ROOM_BUSY` (the server could not take the room lock in time, so nothing was applied)
 * is re-sent up to 3 times with jittered backoff before its result reaches the caller (review R5).
 */

export type ConnectionStatus = 'connecting' | 'open' | 'reconnecting'

/** Client-side failure that never reached the server or was never answered in time. */
export type NetworkFailure = { ok: false; error: 'NETWORK'; message?: string }

export type CommandResult<C extends CommandType> = CommandAck<C> | NetworkFailure

type PushMessage = Exclude<ServerMessage, { type: 'ack' } | { type: 'sys:ping' }>
export type PushType = PushMessage['type']
export type PushPayload<T extends PushType> = Extract<PushMessage, { type: T }>['payload']

/** The subset of the browser WebSocket this module uses; lets tests inject a fake. */
export interface WebSocketLike {
  readonly readyState: number
  onopen: ((ev: Event) => void) | null
  onclose: ((ev: CloseEvent) => void) | null
  onerror: ((ev: Event) => void) | null
  onmessage: ((ev: MessageEvent) => void) | null
  send(data: string): void
  close(code?: number, reason?: string): void
}

export type SocketFactory = (url: string) => WebSocketLike

export interface ConnectionOptions {
  url: string
  createSocket?: SocketFactory
  ackTimeoutMs?: number
  /** 0..1, used for reconnect jitter; injectable for deterministic tests */
  random?: () => number
  /**
   * Treat the socket as dead after this long without ANY frame (0 = off). The server pings every 2 s.
   * Why: when a server instance dies hard (kill -9, container gone) no TCP RST reaches the proxy, so the browser's
   * socket stays "open" forever and the phone silently stops getting updates. Found by e2e/failover.spec.ts.
   */
  idleTimeoutMs?: number
}

/** Two missed server pings (2 s apart) plus slack; shorter than the 5 s ack timeout on purpose. */
export const IDLE_TIMEOUT_MS = 4500

export const ACK_TIMEOUT_MS = 5000
export const RECONNECT_BASE_MS = 250
export const RECONNECT_MAX_MS = 5000
/** jitter adds up to this share of the base delay */
export const RECONNECT_JITTER = 0.2

/** Base delays before re-sending a command answered with ROOM_BUSY; one retry per entry. */
export const ROOM_BUSY_RETRY_MS = [100, 250, 500] as const
/** each retry delay is spread by ±30 % so a classroom of phones does not retry in lockstep */
export const ROOM_BUSY_JITTER = 0.3

const OPEN = 1

/** Delay before ROOM_BUSY retry `attempt` (0-based): 100 / 250 / 500 ms, each ±30 %. */
export function roomBusyDelay(attempt: number, random: () => number = Math.random): number {
  const base = ROOM_BUSY_RETRY_MS[Math.min(attempt, ROOM_BUSY_RETRY_MS.length - 1)] ?? 0
  return Math.round(base * (1 + ROOM_BUSY_JITTER * (2 * random() - 1)))
}

/**
 * Delay before reconnect attempt `attempt` (0-based): 250, 500, 1000, 2000, 4000, 5000, 5000...
 * plus up to 20 % jitter so a classroom of phones does not reconnect in lockstep.
 */
export function reconnectDelay(attempt: number, random: () => number = Math.random): number {
  const base = Math.min(RECONNECT_MAX_MS, RECONNECT_BASE_MS * 2 ** attempt)
  return Math.round(base * (1 + RECONNECT_JITTER * random()))
}

interface Pending {
  type: CommandType
  /** serialized frame, kept until it is actually written to an open socket */
  frame: string
  sent: boolean
  timer: ReturnType<typeof setTimeout>
  resolve: (result: unknown) => void
}

type Listener<T> = (value: T) => void

export class Connection {
  private readonly url: string
  private readonly createSocket: SocketFactory
  private readonly ackTimeoutMs: number
  private readonly random: () => number
  private readonly idleTimeoutMs: number
  private idleTimer: ReturnType<typeof setTimeout> | null = null

  private socket: WebSocketLike | null = null
  private statusValue: ConnectionStatus = 'connecting'
  private attempt = 0
  private nextId = 1
  private reconnectTimer: ReturnType<typeof setTimeout> | null = null
  private closed = false

  private readonly pending = new Map<number, Pending>()
  private readonly statusListeners = new Set<Listener<ConnectionStatus>>()
  private readonly openListeners = new Set<() => void>()
  private readonly pushListeners = new Map<PushType, Set<Listener<unknown>>>()

  constructor(options: ConnectionOptions) {
    this.url = options.url
    this.createSocket = options.createSocket ?? ((url) => new WebSocket(url))
    this.ackTimeoutMs = options.ackTimeoutMs ?? ACK_TIMEOUT_MS
    this.random = options.random ?? Math.random
    this.idleTimeoutMs = options.idleTimeoutMs ?? 0
    this.connect()
  }

  get status(): ConnectionStatus {
    return this.statusValue
  }

  /** Subscribe to status changes. Returns an unsubscribe function. */
  onStatus(listener: Listener<ConnectionStatus>): () => void {
    this.statusListeners.add(listener)
    return () => this.statusListeners.delete(listener)
  }

  /** Runs on every successful (re)connect, before queued commands are flushed. */
  onOpen(listener: () => void): () => void {
    this.openListeners.add(listener)
    return () => this.openListeners.delete(listener)
  }

  on<T extends PushType>(type: T, listener: Listener<PushPayload<T>>): () => void {
    let set = this.pushListeners.get(type)
    if (!set) {
      set = new Set()
      this.pushListeners.set(type, set)
    }
    const stored = listener as Listener<unknown>
    set.add(stored)
    return () => set.delete(stored)
  }

  /**
   * Sends a command and resolves with the server's ack. Never rejects: resolves with
   * `{ ok: false, error: 'NETWORK' }` if no ack arrives within the timeout or the socket drops.
   * While disconnected the command is queued and written right after the resume hooks run.
   * `ROOM_BUSY` is retried here (up to 3 times), so callers only see it when the room stays busy.
   */
  async send<C extends CommandType>(
    type: C,
    payload: CommandPayload<C>,
  ): Promise<CommandResult<C>> {
    for (let attempt = 0; ; attempt++) {
      const result = await this.sendOnce(type, payload)
      if (result.ok || result.error !== 'ROOM_BUSY') return result
      if (attempt >= ROOM_BUSY_RETRY_MS.length || this.closed) return result
      const delay = roomBusyDelay(attempt, this.random)
      await new Promise<void>((resolve) => setTimeout(resolve, delay))
      if (this.closed) return result
    }
  }

  private sendOnce<C extends CommandType>(
    type: C,
    payload: CommandPayload<C>,
  ): Promise<CommandResult<C>> {
    const id = this.nextId++
    const frame = JSON.stringify({ type, id, payload })
    return new Promise<CommandResult<C>>((resolve) => {
      const timer = setTimeout(() => this.fail(id), this.ackTimeoutMs)
      const entry: Pending = {
        type,
        frame,
        sent: false,
        timer,
        resolve: resolve as (result: unknown) => void,
      }
      this.pending.set(id, entry)
      if (this.socket?.readyState === OPEN && this.statusValue === 'open') this.write(entry)
    })
  }

  /** Stops reconnecting and fails everything still pending. */
  close(): void {
    this.closed = true
    if (this.reconnectTimer) clearTimeout(this.reconnectTimer)
    this.reconnectTimer = null
    this.stopIdleWatch()
    const socket = this.socket
    this.socket = null
    if (socket) {
      socket.onclose = null
      socket.close()
    }
    for (const id of [...this.pending.keys()]) this.fail(id)
  }

  private connect(): void {
    let socket: WebSocketLike
    try {
      socket = this.createSocket(this.url)
    } catch {
      this.scheduleReconnect()
      return
    }
    this.socket = socket
    socket.onopen = () => this.handleOpen()
    socket.onmessage = (ev) => this.handleMessage(ev.data)
    socket.onclose = () => this.handleClose(socket)
    // `close` always follows `error`; reconnect is handled there
    socket.onerror = () => {}
  }

  private handleOpen(): void {
    this.armIdleWatch()
    this.attempt = 0
    this.setStatus('open')
    for (const listener of [...this.openListeners]) listener()
    for (const entry of this.pending.values()) {
      if (!entry.sent) this.write(entry)
    }
  }

  private handleClose(socket: WebSocketLike): void {
    if (socket !== this.socket) return
    this.stopIdleWatch()
    this.socket = null
    // commands already on the wire will never be answered: the server session died with the socket
    for (const [id, entry] of [...this.pending]) {
      if (entry.sent) this.fail(id)
    }
    if (this.closed) return
    this.setStatus('reconnecting')
    this.scheduleReconnect()
  }

  private scheduleReconnect(): void {
    if (this.closed) return
    const delay = reconnectDelay(this.attempt, this.random)
    this.attempt++
    this.reconnectTimer = setTimeout(() => {
      this.reconnectTimer = null
      this.connect()
    }, delay)
  }

  private armIdleWatch(): void {
    this.stopIdleWatch()
    if (this.idleTimeoutMs <= 0) return
    const socket = this.socket
    this.idleTimer = setTimeout(() => {
      if (!socket || socket !== this.socket) return
      // A half-open socket may never fire `close` by itself: detach, close, and reconnect now.
      socket.onclose = null
      socket.close()
      this.handleClose(socket)
    }, this.idleTimeoutMs)
  }

  private stopIdleWatch(): void {
    if (this.idleTimer) clearTimeout(this.idleTimer)
    this.idleTimer = null
  }

  private handleMessage(data: unknown): void {
    this.armIdleWatch()
    let json: unknown
    try {
      json = typeof data === 'string' ? JSON.parse(data) : undefined
    } catch {
      json = undefined
    }
    const parsed = ServerMessageSchema.safeParse(json)
    if (!parsed.success) {
      console.warn('[connection] dropped invalid server frame', parsed.error.issues)
      return
    }
    const msg = parsed.data as ServerMessage
    switch (msg.type) {
      case 'sys:ping':
        this.socket?.send(JSON.stringify({ type: 'sys:pong', payload: { t: msg.payload.t } }))
        return
      case 'ack':
        this.handleAck(msg.id, msg.result)
        return
      default:
        this.emit(msg)
    }
  }

  private handleAck(id: number, result: unknown): void {
    const entry = this.pending.get(id)
    if (!entry) return
    this.pending.delete(id)
    clearTimeout(entry.timer)
    const checked = COMMANDS[entry.type].ack.safeParse(result)
    if (checked.success) {
      entry.resolve(checked.data)
      return
    }
    console.warn(`[connection] ack for ${entry.type} does not match the contract`, checked.error)
    entry.resolve({ ok: false, error: 'INTERNAL' })
  }

  private emit(msg: PushMessage): void {
    const set = this.pushListeners.get(msg.type)
    if (!set) return
    for (const listener of [...set]) listener(msg.payload)
  }

  private write(entry: Pending): void {
    entry.sent = true
    this.socket?.send(entry.frame)
  }

  private fail(id: number): void {
    const entry = this.pending.get(id)
    if (!entry) return
    this.pending.delete(id)
    clearTimeout(entry.timer)
    const failure: NetworkFailure = { ok: false, error: 'NETWORK' }
    entry.resolve(failure)
  }

  private setStatus(status: ConnectionStatus): void {
    if (status === this.statusValue) return
    this.statusValue = status
    for (const listener of [...this.statusListeners]) listener(status)
  }
}

export function defaultUrl(): string {
  const scheme = window.location.protocol === 'https:' ? 'wss' : 'ws'
  return `${scheme}://${window.location.host}/ws`
}

let instance: Connection | null = null

/** One connection per tab, created on first use so tests never open a real socket. */
export function getConnection(): Connection {
  if (!instance) instance = new Connection({ url: defaultUrl(), idleTimeoutMs: IDLE_TIMEOUT_MS })
  return instance
}

/** Shorthand for `getConnection().send(...)`. */
export function send<C extends CommandType>(
  type: C,
  payload: CommandPayload<C>,
): Promise<CommandResult<C>> {
  return getConnection().send(type, payload)
}
