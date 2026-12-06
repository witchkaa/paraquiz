export const meta = {
  name: 'paraquiz-wave2-java-core-web',
  description: 'ParaQuiz wave 2: port TS domain tests to JUnit (test-writer) -> Java domain+application (implementer), in parallel with web client v2',
  phases: [
    { title: 'Red: Java tests', detail: 'test-writer ports 130 TS specs to JUnit + new compensation/analytics specs' },
    { title: 'Green: Java core', detail: 'implementer: domain, application, memory adapters, ArchUnit' },
    { title: 'Web v2', detail: 'plain WebSocket client, reconnect, pong, analytics screen, CSV' },
  ],
}

const ROOT = (args && args.root) || '/path/to/paraquiz'
const CORE = ROOT + '/.claude/worktrees/java-core'
const WEB = ROOT + '/.claude/worktrees/web-v2'

const COMMON = `
You are working on ParaQuiz, a Kahoot-style real-time classroom quiz. Monorepo: Java 25 + Spring Boot 4.2 server in server/ (Gradle, wrapper at repo root: ./gradlew -p server ...), React+TS web in apps/web, zod contract in packages/shared exported to JSON Schema in contract/schemas.
IMPORTANT: your shell starts in an unrelated repository. ALWAYS work inside your assigned git worktree using absolute paths (\`cd <worktree> && ...\` in every Bash call). Never touch any other directory or repository.
Read first, inside your worktree: CLAUDE.md, docs/spec.md (v2), docs/plan.md (v2), docs/adr/0004,0005,0009-0016, packages/shared/src/protocol.ts + schemas.ts, the role file named below in .claude/agents/, and .claude/rules/*.md.
Rules:
- Do NOT modify packages/shared or contract/. If the contract is insufficient, work around it and report in contractConcerns.
- Commit often on your current branch with conventional commit SUBJECT LINES ONLY (no body, no trailers). Plain \`git commit -m\`. Never push, never switch branches, never merge.
- The project's hooks are not active in your session; mirror them by hand: TS files -> \`npx biome check --write <paths>\`; Java -> keep it compiling with -Werror.
- In "problems" report HONESTLY what went wrong while you worked (failed approaches, wrong assumptions, library/API surprises in Spring Boot 4 / Jackson 3 / JUnit / TS 7 / Vite 8, tests you had to fix and why). This goes into the project's AI development log; be concrete, invent nothing.
`

