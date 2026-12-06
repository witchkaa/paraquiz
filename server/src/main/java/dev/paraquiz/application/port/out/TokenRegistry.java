package dev.paraquiz.application.port.out;

import java.util.Optional;

/**
 * Secrets that replace accounts (spec §2): the host token authorizes host commands, a session token lets a player
 * rejoin after a reload (FR-16, FR-17). Tokens never appear in any view. Implementations must generate them with a
 * CSPRNG and compare them in constant time.
 */
public interface TokenRegistry {

    String issueHostToken(String pin);

    boolean isHost(String pin, String token);

    String issueSession(String pin, String playerId);

    Optional<PlayerSession> resolveSession(String token);

    void revokePlayer(String pin, String playerId);

    void revokeRoom(String pin);
}
