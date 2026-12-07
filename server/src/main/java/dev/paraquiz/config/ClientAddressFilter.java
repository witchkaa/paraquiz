package dev.paraquiz.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Objects;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Replaces the request's remote address with the client behind a trusted proxy ({@link TrustedProxies}), for REST
 * and for the WebSocket handshake alike. The adapters then simply use the remote address as the client key and never
 * read {@code X-Forwarded-For} themselves (review R10).
 */
public final class ClientAddressFilter extends OncePerRequestFilter {

    static final String FORWARDED_FOR = "X-Forwarded-For";

    private final TrustedProxies proxies;

    public ClientAddressFilter(TrustedProxies proxies) {
        this.proxies = Objects.requireNonNull(proxies, "proxies");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String peer = request.getRemoteAddr();
        String client = proxies.clientAddress(peer, request.getHeader(FORWARDED_FOR));
        chain.doFilter(client.equals(peer) ? request : new ClientRequest(request, client), response);
    }

    /** The request as seen from the client behind the proxy. */
    private static final class ClientRequest extends HttpServletRequestWrapper {
        private final String client;

        ClientRequest(HttpServletRequest request, String client) {
            super(request);
            this.client = client;
        }

        @Override
        public String getRemoteAddr() {
            return client;
        }

        @Override
        public String getRemoteHost() {
            return client;
        }
    }
}
