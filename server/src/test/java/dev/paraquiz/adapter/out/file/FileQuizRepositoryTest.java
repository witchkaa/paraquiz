package dev.paraquiz.adapter.out.file;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.paraquiz.adapter.in.ws.json.ContractSchemas;
import dev.paraquiz.adapter.in.ws.json.WireJson;
import dev.paraquiz.domain.quiz.Question;
import dev.paraquiz.domain.quiz.Quiz;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

/** FR-3: quizzes survive a restart as JSON files. */
class FileQuizRepositoryTest {

    private static final JsonMapper JSON = WireJson.mapper();
    private static final List<String> SEEDS = ClasspathSeeds.load("classpath*:seed/*.json");

    @TempDir
    Path dir;

    private static Quiz quiz(String id, Instant createdAt) {
        return new Quiz(id, "Quiz " + id, List.of(new Question("Q?", List.of("a", "b"), 1, 10)), createdAt);
    }

    private FileQuizRepository repository(List<String> seeds) {
        return new FileQuizRepository(dir, JSON, seeds);
    }

    @Nested
    class Persistence {

        @Test
        void aSavedQuizIsFoundByANewInstanceOnTheSameDirectory() {
            Quiz saved = repository(List.of()).save(quiz("q1", Instant.parse("2026-01-02T03:04:05.678Z")));
            FileQuizRepository reopened = repository(List.of());
            assertThat(reopened.findById("q1")).contains(saved);
            assertThat(reopened.findAll()).containsExactly(saved);
        }

        @Test
        void findAllIsOldestFirst() {
            FileQuizRepository repo = repository(List.of());
            repo.save(quiz("b", Instant.parse("2026-01-02T00:00:00Z")));
            repo.save(quiz("a", Instant.parse("2026-01-03T00:00:00Z")));
            repo.save(quiz("c", Instant.parse("2026-01-01T00:00:00Z")));
            assertThat(repo.findAll()).extracting(Quiz::id).containsExactly("c", "b", "a");
        }

        @Test
        void savingAgainReplacesAndLeavesNoTemporaryFiles() throws IOException {
            FileQuizRepository repo = repository(List.of());
            repo.save(quiz("q1", Instant.EPOCH));
            Quiz renamed = new Quiz("q1", "Renamed", quiz("q1", Instant.EPOCH).questions(), Instant.EPOCH);
            repo.save(renamed);
            assertThat(repo.findById("q1")).contains(renamed);
            try (Stream<Path> files = Files.list(dir)) {
                assertThat(files.map(p -> p.getFileName().toString())).containsExactly("q1.json");
            }
        }

        @Test
        void theFileIsTheContractQuizShape() throws IOException {
            repository(List.of()).save(quiz("q1", Instant.parse("2026-01-02T03:04:05Z")));
            var json = JSON.readTree(Files.readString(dir.resolve("q1.json")));
            assertThat(new ContractSchemas().validate("rest/quiz.json", json)).isEmpty();
            assertThat(json.get("createdAt").stringValue()).isEqualTo("2026-01-02T03:04:05.000Z");
        }
    }

    @Nested
    class Robustness {

        @Test
        void unsafeIdsAreUnknownAndCannotEscapeTheDirectory() throws IOException {
            Files.writeString(dir.getParent().resolve("secret.json"), "{}");
            FileQuizRepository repo = repository(List.of());
            assertThat(repo.findById("../secret")).isEmpty();
            assertThat(repo.findById("a/b")).isEmpty();
            assertThat(repo.findById("")).isEmpty();
            assertThatThrownBy(() -> repo.save(quiz("../x", Instant.EPOCH))).isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        void aCorruptFileIsSkippedNotFatal() throws IOException {
            FileQuizRepository repo = repository(List.of());
            repo.save(quiz("good", Instant.EPOCH));
            Files.writeString(dir.resolve("broken.json"), "{ not json");
            Files.writeString(dir.resolve("invalid.json"), """
                    {"id":"invalid","title":"T","createdAt":"2026-01-01T00:00:00Z",
                     "questions":[{"text":"Q","choices":["a","b"],"correctIndex":5,"timeLimitSec":10}]}""");
            assertThat(repo.findAll()).extracting(Quiz::id).containsExactly("good");
            assertThat(repo.findById("broken")).isEmpty();
            assertThat(repo.findById("invalid")).isEmpty();
        }

        @Test
        void aFileWhoseIdDiffersFromItsNameIsNotFoundUnderTheName() throws IOException {
            repository(List.of()).save(quiz("real", Instant.EPOCH));
            Files.copy(dir.resolve("real.json"), dir.resolve("alias.json"));
            assertThat(repository(List.of()).findById("alias")).isEmpty();
        }
    }

    @Nested
    class Seeding {

        @Test
        void anEmptyDirectoryIsSeededFromTheClasspath() {
            assertThat(SEEDS).isNotEmpty();
            FileQuizRepository repo = repository(SEEDS);
            assertThat(repo.findById("web-basics")).hasValueSatisfying(q -> assertThat(q.questions()).isNotEmpty());
        }

        @Test
        void aDirectoryWithQuizzesIsNotSeededAgain() {
            repository(List.of()).save(quiz("mine", Instant.EPOCH));
            assertThat(repository(SEEDS).findAll()).extracting(Quiz::id).containsExactly("mine");
        }
    }
}
