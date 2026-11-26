package com.observability.ingest;

import com.fasterxml.jackson.databind.JsonNode;
import com.observability.security.IngestServicePrincipal;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** The same machine scope and discovery policy for both JSON/protobuf OTLP aliases. */
@Component
public class TelemetryIngestScope {
    private static final Set<String> IDENTITY = Set.of("system_key", "producer.id", "system_code", "service.name", "deployment.environment.name");
    private final TelemetrySystemDiscovery discovery;
    private final SystemResolver resolver;
    public TelemetryIngestScope(TelemetrySystemDiscovery discovery, SystemResolver resolver) {
        this.discovery = discovery; this.resolver = resolver;
    }
    public void check(String signal, JsonNode payload) {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || !(auth.getPrincipal() instanceof IngestServicePrincipal principal)) return;
        String field = switch (signal) {case "traces" -> "resourceSpans"; case "logs" -> "resourceLogs"; case "metrics" -> "resourceMetrics"; default -> throw new IllegalArgumentException("Unsupported signal");};
        for (var resource : payload.path(field)) {
            Map<String,String> values = new LinkedHashMap<>();
            Set<String> seen = new java.util.HashSet<>();
            for (var attribute : resource.path("resource").path("attributes")) {
                String key = attribute.path("key").asText();
                if (!IDENTITY.contains(key)) continue;
                if (!seen.add(key)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "DUPLICATE_RESOURCE_IDENTITY");
                var value = attribute.path("value").path("stringValue");
                if (value.isTextual()) values.put(key, value.textValue());
            }
            if (principal.allowsAllSystems()) discovery.discover(values);
            var resolution = resolver.resolveResource(values.get("service.name"), values);
            if (!principal.allowsAllSystems() && (!resolution.matched() || !principal.allowsSystem(resolution.systemKey()))) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "INGEST_SYSTEM_DENIED");
            }
        }
    }
}
