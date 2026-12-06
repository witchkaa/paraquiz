package dev.paraquiz.adapter.out.memory;

import static org.assertj.core.api.Assertions.assertThat;

import dev.paraquiz.application.port.out.RoomEvent;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class InMemoryRoomEventBusTest {

    @Test
    void deliversEveryEventToEveryListenerSynchronouslyEvenIfOneFails() {
        InMemoryRoomEventBus bus = new InMemoryRoomEventBus();
        List<RoomEvent> first = new ArrayList<>();
        List<RoomEvent> second = new ArrayList<>();
        bus.subscribe(first::add);
        bus.subscribe(event -> {
            throw new IllegalStateException("broken listener");
        });
        bus.subscribe(second::add);

        RoomEvent closed = new RoomEvent.RoomClosed("111111");
        bus.publish(closed);

        assertThat(first).containsExactly(closed);
        assertThat(second).containsExactly(closed);
    }
}
