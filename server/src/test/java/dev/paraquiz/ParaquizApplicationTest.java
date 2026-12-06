package dev.paraquiz;

import dev.paraquiz.adapter.out.file.FileQuizRepository;
import dev.paraquiz.application.port.out.QuizRepository;
import static org.assertj.core.api.Assertions.assertThat;

import dev.paraquiz.adapter.out.memory.InMemoryRoomStore;
import dev.paraquiz.application.port.in.GameCommands;
import dev.paraquiz.application.port.in.QuizQueries;
import dev.paraquiz.application.port.out.RoomStore;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class ParaquizApplicationTest {

    @Autowired
    GameCommands gameCommands;

    @Autowired
    QuizQueries quizQueries;

    @Autowired
    RoomStore roomStore;

    @Autowired
    QuizRepository quizRepository;

    @Test
    void contextLoads() {}

    @Test
    void quizzesAreStoredInFilesInEveryProfileAndTheSampleIsSeeded() {
        assertThat(quizRepository).isInstanceOf(FileQuizRepository.class);
        assertThat(quizRepository.findById("web-basics")).isPresent();
    }

    @Test
    void theDefaultMemoryProfileWiresTheUseCasesToTheInMemoryAdapters() {
        assertThat(gameCommands).isNotNull();
        assertThat(quizQueries).isNotNull();
        assertThat(roomStore).isInstanceOf(InMemoryRoomStore.class);
    }
}
