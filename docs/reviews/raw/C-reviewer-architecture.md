# Звіт рев'юера C-reviewer-architecture

## Reviewer report: ParaQuiz (lens: architecture, spec conformance, test quality)

I ran some tests myself. `npm test` passed (shared tests plus 61 web tests). `gradle test` passed for `ItemAnalysisTest`, `ArchitectureTest` and `GameRoomTest`. I did not run the full `gradle check` (Testcontainers needs Docker) or the e2e tests.

### Findings (ranked)

**F1 · major: `host:next` is not tied to a phase, so a click that races the auto-reveal skips the reveal (FR-12)**
- Evidence: `GameRoom.next()` acts on whatever the current phase is (`server/.../domain/game/GameRoom.java:269-283`). `HostAuthPayload` carries only `{pin, hostToken}` (`packages/shared/src/schemas.ts:59`). The host's "Далі" button stays enabled during QUESTION and has no in-flight guard (`apps/web/src/host/HostScreens.tsx:102`).
- Scenario: the host clicks "Далі" just as the last player answers (`closeRoundIfEveryoneAnswered`, line 411) or as the deadline tick fires. The server is already in REVEAL, so the click moves it REVEAL→LEADERBOARD. The reveal screen flashes past, both for the host (correct answer and answer distribution) and for players (whether they were right and their points). A double click does the same from LEADERBOARD.
- No test covers this.
- Fix: send `questionIndex` plus the expected phase (or the view `version`) in `host:next` and reject a stale command with INVALID_STATE. Also disable the button while the command is in flight.

**F2 · minor: the inbound WS adapter rebuilds the domain aggregate itself (a boundary ArchUnit does not check)**
- Evidence: the in-port `RoomQueries.findRoom` returns the full `GameRoomSnapshot` to the transport. That snapshot holds every answer and every key. `adapter/in/ws/RoomProjection.java:55` then calls `GameRoom.restore(...)` and runs projections and analytics in the adapter, without the lock.
- The handler also subscribes to the out-port `RoomEventBus` directly (`config/WebSocketConfig.java`, `gameSocketHandler` bean).
- `ArchitectureTest` allows `adapter.in` to depend on `domain.game`. Nothing stops a transport from calling `room.answer()` or `room.next()` on a restored room outside `GameService`, and NFR-1 depends on the adapter remembering to call `playerView`.
- Fix: add an application query port that returns `HostView` / `PlayerView`. Add an ArchUnit rule: `adapter.in..` may not depend on `domain.game..`.

**F3 · minor: domain view records are shaped for JSON**
- Evidence: `HostView` and `PlayerView` carry a wire discriminator `role` (`"host"`/`"player"`) and validate it in the constructor.
- `domain/view/package-info.java` says the records "mirror `contract/schemas/views/*.json` field for field". `QuestionAnalytics` uses `null` instead of NaN "because JSON has no NaN".
- Consequence: any contract change ripples into the domain, and `ViewProjectionTest.viewTypesAreRecordsAndQuestionFlagIsTheContractEnum` ties domain tests to the wire.
- Fix: keep domain read models wire-free and map them to DTOs in `adapter.in.ws`. This pairs with F2.

**F4 · minor: the client holds analytics interpretation rules that are not in ADR-0013**
- Evidence: `apps/web/src/host/analyticsFormat.ts` `kr20Interpretation` uses thresholds 0.8, 0.7 and 0.5, and uses `>= 0.7`. ADR-0013 defines only "> 0.7". `FLAG_INFO` also hardcodes 90 %, 20 % and D < 0.2 in its descriptions.
- Consequence: when KR-20 is exactly 0.7, the UI says the quiz "узгоджено вимірює знання", which contradicts the ADR. If the server constants change, the UI text silently drifts. This breaks the `.claude/rules/web.md` rule against logic on the client.
- Fix: have the server send a reliability level, or align with the ADR and derive the text from shared constants.

**F5 · minor: README claims more test coverage than exists**
- `README.md:45` says NFR-1 is checked "на рівні домену, JSON і e2e". `e2e/full-game.spec.ts` never inspects player frames for `correctIndex`; the only matches for `correctIndex` in `e2e/` are quiz fixtures.
- `README.md:22` lists "2 e2e Playwright". `e2e/failover.spec.ts:11-14` is skipped unless `FAILOVER=1`, and `ci.yml` never sets it.
- NFR-9's "reconnect within 5 s" is never asserted; the failover spec waits up to 30 s.
- NFR-5 requires 360 px, but the e2e phone viewport is 390 px (`full-game.spec.ts:23`).
- Fix: correct the README wording, or add a frame check for `correctIndex` to the e2e test and a 360 px viewport.

**F6 · minor: the web hooks have no tests**
- Evidence: `usePlayerGame.ts` (NETWORK retry, treating ALREADY_ANSWERED as success, leave/rejoin routing) and `useHostGame.ts` (`host:resume`, the unauthorized path) have no tests; `apps/web/test/` has none for either hook.
- FR-17 (host reload) is not in the e2e test either: only players reload.
- Consequence: the answer retry was found by the failover e2e, which does not run in CI, so a regression there would go unnoticed.
- Fix: add hook tests with a fake connection, and add `host.reload()` to `full-game.spec.ts`.

**F7 · minor: `X-Forwarded-For` is trusted from any peer (NFR-11)**
- Evidence: `GameSocketHandler.java:270-273` takes the first XFF entry as the join rate-limit key.
- nginx overwrites the header (`deploy/nginx/nginx.conf:30,38`). But the single-instance setup (`java -jar`, which is also the e2e config) lets a client send a fresh XFF on every join and bypass the per-IP limit, so PIN brute-forcing is no longer limited.
- Fix: trust XFF only from configured proxy CIDRs; otherwise use the peer address.

