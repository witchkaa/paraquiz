package dev.paraquiz.adapter.out.memory;

import dev.paraquiz.application.port.out.RoomEvent;
import dev.paraquiz.application.port.out.RoomEventBus;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * Synchronous fan-out to local listeners. Subscriptions happen at startup and events are frequent, hence
 * {@link CopyOnWriteArrayList}. A failing listener must not break the command that published the event nor starve the
 * other listeners, so its exception is logged and swallowed.
 */
public final class InMemoryRoomEventBus implements RoomEventBus {

    private static final System.Logger LOG = System.getLogger(InMemoryRoomEventBus.class.getName());

    private final List<Consumer<RoomEvent>> listeners = new CopyOnWriteArrayList<>();

    @Override
    public void publish(RoomEvent event) {
        for (Consumer<RoomEvent> listener : listeners) {
            try {
                listener.accept(event);
            } catch (RuntimeException failure) {
                LOG.log(System.Logger.Level.WARNING, "room event listener failed for " + event.pin(), failure);
            }
        }
    }

    @Override
    public void subscribe(Consumer<RoomEvent> listener) {
        listeners.add(listener);
    }
}
