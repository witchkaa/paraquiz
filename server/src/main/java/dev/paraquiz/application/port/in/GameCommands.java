package dev.paraquiz.application.port.in;

import dev.paraquiz.domain.Phase;
import dev.paraquiz.domain.Result;
import dev.paraquiz.domain.Unit;
import java.time.Duration;
import java.util.Optional;

/**
 * Game use cases. Host commands take the host token, player commands take the player id the adapter resolved from
 * the connection's session. Errors are {@link dev.paraquiz.domain.ErrorCode} values.
 */
public interface GameCommands {

    /**
     * FR-5: creates a room for a stored quiz. {@code RATE_LIMITED} when {@code clientKey} (the IP) created too many
     * rooms (review R4); {@code NOT_AUTHORIZED} without the host key when one is set (ADR-0017).
     */
    Result<CreatedRoom> createRoom(String quizId, Optional<String> hostKey, String clientKey);

    /** FR-17: checks that {@code hostToken} still controls the room (after a reload). */
    Result<Unit> resumeHost(String pin, String hostToken);

    /** FR-8. */
    Result<Unit> start(String pin, String hostToken);

    /**
     * Host "next" (plan §4) from the screen the host sees; {@code INVALID_STATE} if the room has moved on since
     * (review R8).
     */
    Result<Unit> next(String pin, String hostToken, Phase expectedPhase, int expectedQuestionIndex);

    /** FR-7. */
    Result<Unit> kick(String pin, String hostToken, String playerId);

    /** FR-6; {@code clientKey} (the IP) is rate limited (NFR-11). */
    Result<JoinedPlayer> join(String pin, String nickname, String clientKey);

    /** FR-16: resumes a session; marks the player connected under a new connection epoch. */
    Result<RejoinedPlayer> rejoin(String pin, String sessionToken);

    /** FR-10 with latency compensation (NFR-10). */
    Result<Unit> answer(String pin, String playerId, int questionIndex, int choiceIndex, Duration compensation);

    /**
     * FR-16 / FR-11: the connection of {@code epoch} went up or down. Ignored (still ok) when the player has a newer
     * epoch: they rejoined elsewhere and the old socket closed late (review R6).
     */
    Result<Unit> setConnected(String pin, String playerId, boolean connected, long epoch);

    /** Called by the deadline poller; closes the round if its deadline has passed. */
    Result<Unit> onDeadline(String pin);
}
