---
paths:
  - "apps/server/**"
---
# Server rules
- `src/domain/` must not import `socket.io`, `express`, `node:fs` or timers. It receives a `Clock` and returns state.
- `src/transport/` owns timers (`setTimeout` for round end) and must clear them when a room is removed.
- Every socket handler: `const parsed = Schema.safeParse(payload); if (!parsed.success) return ack({ ok: false, error: 'INVALID_PAYLOAD' })`.
  Also guard against a missing/non-function `ack` argument.
- Tokens: `crypto.randomBytes(24).toString('base64url')`. PINs: 6 digits, unique among live rooms.
- Integration tests spin up a real server on port 0 and use `socket.io-client`.
