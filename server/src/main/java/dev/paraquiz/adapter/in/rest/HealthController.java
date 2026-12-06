package dev.paraquiz.adapter.in.rest;

import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET /api/health -> { ok: true, instance }}. The instance id lets the load test and the failover demo see
 * which server behind nginx answered (ADR-0011); the Docker HEALTHCHECK uses it too.
 */
@RestController
public class HealthController {

    private final String instanceId;

    public HealthController(@Value("${paraquiz.instance-id}") String instanceId) {
        this.instanceId = instanceId;
    }

    @GetMapping("/api/health")
    public Map<String, Object> health() {
        return Map.of("ok", true, "instance", instanceId);
    }
}
