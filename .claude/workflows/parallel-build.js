export const meta = {
  name: 'paraquiz-parallel-build',
  description: 'ParaQuiz: TDD server (test-writer -> implementer) in parallel with web UI implementer, each in its own git worktree',
  phases: [
    { title: 'Red: server tests', detail: 'test-writer writes failing domain tests from the spec' },
    { title: 'Green: server', detail: 'implementer makes tests pass, adds transport/REST/storage' },
    { title: 'Web UI', detail: 'implementer builds host + player React apps against the shared contract' },
  ],
}

const ROOT = args?.root ?? '/path/to/paraquiz' // passed via Workflow args
const SERVER_WT = ROOT + '/.claude/worktrees/server'
const WEB_WT = ROOT + '/.claude/worktrees/web'

const COMMON = `
You are working on ParaQuiz, a Kahoot-style real-time classroom quiz (TypeScript monorepo, npm workspaces).
IMPORTANT: your shell starts in an unrelated repository. ALWAYS work inside your assigned git worktree (absolute paths, \`cd <worktree> && ...\` in every Bash call). Never touch any other repository.
Read first, inside your worktree: CLAUDE.md, docs/spec.md, docs/plan.md, docs/adr/*.md, packages/shared/src/*.ts, and the role file named below under .claude/agents/ plus the path rules in .claude/rules/.
Dependencies are already installed in your worktree (node_modules exists). Node 26, TypeScript 7 (tsc), Vitest 5, Biome 2.
Rules:
- Do NOT modify packages/shared. If the contract is insufficient, work around it and report it in contractConcerns.
- Commit often on your current branch with conventional commit SUBJECT LINES ONLY (no body, no trailers), e.g. "feat(server): add game room state machine". Use plain \`git commit -m\`.
- Never push, never switch branches, never merge, never touch main.
- After editing files run \`npx biome check --write <paths>\` (this mirrors the project's PostToolUse hook, which is not active in your session).
- Before finishing, \`npm run check\` (lint+typecheck+tests for the whole repo) must be green — this mirrors the project's Stop hook.
- In "problems" report HONESTLY everything that went wrong while you worked: failed approaches, wrong assumptions, tool/library surprises (TS 7, Vite 8, Vitest 5, Express 5 quirks), tests you had to fix and why. This goes into the project's AI development log, so be concrete and do not invent anything.
`

const DOMAIN_API = `
Domain API the tests must target (apps/server/src/domain/), exactly:

// clock.ts
export interface Clock { now(): number }
// result.ts
import type { ErrorCode } from '@paraquiz/shared'
export type Result<T = undefined> = { ok: true; value: T } | { ok: false; error: ErrorCode }
// scoring.ts
/** streak = number of consecutive correct answers INCLUDING this one (1 for a first correct answer) */
export function computePoints(p: { correct: boolean; elapsedMs: number; timeLimitMs: number; streak: number }): number
  // correct: round(1000 * (1 - clamp(elapsed/limit, 0, 1) / 2)) + min(streak - 1, 5) * 100 ; incorrect: 0
// game-room.ts
export interface GameRoomOptions { pin: string; quiz: Quiz; clock: Clock; generateId: () => string; maxPlayers?: number }
export class GameRoom {
  constructor(opts: GameRoomOptions)
  readonly pin: string
  get phase(): Phase
  get roundEndsAt(): number | null           // endsAt of current question while phase === 'question', else null
  join(nickname: string): Result<{ playerId: string }>
  kick(playerId: string): Result
  hasPlayer(playerId: string): boolean
  setConnected(playerId: string, connected: boolean): void
  start(): Result
  answer(playerId: string, questionIndex: number, choiceIndex: number): Result
  next(): Result                              // host:next
  tick(): boolean                             // transport timer calls this; ends round if now >= endsAt; true if phase changed
  toHostView(): HostView
  toPlayerView(playerId: string): PlayerView  // throws if unknown player
}

Behaviour (from spec FR-5..FR-16, NFR-1, ADR-0004/0005):
- join: only in lobby else GAME_ALREADY_STARTED; nickname trimmed, unique case-insensitively else NICKNAME_TAKEN; max players (default LIMITS.maxPlayersPerRoom) else ROOM_FULL.
- kick: only in lobby else INVALID_STATE; unknown player -> INVALID_PAYLOAD; removes the player.
- start: only in lobby else INVALID_STATE; zero players -> NO_PLAYERS; moves to question 0, startedAt = clock.now(), endsAt = startedAt + timeLimitSec*1000.
- answer: phase must be question else INVALID_STATE; questionIndex must equal current else WRONG_QUESTION; choiceIndex >= choices.length -> INVALID_PAYLOAD; second answer -> ALREADY_ANSWERED; now > endsAt + SCORING.lateAnswerGraceMs -> TOO_LATE. Elapsed time measured with the injected clock. When every CONNECTED player has answered, the room moves to reveal immediately (inside answer()).
- Points are awarded when the round ends (reveal). Non-answering players: 0 points, streak reset.
- next(): lobby -> INVALID_STATE; question -> reveal (host ends round early); reveal -> leaderboard, or finished if it was the last question; leaderboard -> next question; finished -> INVALID_STATE.
- tick(): in question, if now >= endsAt -> reveal, return true; else false.
- Leaderboard: sorted by score desc, then nickname asc; competition ranking (1,1,3).
- HostView: players list with connected flag; question (with choices, NO correctIndex) in question/reveal; reveal {correctIndex, counts} only in reveal; answeredCount; questionIndex -1 in lobby.
- PlayerView: question has only text/choicesCount/timeLimitSec/startedAt/endsAt; myAnswer; lastResult {correct, pointsGained, streak, correctIndex} present in reveal/leaderboard/finished for the last finished round and null during question and lobby; rank null in lobby.
- NFR-1: JSON.stringify(toPlayerView(id)) during 'question' must not contain correctIndex anywhere (test this).
- serverNow in views = clock.now().
`

