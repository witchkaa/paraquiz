package dev.paraquiz.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.InetAddress;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** Review R10: X-Forwarded-For counts only when it was set by a proxy we trust. */
class TrustedProxiesTest {

    private static InetAddress ip(String literal) {
        return InetAddress.ofLiteral(literal);
    }

    @Nested
    class Matching {

        @Test
        void singleAddressesAndCidrBlocksForBothFamilies() {
            TrustedProxies proxies = TrustedProxies.parse(" 127.0.0.1 , 172.28.0.0/16, 10.1.2.0/23, ::1, fd00::/8 ");
            assertThat(proxies.trusts(ip("127.0.0.1"))).isTrue();
            assertThat(proxies.trusts(ip("127.0.0.2"))).isFalse();
            assertThat(proxies.trusts(ip("172.28.255.4"))).isTrue();
            assertThat(proxies.trusts(ip("172.29.0.1"))).isFalse();
            assertThat(proxies.trusts(ip("10.1.3.200"))).isTrue();
            assertThat(proxies.trusts(ip("10.1.4.1"))).isFalse();
            assertThat(proxies.trusts(ip("::1"))).isTrue();
            assertThat(proxies.trusts(ip("fd12::5"))).isTrue();
            assertThat(proxies.trusts(ip("fe80::1"))).isFalse();
        }

        @Test
        void blankTrustsNobody() {
            assertThat(TrustedProxies.parse("").trusts(ip("127.0.0.1"))).isFalse();
            assertThat(TrustedProxies.parse(null).blocks()).isEmpty();
        }

        @Test
        void aMalformedEntryFailsAtStartupInsteadOfTrustingSomethingElse() {
            assertThatThrownBy(() -> TrustedProxies.parse("nginx")).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> TrustedProxies.parse("10.0.0.0/33")).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Nested
    class ClientAddress {

        private final TrustedProxies nginx = TrustedProxies.parse("172.28.0.0/16");

        @Test
        void withoutTrustedProxiesTheHeaderIsIgnored() {
            assertThat(TrustedProxies.none().clientAddress("203.0.113.9", "198.51.100.1")).isEqualTo("203.0.113.9");
        }

        @Test
        void anUntrustedPeerCannotChooseItsAddress() {
            assertThat(nginx.clientAddress("203.0.113.9", "198.51.100.1")).isEqualTo("203.0.113.9");
        }

        @Test
        void behindATrustedProxyTheForwardedClientIsUsed() {
            assertThat(nginx.clientAddress("172.28.0.5", "198.51.100.1")).isEqualTo("198.51.100.1");
        }

        @Test
        void entriesPrependedByTheClientDoNotCount() {
            // the client sent "6.6.6.6"; a proxy that appends (instead of overwriting) added the real address
            assertThat(nginx.clientAddress("172.28.0.5", "6.6.6.6, 198.51.100.1")).isEqualTo("198.51.100.1");
        }

        @Test
        void trustedHopsInTheChainAreSkipped() {
            assertThat(nginx.clientAddress("172.28.0.5", "198.51.100.1, 172.28.0.9")).isEqualTo("198.51.100.1");
        }

        @Test
        void garbageInTheChainStopsAtTheLastVerifiedAddress() {
            assertThat(nginx.clientAddress("172.28.0.5", "evil.example")).isEqualTo("172.28.0.5");
            assertThat(nginx.clientAddress("172.28.0.5", "")).isEqualTo("172.28.0.5");
            assertThat(nginx.clientAddress("172.28.0.5", null)).isEqualTo("172.28.0.5");
        }
    }
}