const JAVA_API = `
Java domain API (package dev.paraquiz.domain and subpackages). Tests must target EXACTLY these signatures:

// dev.paraquiz.domain
public enum ErrorCode { INVALID_PAYLOAD, QUIZ_NOT_FOUND, ROOM_NOT_FOUND, ROOM_FULL, GAME_ALREADY_STARTED, NICKNAME_TAKEN, NOT_AUTHORIZED, INVALID_STATE, NO_PLAYERS, ALREADY_ANSWERED, TOO_LATE, WRONG_QUESTION, KICKED, RATE_LIMITED, INTERNAL }
public enum Unit { INSTANCE }
public sealed interface Result<T> permits Result.Ok, Result.Err {
  record Ok<T>(T value) implements Result<T> {}
  record Err<T>(ErrorCode error) implements Result<T> {}
  static <T> Result<T> ok(T value); static Result<Unit> ok(); static <T> Result<T> err(ErrorCode e);
  boolean isOk(); T orElseThrow(); /* throws IllegalStateException on Err */ Optional<ErrorCode> error();
}
public enum Phase { LOBBY, QUESTION, REVEAL, LEADERBOARD, FINISHED }
// dev.paraquiz.domain.quiz
public record Question(String text, List<String> choices, int correctIndex, int timeLimitSec) // compact ctor enforces 2..4 choices, 0<=correctIndex<choices.size(), 5..120 s; IllegalArgumentException otherwise; defensive List.copyOf
public record Quiz(String id, String title, List<Question> questions, Instant createdAt)     // 1..50 questions
// dev.paraquiz.domain.game
public final class Scoring {
  public static final int MAX_POINTS = 1000, STREAK_STEP = 100, MAX_STREAK_BONUS = 500;
  /** streak includes this answer (1 = first correct). incorrect -> 0. correct -> round(1000*(1 - clamp(elapsed/limit,0,1)/2)) + min(streak-1,5)*100 */
  public static int points(boolean correct, Duration elapsed, Duration limit, int streak);
}
public final class LatencyCompensation {
  public static final Duration MAX = Duration.ofMillis(500);
  public static final Duration LATE_GRACE = Duration.ofMillis(250);
  /** min(max(fanoutDelay,0) + max(minRtt,0), MAX) */
  public static Duration compensation(Duration fanoutDelay, Duration minRtt);
}
public final class RttWindow { public RttWindow(int size) ; public void add(Duration sample) /* negative ignored */; public Duration min() /* Duration.ZERO when empty */; }
public final class GameRoom {
  public static GameRoom create(String pin, Quiz quiz, InstantSource clock, Supplier<String> idGenerator, int maxPlayers);
  public static GameRoom restore(GameRoomSnapshot snapshot, InstantSource clock, Supplier<String> idGenerator);
  public GameRoomSnapshot snapshot();          // immutable record graph capturing ALL state (players, scores, streaks, answers incl. effective times, phase, question index, startedAt, history needed for analytics). restore(snapshot()) must behave identically.
  public String pin(); public Phase phase(); public long version(); // version increments on every successful state change
  public Optional<Instant> roundEndsAt();     // display deadline (startedAt + limit) while QUESTION
  public Optional<Instant> roundDeadline();   // roundEndsAt + LATE_GRACE + LatencyCompensation.MAX: when tick() closes the round
  public Result<String> join(String nickname);           // returns playerId
  public Result<Unit> kick(String playerId);
  public boolean hasPlayer(String playerId);
  public boolean setConnected(String playerId, boolean connected); // true if this caused auto-reveal
  public Result<Unit> start();
  public Result<Unit> answer(String playerId, int questionIndex, int choiceIndex, Duration compensation);
  public Result<Unit> next();
  public boolean tick();                       // QUESTION and now >= roundDeadline -> REVEAL, true
  public HostView hostView();
  public PlayerView playerView(String playerId); // IllegalArgumentException for unknown player
  public Optional<GameAnalytics> analytics();    // present only in FINISHED
}
// dev.paraquiz.domain.view — records mirroring contract/schemas/views/*.json field-for-field (same names, same nullability; nullable -> plain nullable field is NOT allowed in domain: use the same field types as the contract but you may model nullable fields as Optional in getters? NO: to keep JSON mapping trivial, view records are plain data carriers and nullable contract fields are nullable record components; this is the ONLY place nulls are allowed, document it in package-info.java).
HostView, PlayerView, PlayerSummary, LeaderboardEntry, HostQuestion, RevealInfo, PlayerQuestion, AnswerResult(correct, pointsGained, streak, correctIndex, Long responseTimeMs), GameAnalytics, QuestionAnalytics, QuestionFlag enum. Phase serialised lowercase is the ADAPTER's job (not now).
// dev.paraquiz.domain.analytics
public final class ItemAnalysis {
  public record Response(int choiceIndex, long responseTimeMs) {}
  public record Participant(String playerId, Map<Integer, Response> responsesByQuestion) {}
  public static GameAnalytics analyze(List<Question> questions, List<Participant> participants);
}

Behaviour (port of the v1 TS spec + v2 additions). Existing v1 tests to port live in git history: \`git show main:apps/server/test/game-room.test.ts\`, \`git show main:apps/server/test/scoring.test.ts\`, \`git show main:apps/server/test/helpers.ts\` (also main:apps/server/src/domain/game-room.ts shows the v1 reference behaviour). Keep v1 semantics EXCEPT:
- answer(..., compensation): effective elapsed = clamp(now - startedAt - compensation, 0, limit); accepted iff phase QUESTION and (now - compensation) <= roundEndsAt + LATE_GRACE, else TOO_LATE. Check order: phase, questionIndex, choice range, unknown player (INVALID_PAYLOAD), already answered, too late.
- tick() closes the round at roundDeadline (not at roundEndsAt).
- AnswerResult.responseTimeMs = effective elapsed in ms (null if no answer).
- HostView.analytics non-null only in FINISHED.
- Nickname uniqueness is case-insensitive using Locale.ROOT; leaderboard tie-break by nickname code-point order; competition ranking 1,1,3.
- NFR-1: serialised PlayerView during QUESTION must not expose the correct answer (assert on the record: question has no correctIndex component; lastResult is null).

ItemAnalysis formulas (ADR-0013), deterministic, test with hand-computed fixtures:
- N = participants.size(); k = questions.size(); x_ij = 1 if participant i answered question j correctly else 0 (no answer = 0); total_i = sum_j x_ij.
- difficulty_j = sum_i x_ij / N (null if N = 0).
- groups: sort participants by total desc, tie-break playerId asc; g = max(1, round(0.27 * N)); upper = first g, lower = last g. If N < 2 -> discrimination null. D_j = (correct in upper)/g - (correct in lower)/g.
- pointBiserial_j = Pearson r between x_ij and (total_i - x_ij); null if either has zero variance or N < 2.
- KR-20 = (k/(k-1)) * (1 - sum_j p_j(1-p_j) / var(total)) with POPULATION variance; null if k < 2 or var = 0 or N = 0.
- meanCorrectRate = mean(total_i / k), null if N = 0. reliableSample = N >= 10.
- choiceCounts/upperChoiceCounts/lowerChoiceCounts sized to the question's choices; responses = number of participants who answered j; meanCorrectTimeMs = mean responseTimeMs of correct responses, null if none.
- flags, in this order when applicable: TOO_EASY (p > 0.9), TOO_HARD (p < 0.2), LOW_DISCRIMINATION (D != null && 0 <= D < 0.2), NEGATIVE_DISCRIMINATION (D < 0), STRONG_DISTRACTOR (some wrong choice c with upperCount[c] > lowerCount[c]).
- GameRoom.analytics() uses the final (non-kicked) players.
`

