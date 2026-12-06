package dev.paraquiz.adapter.in.ws;

import java.time.Duration;

/**
 * Transport limits (ADR-0012, NFR-11). Defaults are the ADR values; tests shorten the ping interval.
 *
 * @param maxTextMessageBytes larger frames close the socket with 1009
 * @param sendTimeLimit a client that does not take a frame within this time is disconnected
 * @param sendBufferBytes frames buffered for a slow client before it is disconnected
 * @param messagesPerSecond token bucket refill rate
 * @param messageBurst token bucket capacity
 * @param maxConsecutiveViolations rate limit violations in a row that close the socket with 1008
 * @param rttWindow number of RTT samples the minimum is taken over
 * @param pingInterval how often {@code sys:ping} is sent
 */
public record WsSettings(
        int maxTextMessageBytes,
        Duration sendTimeLimit,
        int sendBufferBytes,
        int messagesPerSecond,
        int messageBurst,
        int maxConsecutiveViolations,
        int rttWindow,
        Duration pingInterval) {

    public static WsSettings defaults() {
        return new WsSettings(4 * 1024, Duration.ofSeconds(5), 512 * 1024, 20, 40, 5, 10, Duration.ofSeconds(2));
    }
}
