package dev.paraquiz.application;

import static dev.paraquiz.domain.TestGames.ok;
import static org.assertj.core.api.Assertions.assertThat;

import dev.paraquiz.adapter.out.memory.InMemoryDeadlineScheduler;
import dev.paraquiz.adapter.out.memory.InMemoryJoinRateLimiter;
import dev.paraquiz.adapter.out.memory.InMemoryQuizRepository;
import dev.paraquiz.adapter.out.memory.InMemoryRoomEventBus;
import dev.paraquiz.adapter.out.memory.InMemoryRoomLock;
import dev.paraquiz.adapter.out.memory.InMemoryRoomStore;
import dev.paraquiz.adapter.out.memory.InMemoryTokenRegistry;
import dev.paraquiz.application.port.in.CreatedRoom;
import dev.paraquiz.application.port.in.JoinedPlayer;
import dev.paraquiz.application.port.in.RejoinedPlayer;
import dev.paraquiz.application.port.out.JoinRateLimiter;
import dev.paraquiz.application.port.out.RemovalReason;
import dev.paraquiz.application.port.out.RoomBusyException;
import dev.paraquiz.application.port.out.RoomEvent;
import dev.paraquiz.application.port.out.RoomEvent.PlayerRemoved;
import dev.paraquiz.application.port.out.RoomEvent.RoomChanged;
import dev.paraquiz.application.port.out.RoomLock;
import dev.paraquiz.domain.ErrorCode;
import dev.paraquiz.domain.FakeClock;
import dev.paraquiz.domain.Phase;
import dev.paraquiz.domain.Result;
import dev.paraquiz.domain.TestGames;
import dev.paraquiz.domain.TestQuizzes;
import dev.paraquiz.domain.Unit;
import dev.paraquiz.domain.game.GameRoom;
import dev.paraquiz.domain.game.GameRoomSnapshot;
import dev.paraquiz.domain.game.LatencyCompensation;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.function.Supplier;
import java.util.random.RandomGenerator;
import java.util.Optional;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** Use cases with the in-memory adapters: no Spring, milliseconds per test. */
class GameServiceTest {

    private static final String QUIZ_ID = "quiz-1"; // TestQuizzes.sample()
    private static final String CLIENT = "203.0.113.7";

    /** Returns the queued PIN numbers, then counts up from 100000. */
    private static final class ScriptedRandom implements RandomGenerator {
        private final Deque<Integer> queued = new ArrayDeque<>();
        private int fallback = 100_000;

        ScriptedRandom(Integer... values) {
            queued.addAll(List.of(values));
        }

        @Override
        public int nextInt(int bound) {
            return queued.isEmpty() ? fallback++ : queued.removeFirst();
        }

        @Override
        public long nextLong() {
            throw new UnsupportedOperationException("only nextInt(bound) is used for PINs");
        }
    }

    private final FakeClock clock = new FakeClock();
    private final InMemoryRoomStore store = new InMemoryRoomStore();
    private final InMemoryRoomEventBus events = new InMemoryRoomEventBus();
    private final InMemoryDeadlineScheduler deadlines = new InMemoryDeadlineScheduler();
    private final InMemoryTokenRegistry tokens = new InMemoryTokenRegistry();
    private final List<RoomEvent> published = new ArrayList<>();

    {
        events.subscribe(published::add);
    }

    private GameService service(RandomGenerator random, RoomLock lock, JoinRateLimiter limiter) {
        var rooms = new RoomInfrastructure(store, lock, events, deadlines, tokens, limiter);
        var quizzes = new InMemoryQuizRepository(List.of(TestQuizzes.sample()));
        return new GameService(quizzes, rooms, clock, random, TestGames.sequentialIds(), 1000);
    }

    private final GameService service =
            service(new ScriptedRandom(), new InMemoryRoomLock(), new InMemoryJoinRateLimiter(clock));

    private CreatedRoom createRoom() {
        return ok(service.createRoom(QUIZ_ID, Optional.empty(), CLIENT));
    }

