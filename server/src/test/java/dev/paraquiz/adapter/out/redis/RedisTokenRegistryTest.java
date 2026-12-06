package dev.paraquiz.adapter.out.redis;

import static org.assertj.core.api.Assertions.assertThat;

import com.redis.testcontainers.RedisContainer;
import dev.paraquiz.application.port.out.PlayerSession;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
class RedisTokenRegistryTest {

    private static final String PIN = "123456";

    @Container
    static final RedisContainer REDIS = RedisTestSupport.container();

    static RedisTestSupport.Connection connection;
    StringRedisTemplate redis;
    RedisTokenRegistry instanceA;
    RedisTokenRegistry instanceB;

    @BeforeAll
    static void connect() {
        connection = RedisTestSupport.connect(REDIS);
    }

    @AfterAll
    static void disconnect() {
        connection.close();
    }

    @BeforeEach
    void setUp() {
        RedisTestSupport.flushAll(connection);
        redis = connection.template();
        instanceA = new RedisTokenRegistry(redis);
        instanceB = new RedisTokenRegistry(redis);
    }

    @Nested
    class FR17HostToken {

        @Test
        void aHostTokenIssuedOnOneInstanceIsAcceptedOnAnother() {
            String token = instanceA.issueHostToken(PIN);

            assertThat(instanceB.isHost(PIN, token)).isTrue();
        }

        @Test
        void wrongNullOrForeignTokensAreRejected() {
            String token = instanceA.issueHostToken(PIN);
            String other = instanceA.issueHostToken("654321");

            assertThat(instanceB.isHost(PIN, token + "x")).isFalse();
            assertThat(instanceB.isHost(PIN, null)).isFalse();
            assertThat(instanceB.isHost(PIN, other)).isFalse();
            assertThat(instanceB.isHost("000000", token)).isFalse();
        }

        @Test
        void tokensAreLongRandomAndUrlSafe() {
            String first = instanceA.issueHostToken(PIN);
            String second = instanceA.issueHostToken("654321");

            assertThat(first).hasSize(32).matches("[A-Za-z0-9_-]+").isNotEqualTo(second);
        }
    }

    @Nested
    class FR16Sessions {

        @Test
        void aSessionIssuedOnOneInstanceResolvesOnAnother() {
            String token = instanceA.issueSession(PIN, "player-1");

            assertThat(instanceB.resolveSession(token)).contains(new PlayerSession(PIN, "player-1"));
        }

        @Test
        void unknownOrNullTokensResolveToNothing() {
            assertThat(instanceB.resolveSession("nope")).isEmpty();
            assertThat(instanceB.resolveSession(null)).isEmpty();
        }

        @Test
        void revokePlayerRemovesOnlyThatPlayersSessions() {
            String first = instanceA.issueSession(PIN, "player-1");
            String again = instanceA.issueSession(PIN, "player-1");
            String other = instanceA.issueSession(PIN, "player-2");

            instanceB.revokePlayer(PIN, "player-1");

            assertThat(instanceA.resolveSession(first)).isEmpty();
            assertThat(instanceA.resolveSession(again)).isEmpty();
            assertThat(instanceA.resolveSession(other)).contains(new PlayerSession(PIN, "player-2"));
        }

        @Test
        void revokeRoomRemovesHostAndAllSessionsOfThatRoomOnly() {
            String host = instanceA.issueHostToken(PIN);
            String session = instanceA.issueSession(PIN, "player-1");
            String otherRoom = instanceA.issueSession("654321", "player-9");

            instanceB.revokeRoom(PIN);

            assertThat(instanceA.isHost(PIN, host)).isFalse();
            assertThat(instanceA.resolveSession(session)).isEmpty();
            assertThat(instanceA.resolveSession(otherRoom)).contains(new PlayerSession("654321", "player-9"));
        }
    }

    @Nested
    class StorageHygiene {

        @Test
        void noPlainTokenIsStoredAndEveryKeyExpires() {
            String host = instanceA.issueHostToken(PIN);
            String session = instanceA.issueSession(PIN, "player-1");

            Set<String> keys = redis.keys("*");
            assertThat(keys).hasSize(3).noneMatch(key -> key.contains(host) || key.contains(session));
            for (String key : keys) {
                assertThat(redis.getExpire(key, TimeUnit.SECONDS))
                        .as(key)
                        .isBetween(RedisTokenRegistry.DEFAULT_TTL.toSeconds() - 5, RedisTokenRegistry.DEFAULT_TTL.toSeconds());
            }
            assertThat(redis.opsForValue().get("host-token:" + PIN)).isNotEqualTo(host).hasSize(64);
        }
    }
}
