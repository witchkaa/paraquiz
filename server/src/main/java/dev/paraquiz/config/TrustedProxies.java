package dev.paraquiz.config;

import java.net.InetAddress;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * The proxies whose {@code X-Forwarded-For} is believed (review R10, {@code paraquiz.trusted-proxies}). Empty means no
 * proxy is trusted and the TCP peer is always the client.
 *
 * <p>Why it matters: the client address is the key of the join and creation rate limits. Before, the first
 * {@code X-Forwarded-For} entry was taken from anyone, so a client talking to the server directly (one container, no
 * nginx) could send a fresh fake address with every attempt and was never limited.
 *
 * <p>Resolution walks the header from the right, like Tomcat's {@code RemoteIpValve}: each hop that is itself a
 * trusted proxy is skipped, the first one that is not is the client. A client cannot jump the queue by prepending
 * entries, because only what trusted proxies appended is skipped. Header entries are parsed as IP literals only; a
 * name is never resolved.
 */
public record TrustedProxies(List<Block> blocks) {

    public TrustedProxies {
        blocks = List.copyOf(blocks);
    }

    /** Comma separated IPs and CIDR blocks, e.g. {@code "127.0.0.1, 172.28.0.0/16, ::1"}; blank = none. */
    public static TrustedProxies parse(String csv) {
        List<Block> blocks = new ArrayList<>();
        if (csv != null) {
            for (String entry : csv.split(",")) {
                String trimmed = entry.strip();
                if (!trimmed.isEmpty()) {
                    blocks.add(Block.parse(trimmed));
                }
            }
        }
        return new TrustedProxies(blocks);
    }

    public static TrustedProxies none() {
        return new TrustedProxies(List.of());
    }

    public boolean trusts(InetAddress address) {
        return blocks.stream().anyMatch(block -> block.contains(address));
    }

    /**
     * @param peer the TCP peer address (IP literal)
     * @param forwardedFor the {@code X-Forwarded-For} header, may be null
     * @return the address to treat as the client
     */
    public String clientAddress(String peer, String forwardedFor) {
        Optional<InetAddress> hop = literal(peer);
        if (hop.isEmpty() || !trusts(hop.get()) || forwardedFor == null || forwardedFor.isBlank()) {
            return peer;
        }
        String[] entries = forwardedFor.split(",");
        String client = peer;
        for (int i = entries.length - 1; i >= 0; i--) {
            String entry = entries[i].strip();
            Optional<InetAddress> address = literal(entry);
            if (address.isEmpty()) {
                return client; // garbage in the chain: stop at the last address we could verify
            }
            client = address.get().getHostAddress();
            if (!trusts(address.get())) {
                return client;
            }
        }
        return client;
    }

    private static Optional<InetAddress> literal(String text) {
        if (text == null || text.isEmpty()) {
            return Optional.empty();
        }
        try {
            return Optional.of(InetAddress.ofLiteral(text));
        } catch (IllegalArgumentException notALiteral) {
            return Optional.empty();
        }
    }

    /** One IP ({@code /32} or {@code /128}) or CIDR block. */
    public record Block(byte[] network, int prefixLength) {

        static Block parse(String text) {
            int slash = text.indexOf('/');
            String ip = slash < 0 ? text : text.substring(0, slash);
            InetAddress address = TrustedProxies.literal(ip).orElseThrow(
                    () -> new IllegalArgumentException("trusted proxy is not an IP or CIDR: " + text));
            byte[] bytes = address.getAddress();
            int prefix = slash < 0 ? bytes.length * 8 : Integer.parseInt(text.substring(slash + 1));
            if (prefix < 0 || prefix > bytes.length * 8) {
                throw new IllegalArgumentException("bad prefix length in " + text);
            }
            return new Block(bytes, prefix);
        }

        boolean contains(InetAddress address) {
            byte[] candidate = address.getAddress();
            if (candidate.length != network.length) {
                return false;
            }
            int fullBytes = prefixLength / 8;
            if (!Arrays.equals(candidate, 0, fullBytes, network, 0, fullBytes)) {
                return false;
            }
            int rest = prefixLength % 8;
            if (rest == 0) {
                return true;
            }
            int mask = 0xFF << (8 - rest) & 0xFF;
            return (candidate[fullBytes] & mask) == (network[fullBytes] & mask);
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Block b && b.prefixLength == prefixLength && Arrays.equals(b.network, network);
        }

        @Override
        public int hashCode() {
            return 31 * Arrays.hashCode(network) + prefixLength;
        }

        @Override
        public String toString() {
            return format(network) + "/" + prefixLength;
        }

        private static String format(byte[] bytes) {
            try {
                return InetAddress.getByAddress(bytes).getHostAddress();
            } catch (java.net.UnknownHostException impossible) {
                return Arrays.toString(bytes);
            }
        }
    }
}
