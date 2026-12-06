export const meta = {
  name: 'paraquiz-wave3-adapters',
  description: 'ParaQuiz wave 3: WebSocket/REST/file adapters + contract tests + Docker, in parallel with Redis adapters + Testcontainers + multi-instance tests',
  phases: [
    { title: 'WS + REST adapters', detail: 'inbound adapters, contract tests, static web, Dockerfile' },
    { title: 'Redis adapters', detail: 'stateless multi-instance infrastructure with Testcontainers' },
  ],
}

const ROOT = (args && args.root) || '/path/to/paraquiz'
const WS = ROOT + '/.claude/worktrees/java-ws'
const REDIS = ROOT + '/.claude/worktrees/java-redis'

const COMMON = `
You are working on ParaQuiz, a Kahoot-style real-time classroom quiz. Java 25 + Spring Boot 4.2 server in server/ (Gradle, wrapper at repo root: ./gradlew -p server ...), React+TS web in apps/web, zod contract in packages/shared exported to JSON Schema in contract/schemas (copied to classpath:contract/ by processResources).
IMPORTANT: your shell starts in an unrelated repository. ALWAYS work inside your assigned git worktree with absolute paths (\`cd <worktree> && ...\` in every Bash call). Never touch any other directory or repository.
Read first, inside your worktree: CLAUDE.md, .claude/rules/server.md, docs/plan.md, docs/adr/0004,0005,0010,0011,0012,0014,0015, packages/shared/src/protocol.ts, contract/schemas/**, and the EXISTING Java code: domain (dev.paraquiz.domain..), application (GameService, QuizService, RoomInfrastructure, port.in.*, port.out.*), adapter.out.memory, config (DomainConfig, MemoryAdaptersConfig), ArchitectureTest. Role file: .claude/agents/implementer.md.
The domain and application layers are DONE and tested (332 tests). Do not change their public behaviour; if you must change a port, keep it minimal, keep all existing tests green, and list it in decisions.
Rules: do NOT modify packages/shared or contract/. Commit often with conventional commit SUBJECT LINES ONLY (no body/trailers), plain \`git commit -m\`. Never push/switch branches/merge. Compile is -Xlint:all -Werror. ArchitectureTest must stay green (adapters must not import each other; Spring only in adapter../config..). Javadoc on public types explaining WHY. macOS: BSD sed, no \`timeout\` command.
Docker is available (Testcontainers works; image redis:8-alpine is already pulled).
Spring Boot 4 uses Jackson 3 (package tools.jackson.*) — verify APIs against the jars in ~/.gradle rather than guessing.
In "problems" report HONESTLY what went wrong (failed approaches, API surprises, flaky tests and their root cause). It goes into the project's AI development log; invent nothing.
Finish with \`./gradlew -p server check\` green and paste the tail incl. total test count.
`

const ImplSchema = { type: 'object', properties: {
  branch: { type: 'string' }, commits: { type: 'array', items: { type: 'string' } },
  checkOutput: { type: 'string' }, testCount: { type: 'number' },
  decisions: { type: 'array', items: { type: 'string' } }, problems: { type: 'array', items: { type: 'string' } },
  testsChanged: { type: 'array', items: { type: 'string' } }, contractConcerns: { type: 'array', items: { type: 'string' } },
  portChanges: { type: 'array', items: { type: 'string' }, description: 'any change to application ports/config shared with the other wave-3 agent' } },
  required: ['branch', 'commits', 'checkOutput', 'testCount', 'decisions', 'problems', 'testsChanged', 'contractConcerns', 'portChanges'] }

