package dev.paraquiz.adapter.out.file;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/**
 * Reads the bundled sample quizzes ({@code classpath:seed/*.json}). Spring's resolver because listing a classpath
 * directory inside a boot jar is not possible with the JDK alone.
 */
public final class ClasspathSeeds {

    private ClasspathSeeds() {}

    public static List<String> load(String pattern) {
        try {
            List<String> seeds = new ArrayList<>();
            for (Resource resource : new PathMatchingResourcePatternResolver().getResources(pattern)) {
                seeds.add(resource.getContentAsString(StandardCharsets.UTF_8));
            }
            return List.copyOf(seeds);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read seeds " + pattern, e);
        }
    }
}