const RedSchema = { type: 'object', properties: {
  commits: { type: 'array', items: { type: 'string' } }, testClasses: { type: 'array', items: { type: 'string' } },
  testCount: { type: 'number' }, portedFromTs: { type: 'number', description: 'how many of the v1 TS cases were ported' },
  failureSummary: { type: 'string' }, problems: { type: 'array', items: { type: 'string' } } },
  required: ['commits', 'testClasses', 'testCount', 'portedFromTs', 'failureSummary', 'problems'] }

const ImplSchema = { type: 'object', properties: {
  branch: { type: 'string' }, commits: { type: 'array', items: { type: 'string' } },
  checkOutput: { type: 'string' }, testCount: { type: 'number' },
  decisions: { type: 'array', items: { type: 'string' } }, problems: { type: 'array', items: { type: 'string' } },
  testsChanged: { type: 'array', items: { type: 'string' } }, contractConcerns: { type: 'array', items: { type: 'string' } } },
  required: ['branch', 'commits', 'checkOutput', 'testCount', 'decisions', 'problems', 'testsChanged', 'contractConcerns'] }

const javaChain = async () => {
  const red = await agent(`${COMMON}
Your worktree: ${CORE} (branch feature/java-core). Role file: .claude/agents/test-writer.md — you write TESTS ONLY (server/src/test/**).
Task T10 from docs/plan.md: port the v1 TypeScript domain tests to JUnit 5 + AssertJ (available via spring-boot-starter-test) BEFORE any Java implementation exists, and add new tests for v2 behaviour.
${JAVA_API}
Write under server/src/test/java/dev/paraquiz/domain/...: ScoringTest, LatencyCompensationTest (incl. "inflated RTT gives no advantage beyond MAX", negative inputs), RttWindowTest, GameRoomTest (port ALL v1 cases; use @Nested classes named after FR/NFR ids; FakeClock implementing InstantSource with advance(Duration)), GameRoomSnapshotTest (restore(snapshot()) round-trips mid-game and continues identically), ItemAnalysisTest (at least 4 hand-computed fixtures: a perfect discriminating item, a negatively discriminating item with wrong key, N<2, zero-variance KR-20, a strong distractor; put the hand calculation in a comment next to each expected number), ViewProjectionTest (NFR-1). Shared fixtures in a TestQuizzes helper.
Do NOT create anything under server/src/main. Run \`./gradlew -p server compileTestJava\` and confirm it fails only because main classes are missing (cannot find symbol). Commit: "test(server): port v1 domain specs to junit" and "test(server): add specs for latency compensation and item analysis".`,
    { label: 'test-writer: java domain', phase: 'Red: Java tests', schema: RedSchema, model: 'sonnet' })

  const green = await agent(`${COMMON}
Your worktree: ${CORE} (branch feature/java-core). Role file: .claude/agents/implementer.md.
A separate test-writer agent committed failing JUnit tests (${red ? red.testClasses.join(', ') : 'see git log'}). Do not weaken or delete them; if one is genuinely wrong versus the API/spec below, fix it minimally and list it in testsChanged with the reason.
${JAVA_API}
Tasks T11 from docs/plan.md:
1. Implement the domain exactly as specified until all domain tests pass. Idiomatic modern Java 25: records, sealed interfaces, switch pattern matching, immutable snapshots, small methods, Javadoc on public types explaining the WHY. GameRoom internal state may be mutable but private; snapshot() is a deep immutable copy. Commit per area (game, latency, analytics, views).
2. Application layer dev.paraquiz.application:
   - port.out: RoomStore { Optional<GameRoomSnapshot> load(String pin); void save(GameRoomSnapshot s); void delete(String pin); boolean exists(String pin); }
     RoomLock { <T> T withLock(String pin, Supplier<T> action); }  (throws RoomBusyException if not acquired within 2 s)
     RoomEventBus { void publish(RoomEvent e); void subscribe(Consumer<RoomEvent> listener); } with sealed RoomEvent: RoomChanged(String pin, GameRoomSnapshot snapshot), PlayerRemoved(String pin, String playerId, RemovalReason reason), RoomClosed(String pin)
     DeadlineScheduler { void schedule(String pin, Instant deadline); void cancel(String pin); List<String> due(Instant now); }
     TokenRegistry { String issueHostToken(String pin); boolean isHost(String pin, String token); String issueSession(String pin, String playerId); Optional<PlayerSession> resolveSession(String token); void revokePlayer(String pin, String playerId); void revokeRoom(String pin); }
     JoinRateLimiter { boolean tryAcquire(String clientKey); }
     QuizRepository { List<Quiz> findAll(); Optional<Quiz> findById(String id); Quiz save(Quiz quiz); }
   - port.in: GameCommands interface with methods returning Result: createRoom(quizId) -> Result<CreatedRoom(pin, hostToken)>, resumeHost(pin, token), start(pin, token), next(pin, token), kick(pin, token, playerId), join(pin, nickname, clientKey) -> Result<JoinedPlayer(playerId, sessionToken)>, rejoin(pin, sessionToken) -> Result<String playerId>, answer(pin, playerId, questionIndex, choiceIndex, Duration compensation), setConnected(pin, playerId, boolean), onDeadline(pin); plus QuizQueries/QuizCommands for REST.
   - GameService implements GameCommands: every mutation = lock -> load -> GameRoom.restore -> domain call -> if changed: save + reschedule/cancel deadline + publish RoomChanged; kick publishes PlayerRemoved too. PINs: 6 digits from an injected RandomGenerator, unique via RoomStore.exists. Rate limiter checked in join. Map RoomBusyException to INTERNAL. No Spring annotations here.
   - Unit tests for GameService with the in-memory adapters (fast, no Spring).
3. adapter.out.memory: InMemoryRoomStore, InMemoryRoomLock (per-pin ReentrantLock with tryLock timeout), InMemoryRoomEventBus (synchronous fan-out, CopyOnWriteArrayList), InMemoryDeadlineScheduler, InMemoryTokenRegistry (SecureRandom 24 bytes base64url, MessageDigest.isEqual), InMemoryJoinRateLimiter (sliding window 20/min per key, injected clock). Tests for the trickier ones.
4. config: MemoryAdaptersConfig (@Profile("memory")) wiring beans; DomainConfig providing InstantSource.system(), RandomGenerator, GameService. Do NOT implement WebSocket/REST/Redis/file adapters (next wave), but keep ParaquizApplicationTest green.
5. ArchitectureTest (ArchUnit, server/src/test/java/dev/paraquiz/ArchitectureTest.java) enforcing ADR-0015 rules 1-4 (+ "domain must not use System.currentTimeMillis/Instant.now()" via a custom ArchCondition on method calls). It must pass.
Finish with \`./gradlew -p server check\` green (paste the tail incl. test counts). Commit after each numbered step.`,
    { label: 'implementer: java core', phase: 'Green: Java core', schema: ImplSchema })
  return { red, green }
}

