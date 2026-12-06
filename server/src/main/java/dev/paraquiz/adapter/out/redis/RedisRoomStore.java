package dev.paraquiz.adapter.out.redis;

import dev.paraquiz.application.port.out.RoomStore;
import dev.paraquiz.domain.game.GameRoomSnapshot;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Rooms as JSON strings under {@code room:{pin}} (ADR-0011). The whole {@link GameRoomSnapshot} is one value, so a load
 * or save is a single round-trip and the snapshot is always internally consistent; the room lock serializes writers.
 *
 * <p>Every save refreshes a TTL ({@link #DEFAULT_TTL}): an abandoned room (the host closed the tab and nobody plays)
 * disappears by itself instead of filling Redis forever, while a room that is being played never expires because every
 * command saves it.
 */
public final class RedisRoomStore implements RoomStore {

    public static final Duration DEFAULT_TTL = Duration.ofMinutes(30);
    static final String KEY_PREFIX = "room:";

    private final StringRedisTemplate redis;
    private final Duration ttl;
    private final JsonMapper json = RedisJson.create();

    public RedisRoomStore(StringRedisTemplate redis) {
        this(redis, DEFAULT_TTL);
    }

    public RedisRoomStore(StringRedisTemplate redis, Duration ttl) {
        this.redis = Objects.requireNonNull(redis, "redis");
        this.ttl = Objects.requireNonNull(ttl, "ttl");
    }

    @Override
    public Optional<GameRoomSnapshot> load(String pin) {
        return Optional.ofNullable(redis.opsForValue().get(key(pin))).map(this::fromJson);
    }

    @Override
    public void save(GameRoomSnapshot snapshot) {
        redis.opsForValue().set(key(snapshot.pin()), toJson(snapshot), ttl);
    }

    @Override
    public void delete(String pin) {
        redis.delete(key(pin));
    }

    @Override
    public boolean exists(String pin) {
        return Boolean.TRUE.equals(redis.hasKey(key(pin)));
    }

    String toJson(GameRoomSnapshot snapshot) {
        return json.writeValueAsString(snapshot);
    }

    GameRoomSnapshot fromJson(String value) {
        return json.readValue(value, GameRoomSnapshot.class);
    }

    static String key(String pin) {
        return KEY_PREFIX + pin;
    }
}
