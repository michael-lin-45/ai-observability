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
    private static final Set<String> IDENTITY = Set.of("obs.system.key", "system_key", "producer.id", "system_code", "service.name", "deployment.environment.name");
    private final TelemetrySystemDiscovery discovery;
    private final SystemResolver resolver;
    @org.springframework.beans.factory.annotation.Autowired
    private com.observability.openjiuwen.ObservationIdentityQuarantine quarantine;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private DifyNativeAdmission difyNativeAdmission;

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
                if (!seen.add(key)) {
                    recordRejection(signal, resource, "DUPLICATE_RESOURCE_IDENTITY");
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "DUPLICATE_RESOURCE_IDENTITY");
                }
                var value = attribute.path("value").path("stringValue");
                if (!value.isTextual() || value.textValue().isBlank()) {
                    reject(signal, resource, "INVALID_RESOURCE_IDENTITY");
                }
                if (IngestMaskingPolicy.wouldMaskText(value.textValue())) {
                    reject(signal, resource, "INVALID_RESOURCE_IDENTITY");
                }
                values.put(key, value.textValue());
            }
            String explicit = values.get("obs.system.key");
            if (explicit != null) {
                String legacy = values.putIfAbsent("system_key", explicit);
                if (legacy != null && !legacy.equals(explicit)) {
                    reject(signal, resource, SystemResolution.CONFLICTING_IDENTITY);
                }
            }
            // A declared resource identity must not override an independently registered service.
            String service = values.get("service.name");
            boolean nativeWriter = difyNativeAdmission != null && difyNativeAdmission.nativePrincipal(principal);
            if (nativeWriter && (!"traces".equals(signal)
                    || !difyNativeAdmission.resourceAllowed(principal, service, values.get("producer.id")))) {
                reject(signal, resource, "WRITER_BINDING_DENIED");
            }
            if (principal.writer() != null && !nativeWriter && (!principal.allowsWriter(service)
                    || !principal.allowsWriter(values.get("producer.id"))
                    || !principal.allowsSystem(resolver.resolveProducer(principal.writer()).systemKey())
                    || !principal.allowsSystem(resolver.resolveResource(service, Map.of("deployment.environment.name",
                            values.getOrDefault("deployment.environment.name", ""))).systemKey()))) {
                reject(signal, resource, "WRITER_BINDING_DENIED");
            }
            if (service != null && (explicit != null || values.containsKey("system_key")
                    || values.containsKey("producer.id") || values.containsKey("system_code"))) {
                var membership = resolver.resolveResource(service, Map.of("deployment.environment.name",
                        values.getOrDefault("deployment.environment.name", "")));
                var declared = resolver.resolveResource(service, values);
                if (membership.matched() && (!declared.matched() || !membership.systemKey().equals(declared.systemKey()))) {
                    reject(signal, resource, SystemResolution.CONFLICTING_IDENTITY);
                }
            }
            for (var attrs : resource.findValues("attributes")) {
                if (principal.allowsAllSystems() && "logs".equals(signal)) continue;
                if (attrs == resource.path("resource").path("attributes")) continue;
                for (var attribute : attrs) {
                    String key = attribute.path("key").asText();
                    if (principal.writer() != null && Set.of("obs.producer", "service.name", "producer.id").contains(key)
                            && !principal.allowsWriter(attribute.path("value").path("stringValue").textValue())) {
                        reject(signal, resource, "WRITER_BINDING_DENIED");
                    }
                    if (!"producer.id".equals(key) && !"system_key".equals(key) && !"obs.system.key".equals(key)) continue;
                    String claimed = attribute.path("value").path("stringValue").textValue();
                    String expected = "producer.id".equals(key) ? values.get(key) : values.get("system_key");
                    if (claimed == null || !claimed.equals(expected)) {
                        reject(signal, resource, SystemResolution.CONFLICTING_IDENTITY);
                    }
                }
            }
            if (principal.allowsAllSystems()) discovery.discover(values);
            var resolution = resolver.resolveResource(values.get("service.name"), values);
            if (!resolution.matched()) reject(signal, resource, resolution.reasonCode());
            if (!principal.allowsSystem(resolution.systemKey())) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "INGEST_SYSTEM_DENIED");
            }
        }
    }
    private void reject(String signal, JsonNode resource, String reason) {
        recordRejection(signal, resource, reason);
        throw new ResponseStatusException(HttpStatus.FORBIDDEN, "INGEST_SYSTEM_DENIED");
    }

    private void recordRejection(String signal, JsonNode resource, String reason) {
        if (quarantine != null) {
            quarantine.persist(SystemResolution.UNKNOWN, "unknown", signal, "otlp", "otlp",
                    "unknown", reason, resource.path("resource"));
        }
    }
}