    private GameRoom room(String pin) {
        GameRoomSnapshot snapshot = store.load(pin).orElseThrow();
        return GameRoom.restore(snapshot, clock, () -> "unused");
    }

    /** host:next from the screen the host sees now. */
    private Result<Unit> next(String pin, String hostToken) {
        GameRoomSnapshot current = store.load(pin).orElseThrow();
        return service.next(pin, hostToken, current.phase(), current.questionIndex());
    }

    private List<RoomEvent> eventsAfter(int index) {
        return List.copyOf(published.subList(index, published.size()));
    }

    @Nested
    class CreateRoom {

        @Test
        void createsALobbyWithASixDigitPinAndAWorkingHostToken() {
            CreatedRoom created = createRoom();
            assertThat(created.pin()).matches("\\d{6}");
            assertThat(store.exists(created.pin())).isTrue();
            assertThat(room(created.pin()).phase()).isEqualTo(Phase.LOBBY);
            assertThat(service.resumeHost(created.pin(), created.hostToken())).isEqualTo(Result.ok());
            assertThat(published).singleElement().isInstanceOf(RoomChanged.class);
        }

        @Test
        void padsSmallNumbersToSixDigits() {
            GameService svc = service(new ScriptedRandom(42), new InMemoryRoomLock(), new InMemoryJoinRateLimiter(clock));
            assertThat(ok(svc.createRoom(QUIZ_ID, Optional.empty(), CLIENT)).pin()).isEqualTo("000042");
        }

        @Test
        void skipsPinsThatAreAlreadyInUse() {
            GameService svc = service(
                    new ScriptedRandom(123_456, 123_456, 654_321), new InMemoryRoomLock(), new InMemoryJoinRateLimiter(clock));
            assertThat(ok(svc.createRoom(QUIZ_ID, Optional.empty(), CLIENT)).pin()).isEqualTo("123456");
            assertThat(ok(svc.createRoom(QUIZ_ID, Optional.empty(), CLIENT)).pin()).isEqualTo("654321");
        }

        @Test
        void withAHostKeyOnlyTheKeyHolderCreatesRooms() {
            var rooms = new RoomInfrastructure(
                    store, new InMemoryRoomLock(), events, deadlines, tokens, new InMemoryJoinRateLimiter(clock));
            GameService guarded = new GameService(
                    new InMemoryQuizRepository(List.of(TestQuizzes.sample())), rooms, clock, new ScriptedRandom(),
                    TestGames.sequentialIds(), 1000, HostKey.of("s3cret"));
            int before = published.size();
            assertThat(guarded.createRoom(QUIZ_ID, Optional.empty(), CLIENT)).isEqualTo(Result.err(ErrorCode.NOT_AUTHORIZED));
            assertThat(guarded.createRoom(QUIZ_ID, Optional.of("guess"), CLIENT)).isEqualTo(Result.err(ErrorCode.NOT_AUTHORIZED));
            // the key is checked before the quiz: an outsider cannot probe which quiz ids exist
            assertThat(guarded.createRoom("nope", Optional.empty(), CLIENT)).isEqualTo(Result.err(ErrorCode.NOT_AUTHORIZED));
            assertThat(published).hasSize(before);
            assertThat(guarded.createRoom(QUIZ_ID, Optional.of("s3cret"), CLIENT).isOk()).isTrue();
        }

        @Test
        void roomCreationIsRateLimitedPerClientKeyWithItsOwnBudget() {
            GameService svc = service(
                    new ScriptedRandom(), new InMemoryRoomLock(), new InMemoryJoinRateLimiter(clock, 2, Duration.ofMinutes(1)));
            assertThat(svc.createRoom(QUIZ_ID, Optional.empty(), CLIENT).isOk()).isTrue();
            assertThat(svc.createRoom("nope", Optional.empty(), CLIENT)).isEqualTo(Result.err(ErrorCode.QUIZ_NOT_FOUND));
            assertThat(svc.createRoom(QUIZ_ID, Optional.empty(), CLIENT)).isEqualTo(Result.err(ErrorCode.RATE_LIMITED));
            assertThat(svc.createRoom(QUIZ_ID, Optional.empty(), "198.51.100.1").isOk()).isTrue();
            // joins of the same client are counted separately
            assertThat(svc.join("000001", "Ann", CLIENT)).isEqualTo(Result.err(ErrorCode.ROOM_NOT_FOUND));
            clock.advance(Duration.ofMinutes(1));
            assertThat(svc.createRoom(QUIZ_ID, Optional.empty(), CLIENT).isOk()).isTrue();
        }

