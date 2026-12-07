package dev.paraquiz.config;

import dev.paraquiz.adapter.in.rest.SpaFallbackResourceResolver;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * One container serves API, socket and the built web app (NFR-7). Registering {@code /**} here replaces Spring Boot's
 * default static mapping with one that falls back to {@code index.html} for client-side routes.
 */
@Configuration(proxyBeanMethods = false)
public class WebConfig implements WebMvcConfigurer {

    /**
     * Who the client is, before anything else looks at the request (review R10): {@code paraquiz.trusted-proxies}
     * ({@code TRUSTED_PROXIES}), comma separated IPs or CIDR blocks; empty (the default) trusts no proxy.
     */
    @Bean
    FilterRegistrationBean<ClientAddressFilter> clientAddressFilter(
            @Value("${paraquiz.trusted-proxies:}") String trustedProxies) {
        var registration = new FilterRegistrationBean<>(new ClientAddressFilter(TrustedProxies.parse(trustedProxies)));
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return registration;
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        registry.addResourceHandler("/**")
                .addResourceLocations("classpath:/static/")
                .resourceChain(true)
                .addResolver(new SpaFallbackResourceResolver());
    }
}
