package dev.paraquiz.config;

import static dev.paraquiz.domain.TestGames.ok;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.redis.testcontainers.RedisContainer;
import dev.paraquiz.adapter.out.memory.InMemoryQuizRepository;
import dev.paraquiz.adapter.out.redis.RedisDeadlineScheduler;
import dev.paraquiz.adapter.out.redis.RedisJoinRateLimiter;
import dev.paraquiz.adapter.out.redis.RedisRoomEventBus;
import dev.paraquiz.adapter.out.redis.RedisRoomLock;
import dev.paraquiz.adapter.out.redis.RedisRoomStore;
import dev.paraquiz.adapter.out.redis.RedisTestSupport;
import dev.paraquiz.adapter.out.redis.RedisTokenRegistry;
import dev.paraquiz.application.RoomInfrastructure;
import dev.paraquiz.application.port.in.CreatedRoom;
import dev.paraquiz.application.port.in.GameCommands;
import dev.paraquiz.application.port.out.QuizRepository;
import dev.paraquiz.application.port.out.RoomEvent;
import dev.paraquiz.domain.Phase;
import dev.paraquiz.domain.TestQuizzes;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** The {@code redis} profile wires every port to its Redis adapter and a game runs through Spring's beans. */
@SpringBootTest
@ActiveProfiles("redis")
@Testcontainers
class RedisAdaptersConfigTest {

    @Container
    static final RedisContainer REDIS = RedisTestSupport.container();

    @DynamicPropertySource
    static void redis(DynamicPropertyRegistry registry) {
        registry.add("spring.data.redis.host", REDIS::getRedisHost);
        registry.add("spring.data.redis.port", REDIS::getRedisPort);
        registry.add("paraquiz.data-dir", () -> System.getProperty("java.io.tmpdir") + "/paraquiz-redis-config-test");
    }

    /**
     * The file-based quiz repository is profile-independent; this test pins a known quiz in memory instead.
     * {@code @Primary} because QuizStorageConfig also defines one (both branches were built in parallel).
     */
    @TestConfiguration(proxyBeanMethods = false)
    static class Quizzes {
        @Bean
        @Primary
        QuizRepository testQuizRepository() {
            return new InMemoryQuizRepository(List.of(TestQuizzes.sample()));
        }
    }

    @Autowired
    RoomInfrastructure rooms;

    @Autowired
    GameCommands game;

    @Autowired
    StringRedisTemplate redis;

    @Test
    void everyPortIsBackedByRedis() {
        assertThat(rooms.store()).isInstanceOf(RedisRoomStore.class);
        assertThat(rooms.lock()).isInstanceOf(RedisRoomLock.class);
        assertThat(rooms.events()).isInstanceOf(RedisRoomEventBus.class);
        assertThat(rooms.deadlines()).isInstanceOf(RedisDeadlineScheduler.class);
        assertThat(rooms.tokens()).isInstanceOf(RedisTokenRegistry.class);
        assertThat(rooms.joinLimiter()).isInstanceOf(RedisJoinRateLimiter.class);
    }

    @Test
    void aGameStartsThroughTheWiredUseCasesAndStateLandsInRedis() {
        List<RoomEvent> events = new CopyOnWriteArrayList<>();
        rooms.events().subscribe(events::add);

        CreatedRoom room = ok(game.createRoom(TestQuizzes.sample().id(), Optional.empty(), "10.0.0.1"));
        ok(game.join(room.pin(), "Alice", "203.0.113.7"));
        ok(game.start(room.pin(), room.hostToken()));

        assertThat(redis.hasKey("room:" + room.pin())).isTrue();
        assertThat(redis.opsForZSet().score(RedisDeadlineScheduler.KEY, room.pin())).isNotNull();
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(events)
                .filteredOn(RoomEvent.RoomChanged.class::isInstance)
                .map(event -> ((RoomEvent.RoomChanged) event).snapshot().phase())
                .containsExactly(Phase.LOBBY, Phase.LOBBY, Phase.QUESTION)); // create, join, start
    }
}
