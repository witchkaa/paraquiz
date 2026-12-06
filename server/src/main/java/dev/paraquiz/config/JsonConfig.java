package dev.paraquiz.config;

import dev.paraquiz.adapter.in.ws.json.WireJson;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.json.JsonMapper;

/**
 * Replaces Spring Boot's auto-configured {@link JsonMapper} with the wire mapper, so REST bodies, WebSocket frames and
 * quiz files share one mapping and the contract tests cover all of them.
 */
@Configuration(proxyBeanMethods = false)
public class JsonConfig {

    @Bean
    JsonMapper jsonMapper() {
        return WireJson.mapper();
    }
}
