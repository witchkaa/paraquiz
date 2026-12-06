package dev.paraquiz.domain;

import java.util.Objects;
import java.util.Optional;

/**
 * Outcome of a command: a value or an {@link ErrorCode}.
 *
 * <p>Why not exceptions: every refusal (late answer, taken nickname, ...) is an expected, user-visible outcome that the
 * transport must turn into an {@code ack}. Making it a value forces callers to handle it and keeps the socket alive.
 *
 * @param <T> the success value
 */
public sealed interface Result<T> permits Result.Ok, Result.Err {

    /** Success carrying {@code value}. */
    record Ok<T>(T value) implements Result<T> {
        public Ok {
            Objects.requireNonNull(value, "value");
        }
    }

    /**
     * Failure carrying the reason. The component is called {@code code}, not {@code error}: a component named
     * {@code error} would generate an {@code ErrorCode error()} accessor that clashes with {@link Result#error()}.
     */
    record Err<T>(ErrorCode code) implements Result<T> {
        public Err {
            Objects.requireNonNull(code, "code");
        }
    }

    static <T> Result<T> ok(T value) {
        return new Ok<>(value);
    }

    static Result<Unit> ok() {
        return new Ok<>(Unit.INSTANCE);
    }

    static <T> Result<T> err(ErrorCode error) {
        return new Err<>(error);
    }

    default boolean isOk() {
        return this instanceof Ok<T>;
    }

    /** The value, or {@link IllegalStateException} if this is an error. */
    default T orElseThrow() {
        return switch (this) {
            case Ok<T>(T value) -> value;
            case Err<T>(ErrorCode code) -> throw new IllegalStateException("Result is an error: " + code);
        };
    }

    default Optional<ErrorCode> error() {
        return switch (this) {
            case Ok<T> ok -> Optional.empty();
            case Err<T>(ErrorCode code) -> Optional.of(code);
        };
    }
}
