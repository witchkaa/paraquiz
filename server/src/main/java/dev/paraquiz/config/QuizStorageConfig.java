package dev.paraquiz.config;

import dev.paraquiz.adapter.out.file.ClasspathSeeds;
import dev.paraquiz.adapter.out.file.FileQuizRepository;
import java.nio.file.Path;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.json.JsonMapper;

/**
 * Quiz storage for EVERY profile: JSON files in {@code paraquiz.data-dir} (ADR-0006). Quizzes are durable teacher
 * content, unlike rooms, so they do not move to Redis; in the cluster the instances share the directory as a volume.
 */
@Configuration(proxyBeanMethods = false)
public class QuizStorageConfig {

    @Bean
    FileQuizRepository quizRepository(@Value("${paraquiz.data-dir}") Path dataDir, JsonMapper mapper) {
        return new FileQuizRepository(dataDir, mapper, ClasspathSeeds.load("classpath*:seed/*.json"));
    }
}
