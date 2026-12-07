package dev.paraquiz.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class ResultTest {

    @Test
    void okCarriesTheValue() {
        Result<String> result = Result.ok("x");
        assertThat(result.isOk()).isTrue();
        assertThat(result.orElseThrow()).isEqualTo("x");
        assertThat(result.error()).isEmpty();
        assertThat(result).isEqualTo(new Result.Ok<>("x"));
    }

    @Test
    void okWithoutValueIsUnit() {
        Result<Unit> result = Result.ok();
        assertThat(result.isOk()).isTrue();
        assertThat(result.orElseThrow()).isSameAs(Unit.INSTANCE);
    }

    @Test
    void errCarriesTheErrorCode() {
        Result<String> result = Result.err(ErrorCode.ROOM_FULL);
        assertThat(result.isOk()).isFalse();
        assertThat(result.error()).contains(ErrorCode.ROOM_FULL);
        assertThat(result).isEqualTo(new Result.Err<String>(ErrorCode.ROOM_FULL));
    }

    @Test
    void orElseThrowOnErrThrowsIllegalState() {
        Result<String> result = Result.err(ErrorCode.INVALID_STATE);
        assertThatThrownBy(result::orElseThrow).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void declaresTheFullErrorCodeCatalogue() {
        assertThat(ErrorCode.values())
                .extracting(Enum::name)
                .containsExactlyInAnyOrder(
                        "INVALID_PAYLOAD", "QUIZ_NOT_FOUND", "ROOM_NOT_FOUND", "ROOM_FULL", "GAME_ALREADY_STARTED",
                        "NICKNAME_TAKEN", "NOT_AUTHORIZED", "INVALID_STATE", "NO_PLAYERS", "ALREADY_ANSWERED",
                        "TOO_LATE", "WRONG_QUESTION", "KICKED", "RATE_LIMITED", "ROOM_BUSY", "INTERNAL");
    }
}