const wsAgent = () => agent(`${COMMON}
Your worktree: ${WS} (branch feature/java-ws). Task T13 from docs/plan.md. Another agent is building the Redis adapters IN PARALLEL on another branch (adapter.out.redis + config/RedisAdaptersConfig @Profile("redis")); do not create those. You own everything below.

1. JSON mapping (adapter.in.ws.json or config): a Jackson 3 JsonMapper bean configured so that serialised views match contract/schemas exactly: Phase as lowercase strings (mixin or custom serializer in the adapter, NOT annotations in domain), nullable fields ALWAYS present as null (zod .nullable() requires the key), ErrorCode/QuestionFlag as their names.
2. Contract validation: load JSON Schemas from classpath:contract/** with networknt json-schema-validator 3.0.9 (check its 3.x API in the jar). Validate every inbound frame: first messages/client-message.json-level shape (type/id), then the command's payload schema (commands/<type with ':' -> '.'>.payload.json). Invalid -> ack {ok:false,error:"INVALID_PAYLOAD"} (if an id is extractable) and keep the socket open. Unknown type -> same.
3. adapter.in.ws: raw Spring WebSocket handler at /ws (NOT STOMP). Per connection: ConcurrentWebSocketSessionDecorator (send time limit ~5 s, buffer ~512 KB) because sends happen from several threads; text message size limit 4 KB (larger -> close 1009); token bucket 20 msg/s burst 40 -> RATE_LIMITED ack, 5 consecutive violations -> close 1008; sys:ping every 2 s with server epoch ms, sys:pong -> RttWindow(10) per connection (RTT = now - t). Bind connection after host:create/host:resume (host) or player:join/player:rejoin (player); player:answer uses the bound playerId (NOT_AUTHORIZED if unbound or other pin); disconnect -> GameCommands.setConnected(pin, playerId, false). Latency compensation per ADR-0012: remember per connection when it was sent the first player:state for the current question (sentAt) and compute LatencyCompensation.compensation(sentAt - question.startedAt, rtt.min()) for the answer. Client key for join rate limit: first X-Forwarded-For entry, else remote address.
   Fan-out: subscribe to RoomEventBus. RoomChanged(pin, snapshot) -> for LOCAL sessions of that pin only, GameRoom.restore(snapshot, clock, ids) and send host:state / player:state (built per player). Drop events whose snapshot.version is older than the last version sent to that session (ordering guard). Do the projection+send off the publisher's thread (virtual-thread executor) but keep per-session ordering. PlayerRemoved -> send player:removed {reason} to that player's local session(s) and unbind. Allowed origins configurable via paraquiz.allowed-origins (default: http://localhost:5173, http://localhost:3000, http://localhost:8080).
4. Deadline driver adapter.in.scheduler: every 100 ms call DeadlineScheduler.due(now) and GameCommands.onDeadline(pin) for each (works for memory now and redis later). Spring @Scheduled with @EnableScheduling in config.
5. adapter.in.rest: GET /api/health -> {ok:true, instance: <paraquiz.instance-id>}; GET /api/quizzes (QuizSummary[]), GET /api/quizzes/{id} (404 {error:"QUIZ_NOT_FOUND"}), POST /api/quizzes validated against rest/quiz-input.json then QuizCommands (400 {error:"INVALID_PAYLOAD", issues:[...]} / 201 Quiz); body limit ~100 KB.
6. adapter.out.file: FileQuizRepository (dir paraquiz.data-dir; one JSON file per quiz; atomic write tmp + ATOMIC_MOVE; seeds from classpath:seed/*.json when the dir has no quizzes). Make the QuizRepository bean profile-INDEPENDENT (e.g. config/QuizStorageConfig) and remove InMemoryQuizRepository from MemoryAdaptersConfig (keep the class for tests if useful). The redis agent will NOT define a QuizRepository.
7. Static web: in server/build.gradle.kts make processResources copy rootProject's apps/web/dist into static/ when it exists; SPA fallback so GET of non-/api, non-/ws paths without a file extension returns index.html (/, /play, /play/123456, /host/game/123456 ...).
8. Tests: (a) ContractTest — play a full scripted game through the real WebSocket endpoint (or GameService + the same JsonMapper) and validate EVERY outbound frame against messages/server-message.json and the specific views/*.json and commands/*.ack.json schemas (this is the guard that Java records == contract); (b) WebSocket integration tests with @SpringBootTest(webEnvironment=RANDOM_PORT) and the JDK java.net.http.WebSocket client: full game host+3 players, NFR-1 (no player:state during question contains correctIndex in the raw JSON), garbage/oversized/unknown frames keep the server alive, rate limit, rejoin after reconnect keeps score, kick, ping/pong RTT produces compensation (answer timing), host:resume; (c) REST tests (MockMvc or HTTP); (d) FileQuizRepository tests in a @TempDir. Use the 'since index' rule from CLAUDE.md when waiting for pushed state.
9. Dockerfile at repo root (replace the old Node one): stage 1 node:26-alpine builds apps/web (npm ci + npm run build -w @paraquiz/web); stage 2 eclipse-temurin:25-jdk builds the boot jar with the web dist present (./gradlew -p server bootJar -x test); stage 3 eclipse-temurin:25-jre(-alpine if available) runs it as non-root, EXPOSE 3000, HEALTHCHECK on /api/health, DATA_DIR=/data/quizzes writable. Update .dockerignore (exclude build/, .gradle/, node_modules, worktrees). Verify with \`docker build -t paraquiz:test .\` and a quick \`docker run\` + curl /api/health, then remove the container.
Commit after each numbered step.`,
  { label: 'implementer: ws + rest + file + docker', phase: 'WS + REST adapters', schema: ImplSchema })

