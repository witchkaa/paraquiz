import { mkdtemp, rm, writeFile } from 'node:fs/promises'
import { createServer, type Server } from 'node:http'
import type { AddressInfo } from 'node:net'
import { tmpdir } from 'node:os'
import path from 'node:path'
import type { QuizInput } from '@paraquiz/shared'
import { afterAll, beforeAll, describe, expect, it } from 'vitest'
import { InMemoryQuizStore } from '../src/quizzes/in-memory-quiz-store.ts'
import { createHttpApp } from '../src/transport/http-app.ts'
import { sampleQuiz } from './helpers.ts'

const input: QuizInput = {
  title: 'Новий квіз',
  questions: [{ text: 'Так?', choices: ['так', 'ні'], correctIndex: 0, timeLimitSec: 10 }],
}

async function listen(server: Server): Promise<string> {
  await new Promise<void>((resolve) => server.listen(0, '127.0.0.1', resolve))
  const { port } = server.address() as AddressInfo
  return `http://127.0.0.1:${port}`
}

describe('HTTP API', () => {
  let server: Server
  let base: string

  beforeAll(async () => {
    const app = createHttpApp({ quizStore: new InMemoryQuizStore([sampleQuiz]) })
    server = createServer(app)
    base = await listen(server)
  })

  afterAll(async () => {
    await new Promise<void>((resolve) => server.close(() => resolve()))
  })

  it('GET /api/health', async () => {
    const res = await fetch(`${base}/api/health`)
    expect(res.status).toBe(200)
    expect(await res.json()).toEqual({ ok: true })
  })

  it('GET /api/quizzes returns summaries without questions', async () => {
    const res = await fetch(`${base}/api/quizzes`)
    expect(res.status).toBe(200)
    expect(await res.json()).toEqual([
      {
        id: sampleQuiz.id,
        title: sampleQuiz.title,
        questionCount: 3,
        createdAt: sampleQuiz.createdAt,
      },
    ])
  })

  it('GET /api/quizzes/:id returns the full quiz', async () => {
    const res = await fetch(`${base}/api/quizzes/${sampleQuiz.id}`)
    expect(res.status).toBe(200)
    expect(await res.json()).toEqual(sampleQuiz)
  })

  it('GET /api/quizzes/:id 404 for unknown quiz', async () => {
    const res = await fetch(`${base}/api/quizzes/nope`)
    expect(res.status).toBe(404)
    expect(await res.json()).toEqual({ error: 'QUIZ_NOT_FOUND' })
  })

  it('POST /api/quizzes creates a quiz that can be fetched', async () => {
    const res = await fetch(`${base}/api/quizzes`, {
      method: 'POST',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify(input),
    })
    expect(res.status).toBe(201)
    const created = (await res.json()) as { id: string; title: string }
    expect(created.title).toBe('Новий квіз')
    const fetched = await fetch(`${base}/api/quizzes/${created.id}`)
    expect(await fetched.json()).toMatchObject(input)
    const list = (await (await fetch(`${base}/api/quizzes`)).json()) as { id: string }[]
    expect(list.map((q) => q.id)).toContain(created.id)
  })

  it('POST /api/quizzes rejects invalid input with issues', async () => {
    const res = await fetch(`${base}/api/quizzes`, {
      method: 'POST',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify({ title: '', questions: [] }),
    })
    expect(res.status).toBe(400)
    const body = (await res.json()) as { error: string; issues: unknown[] }
    expect(body.error).toBe('INVALID_PAYLOAD')
    expect(body.issues.length).toBeGreaterThan(0)
  })

  it('POST /api/quizzes rejects malformed JSON', async () => {
    const res = await fetch(`${base}/api/quizzes`, {
      method: 'POST',
      headers: { 'content-type': 'application/json' },
      body: '{oops',
    })
    expect(res.status).toBe(400)
    expect(await res.json()).toMatchObject({ error: 'INVALID_PAYLOAD' })
  })

  it('POST /api/quizzes rejects bodies over 100kb', async () => {
    const res = await fetch(`${base}/api/quizzes`, {
      method: 'POST',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify({ title: 'x'.repeat(150_000), questions: [] }),
    })
    expect(res.status).toBe(413)
  })

  it('unknown /api routes are JSON 404s', async () => {
    const res = await fetch(`${base}/api/nope`)
    expect(res.status).toBe(404)
    expect(await res.json()).toEqual({ error: 'NOT_FOUND' })
  })
})

describe('static web app with SPA fallback', () => {
  let server: Server
  let base: string
  let dir: string

  beforeAll(async () => {
    dir = await mkdtemp(path.join(tmpdir(), 'paraquiz-web-'))
    await writeFile(path.join(dir, 'index.html'), '<!doctype html><title>ParaQuiz</title>')
    await writeFile(path.join(dir, 'app.js'), 'console.log(1)')
    const app = createHttpApp({ quizStore: new InMemoryQuizStore(), staticDir: dir })
    server = createServer(app)
    base = await listen(server)
  })

  afterAll(async () => {
    await new Promise<void>((resolve) => server.close(() => resolve()))
    await rm(dir, { recursive: true, force: true })
  })

  it('serves static files', async () => {
    const res = await fetch(`${base}/app.js`)
    expect(res.status).toBe(200)
    expect(await res.text()).toBe('console.log(1)')
  })

  it('falls back to index.html for client-side routes', async () => {
    const res = await fetch(`${base}/play/123456`)
    expect(res.status).toBe(200)
    expect(await res.text()).toContain('ParaQuiz')
  })

  it('does not fall back for /api routes', async () => {
    const res = await fetch(`${base}/api/unknown`)
    expect(res.status).toBe(404)
    expect(res.headers.get('content-type')).toContain('application/json')
  })

  it('ignores a missing static dir', async () => {
    const app = createHttpApp({
      quizStore: new InMemoryQuizStore(),
      staticDir: path.join(dir, 'missing'),
    })
    const other = createServer(app)
    const url = await listen(other)
    expect((await fetch(`${url}/`)).status).toBe(404)
    await new Promise<void>((resolve) => other.close(() => resolve()))
  })
})