        @Test
        void withoutAHostKeyAPresentedKeyIsIgnored() {
            assertThat(service.createRoom(QUIZ_ID, Optional.of("whatever"), CLIENT).isOk()).isTrue();
        }

        @Test
        void rejectsAnUnknownQuiz() {
            assertThat(service.createRoom("nope", Optional.empty(), CLIENT)).isEqualTo(Result.err(ErrorCode.QUIZ_NOT_FOUND));
            assertThat(published).isEmpty();
        }
    }

    @Nested
    class RoomQueries {

        @Test
        void findRoomReturnsTheStoredSnapshotOrNothing() {
            CreatedRoom created = createRoom();
            ok(service.join(created.pin(), "Ann", CLIENT));
            assertThat(service.findRoom(created.pin())).hasValueSatisfying(snapshot -> {
                assertThat(snapshot.players()).hasSize(1);
                assertThat(snapshot.version()).isEqualTo(store.load(created.pin()).orElseThrow().version());
            });
            assertThat(service.findRoom("999999")).isEmpty();
        }
    }

    @Nested
    class HostAuthorization {

        @Test
        void wrongTokenIsNotAuthorizedAndChangesNothing() {
            CreatedRoom created = createRoom();
            ok(service.join(created.pin(), "Alice", CLIENT));
            int before = published.size();
            assertThat(service.start(created.pin(), "x".repeat(32))).isEqualTo(Result.err(ErrorCode.NOT_AUTHORIZED));
            assertThat(service.resumeHost(created.pin(), "x".repeat(32))).isEqualTo(Result.err(ErrorCode.NOT_AUTHORIZED));
            assertThat(room(created.pin()).phase()).isEqualTo(Phase.LOBBY);
            assertThat(published).hasSize(before);
        }

        @Test
        void aHostTokenOfAnotherRoomIsNotAuthorized() {
            CreatedRoom a = createRoom();
            CreatedRoom b = createRoom();
            assertThat(service.resumeHost(a.pin(), b.hostToken())).isEqualTo(Result.err(ErrorCode.NOT_AUTHORIZED));
        }

        @Test
        void anUnknownRoomLooksExactlyLikeAWrongTokenToAHostCommand() {
            CreatedRoom live = createRoom();
            String token = "x".repeat(32);
            for (String pin : List.of("999999", live.pin())) {
                assertThat(service.resumeHost(pin, token)).isEqualTo(Result.err(ErrorCode.NOT_AUTHORIZED));
                assertThat(service.start(pin, token)).isEqualTo(Result.err(ErrorCode.NOT_AUTHORIZED));
                assertThat(service.next(pin, token, Phase.QUESTION, 0)).isEqualTo(Result.err(ErrorCode.NOT_AUTHORIZED));
                assertThat(service.kick(pin, token, "p")).isEqualTo(Result.err(ErrorCode.NOT_AUTHORIZED));
            }
        }

        @Test
        void aPlayerCommandForAnUnknownRoomIsStillRoomNotFound() {
            assertThat(service.answer("999999", "p", 0, 0, Duration.ZERO)).isEqualTo(Result.err(ErrorCode.ROOM_NOT_FOUND));
        }
    }

    @Nested
    class JoinAndRejoin {

        @Test
        void joinReturnsThePlayerIdAndASessionTokenAndPublishesTheChange() {
            CreatedRoom created = createRoom();
            int before = published.size();
            JoinedPlayer joined = ok(service.join(created.pin(), "Alice", CLIENT));
            assertThat(joined.sessionToken()).isNotBlank();
            assertThat(joined.epoch()).isEqualTo(1);
            assertThat(joined.version()).isEqualTo(store.load(created.pin()).orElseThrow().version());
            assertThat(room(created.pin()).hasPlayer(joined.playerId())).isTrue();
            assertThat(eventsAfter(before)).singleElement().isInstanceOf(RoomChanged.class);
        }

