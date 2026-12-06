import { createServer, type Server as HttpServer } from 'node:http'
import type { AddressInfo } from 'node:net'
import type { Express } from 'express'
import { Server } from 'socket.io'
import { type Clock, systemClock } from './domain/clock.ts'
import type { QuizStore } from './quizzes/quiz-store.ts'
import { RoomManager } from './rooms/room-manager.ts'
import { createHttpApp } from './transport/http-app.ts'
import { attachSocketGateway, type GameServer } from './transport/socket-gateway.ts'

export interface ParaquizServerOptions {
  quizStore: QuizStore
  staticDir?: string
  clock?: Clock
  /** random source for PINs */
  rng?: () => number
  /** origins allowed to open a Socket.IO connection cross-origin (Vite dev server) */
  corsOrigin?: string | string[]
  gcIntervalMs?: number
}

export interface ParaquizServer {
  app: Express
  httpServer: HttpServer
  io: GameServer
  rooms: RoomManager
  listen(port: number, host?: string): Promise<AddressInfo>
  close(): Promise<void>
}

const GC_INTERVAL_MS = 60_000
/** Inbound socket messages are tiny; refuse anything big (NFR-3). */
const MAX_SOCKET_MESSAGE_BYTES = 16 * 1024

export function createParaquizServer(opts: ParaquizServerOptions): ParaquizServer {
  const clock = opts.clock ?? systemClock
  const rooms = new RoomManager({ clock, ...(opts.rng ? { rng: opts.rng } : {}) })
  const app = createHttpApp({
    quizStore: opts.quizStore,
    ...(opts.staticDir ? { staticDir: opts.staticDir } : {}),
  })
  const httpServer = createServer(app)
  const io: GameServer = new Server(httpServer, {
    maxHttpBufferSize: MAX_SOCKET_MESSAGE_BYTES,
    ...(opts.corsOrigin ? { cors: { origin: opts.corsOrigin } } : {}),
  })
  const gateway = attachSocketGateway({ io, rooms, quizStore: opts.quizStore, clock })
  const gcTimer = setInterval(() => rooms.gc(), opts.gcIntervalMs ?? GC_INTERVAL_MS)
  gcTimer.unref()

  return {
    app,
    httpServer,
    io,
    rooms,
    listen(port, host) {
      return new Promise((resolve, reject) => {
        httpServer.once('error', reject)
        httpServer.listen(port, host, () => {
          httpServer.off('error', reject)
          resolve(httpServer.address() as AddressInfo)
        })
      })
    },
    async close() {
      clearInterval(gcTimer)
      gateway.close()
      await new Promise<void>((resolve) => {
        io.close(() => resolve())
      })
    },
  }
}
