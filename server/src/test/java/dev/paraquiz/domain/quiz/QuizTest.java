package dev.paraquiz.domain.quiz;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.paraquiz.domain.TestQuizzes;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class QuizTest {

    private static List<String> choices(int n) {
        return IntStream.range(0, n).mapToObj(i -> "c" + i).toList();
    }

    @Nested
    class FR2Question {

        @Test
        void acceptsTwoToFourChoices() {
            for (int n = 2; n <= 4; n++) {
                int count = n;
                assertThatCode(() -> new Question("Q?", choices(count), 0, 10)).doesNotThrowAnyException();
            }
        }

        @Test
        void rejectsFewerThanTwoOrMoreThanFourChoices() {
            assertThatThrownBy(() -> new Question("Q?", choices(1), 0, 10)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new Question("Q?", choices(5), 0, 10)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new Question("Q?", List.of(), 0, 10)).isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        void correctIndexMustPointAtAChoice() {
            assertThatCode(() -> new Question("Q?", choices(3), 2, 10)).doesNotThrowAnyException();
            assertThatThrownBy(() -> new Question("Q?", choices(3), 3, 10)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new Question("Q?", choices(3), -1, 10)).isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        void timeLimitIsFiveToOneHundredTwentySeconds() {
            assertThatCode(() -> new Question("Q?", choices(2), 0, 5)).doesNotThrowAnyException();
            assertThatCode(() -> new Question("Q?", choices(2), 0, 120)).doesNotThrowAnyException();
            assertThatThrownBy(() -> new Question("Q?", choices(2), 0, 4)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new Question("Q?", choices(2), 0, 121)).isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        void copiesTheChoicesDefensively() {
            List<String> source = new ArrayList<>(choices(3));
            Question question = new Question("Q?", source, 0, 10);
            source.add("sneaky");
            assertThat(question.choices()).containsExactly("c0", "c1", "c2");
            assertThatThrownBy(() -> question.choices().add("x")).isInstanceOf(UnsupportedOperationException.class);
        }
    }

    @Nested
    class FR2Quiz {

        private final Question question = new Question("Q?", choices(2), 0, 10);

        @Test
        void acceptsOneToFiftyQuestions() {
            assertThatCode(() -> new Quiz("id", "t", List.of(question), TestQuizzes.CREATED_AT)).doesNotThrowAnyException();
            assertThatCode(() -> TestQuizzes.of(50)).doesNotThrowAnyException();
        }

        @Test
        void rejectsNoQuestionsAndMoreThanFifty() {
            assertThatThrownBy(() -> new Quiz("id", "t", List.of(), Instant.EPOCH)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> TestQuizzes.of(51)).isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        void copiesTheQuestionsDefensively() {
            List<Question> source = new ArrayList<>(List.of(question));
            Quiz quiz = new Quiz("id", "t", source, Instant.EPOCH);
            source.add(question);
            assertThat(quiz.questions()).hasSize(1);
        }
    }
}