        @Test
        void domainRefusalsPassThroughAndPublishNothing() {
            CreatedRoom created = createRoom();
            ok(service.join(created.pin(), "Alice", CLIENT));
            int before = published.size();
            assertThat(service.join(created.pin(), "alice", CLIENT)).isEqualTo(Result.err(ErrorCode.NICKNAME_TAKEN));
            assertThat(published).hasSize(before);
        }

        @Test
        void joinIsRateLimitedPerClientKeyBeforeTheRoomIsEvenLookedUp() {
            GameService svc = service(
                    new ScriptedRandom(), new InMemoryRoomLock(), new InMemoryJoinRateLimiter(clock, 2, Duration.ofMinutes(1)));
            assertThat(svc.join("000001", "a", CLIENT)).isEqualTo(Result.err(ErrorCode.ROOM_NOT_FOUND));
            assertThat(svc.join("000002", "b", CLIENT)).isEqualTo(Result.err(ErrorCode.ROOM_NOT_FOUND));
            assertThat(svc.join("000003", "c", CLIENT)).isEqualTo(Result.err(ErrorCode.RATE_LIMITED));
            assertThat(svc.join("000003", "c", "198.51.100.1")).isEqualTo(Result.err(ErrorCode.ROOM_NOT_FOUND));
        }

        @Test
        void rejoinWithTheSessionTokenReconnectsThePlayer() {
            CreatedRoom created = createRoom();
            JoinedPlayer joined = ok(service.join(created.pin(), "Alice", CLIENT));
            ok(service.setConnected(created.pin(), joined.playerId(), false, joined.epoch()));
            assertThat(room(created.pin()).hostView().players().getFirst().connected()).isFalse();

            RejoinedPlayer rejoined = ok(service.rejoin(created.pin(), joined.sessionToken()));
            assertThat(rejoined.playerId()).isEqualTo(joined.playerId());
            assertThat(rejoined.epoch()).isGreaterThan(joined.epoch());
            assertThat(rejoined.version()).isEqualTo(store.load(created.pin()).orElseThrow().version());
            assertThat(room(created.pin()).hostView().players().getFirst().connected()).isTrue();
        }

        @Test
        void rejoinWithAnUnknownTokenOrForAnotherRoomIsNotAuthorized() {
            CreatedRoom a = createRoom();
            CreatedRoom b = createRoom();
            JoinedPlayer joined = ok(service.join(a.pin(), "Alice", CLIENT));
            assertThat(service.rejoin(a.pin(), "y".repeat(32))).isEqualTo(Result.err(ErrorCode.NOT_AUTHORIZED));
            assertThat(service.rejoin(b.pin(), joined.sessionToken())).isEqualTo(Result.err(ErrorCode.NOT_AUTHORIZED));
        }

        @Test
        void setConnectedForAnUnknownPlayerIsInvalidPayload() {
            CreatedRoom created = createRoom();
            assertThat(service.setConnected(created.pin(), "ghost", false, 1)).isEqualTo(Result.err(ErrorCode.INVALID_PAYLOAD));
        }
    }

    @Nested
    class Kick {

        @Test
        void publishesPlayerRemovedThenRoomChangedAndRevokesTheSession() {
            CreatedRoom created = createRoom();
            JoinedPlayer mallory = ok(service.join(created.pin(), "Mallory", CLIENT));
            int before = published.size();

            ok(service.kick(created.pin(), created.hostToken(), mallory.playerId()));

            List<RoomEvent> after = eventsAfter(before);
            assertThat(after).hasSize(2);
            assertThat(after.get(0)).isEqualTo(new PlayerRemoved(created.pin(), mallory.playerId(), RemovalReason.KICKED));
            assertThat(after.get(1)).isInstanceOf(RoomChanged.class);
            assertThat(room(created.pin()).hasPlayer(mallory.playerId())).isFalse();
            assertThat(service.rejoin(created.pin(), mallory.sessionToken())).isEqualTo(Result.err(ErrorCode.NOT_AUTHORIZED));
        }

