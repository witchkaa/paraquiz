# Звіт рев'юера A-security-auditor

ParaQuiz security audit. Read-only: no files changed and no tests run. Every finding below was checked by reading the code path it cites.

## Findings (ranked by exploitability × impact)

### F1 — BLOCKER: any student can get every correct answer before the round (NFR-1)
- **Code path.** `QuizController.get` (server/src/main/java/dev/paraquiz/adapter/in/rest/QuizController.java, `@GetMapping("/{id}")`) returns `QuizBody`. Each `QuestionBody` in it carries `correctIndex` (QuizJson.java, `record QuestionBody(... int correctIndex ...)`). There is no auth, and nginx `location /` proxies it.
- **Attack.**
  1. The quiz title is in every `player:state` (`PlayerView.quizTitle`).
  2. In DevTools, `fetch('/api/quizzes')` lists `{id, title}` for all quizzes.
  3. `fetch('/api/quizzes/<id>')` then returns the full answer key.
  4. The web app never calls this endpoint: apps/web/src/lib/api.ts uses only list and POST.
- **Second path (still works after the GET is removed).** `host:create` is unauthenticated.
  1. The student creates their own room for the same quizId.
  2. They join it from a second tab and send `host:start`.
  3. They spam `host:next`. `GameRoom.next()` goes QUESTION→REVEAL at once, and `hostView()` then exposes `RevealInfo.correctIndex`.
  4. This yields all keys in seconds.
- **Impact.** NFR-1 is fully defeated by any student with DevTools.
- **Fix.**
  - Delete `GET /api/quizzes/{id}`, or strip `correctIndex` from it.
  - Gate `host:create` and quiz listing behind a host secret, e.g. an instance `HOST_KEY` env var entered once on /host. This is the minimum even with "teacher accounts" out of scope.

### F2 — MAJOR: PIN enumeration oracle that bypasses the join rate limit (NFR-11)
- **Code path.** `GameService.authorizeHost` checks `rooms.store().exists(pin)` before the token. It returns `ROOM_NOT_FOUND` for a free PIN and `NOT_AUTHORIZED` for a live one. It is used by `host:resume/start/next/kick` (GameService.java, `authorizeHost` / `asHost`).
- **Why the limits don't stop it.**
  - `JoinRateLimiter` is consulted only in `join()`.
  - The only remaining limit is the per-connection token bucket, 20 msg/s (WsSettings.defaults).
  - There is no per-IP connection cap: nothing in GameSocketHandler, and no `limit_conn`/`limit_req` in nginx.conf.
- **Attack.**
  1. Open 100 sockets.
  2. Send `{"type":"host:resume","id":n,"payload":{"pin":"NNNNNN","hostToken":"xxxxxxxxxxxxxxxx"}}` at 20/s each, about 2000 PINs/s.
  3. The full space is covered in about 8 min. With about 10 live rooms, one is found in about 50 s.
  4. Then `player:join` the lobby (20 joins/min is plenty) with abusive nicknames.
- **Impact.** The ADR-0012 claim ("~35 days") is false.
- **Fix.**
  - Return `NOT_AUTHORIZED` for both cases, or check the token first. Do the same uniform error in any other pre-auth path.
  - Add a per-IP connection cap: `limit_conn` in nginx plus a server-side check.

### F3 — MAJOR: forged `sys:pong` gives every cheater the maximum compensation (NFR-10)
- **Code path.** `Connection.onPong(long t)` computes `clock.millis() - t` from a client-supplied `t`. It never checks that `t` is a ping the server actually sent. The schema allows any integer (client-message.json, `sys:pong` branch).
- **Attack.**
  1. Reply to every ping with `t = serverPing.t - 500`, or simply `Date.now() - 500` corrected for skew.
  2. All 10 window samples are then ≥ 500 ms.
  3. `RttWindow.min()` becomes 500 ms, so `compensationFor` returns `MAX` (LatencyCompensation.compensation).
- **Impact.**
  - Every answer is scored 500 ms faster: about +12 to +50 points per question, depending on the time limit.
  - A sub-500 ms answer gets the full 1000 points.
  - Answers are accepted until `roundEndsAt + 750 ms` (GameRoom.answer: `now - forgiven <= end + LATE_GRACE`), versus +250 ms for an honest Wi-Fi player.
  - This contradicts the ADR-0012 premise that the minimum "cannot be decreased", and NFR-10 ("artificial delay gives no advantage").
- **Fix.**
  - Keep the last N sent ping timestamps per connection.
  - Accept a pong only if `t` matches an outstanding one exactly, and consume it.
  - Ignore everything else.

### F4 — MAJOR: unauthenticated `host:create` lets an attacker exhaust memory, Redis and the PIN space
- **Code path.**
  - `GameService.createRoom` has no rate limit beyond the 20 msg/s bucket. Each room snapshot embeds the whole `Quiz`.
  - In the memory profile, rooms are never deleted: `InMemoryRoomStore.delete` has no caller anywhere in the code.
  - In the Redis profile, the TTL is 30 min (RedisRoomStore `DEFAULT_TTL`), and docker-compose starts Redis without `maxmemory`.
- **Attack.**
  1. POST one quiz of about 100 KB.
  2. Open 100 sockets and spam `host:create` with its id: about 2000 rooms/s, roughly 200 MB/s of snapshots.
  3. Redis or the JVM runs out of memory within a minute or two.
  4. Alternatively, about 10⁶ rooms within the TTL saturate the PIN space. `MAX_PIN_ATTEMPTS = 1000` then fails, and real hosts get `INTERNAL`. Each attempt also takes a lock round-trip.
