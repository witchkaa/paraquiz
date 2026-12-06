import { existsSync } from 'node:fs'
import path from 'node:path'
import { QuizInputSchema } from '@paraquiz/shared'
import express, { type ErrorRequestHandler, type Express } from 'express'
import type { QuizStore } from '../quizzes/quiz-store.ts'

export interface HttpAppOptions {
  quizStore: QuizStore
  /** built web app (apps/web/dist); served with SPA fallback when the directory exists */
  staticDir?: string
}

export const JSON_BODY_LIMIT = '100kb'

export function createHttpApp({ quizStore, staticDir }: HttpAppOptions): Express {
  const app = express()
  app.disable('x-powered-by')

  const api = express.Router()
  api.use(express.json({ limit: JSON_BODY_LIMIT }))

  api.get('/health', (_req, res) => {
    res.json({ ok: true })
  })

  api.get('/quizzes', async (_req, res) => {
    res.json(await quizStore.list())
  })

  api.get('/quizzes/:id', async (req, res) => {
    const quiz = await quizStore.get(req.params.id)
    if (!quiz) {
      res.status(404).json({ error: 'QUIZ_NOT_FOUND' })
      return
    }
    res.json(quiz)
  })

  api.post('/quizzes', async (req, res) => {
    const parsed = QuizInputSchema.safeParse(req.body)
    if (!parsed.success) {
      res.status(400).json({ error: 'INVALID_PAYLOAD', issues: parsed.error.issues })
      return
    }
    res.status(201).json(await quizStore.create(parsed.data))
  })

  api.use((_req, res) => {
    res.status(404).json({ error: 'NOT_FOUND' })
  })
  api.use(apiErrorHandler)

  app.use('/api', api)

  if (staticDir && existsSync(staticDir)) {
    const root = path.resolve(staticDir)
    app.use(express.static(root, { index: 'index.html' }))
    app.use((req, res, next) => {
      if (req.method !== 'GET' && req.method !== 'HEAD') {
        next()
        return
      }
      res.sendFile(path.join(root, 'index.html'))
    })
  }

  return app
}

const apiErrorHandler: ErrorRequestHandler = (error: unknown, _req, res, _next) => {
  const type = typeof error === 'object' && error !== null && 'type' in error ? error.type : null
  if (type === 'entity.too.large') {
    res.status(413).json({ error: 'INVALID_PAYLOAD', message: 'Body too large' })
    return
  }
  if (type === 'entity.parse.failed') {
    res.status(400).json({ error: 'INVALID_PAYLOAD', message: 'Malformed JSON' })
    return
  }
  console.error('Unhandled API error', error)
  res.status(500).json({ error: 'INTERNAL' })
}
