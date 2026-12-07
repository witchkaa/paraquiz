package dev.paraquiz.adapter.in.scheduler;

import static org.assertj.core.api.Assertions.assertThat;

import dev.paraquiz.adapter.out.memory.InMemoryDeadlineScheduler;
import dev.paraquiz.application.port.in.CreatedRoom;
import dev.paraquiz.application.port.in.GameCommands;
import dev.paraquiz.application.port.in.JoinedPlayer;
import dev.paraquiz.domain.ErrorCode;
import dev.paraquiz.domain.FakeClock;
import dev.paraquiz.domain.Phase;
import dev.paraquiz.domain.Result;
import dev.paraquiz.domain.Unit;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class DeadlinePollerTest {

    private final FakeClock clock = new FakeClock();
    private final InMemoryDeadlineScheduler deadlines = new InMemoryDeadlineScheduler();
    private final List<String> ticked = new ArrayList<>();

    private final GameCommands game = new GameCommands() {
        @Override
        public Result<Unit> onDeadline(String pin) {
            ticked.add(pin);
            if (pin.equals("000002")) {
                throw new IllegalStateException("broken room");
            }
            return Result.ok();
        }

        @Override
        public Result<CreatedRoom> createRoom(String quizId) {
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
        public Result<String> rejoin(String pin, String sessionToken) {
            return Result.err(ErrorCode.INTERNAL);
        }

        @Override
        public Result<Unit> answer(
                String pin, String playerId, int questionIndex, int choiceIndex, Duration compensation) {
            return Result.err(ErrorCode.INTERNAL);
        }

        @Override
        public Result<Unit> setConnected(String pin, String playerId, boolean connected) {
            return Result.err(ErrorCode.INTERNAL);
        }
    };

    private final DeadlinePoller poller = new DeadlinePoller(deadlines, game, clock);

    @Test
    void ticksOnlyDuePinsOnceAndSurvivesABrokenRoom() {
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
        assertThat(ticked).containsExactlyInAnyOrder("000001", "000002", "000003");
    }
}