const webChain = () => agent(`${COMMON}
Your worktree: ${WEB} (branch feature/web-v2). Role file: .claude/agents/implementer.md.
Task T12 from docs/plan.md. apps/web currently talks Socket.IO to the retired Node server and does NOT typecheck against protocol v2 (packages/shared/src/protocol.ts). Move it to protocol v2:
1. Replace socket.io-client with a plain WebSocket client src/lib/connection.ts (remove the socket.io-client dependency with npm uninstall -w @paraquiz/web). ADR-0010 envelopes: send {type, id, payload}; resolve the matching {type:'ack', id, result} (5 s timeout -> client-only {ok:false, error:'NETWORK'}); validate every inbound frame with ServerMessageSchema (drop + console.warn invalid); reply to sys:ping immediately with {type:'sys:pong', payload:{t}}; reconnect with exponential backoff 250 ms -> 5 s + jitter; expose status 'connecting'|'open'|'reconnecting' and an onOpen hook used by the game hooks to resume (host:resume / player:rejoin). URL: \`\${location.protocol==='https:'?'wss':'ws'}://\${location.host}/ws\`. Typed: send<C extends CommandType>(type: C, payload: CommandPayload<C>): Promise<CommandAck<C> | NetworkFailure>. Lazy singleton so tests never open real sockets.
2. Update hooks/pages to the v2 types (Ack, ErrorCode incl. RATE_LIMITED and INTERNAL with Ukrainian messages, HostView.analytics, AnswerResult.responseTimeMs). Player reveal shows "Відповідь за 3,2 с" when responseTimeMs != null. A small connection indicator (data-testid connection-status) on host and player screens when not 'open'.
3. vite.config.ts proxy: '/api' -> http://localhost:3000, '/ws' -> ws://localhost:3000 (ws: true). Remove the '/socket.io' proxy.
4. Host finished screen: tabs "Подіум" (existing) and "Аналітика питань" (data-testid tab-analytics). Analytics view (data-testid analytics-table, rows analytics-row-<i>): per question difficulty (as %), discrimination D, point-biserial r (2 decimals, '—' for null), responses, mean correct time; flag badges with Ukrainian labels and a tooltip/legend explaining each (TOO_EASY «Занадто легке», TOO_HARD «Занадто складне», LOW_DISCRIMINATION «Слабко розрізняє», NEGATIVE_DISCRIMINATION «Перевірте ключ», STRONG_DISTRACTOR «Сильний дистрактор»); expandable row with choice distribution for upper vs lower group (simple CSS bars, correct choice marked); summary card: participants, mean correct rate, KR-20 with interpretation text; warning banner (data-testid analytics-warning) when reliableSample is false explaining that with < 10 participants the statistics are noisy. "Завантажити CSV" button (data-testid export-csv) generating a CSV client-side (pure function src/host/analyticsCsv.ts, UTF-8 BOM, comma separator, proper quoting) and downloading via Blob.
5. Tests (vitest + testing-library): connection.ts with a fake WebSocket class (ack matching by id, timeout -> NETWORK, ping->pong, invalid frame dropped, reconnect backoff schedule with fake timers); analyticsCsv (quoting, BOM, nulls); analytics view renders flags + warning; update existing tests to v2 types. Remove tests that only made sense for socket.io.
6. \`npm run typecheck -w @paraquiz/web\`, \`npm test -w @paraquiz/web\`, \`npm run build -w @paraquiz/web\` and \`npx biome check apps/web\` must all pass (root \`npm run check\` also runs contract:check which should pass since you do not touch contract/).
Commit in logical steps (feat(web): websocket connection with acks and reconnect, refactor(web): migrate hooks to protocol v2, feat(web): question analytics screen, feat(web): csv export, test(web): ...).`,
  { label: 'implementer: web v2', phase: 'Web v2', schema: ImplSchema })

const [java, web] = await parallel([javaChain, webChain])
return { java, web }