const ServerTestsSchema = {
  type: 'object',
  properties: {
    commits: { type: 'array', items: { type: 'string' } },
    testFiles: { type: 'array', items: { type: 'string' } },
    testCount: { type: 'number' },
    failureSummary: { type: 'string' },
    problems: { type: 'array', items: { type: 'string' } },
  },
  required: ['commits', 'testFiles', 'testCount', 'failureSummary', 'problems'],
}

const ImplSchema = {
  type: 'object',
  properties: {
    branch: { type: 'string' },
    commits: { type: 'array', items: { type: 'string' } },
    checkOutput: { type: 'string', description: 'tail of the final `npm run check` output' },
    testCount: { type: 'number' },
    decisions: { type: 'array', items: { type: 'string' }, description: 'decisions made that were not in the plan, with reason' },
    problems: { type: 'array', items: { type: 'string' } },
    testsChanged: { type: 'array', items: { type: 'string' }, description: 'any pre-written test you changed and why (empty if none)' },
    contractConcerns: { type: 'array', items: { type: 'string' } },
  },
  required: ['branch', 'commits', 'checkOutput', 'testCount', 'decisions', 'problems', 'testsChanged', 'contractConcerns'],
}

const serverChain = async () => {
  const red = await agent(`${COMMON}
Your worktree: ${SERVER_WT} (branch feature/server). Role file: .claude/agents/test-writer.md — follow it (you write TESTS ONLY).
Task T2 (TDD red step) from docs/plan.md: write failing unit tests for the server domain BEFORE any implementation exists.
${DOMAIN_API}
Write apps/server/test/scoring.test.ts and apps/server/test/game-room.test.ts (+ a tiny test helper for a FakeClock with advance(ms) and a sample Quiz, inside apps/server/test/). Name describe blocks after FR/NFR ids. Aim for thorough edge-case coverage (~40-60 tests): every error code path above, auto-reveal when all connected answered (and that a disconnected player does not block it), streak bonus growth and cap, competition ranking ties, lastResult lifecycle, NFR-1 leak check, late-answer grace.
Imports in tests must use the paths above (e.g. '../src/domain/game-room.ts'). Do NOT create files under apps/server/src. Run \`npm test -w @paraquiz/server\` and confirm the failure is "cannot find module" / missing implementation. Typecheck will fail too because modules are missing — that is expected; but lint must pass: \`npx biome check apps/server\`.
Commit as "test(server): add failing specs for scoring and game room" (one or two commits).`,
    { label: 'test-writer: server domain', phase: 'Red: server tests', schema: ServerTestsSchema, model: 'sonnet' })

  const green = await agent(`${COMMON}
Your worktree: ${SERVER_WT} (branch feature/server). Role file: .claude/agents/implementer.md — follow it.
A separate test-writer agent already committed failing tests in apps/server/test/ (${red ? red.testFiles.join(', ') : 'see git log'}). Do NOT weaken or delete them; if one is genuinely wrong versus the spec, fix it minimally and list it in testsChanged with the reason.
${DOMAIN_API}
Tasks T2 + T3 from docs/plan.md:
1. Implement apps/server/src/domain/{clock,result,scoring,game-room}.ts until the domain tests pass. Commit (feat(server): ...).
2. Room management: RoomManager (create room for a quiz with a unique random 6-digit PIN, get by pin, remove, GC of rooms idle > 30 min or finished > 30 min; inject rng/clock so it is testable). Host tokens and player session tokens: crypto.randomBytes(24).toString('base64url'), stored server-side (map token -> playerId/pin), never included in any view.
3. QuizStore interface + InMemoryQuizStore + FileQuizStore (dir from env DATA_DIR, default apps/server/data/quizzes; atomic writes tmp+rename; validate with QuizSchema). On first start seed from apps/server/seed/*.json if the dir is empty. Write a demo quiz apps/server/seed/web-basics.json in UKRAINIAN: "Основи веб-розробки", 6 questions about HTTP/HTML/CSS/JS/WebSockets, 4 choices each, varied timeLimitSec 15-30.
4. HTTP: Express 5 app factory createHttpApp({ quizStore, staticDir? }) with GET /api/health, GET /api/quizzes (QuizSummary[]), GET /api/quizzes/:id, POST /api/quizzes (validate QuizInputSchema, 400 {error:'INVALID_PAYLOAD', issues}), JSON body limit 100kb, and if staticDir exists serve it with SPA fallback to index.html for non-/api routes.
5. Socket gateway apps/server/src/transport/socket-gateway.ts implementing EVERY event in ClientToServerEvents from packages/shared/src/protocol.ts, typed Server<ClientToServerEvents, ServerToClientEvents>. Every handler: guard ack is a function, safeParse the payload, map domain Result to Ack. Host actions require valid hostToken for that pin (NOT_AUTHORIZED otherwise). player:rejoin by sessionToken re-binds the socket and marks connected (works in any phase, FR-16). host:resume re-binds the host socket (FR-17). Disconnect marks player disconnected (and if that makes everyone-connected-answered true, the round should end — handle it). After every state change broadcast: host:state to the host socket(s) and player:state to each player socket individually. Round timer: setTimeout to endsAt per room calling room.tick(); clear timers on advance/removal. Kick emits player:removed('KICKED') to that player's socket and disconnects it from the room.
6. apps/server/src/main.ts: PORT env (default 3000), creates store, manager, http app (staticDir = apps/web/dist resolved relative to the server package), Socket.IO on same http server with CORS allowed for http://localhost:5173 in dev, logs the URL, graceful SIGTERM.
7. Integration tests apps/server/test/socket-gateway.test.ts and http.test.ts: real server on port 0 + socket.io-client: create -> join x2 -> start -> answers -> reveal via all-answered -> next -> leaderboard -> finished; NOT_AUTHORIZED for wrong host token; INVALID_PAYLOAD for garbage payloads (server must not crash); rejoin keeps score; player never receives correctIndex in a player:state during question; POST/GET quizzes. Also unit tests for RoomManager and FileQuizStore (temp dir).
Commit after each numbered step. Finish with \`npm run check\` green.`,
    { label: 'implementer: server', phase: 'Green: server', schema: ImplSchema })
  return { red, green }
}

