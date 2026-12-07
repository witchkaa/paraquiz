package dev.paraquiz.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Optional;

/**
 * The optional instance secret that guards creating rooms and quizzes (ADR-0017, review R1).
 *
 * <p>Disabled when not configured: then everything behaves as before. Enabled, a caller must present the same key.
 * Both sides are hashed to SHA-256 first and compared with {@link MessageDigest#isEqual}, so the comparison takes the
 * same time for every wrong key, whatever its length or common prefix.
 */
public final class HostKey {

    private static final HostKey DISABLED = new HostKey(Optional.empty());

    private final Optional<byte[]> expectedDigest;

    private HostKey(Optional<byte[]> expectedDigest) {
        this.expectedDigest = expectedDigest;
    }

    public static HostKey disabled() {
        return DISABLED;
    }

    /** @param configured the configured secret; blank or null disables the check */
    public static HostKey of(String configured) {
        return configured == null || configured.isBlank()
                ? DISABLED
                : new HostKey(Optional.of(digest(configured)));
    }

    public boolean isEnabled() {
        return expectedDigest.isPresent();
    }

    /** True if the key is disabled, or {@code presented} is the configured key. */
    public boolean admits(Optional<String> presented) {
        if (expectedDigest.isEmpty()) {
            return true;
        }
        byte[] candidate = digest(presented.orElse(""));
        return MessageDigest.isEqual(expectedDigest.get(), candidate) && presented.isPresent();
    }

    private static byte[] digest(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("every JDK has SHA-256", impossible);
        }
    }

    @Override
    public String toString() {
        return isEnabled() ? "HostKey[enabled]" : "HostKey[disabled]";
    }
}