const redisAgent = () => agent(`${COMMON}
Your worktree: ${REDIS} (branch feature/java-redis). Task T14 from docs/plan.md (ADR-0011, ADR-0012 rate limit part). Another agent is building the WebSocket/REST/file adapters and the deadline driver IN PARALLEL on another branch; do not create those. You own adapter.out.redis and config/RedisAdaptersConfig.

1. adapter.out.redis (Spring Data Redis / Lettuce via StringRedisTemplate; keep Redis details out of application):
   - RedisRoomStore: key room:{pin} -> JSON of GameRoomSnapshot (use a private Jackson 3 JsonMapper owned by this adapter; Optional/Instant/Map<Integer,...> must round-trip — test it), TTL 30 min refreshed on save; exists/delete.
   - RedisRoomLock: SET lock:room:{pin} <random token> NX PX 2000; retry with small jittered backoff up to 2 s then RoomBusyException; release via Lua that deletes only if the value equals our token. Document why (lock expiry + late release must not free someone else's lock).
   - RedisRoomEventBus: PUBLISH on channel room-events; message = JSON with a type discriminator for the sealed RoomEvent (RoomChanged carries the snapshot). One RedisMessageListenerContainer subscription per instance delivers to local listeners; the publishing instance ALSO receives its own events via Redis (single delivery path keeps ordering consistent). Note in Javadoc that pub/sub is at-most-once and why that is acceptable (full snapshots, next change heals; clients also resync on reconnect).
   - RedisDeadlineScheduler: ZADD round-deadlines <epochMs> <pin>; cancel = ZREM; due(now) atomically CLAIMS due members with a Lua script (ZRANGEBYSCORE + ZREM) so that with N instances polling, each deadline is handed to exactly one instance.
   - RedisTokenRegistry: host token and player sessions as keys with TTL (e.g. 6 h), revokePlayer/revokeRoom; constant-time comparison where comparing secrets.
   - RedisJoinRateLimiter: fixed window INCR + EXPIRE 60 s, limit 20 per client key (shared across instances).
2. config/RedisAdaptersConfig @Profile("redis"): wires the same beans as MemoryAdaptersConfig (RoomInfrastructure etc.) using the redis adapters. Do NOT define a QuizRepository bean (the other agent makes it profile-independent); in your tests provide one via @TestConfiguration. application-redis.yml with spring.data.redis.host/port defaults (localhost:6379) overridable by env.
3. Tests with Testcontainers (org.testcontainers 2.x + com.redis:testcontainers-redis, image redis:8-alpine), one shared container per test class:
   - each adapter's behaviour, snapshot JSON round-trip of a mid-game room (restore(snapshot) continues identically);
   - RedisRoomLock under contention: 32 virtual threads incrementing a counter stored in Redis under the lock -> no lost updates; expired lock is not released by its late former owner;
   - RedisDeadlineScheduler: two scheduler instances polling concurrently claim each due pin exactly once;
   - MultiInstanceGameTest: TWO GameService stacks (e.g. two Spring contexts via SpringApplicationBuilder with profile redis and web-application-type none, or two manually wired RoomInfrastructure sets) sharing one Redis: host creates on A, players join on A and B, answers on both, each instance's event listener receives RoomChanged for changes made on the other, deadline handled once; FAILOVER: close/discard instance A in the middle of a question, then instance B continues (answers, onDeadline after due, next, finish) with scores intact. This is the core proof for NFR-9.
4. Measure and report (in decisions) a rough local number: average time of one GameService.answer round-trip (lock+load+save+publish) against the Testcontainers Redis over ~500 sequential answers. Do not over-engineer; it is input for the load test later.
Commit after each adapter and after the multi-instance test.`,
  { label: 'implementer: redis + multi-instance', phase: 'Redis adapters', schema: ImplSchema })

const [ws, redis] = await parallel([wsAgent, redisAgent])
return { ws, redis }
