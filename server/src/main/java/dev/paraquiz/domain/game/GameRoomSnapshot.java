package dev.paraquiz.domain.game;

import dev.paraquiz.domain.Phase;
import dev.paraquiz.domain.quiz.Quiz;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Everything a {@link GameRoom} knows, as an immutable value (NFR-9, ADR-0011).
 *
 * <p>Why it exists: with stateless instances the room lives in Redis between commands. Every command is
 * {@code restore(load()) -> command -> save(snapshot())}, so this record must capture ALL state, including what the
 * views derive later (per-question answer history for analytics, effective response times for scoring) and the
 * {@code version} used to detect changes. {@code GameRoom.restore(room.snapshot())} behaves exactly like {@code room}.
 *
 * @param pin the room PIN
 * @param quiz the quiz being played (copied at creation, so editing the quiz does not affect a running game)
 * @param maxPlayers lobby capacity
 * @param phase current phase
 * @param questionIndex current question, {@code -1} before the first one
 * @param questionStartedAt when the current question started; empty before the first one
 * @param version incremented on every successful state change
 * @param players players in join order
 */
public record GameRoomSnapshot(
        String pin,
        Quiz quiz,
        int maxPlayers,
        Phase phase,
        int questionIndex,
        Optional<Instant> questionStartedAt,
        long version,
        List<PlayerSnapshot> players) {

    public GameRoomSnapshot {
        Objects.requireNonNull(pin, "pin");
        Objects.requireNonNull(quiz, "quiz");
        Objects.requireNonNull(phase, "phase");
        Objects.requireNonNull(questionStartedAt, "questionStartedAt");
        players = List.copyOf(players);
        if (questionIndex < -1 || questionIndex >= quiz.questions().size()) {
            throw new IllegalArgumentException("questionIndex out of range: " + questionIndex);
        }
        if ((phase == Phase.LOBBY) != (questionIndex == -1) || (questionIndex == -1) == questionStartedAt.isPresent()) {
            throw new IllegalArgumentException("inconsistent phase/questionIndex/questionStartedAt");
        }
    }

    /**
     * One player's state.
     *
     * @param score accumulated points of all closed rounds
     * @param streak consecutive correct answers up to the last closed round
     * @param epoch connection epoch, incremented on every rejoin (see {@code GameRoom.epochOf})
     * @param answers accepted answers by question index (the history ItemAnalysis needs)
     */
    public record PlayerSnapshot(
            String id,
            String nickname,
            int score,
            int streak,
            boolean connected,
            long epoch,
            Map<Integer, AnswerSnapshot> answers) {

        public PlayerSnapshot {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(nickname, "nickname");
            answers = Map.copyOf(answers);
        }
    }

    /**
     * An accepted answer.
     *
     * @param choiceIndex the picked choice
     * @param elapsedMs the effective (latency-compensated, clamped) response time the score is based on
     */
    public record AnswerSnapshot(int choiceIndex, long elapsedMs) {}
}