        @Test
        void aRefusedKickPublishesNothing() {
            CreatedRoom created = createRoom();
            int before = published.size();
            assertThat(service.kick(created.pin(), created.hostToken(), "ghost")).isEqualTo(Result.err(ErrorCode.INVALID_PAYLOAD));
            assertThat(published).hasSize(before);
        }
    }

    @Nested
    class Deadlines {

        private CreatedRoom startedRoom(String... nicknames) {
            CreatedRoom created = createRoom();
            for (String nickname : nicknames) {
                ok(service.join(created.pin(), nickname, CLIENT));
            }
            ok(service.start(created.pin(), created.hostToken()));
            return created;
        }

        @Test
        void startSchedulesTheRoundDeadline() {
            CreatedRoom created = startedRoom("Alice");
            Instant deadline = room(created.pin()).roundDeadline().orElseThrow();
            assertThat(deadline).isEqualTo(TestQuizzes.START.plusSeconds(10)
                    .plus(LatencyCompensation.LATE_GRACE).plus(LatencyCompensation.MAX));
            assertThat(deadlines.due(deadline.minusMillis(1))).isEmpty();
            assertThat(deadlines.due(deadline)).containsExactly(created.pin());
        }

        @Test
        void onDeadlineClosesTheRoundAndPublishes() {
            CreatedRoom created = startedRoom("Alice", "Bob");
            clock.advance(Duration.ofSeconds(11));
            int before = published.size();
            ok(service.onDeadline(created.pin()));
            assertThat(room(created.pin()).phase()).isEqualTo(Phase.REVEAL);
            assertThat(eventsAfter(before)).singleElement().isInstanceOf(RoomChanged.class);
            assertThat(deadlines.due(clock.instant().plusSeconds(3600))).isEmpty();
        }

        @Test
        void anEarlyDeadlineEventChangesNothingButKeepsTheRealDeadlineScheduled() {
            CreatedRoom created = startedRoom("Alice");
            Instant deadline = room(created.pin()).roundDeadline().orElseThrow();
            assertThat(deadlines.due(deadline)).containsExactly(created.pin()); // claimed by a poller ...
            int before = published.size();
            ok(service.onDeadline(created.pin())); // ... that runs too early (clock skew)
            assertThat(room(created.pin()).phase()).isEqualTo(Phase.QUESTION);
            assertThat(published).hasSize(before);
            assertThat(deadlines.due(deadline)).containsExactly(created.pin());
        }

        @Test
        void anAutoRevealCancelsTheDeadline() {
            CreatedRoom created = startedRoom("Alice");
            String alice = room(created.pin()).hostView().players().getFirst().id();
            ok(service.answer(created.pin(), alice, 0, 1, Duration.ZERO));
            assertThat(room(created.pin()).phase()).isEqualTo(Phase.REVEAL);
            assertThat(deadlines.due(clock.instant().plusSeconds(3600))).isEmpty();
        }

        @Test
        void theNextQuestionSchedulesItsOwnDeadline() {
            CreatedRoom created = startedRoom("Alice");
            ok(next(created.pin(), created.hostToken())); // reveal
            ok(next(created.pin(), created.hostToken())); // leaderboard
            clock.advance(Duration.ofSeconds(5));
            ok(next(created.pin(), created.hostToken())); // question 1, 20 s
            Instant expected = clock.instant().plusSeconds(20)
                    .plus(LatencyCompensation.LATE_GRACE).plus(LatencyCompensation.MAX);
            assertThat(deadlines.due(expected.minusMillis(1))).isEmpty();
            assertThat(deadlines.due(expected)).containsExactly(created.pin());
        }
    }

    @Nested
    class WholeGame {

