# Звіт рев'юера B-reviewer-distributed

Reviewer report (real-time and distributed correctness lens). This was a read-only review: I changed no files and ran no tests. Every finding is from code I read, with file:line.

## Findings (ranked)

**F1 — MAJOR — Most likely cause of the "stuck in lobby" load-test run: a join that waits on a busy lock fails as INTERNAL and nobody retries it.**
- Code:
  - `RoomLock.ACQUIRE_TIMEOUT = 2s` (`application/port/out/RoomLock.java:13`).
  - `RedisRoomLock.acquire` polls with random 1–20 ms sleeps (`RedisRoomLock.java:78-97`). Waiters are not served in arrival order, so one waiter can lose many times in a row.
  - `GameService.mutate` turns `RoomBusyException` into `ErrorCode.INTERNAL` (`GameService.java:225-226`).
  - `players.js:65-67` logs "join failed" and closes the socket, with no retry.
  - `host-driver.mjs:86` waits for `players.length >= expected` with a 180 s timeout. It has no close or error handling and does not log which room came up short.
- Scenario: 1000 VUs connect at once, so about 250 joins queue on each room lock. Every join holds the lock for several Redis round-trips: GET of a snapshot that grows with each join, session-token issue, SET, ZREM from `persist` → `cancel`, then PUBLISH (`GameService.java:212-237`). One unlucky waiter passes the 2 s limit, gets `{ok:false, error:INTERNAL}` and closes. That room ends at 249 of 250, so the driver never sends `host:start`.
- Evidence: the successful 1000-player baseline run has `join_ack_ms max=1.98s` (`docs/loadtest/run-1000-k6.log:157`), 20 ms under the timeout. A 1-in-3 failure rate fits a tail sitting at the cliff.
- How to confirm: grep the failing run's k6.log for `join failed .* INTERNAL`.
- The lobby-specific dedup is not the cause. The host connection has no dedup: `flushState` writes every newer version (`Connection.java:189`). Player screens in the lobby do not show `totalPlayers`.
- Fixes:
  - Return a retryable `ROOM_BUSY` error instead of INTERNAL, and retry joins in players.js.
  - Make the driver report per-room counts on timeout and resync with `host:resume`.
  - Optionally use a fair queue or a longer acquire timeout for joins.

**F2 — MAJOR — An instance can set a player to connected=false after that player rejoined on another instance, which can end the round early.**
- Code:
  - `GameSocketHandler.afterConnectionClosed` → `markDisconnected` (`GameSocketHandler.java:84-95, 240-246`) skips the update only if `registry.hasOtherConnection` finds another connection. That registry is local to the instance (`ConnectionRegistry.java:59-63`).
  - `rejoin` sets connected=true (`GameService.java:145-158`).
  - Nothing orders the two writes.
- Scenario (rolling restart with `server.shutdown: graceful`, or a phone switching from Wi-Fi to LTE):
  1. The player's old socket is on instance A.
  2. The client reconnects through nginx to instance B and rejoins: connected=true.
  3. Instance A then processes the old socket's close, finds no other local connection, and calls `setConnected(false)`, which wins.
  4. The player is now marked offline while actively connected, and stays that way until they reconnect again.
- Impact:
  - `closeRoundIfEveryoneAnswered` ignores disconnected players (`GameRoom.java:~411-420`). The round auto-reveals while this player is still thinking, so their answer gets INVALID_STATE.
  - The host sees the player as offline.
  - With a graceful restart, hundreds of these closes on A race with hundreds of rejoins on B for the same room lock.
- Fix: give each binding a generation number. For example, `rejoin` stores a connection epoch in the player snapshot or token record, and `setConnected(false)` carries the epoch it was bound with and is ignored if a newer one exists.

