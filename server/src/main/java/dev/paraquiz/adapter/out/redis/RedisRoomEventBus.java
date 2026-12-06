package dev.paraquiz.adapter.out.redis;

import dev.paraquiz.application.port.out.RoomEvent;
import dev.paraquiz.application.port.out.RoomEventBus;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import tools.jackson.databind.ObjectWriter;
import tools.jackson.databind.json.JsonMapper;

/**
 * Room events over Redis pub/sub on the channel {@value #CHANNEL} (ADR-0011): players of one room may sit on different
 * instances, so every instance must learn about every change.
 *
 * <p><b>One delivery path.</b> {@link #publish} only does {@code PUBLISH}; local listeners are called when the message
 * comes back from Redis, also on the publishing instance. Delivering locally right away and remotely later would let
 * the publisher's own connections see events in a different order than everybody else's; with one path the order is
 * Redis's order, which is the lock order of the room (the use cases publish while holding the room lock).
 *
 * <p><b>Ordering on this instance.</b> One {@link RedisMessageListenerContainer} subscription per instance, dispatched
 * on a single thread: the container's default executor starts a thread per message, which would reorder versions of
 * the same room. A single thread keeps the order and keeps listener work off Lettuce's I/O thread. Listeners must
 * therefore be quick (build views, hand frames to the sockets' own send queues).
 *
 * <p><b>At-most-once.</b> Redis pub/sub drops messages for a subscriber that is disconnected at that moment and does
 * not replay them. That is acceptable because every {@link RoomEvent.RoomChanged} carries the full snapshot (ADR-0004):
 * a lost event is healed by the next change of the room, and clients resynchronize from the stored snapshot when they
 * reconnect. Nothing here requires exactly-once delivery.
 *
 * <p>The bus owns its subscription: the constructor subscribes (and waits until Redis confirmed it, so events published
 * right afterwards are not missed) and {@link #close()} unsubscribes.
 */
public final class RedisRoomEventBus implements RoomEventBus, AutoCloseable {

    public static final String CHANNEL = "room-events";

    private static final System.Logger LOG = System.getLogger(RedisRoomEventBus.class.getName());

    private final StringRedisTemplate redis;
    private final JsonMapper json = RedisJson.create();
    private final ObjectWriter writer = json.writerFor(RoomEvent.class);
    private final List<Consumer<RoomEvent>> listeners = new CopyOnWriteArrayList<>();
    private final ExecutorService dispatcher =
            Executors.newSingleThreadExecutor(Thread.ofPlatform().name("room-events").daemon().factory());
    private final RedisMessageListenerContainer container = new RedisMessageListenerContainer();

    public RedisRoomEventBus(RedisConnectionFactory connectionFactory, StringRedisTemplate redis) {
        this.redis = Objects.requireNonNull(redis, "redis");
        container.setConnectionFactory(Objects.requireNonNull(connectionFactory, "connectionFactory"));
        container.setTaskExecutor(dispatcher);
        container.addMessageListener(this::onMessage, new ChannelTopic(CHANNEL));
        container.afterPropertiesSet();
        container.start();
    }

    @Override
    public void publish(RoomEvent event) {
        redis.convertAndSend(CHANNEL, writer.writeValueAsString(event));
    }

    @Override
    public void subscribe(Consumer<RoomEvent> listener) {
        listeners.add(Objects.requireNonNull(listener, "listener"));
    }

    private void onMessage(Message message, byte[] pattern) {
        RoomEvent event;
        try {
            event = json.readValue(new String(message.getBody(), StandardCharsets.UTF_8), RoomEvent.class);
        } catch (RuntimeException malformed) {
            LOG.log(System.Logger.Level.WARNING, "ignoring malformed room event", malformed);
            return;
        }
        for (Consumer<RoomEvent> listener : listeners) {
            try {
                listener.accept(event);
            } catch (RuntimeException failure) {
                LOG.log(System.Logger.Level.WARNING, "room event listener failed for " + event.pin(), failure);
            }
        }
    }

    /** Unsubscribes and stops the dispatch thread; events already queued are dropped (at-most-once anyway). */
    @Override
    public void close() {
        try {
            container.stop();
            container.destroy();
        } catch (Exception failure) {
            LOG.log(System.Logger.Level.WARNING, "could not stop the room event subscription", failure);
        } finally {
            dispatcher.shutdownNow();
        }
    }
}
