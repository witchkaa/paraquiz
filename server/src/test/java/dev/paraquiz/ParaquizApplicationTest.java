package dev.paraquiz;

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

    @Test
    void contextLoads() {}

    @Test
    void theDefaultMemoryProfileWiresTheUseCasesToTheInMemoryAdapters() {
        assertThat(gameCommands).isNotNull();
        assertThat(quizQueries).isNotNull();
        assertThat(roomStore).isInstanceOf(InMemoryRoomStore.class);
    }
}
