package dev.paraquiz.domain;

import static org.assertj.core.api.Assertions.assertThat;

import dev.paraquiz.domain.game.GameRoom;
import dev.paraquiz.domain.quiz.Quiz;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/** Builders and shortcuts for driving a {@link GameRoom} in tests. Player indexes are join order (0-based). */
public final class TestGames {

    public static final String PIN = "123456";

    private TestGames() {}

    /** A room plus its fake clock and the ids of the players joined by the builder, in join order. */
    public record Game(GameRoom room, FakeClock clock, List<String> ids) {

        public String id(int player) {
            return ids.get(player);
        }

        public Result<Unit> answer(int player, int questionIndex, int choice) {
            return room.answer(id(player), questionIndex, choice, Duration.ZERO);
        }

        public Result<Unit> answer(int player, int questionIndex, int choice, Duration compensation) {
            return room.answer(id(player), questionIndex, choice, compensation);
        }

        public void answerOk(int player, int questionIndex, int choice) {
            ok(answer(player, questionIndex, choice));
        }

        public void answerOk(int player, int questionIndex, int choice, Duration compensation) {
            ok(answer(player, questionIndex, choice, compensation));
        }

        /** host:next for the screen the host sees now (the current phase and question). */
        public Result<Unit> next() {
            return room.next(room.phase(), room.questionIndex());
        }

        public void nextOk() {
            ok(next());
        }

        /** reveal -> leaderboard -> next question (two host:next presses). */
        public void nextQuestion() {
            nextOk();
            nextOk();
        }

        public void advance(Duration duration) {
            clock.advance(duration);
        }

        public void advanceMillis(long millis) {
            clock.advanceMillis(millis);
        }

        /** Moves the clock exactly to {@code roundDeadline()} of the running round. */
        public void advanceToDeadline() {
            clock.advance(Duration.between(clock.instant(), room.roundDeadline().orElseThrow()));
        }

        public PlayerViewHolder player(int player) {
            return new PlayerViewHolder(room, id(player));
        }
    }

    /** Tiny convenience so tests can write {@code game.player(0).view()}. */
    public record PlayerViewHolder(GameRoom room, String playerId) {
        public dev.paraquiz.domain.view.PlayerView view() {
            return room.playerView(playerId);
        }
    }

    public static Builder builder() {
        return new Builder();
    }

    /** Lobby with the given nicknames joined. */
    public static Game lobby(String... nicknames) {
        return builder().players(nicknames).build();
    }

    /** Game with Alice and Bob and the first question of the sample quiz running. */
    public static Game started() {
        return started(TestQuizzes.sample(), "Alice", "Bob");
    }

    public static Game started(String... nicknames) {
        return started(TestQuizzes.sample(), nicknames);
    }

    public static Game started(Quiz quiz, String... nicknames) {
        Game game = builder().quiz(quiz).players(nicknames).build();
        ok(game.room().start());
        return game;
    }

    public static Supplier<String> sequentialIds() {
        AtomicInteger counter = new AtomicInteger();
        return () -> "id-" + counter.incrementAndGet();
    }

    public static <T> T ok(Result<T> result) {
        assertThat(result.isOk()).as("expected an ok result but got %s", result).isTrue();
        return result.orElseThrow();
    }

    public static final class Builder {
        private Quiz quiz = TestQuizzes.sample();
        private int maxPlayers = 1000;
        private String pin = PIN;
        private final List<String> players = new ArrayList<>();

        public Builder quiz(Quiz quiz) {
            this.quiz = quiz;
            return this;
        }

        public Builder maxPlayers(int maxPlayers) {
            this.maxPlayers = maxPlayers;
            return this;
        }

        public Builder pin(String pin) {
            this.pin = pin;
            return this;
        }

        public Builder players(String... nicknames) {
            players.addAll(List.of(nicknames));
            return this;
        }

        /** Creates the room with a fake clock and sequential ids ({@code id-1}, {@code id-2}, ...). */
        public Game build() {
            FakeClock clock = new FakeClock();
            GameRoom room = GameRoom.create(pin, quiz, clock, sequentialIds(), maxPlayers);
            List<String> ids = players.stream().map(nick -> ok(room.join(nick))).toList();
            return new Game(room, clock, ids);
        }
    }
}
