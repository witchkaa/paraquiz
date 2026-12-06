package dev.paraquiz.application.port.out;

import java.util.function.Consumer;

/**
 * Fan-out of {@link RoomEvent}s to every instance (Redis pub/sub) or, in memory, to every local listener. Players of
 * one room may sit on different instances, so a change made on one instance must reach the others (ADR-0011).
 */
public interface RoomEventBus {

    void publish(RoomEvent event);

    void subscribe(Consumer<RoomEvent> listener);
}
