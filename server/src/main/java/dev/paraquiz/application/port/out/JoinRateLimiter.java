package dev.paraquiz.application.port.out;

/**
 * Limits join attempts per client (NFR-11, ADR-0012: 20 per minute per IP) so that guessing one of 10^6 PINs takes
 * weeks. Shared across instances in the Redis profile.
 *
 * <p>Room and quiz creation use the same limiter under their own key prefixes (review R4), so each action has its own
 * budget of the same size per client.
 */
public interface JoinRateLimiter {

    /** @return true if the attempt is allowed (and counted), false if the client is over the limit */
    boolean tryAcquire(String clientKey);
}
