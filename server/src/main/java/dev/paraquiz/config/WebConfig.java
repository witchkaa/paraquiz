package dev.paraquiz.config;

import dev.paraquiz.adapter.in.rest.SpaFallbackResourceResolver;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * One container serves API, socket and the built web app (NFR-7). Registering {@code /**} here replaces Spring Boot's
 * default static mapping with one that falls back to {@code index.html} for client-side routes.
 */
@Configuration(proxyBeanMethods = false)
public class WebConfig implements WebMvcConfigurer {

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        registry.addResourceHandler("/**")
                .addResourceLocations("classpath:/static/")
                .resourceChain(true)
                .addResolver(new SpaFallbackResourceResolver());
    }
}
