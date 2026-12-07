package dev.paraquiz.application;

import static org.assertj.core.api.Assertions.assertThat;

import dev.paraquiz.adapter.out.memory.InMemoryQuizRepository;
import dev.paraquiz.domain.ErrorCode;
import dev.paraquiz.domain.FakeClock;
import dev.paraquiz.domain.Result;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** ADR-0017: the optional host key. */
class HostKeyTest {

    private static final String IP = "203.0.113.7";

    @Nested
    class Disabled {

        @Test
        void blankOrMissingConfigurationAdmitsEveryone() {
            for (HostKey key : List.of(HostKey.disabled(), HostKey.of(""), HostKey.of("   "), HostKey.of(null))) {
                assertThat(key.isEnabled()).isFalse();
                assertThat(key.admits(Optional.empty())).isTrue();
                assertThat(key.admits(Optional.of("anything"))).isTrue();
            }
        }
    }

    @Nested
    class Enabled {

        private final HostKey key = HostKey.of("correct horse battery staple");

        @Test
        void admitsOnlyTheExactKey() {
            assertThat(key.isEnabled()).isTrue();
            assertThat(key.admits(Optional.of("correct horse battery staple"))).isTrue();
            assertThat(key.admits(Optional.empty())).isFalse();
            assertThat(key.admits(Optional.of(""))).isFalse();
            assertThat(key.admits(Optional.of("correct horse battery stapl"))).isFalse();
            assertThat(key.admits(Optional.of("Correct horse battery staple"))).isFalse();
        }

        @Test
        void neverPrintsTheKey() {
            assertThat(key.toString()).doesNotContain("horse");
        }

        @Test
        void guardsQuizCreation() {
            var quizzes = new QuizService(
                    new InMemoryQuizRepository(List.of()), new FakeClock(), () -> "id", key, client -> true);
            assertThat(quizzes.admitCreation(Optional.empty(), IP)).isEqualTo(Result.err(ErrorCode.NOT_AUTHORIZED));
            assertThat(quizzes.admitCreation(Optional.of("wrong"), IP)).isEqualTo(Result.err(ErrorCode.NOT_AUTHORIZED));
            assertThat(quizzes.admitCreation(Optional.of("correct horse battery staple"), IP)).isEqualTo(Result.ok());
        }
    }

    /** Review R4: quiz creation has a per-client budget, also when the key is wrong. */
    @Nested
    class QuizCreationRateLimit {

        @Test
        void countsEveryAttemptPerClient() {
            FakeClock clock = new FakeClock();
            var quizzes = new QuizService(new InMemoryQuizRepository(List.of()), clock, () -> "id", HostKey.of("k"),
                    new dev.paraquiz.adapter.out.memory.InMemoryJoinRateLimiter(clock, 2, java.time.Duration.ofMinutes(1)));
            assertThat(quizzes.admitCreation(Optional.of("guess"), IP)).isEqualTo(Result.err(ErrorCode.NOT_AUTHORIZED));
            assertThat(quizzes.admitCreation(Optional.of("k"), IP)).isEqualTo(Result.ok());
            assertThat(quizzes.admitCreation(Optional.of("k"), IP)).isEqualTo(Result.err(ErrorCode.RATE_LIMITED));
            assertThat(quizzes.admitCreation(Optional.of("k"), "198.51.100.1")).isEqualTo(Result.ok());
        }
    }
}