const webChain = () => agent(`${COMMON}
Your worktree: ${WEB_WT} (branch feature/web). Role file: .claude/agents/implementer.md — follow it.
Tasks T4 + T5 from docs/plan.md: build apps/web (React 19 + Vite 8 + react-router 8, already in package.json) against the shared contract in packages/shared. The server is being written IN PARALLEL by another agent and does not exist in your worktree: code only against the protocol types (ClientToServerEvents/ServerToClientEvents, HostView, PlayerView, Ack, QuizSummary, QuizInputSchema) and the REST endpoints documented at the bottom of protocol.ts.

Requirements:
- vite.config.ts: react plugin; dev server port 5173 with proxy '/api' -> http://localhost:3000 and '/socket.io' -> http://localhost:3000 (ws: true); vitest config with jsdom environment for test/**/*.test.tsx?.
- index.html (lang="uk", viewport meta, title "ParaQuiz"), src/main.tsx, src/App.tsx with routes:
  /            landing: big "Приєднатися до гри" form (PIN + nickname) and a link "Я викладач" -> /host
  /play        join form (prefill pin from ?pin= query, used by the QR code)
  /play/:pin   player game screen
  /host        quiz list (GET /api/quizzes) with a "Запустити" button per quiz and "Створити квіз" -> /host/new
  /host/new    quiz editor (title, questions with 2-4 choices, radio for correct one, time limit 5-120), validate with QuizInputSchema before POST, show field errors
  /host/game/:pin host game screen
- src/lib/socket.ts: single typed socket Socket<ServerToClientEvents, ClientToServerEvents> (io() same-origin, autoConnect). Helper emitWithAck that returns a Promise of the Ack.
- src/lib/session.ts: sessionStorage helpers storing hostToken / sessionToken+playerId keyed by pin.
- src/lib/clock.ts: pure helper remainingMs(endsAt, serverNow, receivedAt, now) using skew = serverNow - receivedAt. Unit test it.
- Hooks src/host/useHostGame.ts and src/player/usePlayerGame.ts: subscribe to host:state / player:state, keep latest view, on mount resume using stored token (host:resume / player:rejoin) also on socket 'connect' (reconnect), expose actions (start, next, kick / answer) that emit with ack and surface error messages (map ErrorCode to Ukrainian text in src/lib/errors.ts). Listen to player:removed -> clear session and navigate to /play with a message.
- Host flow (/host): clicking Запустити emits host:create {quizId}, stores hostToken, navigates to /host/game/:pin.
  Host game screen by phase: lobby (huge PIN, QR code via qrcode.react pointing to \`\${location.origin}/play?pin=PIN\`, join URL text, live player list with kick button, "Почати" disabled with 0 players); question (question text, 2-4 colored answer tiles with shape icons ▲ ◆ ● ■, countdown, "Відповіли X/Y", "Далі" button to end early); reveal (correct tile highlighted, bar chart of counts, "Далі"); leaderboard (top-5); finished (podium top-3 with animation, full results).
- Player flow: join form emits player:join, stores sessionToken+playerId, navigates to /play/:pin. Screens: lobby ("Ти в грі! Чекаємо на викладача", nickname), question (question text + full-screen 2x2 grid of colored shape buttons, only choicesCount buttons, countdown), after answering "Відповідь прийнято" wait screen, reveal (big ✔/✘, +points, streak 🔥), leaderboard (your score and rank), finished (final rank "Ти N-й із M").
- Styling: plain CSS in src/styles.css with CSS variables; own brand (deep purple background, bold rounded UI), answer colors red/blue/yellow/green with shapes (a11y: shape + color + label). Mobile-first for player screens (360px), large-screen layout for host. Respect prefers-reduced-motion.
- No game logic on the client; render only from the latest view. All user-facing text in Ukrainian.
- data-testid (required for e2e, exact names): landing/join: join-pin, join-nickname, join-submit, join-error; host list: quiz-item-<id>, start-quiz-<id>, create-quiz; editor: quiz-title, add-question, save-quiz; host game: pin, player-list, player-<nickname>, kick-<nickname>, start-game, question-text, answered-count, countdown, next, reveal, leaderboard, podium; player: lobby-wait, player-question, answer-<i> (i = 0..3), answer-sent, result-correct, result-wrong, points-gained, score, rank, final-rank.
- Component tests with @testing-library/react (test/*.test.tsx): answer grid renders exactly choicesCount buttons and calls onAnswer with the index; host lobby disables start with 0 players; PlayerScreen renders correct screen per phase given a fake PlayerView; editor shows validation errors. Keep tests fast and deterministic.
- \`npm run build -w @paraquiz/web\` must succeed. Commit in logical steps (chore(web): vite setup, feat(web): socket + session libs, feat(web): host flow, feat(web): player flow, feat(web): quiz editor, test(web): ...). Finish with \`npm run check\` green.`,
  { label: 'implementer: web', phase: 'Web UI', schema: ImplSchema })

const [server, web] = await parallel([serverChain, webChain])
return { server, web }
