---
name: new-socket-event
description: Step-by-step procedure for adding a new Socket.IO command or server event to ParaQuiz end to end (contract, server handler, client hook, tests). Use whenever the protocol needs a new message.
---
# Adding a socket event

1. **Contract first** — in `packages/shared/src/schemas.ts` add a zod payload schema; in
   `protocol.ts` add the signature to `ClientToServerEvents` / `ServerToClientEvents` using `Ack<T>`.
   Add new error codes to `ErrorCode` if needed. Commit: `feat(shared): add <event> to protocol`.
2. **Domain** — add a method to `GameRoom` that returns `Result` (ok | error code). Write the unit test first.
3. **Transport** — register the handler in `apps/server/src/transport/socket-gateway.ts`:
   validate with `safeParse`, check host/player identity, call the domain, then `broadcastRoom(pin)`.
4. **Integration test** — `apps/server/test/socket-gateway.test.ts` with a real client.
5. **Client** — expose a function from the relevant hook (`useHostGame` / `usePlayerGame`) that emits with ack
   and surfaces `error` to the UI.
6. Run `npm run check`.