- **Fix.**
  - Rate-limit `host:create` per IP, like joins.
  - Cap live rooms per instance or IP, and expire rooms in memory as well.
  - Store a quizId reference instead of a copy, or cap quiz size.
  - Set `maxmemory` with `noeviction` on Redis.
  - The host secret from F1 also closes this.

### F5 — MAJOR: anyone can flood `POST /api/quizzes`, filling the disk and degrading the quiz list
- **Code path.** `QuizController.create` has no auth, no rate limit and no quota. It writes up to 100 KB per request via `FileQuizRepository.save`, using a server-generated UUID, so there is no path traversal. `findAll` re-reads and parses every file on each `GET /api/quizzes`, with no cache by design.
- **Attack.**
  1. Loop POSTs: about 100 MB/s fills the `quizzes` volume.
  2. After about 10⁵ files, every quiz-list load parses about 10 GB.
  3. The teacher's list (FR-1) can also be spammed with offensive titles.
- **CSRF variant.** The controller reads the raw `InputStream` and ignores Content-Type. A cross-site `fetch(..., {mode:'no-cors', body: json})` with text/plain therefore also creates quizzes from any page the teacher visits.
- **Fix.**
  - Require the host secret (F1).
  - Rate-limit POST per IP, in nginx `limit_req` or in the server.
  - Set a max quiz count and a disk quota.
  - Require `Content-Type: application/json`.

### F6 — MINOR: the server trusts any `X-Forwarded-For` header in single-container deployments
- **Code path.** `GameSocketHandler.clientKey` takes the first XFF entry unconditionally. nginx overwrites it, so docker-compose is safe. A single container (`EXPOSE 3000`, NFR-7 "one container") is not.
- **Attack.** Send a random `X-Forwarded-For` on each WS handshake. This gives unlimited `player:join` attempts, which also turns `join` itself into a PIN oracle.
- **Related problem.** Behind a school NAT the limit is shared: one student spamming wrong PINs uses up the class's 20 joins/min. Even an honest class of more than 20 on one IP hits `RATE_LIMITED`.
- **Fix.**
  - Honour XFF only from a configured trusted proxy (`server.forward-headers-strategy` with `internal-proxies`).
  - Consider a per-(IP, PIN) or per-failed-attempt limit instead of per-IP on all joins.

### F7 — MINOR: Unicode tricks in nicknames allow impersonation and invisible players
- **Code path.** `GameRoom.join` only does `strip()`, a 1–20 code point check, and `toLowerCase(Locale.ROOT)` for uniqueness. There is no NFC normalisation, no filtering of format or control characters (Cf/Cc), and no homoglyph check.
- **Attack.**
  - `"Bob​"` or Cyrillic `"Воb"` joins next to the real "Bob" and looks identical, so the host may kick the wrong player.
  - `"ㅤ"` (Hangul filler, not whitespace to `strip()`) produces a blank name.
  - U+202E (right-to-left override) inside the name reorders the adjacent text on the leaderboard.
  - XSS itself is not possible: React escapes everything, and there is no `dangerouslySetInnerHTML` in apps/web/src.
- **Fix.**
  - Normalise with NFKC.
  - Reject `Cf`, `Cc` and `Co` characters and the bidi controls.
  - Require at least one letter or digit.
  - Wrap names in `<bdi>` or `unicode-bidi: isolate`.

### F8 — MINOR: an out-of-range `questionIndex` causes ERROR-log flooding
- **Code path.** The schema allows `questionIndex` up to 2^53 (player.answer.payload.json), but `Payloads.PlayerAnswer` maps it to an `int`. `treeToValue` throws, and the exception is caught in `handleTextMessage`, which logs at ERROR with a stack trace on every frame.
- **Impact.** A single socket at 20 frames/s produces 20 stack traces per second; 100 sockets fill the log volume. Nothing crashes.
- **Fix.**
  - Set the schema maximum to the int range (or 999).
  - Map read failures to `INVALID_PAYLOAD` without a stack trace.

## Done well (verified)

1. **No key leaks over the socket.**
   - `GameRoom.playerView` builds `PlayerQuestion` with only `choices().size()`, with no choice texts or key.
   - `lastResult` (which contains `correctIndex`) exists only in REVEAL, LEADERBOARD and FINISHED.
   - `RevealInfo` is attached only in REVEAL.
   - `player:answer` takes `playerId` from the socket binding, not the payload, and checks the bound PIN. Late or reveal-phase answers fail the phase and index checks.
2. **Token handling.**
   - Host and session tokens are 192-bit from `SecureRandom`, and PINs also come from `SecureRandom`.
   - Tokens are stored only as SHA-256 in Redis, and host tokens are compared with `MessageDigest.isEqual`.
   - Kicks revoke the session.
   - On the client, tokens live in sessionStorage and never in URLs.
3. **Input hardening.**
   - Frames are capped at 4 KB (close 1009), and the parser never throws.
   - Every frame is schema-validated before being mapped to a record.
   - Quiz ids must match `[A-Za-z0-9_-]{1,100}` and are server-generated, so `GET /{id}` and `host:create` are safe from path traversal.
   - The POST body is cut at 100 KB without buffering more.
   - The analytics CSV escapes formula injection (`csvField` prefixes `= + - @ \t \r`).
   - The container runs as a non-root user.
