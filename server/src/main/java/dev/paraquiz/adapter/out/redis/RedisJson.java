package dev.paraquiz.adapter.out.redis;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import dev.paraquiz.application.port.out.RoomEvent;
import tools.jackson.databind.json.JsonMapper;

/**
 * The JSON layout of what this adapter writes to Redis (room snapshots and room events).
 *
 * <p>Why a private mapper instead of Spring's: the stored format must not change when somebody tunes the web layer's
 * JSON settings, and the domain records must stay free of Jackson annotations (ADR-0015). Jackson 3 handles records,
 * {@code Optional} and {@code java.time} natively, so the domain records serialize as they are; the one thing they
 * cannot carry themselves is the type discriminator of the sealed {@link RoomEvent}, which a mix-in adds here.
 */
final class RedisJson {

    private RedisJson() {}

    static JsonMapper create() {
        return JsonMapper.builder().addMixIn(RoomEvent.class, RoomEventMixin.class).build();
    }

    /** Adds {@code "type": "room-changed" | "player-removed" | "room-closed"} to every serialized {@link RoomEvent}. */
    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.PROPERTY, property = "type")
    @JsonSubTypes({
        @JsonSubTypes.Type(value = RoomEvent.RoomChanged.class, name = "room-changed"),
        @JsonSubTypes.Type(value = RoomEvent.PlayerRemoved.class, name = "player-removed"),
        @JsonSubTypes.Type(value = RoomEvent.RoomClosed.class, name = "room-closed")
    })
    private interface RoomEventMixin {}
}
