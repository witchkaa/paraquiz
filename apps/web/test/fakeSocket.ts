import type { WebSocketLike } from '../src/lib/connection.ts'

/** Minimal in-memory stand-in for the browser WebSocket. */
export class FakeWebSocket implements WebSocketLike {
  static instances: FakeWebSocket[] = []
  readyState = 0
  onopen: ((ev: Event) => void) | null = null
  onclose: ((ev: CloseEvent) => void) | null = null
  onerror: ((ev: Event) => void) | null = null
  onmessage: ((ev: MessageEvent) => void) | null = null
  readonly sent: string[] = []

  constructor(readonly url: string) {
    FakeWebSocket.instances.push(this)
  }

  send(data: string): void {
    if (this.readyState !== 1) throw new Error('not open')
    this.sent.push(data)
  }

  close(): void {
    this.readyState = 3
  }

  // ---- test controls ----
  open(): void {
    this.readyState = 1
    this.onopen?.(new Event('open'))
  }

  drop(): void {
    this.readyState = 3
    this.onclose?.(new CloseEvent('close'))
  }

  receive(frame: unknown): void {
    const data = typeof frame === 'string' ? frame : JSON.stringify(frame)
    this.onmessage?.(new MessageEvent('message', { data }))
  }

  frames(): Array<{ type: string; id?: number; payload: unknown }> {
    return this.sent.map((s) => JSON.parse(s))
  }
}

/** The socket the connection is currently using. */
export function latestSocket(): FakeWebSocket {
  const ws = FakeWebSocket.instances.at(-1)
  if (!ws) throw new Error('no socket created')
  return ws
}

/** Last command frame of `type` written to the current socket. */
export function lastCommand(type: string): { type: string; id?: number; payload: unknown } {
  const frame = latestSocket()
    .frames()
    .filter((f) => f.type === type)
    .at(-1)
  if (!frame) throw new Error(`no ${type} frame sent`)
  return frame
}

/** Answers the last `type` command on the current socket with `result`. */
export function ackLast(type: string, result: Record<string, unknown>): void {
  latestSocket().receive({ type: 'ack', id: lastCommand(type).id, result })
}