**F8 · minor: ItemAnalysis group ties are broken by random player ids**
- Evidence: `ItemAnalysis.java:77` sorts by total, then `playerId`, and player ids are UUIDs (`DomainConfig`).
- Scenario: totals (2,2,1,1) with g=1. Which of the two players with total 2 lands in the upper group depends on UUID order. If they answered question j differently, D_j is +1 or 0 and STRONG_DISTRACTOR is on or off at random.
- This matters in small classes. It is documented in the javadoc but not in ADR-0013.
- Fix: give tied players at the group boundary fractional membership, or at least state the limitation in the ADR and the UI.

### Traceability (FR/NFR → main tests)

| Req | Tests | Notes |
|---|---|---|
| FR-1 | QuizRestTest; e2e `start-quiz` | |
| FR-2 | QuizTest.FR2*, QuizRestTest.Fr3CreateQuiz, QuizEditor.test | |
| FR-3 | FileQuizRepositoryTest (new instance on same dir) | |
| FR-4 | FileQuizRepositoryTest.anEmptyDirectoryIsSeededFromTheClasspath | |
| FR-5 | GameRoomTest.FR5, GameServiceTest.CreateRoom, HostLobby.test (QR) | |
| FR-6 | GameRoomTest.FR6 (case-insensitive, Locale.ROOT, trim) | |
| FR-7 | GameRoomTest.FR7, GameSocketIntegrationTest.Fr7Kick | not in e2e |
| FR-8 | GameRoomTest.FR8, HostLobby.test | |
| FR-9 | GameRoomTest.FR9, ViewProjectionTest, e2e (button count) | |
| FR-10 | GameRoomTest.FR10* | |
| FR-11 | GameRoomTest.FR11, LatencyAndDeadlineTest, e2e | |
| FR-12 | GameRoomTest.FR12, PlayerScreen.test | the F1 race is not tested |
| FR-13 | ScoringTest, GameRoomTest.FR13, e2e | |
| FR-14 | GameRoomTest.FR14 | the host's top-5 slice is not tested |
| FR-15 | GameRoomTest.FR15, e2e podium | |
| FR-16 | GameRoomTest.FR16, GameSocketIntegrationTest.Fr16Rejoin, e2e reload | |
| FR-17 | GameSocketIntegrationTest.hostResumeOnANewSocketGetsTheCurrentState, session.test | **no e2e, no hook test** |
| FR-18 | ItemAnalysisTest, GameRoomTest.FR18, HostAnalytics.test, e2e | |
| FR-19 | analyticsCsv.test, HostAnalytics.test (Blob) | |
| NFR-1 | ViewProjectionTest, GameRoomTest.NFR1, GameSocketIntegrationTest.Nfr1, ContractTest | **e2e claim false (F5)** |
| NFR-2 | GameRoomTest.NFR2, GameServiceTest.WholeGame | |
| NFR-3 | InboundFrameParserTest, GameSocketIntegrationTest.Nfr3, ContractTest, QuizRestTest | |
| NFR-4 | k6 reports in docs/loadtest | **MISSING from CI** (manual only) |
| NFR-5 | AnswerGrid.test (labels) | **MISSING**: no 360 px test (e2e uses 390) |
| NFR-6 | ArchitectureTest (wall-clock rule), FakeClock tests, e2e with 3 browser contexts | |
| NFR-7 | CI `docker build` only | **MISSING**: `compose up` is not exercised in CI |
| NFR-8 | ArchitectureTest, CI lint/typecheck/-Werror | |
| NFR-9 | MultiInstanceGameTest, GameRoomSnapshotTest, failover.spec | **failover e2e skipped in CI; the 5 s target is not asserted** |
| NFR-10 | LatencyCompensationTest, RttWindowTest, GameRoomTest.NFR10, LatencyAndDeadlineTest | |
| NFR-11 | GameSocketIntegrationTest.Nfr11, In-memory/Redis JoinRateLimiterTest | XFF spoof (F7) not covered |

### ItemAnalysis vs ADR-0013 (checked by hand)
The formulas match the ADR:
- p counts a missing answer as wrong.
- D uses the top and bottom 27 % by number of correct answers, not points.
- The point-biserial correlates against the total *without* the item.
- KR-20 uses the population variance.

I recomputed two fixtures:
- **PerfectItems KR-20:** Σc(n−c) = 3+4+3 = 10; N²·var = 4·14 − 36 = 20; 1.5·(1 − 10/20) = **0.75** ✓.
- **ReliableSampleOfTen Q0 r:** cov = 10·3 − 6·3 = 12; varX = 24; varY = 21; 12/√504 = **0.534522** ✓.

### Strengths (checked)
1. `ItemAnalysis` uses exact integer sums, so zero variance is detected without an epsilon and the result does not depend on input order (tested). Each fixture has its hand calculation next to it, and the edge cases (N=0, N=1, k=1, zero variance, flag thresholds at exactly 0.9 and 0.2) are covered.
2. NFR-1 is defended in three layers: the types themselves (`PlayerQuestion` has no key or choice texts; `ViewProjectionTest.NFR1Structure`), behaviour in every phase of a whole game, and the real WebSocket frames (`GameSocketIntegrationTest.Nfr1NoKeyDuringQuestion`, `ContractTest`).
3. On the web, answer buttons combine shape and color with an `aria-label` per button (`AnswerGrid.tsx`, tested), and errors use `role="alert"`. The countdown follows the skew formula from `.claude/rules/web.md` (`clock.ts`). Apart from F4, the screens only render the server's views.

