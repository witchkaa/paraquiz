package dev.paraquiz.adapter.out.redis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.redis.testcontainers.RedisContainer;
import dev.paraquiz.application.port.out.RemovalReason;
import dev.paraquiz.application.port.out.RoomEvent;
import dev.paraquiz.domain.TestGames;
import dev.paraquiz.domain.game.GameRoomSnapshot;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
class RedisRoomEventBusTest {

    private static final Duration WAIT = Duration.ofSeconds(5);

    @Container
    static final RedisContainer REDIS = RedisTestSupport.container();

    /** Two "instances", each with its own connection and bus. */
    RedisTestSupport.Connection connectionA;
    RedisTestSupport.Connection connectionB;
    RedisRoomEventBus busA;
    RedisRoomEventBus busB;
    final List<RoomEvent> receivedA = new CopyOnWriteArrayList<>();
    final List<RoomEvent> receivedB = new CopyOnWriteArrayList<>();

    @BeforeEach
    void setUp() {
        connectionA = RedisTestSupport.connect(REDIS);
        connectionB = RedisTestSupport.connect(REDIS);
        busA = new RedisRoomEventBus(connectionA.factory(), connectionA.template());
        busB = new RedisRoomEventBus(connectionB.factory(), connectionB.template());
        busA.subscribe(receivedA::add);
        busB.subscribe(receivedB::add);
    }

    @AfterEach
    void tearDown() {
        busA.close();
        busB.close();
        connectionA.close();
        connectionB.close();
    }

    @Nested
    class ADR0011FanOut {

        @Test
        void everyEventTypeReachesBothInstancesIncludingThePublisherItself() {
            GameRoomSnapshot snapshot = TestGames.started("Alice", "Bob").room().snapshot();
            List<RoomEvent> events = List.of(
                    new RoomEvent.RoomChanged(snapshot.pin(), snapshot),
                    new RoomEvent.PlayerRemoved(snapshot.pin(), "id-2", RemovalReason.KICKED),
                    new RoomEvent.RoomClosed(snapshot.pin()));

            events.forEach(busA::publish);

            await().atMost(WAIT).untilAsserted(() -> {
                assertThat(receivedA).containsExactlyElementsOf(events);
                assertThat(receivedB).containsExactlyElementsOf(events);
            });
        }

        @Test
        void manyEventsArriveInPublishOrderOnEveryInstance() {
            var game = TestGames.lobby("Alice");
            List<RoomEvent> published = new ArrayList<>();
            for (int i = 0; i < 200; i++) {
                TestGames.ok(game.room().join("P" + i));
                GameRoomSnapshot snapshot = game.room().snapshot();
                RoomEvent event = new RoomEvent.RoomChanged(snapshot.pin(), snapshot);
                published.add(event);
                busB.publish(event);
            }

            await().atMost(WAIT).untilAsserted(() -> {
                assertThat(receivedA).containsExactlyElementsOf(published);
                assertThat(receivedB).containsExactlyElementsOf(published);
            });
        }

        @Test
        void theWireFormatHasATypeDiscriminator() {
            var raw = new CopyOnWriteArrayList<String>();
            var container = new RedisMessageListenerContainer();
            container.setConnectionFactory(connectionA.factory());
            container.addMessageListener(
                    (message, pattern) -> raw.add(new String(message.getBody(), StandardCharsets.UTF_8)),
                    new ChannelTopic(RedisRoomEventBus.CHANNEL));
            container.afterPropertiesSet();
            container.start();
            try {
                busA.publish(new RoomEvent.PlayerRemoved("123456", "p1", RemovalReason.ROOM_CLOSED));

                await().atMost(WAIT).until(() -> !raw.isEmpty());
                assertThat(raw.getFirst())
                        .contains("\"type\":\"player-removed\"")
                        .contains("\"pin\":\"123456\"")
                        .contains("\"reason\":\"ROOM_CLOSED\"");
            } finally {
                container.stop();
            }
        }
    }

    @Nested
    class Robustness {

        @Test
        void aFailingListenerDoesNotStarveTheOthers() {
            List<RoomEvent> afterFailure = new CopyOnWriteArrayList<>();
            busB.subscribe(event -> {
                throw new IllegalStateException("listener bug");
            });
            busB.subscribe(afterFailure::add);

            busA.publish(new RoomEvent.RoomClosed("123456"));

            await().atMost(WAIT).untilAsserted(() -> assertThat(afterFailure).hasSize(1));
        }

        @Test
        void malformedMessagesOnTheChannelAreIgnored() {
            connectionA.template().convertAndSend(RedisRoomEventBus.CHANNEL, "{not json");
            connectionA.template().convertAndSend(RedisRoomEventBus.CHANNEL, "{\"type\":\"unknown\",\"pin\":\"1\"}");
            busA.publish(new RoomEvent.RoomClosed("123456"));

            await().atMost(WAIT).untilAsserted(() -> assertThat(receivedB).containsExactly(new RoomEvent.RoomClosed("123456")));
        }

        @Test
        void aClosedInstanceReceivesNothingAndTheOtherKeepsWorking() {
            busA.close();

            busB.publish(new RoomEvent.RoomClosed("123456"));

            await().atMost(WAIT).untilAsserted(() -> assertThat(receivedB).hasSize(1));
            assertThat(receivedA).isEmpty();
        }
    }
}
