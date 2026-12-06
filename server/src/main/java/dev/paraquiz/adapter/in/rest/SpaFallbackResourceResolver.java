package dev.paraquiz.adapter.in.rest;

import java.io.IOException;
import org.springframework.core.io.Resource;
import org.springframework.web.servlet.resource.PathResourceResolver;

/**
 * Serves the bundled web client from {@code classpath:/static/} and answers client-side routes ({@code /play/123456},
 * {@code /host/game/123456}, ...) with {@code index.html}, so a reload or a shared link opens the app instead of a 404.
 *
 * <p>Only paths without a file extension fall back: a missing {@code /assets/app.js} must stay a 404 (otherwise the
 * browser would parse HTML as JavaScript), and {@code /api}, {@code /ws} and {@code /actuator} are never the app.
 */
public final class SpaFallbackResourceResolver extends PathResourceResolver {

    static final String INDEX = "index.html";

    @Override
    protected Resource getResource(String resourcePath, Resource location) throws IOException {
        Resource requested = super.getResource(resourcePath, location);
        if (requested != null || !isClientRoute(resourcePath)) {
            return requested;
        }
        Resource index = location.createRelative(INDEX);
        return index.exists() && index.isReadable() ? index : null;
    }

    /** {@code play/123456 -> true}, {@code assets/app.js -> false}, {@code api/quizzes -> false}. */
    static boolean isClientRoute(String resourcePath) {
        String path = resourcePath.startsWith("/") ? resourcePath.substring(1) : resourcePath;
        for (String reserved : new String[] {"api", "ws", "actuator"}) {
            if (path.equals(reserved) || path.startsWith(reserved + "/")) {
                return false;
            }
        }
        String lastSegment = path.substring(path.lastIndexOf('/') + 1);
        return !lastSegment.contains(".");
    }
}
