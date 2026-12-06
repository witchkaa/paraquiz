/**
 * Exports the zod contract to JSON Schema (draft 2020-12) files in contract/schemas/.
 * The Java server validates inbound messages and, in contract tests, outbound messages against them.
 * CI fails if the committed files differ from a fresh export (contract drift guard, ADR-0014).
 */
import { mkdirSync, rmSync, writeFileSync } from 'node:fs'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'
import { type ZodType, z } from 'zod'
import {
  ClientMessageSchema,
  COMMANDS,
  HostViewSchema,
  PlayerViewSchema,
  QuizSummarySchema,
  ServerMessageSchema,
} from '../src/protocol.ts'
import { QuizInputSchema, QuizSchema } from '../src/schemas.ts'

const root = join(dirname(fileURLToPath(import.meta.url)), '../../../contract/schemas')
rmSync(root, { recursive: true, force: true })

const write = (file: string, schema: ZodType, io: 'input' | 'output') => {
  const json = z.toJSONSchema(schema, { io, unrepresentable: 'any' })
  const path = join(root, file)
  mkdirSync(dirname(path), { recursive: true })
  writeFileSync(path, `${JSON.stringify({ $id: file, ...json }, null, 2)}\n`)
  return file
}

const files: string[] = []
for (const [type, { payload, ack }] of Object.entries(COMMANDS)) {
  const name = type.replace(':', '.')
  files.push(write(`commands/${name}.payload.json`, payload, 'input'))
  files.push(write(`commands/${name}.ack.json`, ack, 'output'))
}
files.push(write('messages/client-message.json', ClientMessageSchema, 'input'))
files.push(write('messages/server-message.json', ServerMessageSchema, 'output'))
files.push(write('views/host-view.json', HostViewSchema, 'output'))
files.push(write('views/player-view.json', PlayerViewSchema, 'output'))
files.push(write('rest/quiz-input.json', QuizInputSchema, 'input'))
files.push(write('rest/quiz.json', QuizSchema, 'output'))
files.push(write('rest/quiz-summary.json', QuizSummarySchema, 'output'))

console.log(`exported ${files.length} schemas to contract/schemas`)
