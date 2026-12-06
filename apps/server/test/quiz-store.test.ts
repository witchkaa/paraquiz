import { mkdtemp, readdir, readFile, rm, writeFile } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import { type QuizInput, QuizSchema } from '@paraquiz/shared'
import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { FileQuizStore } from '../src/quizzes/file-quiz-store.ts'
import { InMemoryQuizStore } from '../src/quizzes/in-memory-quiz-store.ts'
import { sampleQuiz } from './helpers.ts'

const SEED_DIR = fileURLToPath(new URL('../seed', import.meta.url))

const input: QuizInput = {
  title: 'Тест',
  questions: [{ text: '2+2?', choices: ['3', '4'], correctIndex: 1, timeLimitSec: 10 }],
}

const silent = { warn: () => {} }

describe('FileQuizStore', () => {
  let dir: string

  beforeEach(async () => {
    dir = await mkdtemp(path.join(tmpdir(), 'paraquiz-quizzes-'))
  })

  afterEach(async () => {
    await rm(dir, { recursive: true, force: true })
  })

  function makeStore(seedDir?: string) {
    let id = 0
    return new FileQuizStore({
      dir,
      ...(seedDir ? { seedDir } : {}),
      generateId: () => `gen-${++id}`,
      now: () => new Date('2026-12-06T10:00:00.000Z'),
      logger: silent,
    })
  }

  it('creates the directory when it does not exist', async () => {
    const nested = path.join(dir, 'a', 'b')
    const store = new FileQuizStore({ dir: nested, logger: silent })
    await store.init()
    expect(await readdir(nested)).toEqual([])
  })

  it('creates a quiz, persists it as JSON and reads it back after a restart', async () => {
    const store = makeStore()
    await store.init()
    const quiz = await store.create(input)
    expect(quiz).toMatchObject({ id: 'gen-1', createdAt: '2026-12-06T10:00:00.000Z', ...input })
    const restarted = makeStore()
    expect(await restarted.get('gen-1')).toEqual(quiz)
    expect(await restarted.list()).toEqual([
      { id: 'gen-1', title: 'Тест', questionCount: 1, createdAt: '2026-12-06T10:00:00.000Z' },
    ])
  })

  it('leaves no temp files behind after writing', async () => {
    const store = makeStore()
    await store.init()
    await store.create(input)
    expect(await readdir(dir)).toEqual(['gen-1.json'])
  })

  it('returns undefined for unknown or unsafe ids', async () => {
    const store = makeStore()
    await store.init()
    expect(await store.get('missing')).toBeUndefined()
    expect(await store.get('../../etc/passwd')).toBeUndefined()
  })

  it('rejects invalid quizzes on create', async () => {
    const store = makeStore()
    await store.init()
    const bad = { ...input, questions: [{ ...input.questions[0], correctIndex: 5 }] } as QuizInput
    await expect(store.create(bad)).rejects.toThrow()
    expect(await readdir(dir)).toEqual([])
  })

  it('skips invalid files when listing', async () => {
    await writeFile(path.join(dir, 'broken.json'), '{not json', 'utf8')
    await writeFile(path.join(dir, 'invalid.json'), JSON.stringify({ title: 'x' }), 'utf8')
    await writeFile(path.join(dir, 'ok.json'), JSON.stringify(sampleQuiz), 'utf8')
    const store = makeStore()
    expect((await store.list()).map((q) => q.id)).toEqual([sampleQuiz.id])
  })

  it('seeds the demo quiz into an empty directory', async () => {
    const store = makeStore(SEED_DIR)
    await store.init()
    const list = await store.list()
    expect(list.map((q) => q.id)).toContain('web-basics')
    const demo = await store.get('web-basics')
    expect(demo?.title).toBe('Основи веб-розробки')
  })

  it('does not seed when the directory already has quizzes', async () => {
    const store = makeStore()
    await store.init()
    await store.create(input)
    const seeded = makeStore(SEED_DIR)
    await seeded.init()
    expect((await seeded.list()).map((q) => q.id)).toEqual(['gen-1'])
  })
})

describe('demo quiz (FR-4)', () => {
  it('is a valid Ukrainian quiz with 6 questions of 4 choices and 15-30 s limits', async () => {
    const raw = await readFile(path.join(SEED_DIR, 'web-basics.json'), 'utf8')
    const quiz = QuizSchema.parse(JSON.parse(raw))
    expect(quiz.title).toBe('Основи веб-розробки')
    expect(quiz.questions).toHaveLength(6)
    for (const q of quiz.questions) {
      expect(q.choices).toHaveLength(4)
      expect(q.timeLimitSec).toBeGreaterThanOrEqual(15)
      expect(q.timeLimitSec).toBeLessThanOrEqual(30)
    }
    expect(new Set(quiz.questions.map((q) => q.timeLimitSec)).size).toBeGreaterThan(1)
  })
})

describe('InMemoryQuizStore', () => {
  it('lists, gets and creates quizzes', async () => {
    const store = new InMemoryQuizStore([sampleQuiz], {
      generateId: () => 'new',
      now: () => new Date('2026-12-07T00:00:00.000Z'),
    })
    const created = await store.create(input)
    expect(created.id).toBe('new')
    expect((await store.list()).map((q) => q.id)).toEqual([sampleQuiz.id, 'new'])
    expect(await store.get(sampleQuiz.id)).toEqual(sampleQuiz)
    expect(await store.get('nope')).toBeUndefined()
  })

  it('returns copies so callers cannot mutate stored quizzes', async () => {
    const store = new InMemoryQuizStore([sampleQuiz])
    const quiz = await store.get(sampleQuiz.id)
    quiz?.questions.pop()
    expect((await store.get(sampleQuiz.id))?.questions).toHaveLength(3)
  })
})
