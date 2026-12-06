import { mkdir, readdir, readFile, rename, writeFile } from 'node:fs/promises'
import path from 'node:path'
import { type Quiz, type QuizInput, QuizSchema, type QuizSummary } from '@paraquiz/shared'
import { generateId as defaultGenerateId } from '../rooms/tokens.ts'
import { type QuizStore, sortSummaries, toSummary } from './quiz-store.ts'

/** Ids become file names, so only a safe alphabet is accepted (no path traversal). */
const SAFE_ID = /^[A-Za-z0-9_-]{1,64}$/

export interface FileQuizStoreOptions {
  dir: string
  /** directory with demo quizzes copied into `dir` when it has no quizzes yet (FR-4) */
  seedDir?: string
  generateId?: () => string
  now?: () => Date
  logger?: Pick<Console, 'warn'>
}

/** One JSON file per quiz in `dir` (ADR-0006). Writes are atomic: temp file + rename. */
export class FileQuizStore implements QuizStore {
  private readonly dir: string
  private readonly seedDir: string | undefined
  private readonly generateId: () => string
  private readonly now: () => Date
  private readonly logger: Pick<Console, 'warn'>

  constructor(opts: FileQuizStoreOptions) {
    this.dir = opts.dir
    this.seedDir = opts.seedDir
    this.generateId = opts.generateId ?? defaultGenerateId
    this.now = opts.now ?? (() => new Date())
    this.logger = opts.logger ?? console
  }

  /** Creates the directory and seeds it if it contains no quizzes. Call once on startup. */
  async init(): Promise<void> {
    await mkdir(this.dir, { recursive: true })
    if (!this.seedDir) return
    if ((await this.quizFiles(this.dir)).length > 0) return
    for (const file of await this.quizFiles(this.seedDir)) {
      const quiz = await this.readQuiz(path.join(this.seedDir, file))
      if (quiz && SAFE_ID.test(quiz.id)) await this.write(quiz)
    }
  }

  async list(): Promise<QuizSummary[]> {
    const quizzes = await Promise.all(
      (await this.quizFiles(this.dir)).map((file) => this.readQuiz(path.join(this.dir, file))),
    )
    return sortSummaries(quizzes.filter((q): q is Quiz => q !== undefined).map(toSummary))
  }

  async get(id: string): Promise<Quiz | undefined> {
    if (!SAFE_ID.test(id)) return undefined
    return this.readQuiz(this.fileFor(id))
  }

  async create(input: QuizInput): Promise<Quiz> {
    const quiz = QuizSchema.parse({
      ...input,
      id: this.generateId(),
      createdAt: this.now().toISOString(),
    })
    if (!SAFE_ID.test(quiz.id)) throw new Error(`Unsafe quiz id ${quiz.id}`)
    await this.write(quiz)
    return quiz
  }

  private fileFor(id: string): string {
    return path.join(this.dir, `${id}.json`)
  }

  private async write(quiz: Quiz): Promise<void> {
    const target = this.fileFor(quiz.id)
    const tmp = `${target}.${process.pid}.${this.generateId()}.tmp`
    await writeFile(tmp, `${JSON.stringify(quiz, null, 2)}\n`, 'utf8')
    await rename(tmp, target)
  }

  private async quizFiles(dir: string): Promise<string[]> {
    try {
      return (await readdir(dir)).filter((f) => f.endsWith('.json')).sort()
    } catch (error) {
      if (isNotFound(error)) return []
      throw error
    }
  }

  private async readQuiz(file: string): Promise<Quiz | undefined> {
    let raw: string
    try {
      raw = await readFile(file, 'utf8')
    } catch (error) {
      if (isNotFound(error)) return undefined
      throw error
    }
    try {
      const parsed = QuizSchema.safeParse(JSON.parse(raw))
      if (parsed.success) return parsed.data
      this.logger.warn(`Skipping invalid quiz file ${file}`)
    } catch {
      this.logger.warn(`Skipping malformed JSON quiz file ${file}`)
    }
    return undefined
  }
}

function isNotFound(error: unknown): boolean {
  return error instanceof Error && 'code' in error && error.code === 'ENOENT'
}