        @Test
        void scoresSurviveTheStoreBetweenEveryCommand() {
            CreatedRoom created = createRoom();
            String pin = created.pin();
            String host = created.hostToken();
            String alice = ok(service.join(pin, "Alice", CLIENT)).playerId();
            String bob = ok(service.join(pin, "Bob", CLIENT)).playerId();
            ok(service.start(pin, host));
            clock.advance(Duration.ofSeconds(5));
            ok(service.answer(pin, alice, 0, 1, Duration.ZERO)); // 750
            ok(service.answer(pin, bob, 0, 0, Duration.ZERO)); // wrong -> auto reveal
            ok(next(pin, host));
            ok(next(pin, host)); // Q1
            ok(service.answer(pin, alice, 1, 0, Duration.ZERO)); // 1000 + streak 100
            ok(next(pin, host)); // reveal
            ok(next(pin, host));
            ok(next(pin, host)); // Q2
            ok(next(pin, host)); // reveal
            ok(next(pin, host)); // finished

            GameRoom finished = room(pin);
            assertThat(finished.phase()).isEqualTo(Phase.FINISHED);
            assertThat(finished.playerView(alice).score()).isEqualTo(750 + 1100);
            assertThat(finished.playerView(bob).score()).isZero();
            assertThat(finished.analytics()).isPresent();
            assertThat(service.answer(pin, alice, 2, 0, Duration.ZERO)).isEqualTo(Result.err(ErrorCode.INVALID_STATE));
        }

        @Test
        void everyPublishedSnapshotIsTheStoredOne() {
            CreatedRoom created = createRoom();
            ok(service.join(created.pin(), "Alice", CLIENT));
            RoomChanged last = (RoomChanged) published.getLast();
            assertThat(last.snapshot()).isEqualTo(store.load(created.pin()).orElseThrow());
        }
    }

    @Nested
    class Infrastructure {

        private final RoomLock busyLock = new RoomLock() {
            @Override
            public <T> T withLock(String pin, Supplier<T> action) {
                throw new RoomBusyException(pin);
            }
        };

        @Test
        void aBusyRoomLockIsTheRetryableRoomBusyForEveryCommand() {
            CreatedRoom created = createRoom(); // the host token lives in the shared registry
            GameService svc = service(new ScriptedRandom(), busyLock, new InMemoryJoinRateLimiter(clock));
            String pin = created.pin();
            String host = created.hostToken();
            assertThat(svc.createRoom(QUIZ_ID, Optional.empty(), CLIENT)).isEqualTo(Result.err(ErrorCode.ROOM_BUSY));
            assertThat(svc.join(pin, "Alice", CLIENT)).isEqualTo(Result.err(ErrorCode.ROOM_BUSY));
            assertThat(svc.start(pin, host)).isEqualTo(Result.err(ErrorCode.ROOM_BUSY));
            assertThat(svc.next(pin, host, Phase.QUESTION, 0)).isEqualTo(Result.err(ErrorCode.ROOM_BUSY));
            assertThat(svc.kick(pin, host, "id-1")).isEqualTo(Result.err(ErrorCode.ROOM_BUSY));
            assertThat(svc.answer(pin, "id-1", 0, 0, Duration.ZERO)).isEqualTo(Result.err(ErrorCode.ROOM_BUSY));
            assertThat(svc.setConnected(pin, "id-1", false, 1)).isEqualTo(Result.err(ErrorCode.ROOM_BUSY));
            assertThat(svc.onDeadline(pin)).isEqualTo(Result.err(ErrorCode.ROOM_BUSY));
        }

        @Test
        void exhaustingThePinSpaceAttemptsIsInternal() {
            store.save(GameRoom.create("100000", TestQuizzes.sample(), clock, () -> "id", 10).snapshot());
            RandomGenerator alwaysTheSame = new RandomGenerator() {
                @Override
                public int nextInt(int bound) {
                    return 100_000;
                }

                @Override
                public long nextLong() {
                    throw new UnsupportedOperationException();
                }
            };
            GameService svc = service(alwaysTheSame, new InMemoryRoomLock(), new InMemoryJoinRateLimiter(clock));
            assertThat(svc.createRoom(QUIZ_ID, Optional.empty(), CLIENT)).isEqualTo(Result.err(ErrorCode.INTERNAL));
        }
    }
}