**F3 — MAJOR — A round deadline is lost when the lock is busy or Redis errors, not only when an instance crashes.**
- Code:
  - The Lua claim removes the PIN from the ZSET before the tick runs (`RedisDeadlineScheduler.java:33-39`).
  - `onDeadline` → `mutate` returns INTERNAL on `RoomBusyException` (`GameService.java:178-187, 225-226`). Any other `RuntimeException` is caught in `DeadlinePoller.java:33-39`.
  - The poller logs at DEBUG or WARN and never reschedules the deadline.
- Scenario: the deadline fires while the room lock is contended for more than 2 s. F1 shows such queues happen; here it would be a burst of answers or setConnected calls. The PIN is already gone from the ZSET. If one connected player never answers, the room stays in QUESTION until the host presses next. The load-test driver would wait 180 s and then throw.
- Why this is new: it goes beyond the documented "a crashing instance loses its claimed deadline", because it happens on healthy instances.
- Fix: on failure in `DeadlinePoller`, re-`schedule(pin, now + backoff)`. Alternatively, claim with a visibility timeout (move the entry to a processing ZSET and remove it after success).

**F4 — MINOR — A kick that lands between a join/rejoin and `bind()` leaves the client stuck with no state and no `player:removed`.**
- Code:
  - `join` and `rejoin` return after the lock is released. `bind()` adds the connection to the room registry afterwards (`GameSocketHandler.java:191-200, 229-238`).
  - The `PlayerRemoved` fan-out only reaches connections already in `registry.inRoom` (`RoomFanout.java:37-43`).
  - After that, `flushState` gets an empty `playerView` and silently returns (`Connection.java:191-194`).
- Scenario: a player rejoins on instance B. The host kicks them (or a kick is already in flight). `PlayerRemoved` reaches B before `bind`, so nothing is detached. The socket stays bound to a player who no longer exists and receives nothing, forever.
- The window is small (milliseconds), but when it hits, the client never recovers.
- Fix: in `flushState`, when the bound player is absent from the snapshot, send `player:removed` and unbind.

**F5 — MINOR — Merging pending states can let a stale room's state replace the new room's first state when a connection switches rooms.**
- Code: `Connection.newer` returns `offered` whenever the PINs differ (`Connection.java:172-177`). `flushState` then drops it because of the PIN mismatch (`Connection.java:182`).
- Scenario:
  1. A connection bound to room X rebinds to room Y (a new `host:create` on the same socket, or a join to another room after a kick).
  2. The event dispatcher took its `inRoom(X)` copy before `leaveRoom`.
  3. `bind`'s `findRoom(Y)` offers Y's state.
  4. The late X `offerState` replaces Y's pending state before the flush runs.
  5. The flush drops X. The client sees no Y state until Y changes again, and a quiet lobby may not change for a long time.
- Fix: in `newer`, prefer the projection whose PIN matches the current binding, or drop offers whose PIN differs from the binding inside `offerState`.

## Note (not verified, related to F1)
Pub/sub is at-most-once, and "healed by the next change" does not hold in a lobby after the last join. If the subscriber connection resubscribes during the join burst, the host's final state can be lost with nothing later to repair it. I found no direct evidence for this. A periodic `host:resume`/resync in the driver (or the host UI) covers both this case and F1.

## Verified strengths
1. **One ordered delivery path.** Events are published inside the room lock (`GameService.java:237`). Every listener, including the publishing instance itself, receives them only from Redis on a single dispatcher thread (`RedisRoomEventBus.java:52-60, 66-68`). Each room's version order is therefore the same on every instance.
2. **Merging never drops the newest state for the same room.** Each `offerState` keeps the highest version and queues a flush; the flush takes the pending state atomically and rejects anything at or below `lastVersionSent` (`Connection.java:157-203`). `bind()` resets the "already sent" tracking on the same serial outbox before the first state is offered (`Connection.java:132-139`).
3. **Deadline claim and re-arm are correct.** The atomic Lua claim plus `onDeadline` rescheduling the real deadline when `tick()` was early or a no-op (`GameService.java:178-187`) handle claims racing `host:next` or a new question. The idempotent `tick()` prevents double-advance. Lock release is token-checked in Lua (`RedisRoomLock.java:39-46`).
