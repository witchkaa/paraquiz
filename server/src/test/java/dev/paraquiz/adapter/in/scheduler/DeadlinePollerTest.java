package dev.paraquiz.adapter.in.scheduler;

import static org.assertj.core.api.Assertions.assertThat;

import dev.paraquiz.adapter.out.memory.InMemoryDeadlineScheduler;
import dev.paraquiz.application.port.in.CreatedRoom;
import dev.paraquiz.application.port.in.GameCommands;
import dev.paraquiz.application.port.in.JoinedPlayer;
import dev.paraquiz.application.port.in.RejoinedPlayer;
import dev.paraquiz.domain.ErrorCode;
import dev.paraquiz.domain.FakeClock;
import dev.paraquiz.domain.Phase;
import dev.paraquiz.domain.Result;
import dev.paraquiz.domain.Unit;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class DeadlinePollerTest {

    private final FakeClock clock = new FakeClock();
    private final InMemoryDeadlineScheduler deadlines = new InMemoryDeadlineScheduler();
    private final List<String> ticked = new ArrayList<>();

    /** What onDeadline answers per PIN; ok when absent. A queued exception is thrown instead. */
    private final Map<String, Deque<Object>> outcomes = new HashMap<>();

    private void willAnswer(String pin, Object... results) {
        outcomes.computeIfAbsent(pin, p -> new ArrayDeque<>()).addAll(List.of(results));
    }

    private final GameCommands game = new GameCommands() {
        @Override
        public Result<Unit> onDeadline(String pin) {
            ticked.add(pin);
            Object next = outcomes.getOrDefault(pin, new ArrayDeque<>()).poll();
            if (next instanceof RuntimeException failure) {
                throw failure;
            }
            return next instanceof ErrorCode code ? Result.err(code) : Result.ok();
        }

        @Override
        public Result<CreatedRoom> createRoom(String quizId, Optional<String> hostKey, String clientKey) {
            return Result.err(ErrorCode.INTERNAL);
        }

        @Override
        public Result<Unit> resumeHost(String pin, String hostToken) {
            return Result.err(ErrorCode.INTERNAL);
        }

        @Override
        public Result<Unit> start(String pin, String hostToken) {
            return Result.err(ErrorCode.INTERNAL);
        }

        @Override
        public Result<Unit> next(String pin, String hostToken, Phase expectedPhase, int expectedQuestionIndex) {
            return Result.err(ErrorCode.INTERNAL);
        }

        @Override
        public Result<Unit> kick(String pin, String hostToken, String playerId) {
            return Result.err(ErrorCode.INTERNAL);
        }

        @Override
        public Result<JoinedPlayer> join(String pin, String nickname, String clientKey) {
            return Result.err(ErrorCode.INTERNAL);
        }

        @Override
        public Result<RejoinedPlayer> rejoin(String pin, String sessionToken) {
            return Result.err(ErrorCode.INTERNAL);
        }

        @Override
        public Result<Unit> answer(
                String pin, String playerId, int questionIndex, int choiceIndex, Duration compensation) {
            return Result.err(ErrorCode.INTERNAL);
        }

        @Override
        public Result<Unit> setConnected(String pin, String playerId, boolean connected, long epoch) {
            return Result.err(ErrorCode.INTERNAL);
        }
    };

    private final DeadlinePoller poller = new DeadlinePoller(deadlines, game, clock);

    @Test
    void ticksOnlyDuePinsOnceAndSurvivesABrokenRoom() {
        willAnswer("000002", new IllegalStateException("broken room"));
        deadlines.schedule("000001", clock.instant().plusMillis(100));
        deadlines.schedule("000002", clock.instant().plusMillis(100));
        deadlines.schedule("000003", clock.instant().plusMillis(500));

        poller.poll();
        assertThat(ticked).isEmpty();

        clock.advanceMillis(100);
        poller.poll();
        assertThat(ticked).containsExactlyInAnyOrder("000001", "000002");

        poller.poll();
        assertThat(ticked).hasSize(2);

        clock.advanceMillis(400);
        poller.poll();
        // 000002 failed, so it was re-armed (review R7) and is tried again together with 000003
        assertThat(ticked).containsExactlyInAnyOrder("000001", "000002", "000002", "000003");
    }

    /** Review R7: a tick that did not run must not lose the deadline, the claim already removed it. */
    @Nested
    class FR11RetryWhenTheTickDidNotRun {

        @ParameterizedTest
        @EnumSource(value = ErrorCode.class, names = {"ROOM_BUSY", "INTERNAL"})
        void aRetryableErrorReArmsTheDeadline250MsLater(ErrorCode code) {
            willAnswer("000001", code);
            deadlines.schedule("000001", clock.instant());

            poller.poll();
            assertThat(ticked).containsExactly("000001");
            assertThat(deadlines.due(clock.instant().plus(DeadlinePoller.RETRY_DELAY).minusMillis(1))).isEmpty();

            clock.advance(DeadlinePoller.RETRY_DELAY);
            poller.poll();
            assertThat(ticked).containsExactly("000001", "000001");
            poller.poll();
            assertThat(ticked).hasSize(2); // succeeded: not re-armed again
        }

        @Test
        void anExceptionReArmsTheDeadline() {
            willAnswer("000001", new IllegalStateException("redis down"));
            deadlines.schedule("000001", clock.instant());
            poller.poll();
            clock.advance(DeadlinePoller.RETRY_DELAY);
            poller.poll();
            assertThat(ticked).containsExactly("000001", "000001");
        }

        @Test
        void aRoomThatIsGoneIsNotRetried() {
            willAnswer("000001", ErrorCode.ROOM_NOT_FOUND);
            deadlines.schedule("000001", clock.instant());
            poller.poll();
            clock.advanceMillis(10_000);
            poller.poll();
            assertThat(ticked).containsExactly("000001");
        }
    }
}
