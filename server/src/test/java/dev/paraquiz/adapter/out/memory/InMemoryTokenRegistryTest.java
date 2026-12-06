package dev.paraquiz.adapter.out.memory;

import static org.assertj.core.api.Assertions.assertThat;

import dev.paraquiz.application.port.out.PlayerSession;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

class InMemoryTokenRegistryTest {

    private final InMemoryTokenRegistry registry = new InMemoryTokenRegistry();

    @Test
    void tokensAre24RandomBytesInBase64UrlWithoutPadding() {
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 1_000; i++) {
            String token = registry.issueSession("111111", "p" + i);
            assertThat(token).hasSize(32).matches("[A-Za-z0-9_-]+");
            seen.add(token);
        }
        assertThat(seen).hasSize(1_000);
    }

    @Test
    void hostTokenAuthorizesOnlyItsOwnRoom() {
        String token = registry.issueHostToken("111111");
        registry.issueHostToken("222222");
        assertThat(registry.isHost("111111", token)).isTrue();
        assertThat(registry.isHost("222222", token)).isFalse();
        assertThat(registry.isHost("333333", token)).isFalse();
        assertThat(registry.isHost("111111", token.substring(1))).isFalse();
        assertThat(registry.isHost("111111", null)).isFalse();
    }

    @Test
    void sessionsResolveToPinAndPlayer() {
        String token = registry.issueSession("111111", "alice");
        assertThat(registry.resolveSession(token)).contains(new PlayerSession("111111", "alice"));
        assertThat(registry.resolveSession("unknown")).isEmpty();
        assertThat(registry.resolveSession(null)).isEmpty();
    }

    @Test
    void revokePlayerRemovesOnlyThatPlayersSessions() {
        String alice = registry.issueSession("111111", "alice");
        String bob = registry.issueSession("111111", "bob");
        String otherRoomAlice = registry.issueSession("222222", "alice");
        registry.revokePlayer("111111", "alice");
        assertThat(registry.resolveSession(alice)).isEmpty();
        assertThat(registry.resolveSession(bob)).isPresent();
        assertThat(registry.resolveSession(otherRoomAlice)).isPresent();
    }

    @Test
    void revokeRoomRemovesTheHostTokenAndAllSessionsOfTheRoom() {
        String host = registry.issueHostToken("111111");
        String alice = registry.issueSession("111111", "alice");
        String other = registry.issueSession("222222", "bob");
        registry.revokeRoom("111111");
        assertThat(registry.isHost("111111", host)).isFalse();
        assertThat(registry.resolveSession(alice)).isEmpty();
        assertThat(registry.resolveSession(other)).isPresent();
    }
}
