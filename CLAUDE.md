# ParaQuiz — instructions for Claude Code

Real-time classroom quiz game (Kahoot-style). Read `docs/spec.md` (requirements FR-*/NFR-*) and
`docs/plan.md` (architecture) before non-trivial work. Decisions live in `docs/adr/`.

## Stack
- npm workspaces monorepo, Node >= 22, TypeScript strict (TS 7), ESM everywhere
- `packages/shared` — protocol contract: zod schemas + TS types. Exports TS sources, no build step
- `apps/server` — Express 5 + Socket.IO 4, run with `tsx`. `src/domain/` is pure logic, `src/transport/` is sockets/HTTP
- `apps/web` — React 19 + Vite + react-router
- `e2e/` — Playwright, multi-browser full-game scenario
- Biome for lint + format (no ESLint/Prettier)

## Commands
- `npm run check` — lint + typecheck + unit tests (run before saying you're done)
- `npm test -w @paraquiz/server` — one workspace
- `npm run e2e` — Playwright (starts the app itself)
- `npm run dev` — server :3000 + web :5173

## Hard rules
- The protocol is defined ONLY in `packages/shared`. Never declare event payload types locally.
  Changing the protocol = separate commit `feat(shared): ...`, then fix both sides.
- The server is authoritative (ADR-0004). Clients render snapshots; they never compute scores or phases.
- `PlayerView` must never contain the correct answer during `question` (NFR-1). Keep the test for it.
- Time is measured on the server via the injected `Clock` (ADR-0005). No `Date.now()` inside `src/domain/`.
- Validate every inbound socket payload with the shared zod schema; reply with `Ack` errors, never throw.
- No `any`. No non-null assertions in new code. Prefer small pure functions.
- Tests first for domain logic (TDD). Unit tests live next to the workspace in `test/`.
- Conventional commits: `feat(server): ...`, `fix(web): ...`, `test(e2e): ...`, `chore(ai): ...`.
  Subject line only.
- Never commit to `main` directly from an agent worktree; never push.

## Gotchas learned during development
(Each entry was added after an agent hit the problem. See `docs/ai-log/`.)
