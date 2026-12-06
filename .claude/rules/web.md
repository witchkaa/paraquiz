---
paths:
  - "apps/web/**"
---
# Web rules
- One WebSocket per tab: `src/lib/connection.ts` (envelopes, ack by id, reconnect with backoff, sys:pong). Validate inbound with the shared zod `ServerMessageSchema`. Components subscribe through hooks (`useHostGame`, `usePlayerGame`).
- Components render from the latest `HostView` / `PlayerView` only. No game logic on the client.
- Countdown = `endsAt - (Date.now() + skew)`, where `skew = view.serverNow - Date.now()` at receive time.
- Player screens are mobile-first (360 px). Answer buttons: big, colored, shape icon + color (not color only — a11y).
- The connection has an idle watchdog (no frame for 4.5 s → reconnect). Keep it: hard-killed servers never send close.
- Persist `sessionToken` / `hostToken` in `sessionStorage` keyed by PIN so reload resumes the game (FR-16, FR-17).
- Use `data-testid` on elements the e2e test needs (`pin`, `player-list`, `answer-<i>`, `next`, `podium`, `score`).
