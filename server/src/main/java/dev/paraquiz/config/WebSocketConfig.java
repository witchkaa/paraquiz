package dev.paraquiz.config;

import dev.paraquiz.adapter.in.ws.GameSocketHandler;
import dev.paraquiz.adapter.in.ws.WsSettings;
import dev.paraquiz.adapter.in.ws.json.ContractSchemas;
import dev.paraquiz.adapter.in.ws.json.InboundFrameParser;
import dev.paraquiz.application.port.in.GameCommands;
import dev.paraquiz.application.port.in.RoomQueries;
import dev.paraquiz.application.port.out.RoomEventBus;
import java.time.Duration;
import java.time.InstantSource;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import tools.jackson.databind.json.JsonMapper;

/**
 * The game socket at {@code /ws} (ADR-0010): a raw WebSocket handler, not STOMP. Profile-independent: the handler talks
 * only to ports, and the active profile decides whether events come from memory or Redis.
 */
@Configuration(proxyBeanMethods = false)
@EnableWebSocket
public class WebSocketConfig implements WebSocketConfigurer {

    private final GameSocketHandler handler;
    private final List<String> allowedOrigins;

    public WebSocketConfig(
            GameSocketHandler handler,
            @Value("${paraquiz.allowed-origins:http://localhost:5173,http://localhost:3000,http://localhost:8080}")
                    List<String> allowedOrigins) {
        this.handler = handler;
        this.allowedOrigins = List.copyOf(allowedOrigins);
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(handler, "/ws").setAllowedOrigins(allowedOrigins.toArray(String[]::new));
    }

    @Configuration(proxyBeanMethods = false)
    static class Beans {

        /** Outboxes of all connections; virtual threads because each may block on a slow socket. */
        @Bean(destroyMethod = "close")
        ExecutorService socketExecutor() {
            return Executors.newVirtualThreadPerTaskExecutor();
        }

        @Bean
        WsSettings wsSettings(@Value("${paraquiz.ws.ping-interval-ms:2000}") long pingIntervalMs) {
            WsSettings d = WsSettings.defaults();
            return new WsSettings(
                    d.maxTextMessageBytes(),
                    d.sendTimeLimit(),
                    d.sendBufferBytes(),
                    d.messagesPerSecond(),
                    d.messageBurst(),
                    d.maxConsecutiveViolations(),
                    d.rttWindow(),
                    Duration.ofMillis(pingIntervalMs));
        }

        @Bean
        GameSocketHandler gameSocketHandler(
                GameCommands game,
                RoomQueries rooms,
                RoomEventBus events,
                JsonMapper mapper,
                InstantSource clock,
                WsSettings settings,
                ExecutorService socketExecutor) {
            var parser = new InboundFrameParser(mapper, new ContractSchemas());
            return new GameSocketHandler(game, rooms, events, parser, mapper, clock, settings, socketExecutor);
        }
    }
}
