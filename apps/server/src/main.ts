import path from 'node:path'
import { fileURLToPath } from 'node:url'
import { FileQuizStore } from './quizzes/file-quiz-store.ts'
import { createParaquizServer } from './server.ts'

const serverRoot = fileURLToPath(new URL('..', import.meta.url))
const port = Number(process.env.PORT ?? 3000)
const isProduction = process.env.NODE_ENV === 'production'

const quizStore = new FileQuizStore({
  dir: process.env.DATA_DIR ?? path.join(serverRoot, 'data', 'quizzes'),
  seedDir: path.join(serverRoot, 'seed'),
})
await quizStore.init()

const server = createParaquizServer({
  quizStore,
  staticDir: path.resolve(serverRoot, '..', 'web', 'dist'),
  ...(isProduction ? {} : { corsOrigin: 'http://localhost:5173' }),
})

const address = await server.listen(port)
console.log(`ParaQuiz server listening on http://localhost:${address.port}`)

let shuttingDown = false
function shutdown(signal: string): void {
  if (shuttingDown) return
  shuttingDown = true
  console.log(`${signal} received, shutting down`)
  const force = setTimeout(() => process.exit(1), 10_000)
  force.unref()
  server.close().then(
    () => process.exit(0),
    (error: unknown) => {
      console.error('Shutdown failed', error)
      process.exit(1)
    },
  )
}

process.on('SIGTERM', () => shutdown('SIGTERM'))
process.on('SIGINT', () => shutdown('SIGINT'))
