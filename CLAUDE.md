# ParaQuiz — instructions for Claude Code

Real-time classroom quiz game (Kahoot-style). Read `docs/spec.md` (requirements FR-*/NFR-*) and
`docs/plan.md` (architecture) before non-trivial work. Decisions live in `docs/adr/`.

## Stack
- `server/` — **Java 25 + Spring Boot 4.2**, Gradle (wrapper in repo root: `./gradlew -p server ...`).
  Hexagonal: `domain` (pure Java) / `application` (use cases + ports) / `adapter.in.*` / `adapter.out.*` / `config` (ADR-0015).
  Profiles: `memory` (default, no Redis) and `redis` (multi-instance, ADR-0011)
- `packages/shared` — protocol contract as zod schemas (TS). `npm run contract:export` → `contract/schemas/**.json`,
  which the Java server validates against (ADR-0014). Never hand-edit `contract/`
- `apps/web` — React 19 + Vite + react-router, plain WebSocket client (ADR-0010)
- npm workspaces for the TS side, Node >= 22, TypeScript strict (TS 7)
- `e2e/` — Playwright, multi-browser full-game scenario
- Biome for lint + format (no ESLint/Prettier)

## Commands
- `npm run check` — TS lint + typecheck + unit tests + contract drift check
- `./gradlew -p server check` — Java compile (-Werror) + unit/arch/contract tests
- `npm test -w @paraquiz/web` — one workspace
- `npm run e2e` — Playwright (starts the app itself)
- `npm run dev` — server :3000 (memory profile) + web :5173
- `docker compose up --build` — nginx :8080 → 2 server instances + Redis

## Hard rules
- The protocol is defined ONLY in `packages/shared`. Changing it = separate commit `feat(shared): ...`
  including the regenerated `contract/`, then fix both sides. Java DTO records must pass the contract tests.
- The server is authoritative (ADR-0004). Clients render snapshots; they never compute scores or phases.
- `PlayerView` must never contain the correct answer during `question` (NFR-1). Keep the test for it.
- Time is measured on the server via the injected `java.time.InstantSource` (ADR-0005). No `System.currentTimeMillis()`/`Instant.now()` in `domain`.
- Validate every inbound socket payload with the shared zod schema; reply with `Ack` errors, never throw.
- TS: no `any`, no non-null assertions. Java: records for values, sealed types for variants, no `null` returns from domain (use `Result`/`Optional`), no Lombok.
- Tests first for domain logic (TDD). Java: JUnit 5 + AssertJ, `@Nested` per requirement id.
- Conventional commits: `feat(server): ...`, `fix(web): ...`, `test(e2e): ...`, `chore(ai): ...`.
  Subject line only.
- Never commit to `main` directly from an agent worktree; never push.

## Gotchas learned during development
(Each entry was added after an agent hit the problem. See `docs/ai-log/`.)
- **Partial worktrees are not green by design.** When the server and web branches are built in parallel, each worktree
  lacks the other's sources, so root `npm run check` fails (TS18003 "No inputs were found"). Verify your own workspace
  with per-workspace commands and say so in the report — do NOT add placeholder files to someone else's workspace. (wave 1, both implementers)
- **Waiting for a pushed state in tests: only look at messages received AFTER the action.** A helper that returns
  "the latest snapshot matching a predicate" matched a stale lobby snapshot and made a rejoin test pass vacuously
  and a kick test flaky (1 in 5). Record an index before acting and search from it. (wave 1, server implementer)
- **Contract generics: never use `Record<string, never>` as a "no extra fields" default.** `{ ok: true } & Record<string, never>`
  is uninhabitable (`ok: never`); the v1 server had to work around it. Use `{}` with a biome-ignore, and add a type-level
  test when adding generic helpers to `packages/shared`. (wave 1, found by the server implementer in the contract written by the orchestrating session)
- **API sketches in a task must compile.** The orchestrator specified `record Err<T>(ErrorCode error)` next to
  `Optional<ErrorCode> error()` on the same interface — impossible in Java. Both agents hit it independently.
  When writing a Java API into a prompt, compile it as stubs first. (wave 2)
- **Parallel branches + Spring: a bean has exactly one owner.** The ws branch made `QuizRepository` profile-independent
  while the redis branch's test defined its own; each branch was green, the merge was not (duplicate bean).
  When briefing parallel agents, name the owner of every shared bean and every shared config file. (wave 3 merge)
- **"Works in tests" ≠ failover.** Unit/integration tests killed an instance politely (context close). A real
  `docker kill` sends no TCP RST: browsers kept half-open sockets, nginx waited 60 s to connect to the dead upstream,
  and an answer sent at the moment of the crash was lost. Any change to connection handling must pass
  `FAILOVER=1 E2E_PORT=8080 npx playwright test e2e/failover.spec.ts` against `docker compose`. (integration)
- **Never claim a performance number that was not measured.** NFR-4 failed on the first 1000-player run
  (p95 228 ms). Results live in `docs/loadtest/`; README numbers must link to a file there. (integration)
- **Make the failure visible before fixing it.** CI-only WebSocket failures were first "fixed" by guessing (shared
  HttpClient) — wrong. Logging the close reason showed the server never closed anything: the test client blocked
  inside a JDK WebSocket listener callback, which only broke on the 4-vCPU runner. Never block in listener callbacks;
  for flaky concurrency tests, force the interleaving (barriers) instead of hoping for it. (first GitHub CI run)
