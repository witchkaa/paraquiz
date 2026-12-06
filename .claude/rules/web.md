---
paths:
  - "apps/web/**"
---
# Web rules
- One socket per tab: `src/lib/socket.ts`. Components subscribe through hooks (`useHostGame`, `usePlayerGame`).
- Components render from the latest `HostView` / `PlayerView` only. No game logic on the client.
- Countdown = `endsAt - (Date.now() + skew)`, where `skew = view.serverNow - Date.now()` at receive time.
- Player screens are mobile-first (360 px). Answer buttons: big, colored, shape icon + color (not color only — a11y).
- Persist `sessionToken` / `hostToken` in `sessionStorage` keyed by PIN so reload resumes the game (FR-16, FR-17).
- Use `data-testid` on elements the e2e test needs (`pin`, `player-list`, `answer-<i>`, `next`, `podium`, `score`).
