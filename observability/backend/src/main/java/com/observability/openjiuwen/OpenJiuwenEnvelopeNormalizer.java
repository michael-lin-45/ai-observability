package com.observability.openjiuwen;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.observability.ingest.RegisteredSystem;
import com.observability.ingest.SystemDirectory;
import com.observability.ingest.SystemResolution;
import com.observability.ingest.SystemResolver;
import com.observability.metrics.MetricRejectionLedger;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/** Raw wire boundary shared by both OTLP HTTP routes. No payload assertion grants system access. */
@Component
public class OpenJiuwenEnvelopeNormalizer {
    public record Result(JsonNode payload, int quarantined, int metricTraversalQuarantined) { }
    private record Declaration(String value, String reason) { }
    private final ObjectMapper mapper;
    private final SystemDirectory directory;
    private final OpenJiuwenCompatibilityRegistry compatibility;
    private final ObservationIdentityQuarantine quarantine;
    private final MetricRejectionLedger ledger;
    private final OpenJiuwenSessionAliasResolver aliases = new OpenJiuwenSessionAliasResolver();

    public OpenJiuwenEnvelopeNormalizer(ObjectMapper mapper, SystemDirectory directory,
            OpenJiuwenCompatibilityRegistry compatibility, ObservationIdentityQuarantine quarantine,
            MetricRejectionLedger ledger) {
        this.mapper = mapper; this.directory = directory; this.compatibility = compatibility;
        this.quarantine = quarantine; this.ledger = ledger;
    }

    public Result normalize(String signal, JsonNode payload) {
        JsonNode out = payload.deepCopy();
        String resourcesKey = switch (signal) {
            case "traces" -> "resourceSpans"; case "logs" -> "resourceLogs"; case "metrics" -> "resourceMetrics";
            default -> throw new IllegalArgumentException("unsupported signal");
        };
        String scopesKey = switch (signal) {
            case "traces" -> "scopeSpans"; case "logs" -> "scopeLogs"; default -> "scopeMetrics";
        };
        List<RegisteredSystem> registered = directory.systems();
        // Request-local immutable registration snapshot; no per-point system table scans or cross-request cache.
        SystemResolver resolver = new SystemResolver(new SystemDirectory() {
            @Override public List<RegisteredSystem> systems() { return registered; }
            @Override public java.util.Optional<String> systemKeyForProducer(String producer) {
                return directory.systemKeyForProducer(producer);
            }
        });
        int rejected = 0;
        int metricTraversalRejected = 0;
        for (JsonNode resourceBlock : out.path(resourcesKey)) {
            JsonNode resource = resourceBlock.path("resource");
            for (JsonNode scopeBlock : resourceBlock.path(scopesKey)) {
                JsonNode scope = scopeBlock.path("scope");
                if ("metrics".equals(signal)) {
                    for (JsonNode metric : scopeBlock.path("metrics")) {
                        for (String instrument : List.of("sum", "gauge", "histogram", "exponentialHistogram", "summary")) {
                            JsonNode points = metric.path(instrument).path("dataPoints");
                            if (!(points instanceof ArrayNode array)) continue;
                            for (int i = array.size() - 1; i >= 0; i--) {
                                JsonNode point = array.get(i);
                                if (!accept(signal, resource, scope, point,
                                        () -> singleMetric(metric, instrument, point), registered, resolver)) {
                                    array.remove(i); rejected++;
                                    if (Set.of("sum", "gauge", "histogram").contains(instrument)) metricTraversalRejected++;
                                }
                            }
                        }
                    }
                } else {
                    JsonNode items = scopeBlock.path("traces".equals(signal) ? "spans" : "logRecords");
                    if (!(items instanceof ArrayNode array)) continue;
                    for (int i = array.size() - 1; i >= 0; i--) {
                        JsonNode item = array.get(i);
                        if (!accept(signal, resource, scope, item, () -> item, registered, resolver)) {
                            array.remove(i); rejected++;
                        }
                    }
                }
            }
        }
        return new Result(out, rejected, metricTraversalRejected);
    }

    private boolean accept(String signal, JsonNode resource, JsonNode scope, JsonNode item, Supplier<JsonNode> rawItem,
                           List<RegisteredSystem> registered, SystemResolver resolver) {
        List<OpenJiuwenSessionAliasResolver.Candidate> candidates = new ArrayList<>();
        collect(candidates, "resource", resource.path("attributes"));
        collect(candidates, "scope", scope.path("attributes"));
        collect(candidates, "item", item.path("attributes"));
        Map<String, String> resourceIdentity = textMap(resource.path("attributes"));
        String service = resourceIdentity.get("service.name");
        if ("logs".equals(signal)) textMap(item.path("attributes")).forEach(resourceIdentity::putIfAbsent);
        SystemResolution system = resolver.resolveResource(service, resourceIdentity);
        String profile = registered.stream().filter(row -> row.systemKey().equals(system.systemKey()))
                .map(RegisteredSystem::mappingProfile).findFirst().orElse(null);
        boolean declaredFramework = candidates.stream().anyMatch(candidate ->
                Set.of("producer_flavor", "service_language", "source_schema").contains(candidate.key()));
        boolean jiuwen = "openjiuwen-v1".equals(profile);
        if (!jiuwen) {
            // Framework metadata is not a request to opt into the Jiuwen converter. Keep
            // ordinary OTLP from other frameworks, including unfamiliar versions, intact.
            if (declaredFramework && item instanceof ObjectNode object) {
                upsert(object, "obs.identity.conversion_status", "GENERIC_OTLP");
            }
            return true;
        }

        Declaration flavor = declaration(candidates, "producer_flavor");
        Declaration language = declaration(candidates, "service_language");
        Declaration declaredSchema = declaration(candidates, "source_schema");
        Declaration declaredProfile = declaration(candidates, "mapping_profile");
        Declaration producer = declaration(candidates, "producer");
        String schema = declaredSchema.value() == null ? "otlp-json-v1" : declaredSchema.value();
        String reason = first(flavor.reason(), language.reason(), declaredSchema.reason(), declaredProfile.reason(), producer.reason());
        if (reason == null && declaredProfile.value() != null && !declaredProfile.value().equals(profile)) {
            reason = "UNSUPPORTED_PRODUCER_COMBINATION";
        }
        if (reason == null) reason = compatibility.rejection(flavor.value(), language.value(), schema, profile);
        var session = aliases.resolve(candidates, compatibility.aliases(schema));
        var authentication = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        if (session.reason() == null && genericFallback(flavor.value(), language.value(), declaredProfile.value(), profile, reason)
                && authentication != null && authentication.getPrincipal() instanceof com.observability.security.IngestServicePrincipal machine
                && machine.allowsAllSystems()) {
            if (item instanceof ObjectNode object) {
                upsert(object, "obs.identity.conversion_status", "UNRECOGNIZED_FRAMEWORK_CONVERSION");
                upsert(object, "obs.identity.conversion_reason", reason);
            }
            try {
                ObjectNode envelope = mapper.createObjectNode();
                envelope.set("resource", resource.deepCopy()); envelope.set("scope", scope.deepCopy());
                envelope.set("item", rawItem.get().deepCopy());
                quarantine.persist(system.systemKey(), "", signal, schema, flavor.value(), language.value(),
                        "FRAMEWORK_CONVERSION_UNRECOGNIZED", envelope);
            } catch (RuntimeException evidenceUnavailable) {
                ledger.record(system.systemKey(), "identity." + signal, "FRAMEWORK_EVIDENCE_UNAVAILABLE", null);
            }
            ledger.record(system.systemKey(), "identity." + signal, "FRAMEWORK_CONVERSION_UNRECOGNIZED", null);
            return true; // No alias expansion or framework-specific identity is asserted.
        }
        if (reason == null) reason = session.reason();
        String trustedProducer = "";
        if (producer.value() != null) {
            SystemResolution registeredProducer = resolver.resolveProducer(producer.value());
            if (registeredProducer.matched() && registeredProducer.systemKey().equals(system.systemKey())) {
                trustedProducer = producer.value();
            } else if (registeredProducer.matched() && system.matched() && reason == null) {
                reason = "CONFLICTING_IDENTITY";
            }
        }
        if (reason != null) {
            ObjectNode envelope = mapper.createObjectNode();
            envelope.set("resource", resource.deepCopy()); envelope.set("scope", scope.deepCopy());
            envelope.set("item", rawItem.get().deepCopy());
            quarantine.persist(system.systemKey(), trustedProducer, signal, schema, flavor.value(), language.value(), reason, envelope);
            ledger.record(system.systemKey(), "identity." + signal, reason, null);
            return false;
        }
        if (item instanceof ObjectNode object) {
            if (session.sessionId() != null) {
                upsert(object, "session.id", session.sessionId());
                upsert(object, "obs.identity.session_sources", mapper.valueToTree(session.sourceKeys()).toString());
            }
            if (flavor.value() != null || language.value() != null || declaredSchema.value() != null) {
                upsert(object, "obs.identity.source_schema", schema);
                upsert(object, "obs.identity.producer_flavor", flavor.value() == null ? "LEGACY_UNDECLARED" : flavor.value());
                if (language.value() != null) upsert(object, "obs.identity.service_language", language.value());
                if (profile != null) upsert(object, "obs.identity.mapping_profile", profile);
            }
        }
        return true;
    }

    private static boolean genericFallback(String flavor, String language, String declaredProfile, String profile, String reason) {
        if (declaredProfile != null && !declaredProfile.equals(profile)) return false;
        boolean java = "oj-java-develop".equals(flavor), python = "oj-python-highcode".equals(flavor);
        // A recognized protocol's contradictory fields stay invalid, even if a version is
        // unfamiliar. Generic admission never repairs or guesses their framework identity.
        if ((java && language != null && !"java".equals(language))
                || (python && language != null && !"python".equals(language))) return false;
        if ("UNSUPPORTED_SOURCE_SCHEMA".equals(reason)) return true;
        return "UNSUPPORTED_PRODUCER_COMBINATION".equals(reason)
                && ((!java && !python) || language == null);
    }

    /** Materialize evidence only on rejection; never copy every sibling for every metric point. */
    private ObjectNode singleMetric(JsonNode metric, String instrument, JsonNode point) {
        ObjectNode out = mapper.createObjectNode();
        Set<String> instruments = Set.of("sum", "gauge", "histogram", "exponentialHistogram", "summary");
        metric.fields().forEachRemaining(entry -> {
            if (instruments.contains(entry.getKey()) && entry.getValue().isObject()) {
                ObjectNode data = mapper.createObjectNode();
                entry.getValue().fields().forEachRemaining(field -> {
                    if (!"dataPoints".equals(field.getKey())) data.set(field.getKey(), field.getValue().deepCopy());
                });
                if (entry.getValue().has("dataPoints")) {
                    ArrayNode points = data.putArray("dataPoints");
                    if (entry.getKey().equals(instrument)) points.add(point.deepCopy());
                }
                out.set(entry.getKey(), data);
            } else out.set(entry.getKey(), entry.getValue().deepCopy());
        });
        return out;
    }

    private Declaration declaration(List<OpenJiuwenSessionAliasResolver.Candidate> candidates, String key) {
        Set<String> values = new LinkedHashSet<>();
        for (var candidate : candidates) {
            if (!key.equals(candidate.key())) continue;
            JsonNode value = candidate.value();
            if (value == null || value.isNull()) continue;
            if (!value.isObject() || value.size() != 1 || !value.path("stringValue").isTextual()) {
                return new Declaration(null, "INVALID_IDENTITY_DECLARATION");
            }
            String text = value.path("stringValue").textValue().trim();
            if (!text.isEmpty()) values.add(text);
        }
        if (values.size() > 1) return new Declaration(null, "CONFLICTING_IDENTITY_DECLARATION");
        return new Declaration(values.isEmpty() ? null : values.iterator().next(), null);
    }
    private void collect(List<OpenJiuwenSessionAliasResolver.Candidate> out, String source, JsonNode attributes) {
        if (!attributes.isArray()) return;
        for (JsonNode attribute : attributes) if (attribute.path("key").isTextual()) {
            out.add(new OpenJiuwenSessionAliasResolver.Candidate(source, attribute.path("key").textValue(), attribute.get("value")));
        }
    }
    private Map<String, String> textMap(JsonNode attributes) {
        Map<String, String> out = new LinkedHashMap<>();
        if (attributes.isArray()) for (JsonNode attribute : attributes) {
            if (attribute.path("key").isTextual() && attribute.path("value").path("stringValue").isTextual()) {
                out.put(attribute.path("key").textValue(), attribute.path("value").path("stringValue").textValue());
            }
        }
        return out;
    }
    private void upsert(ObjectNode item, String key, String value) {
        ArrayNode attributes = item.withArray("attributes");
        for (int i = attributes.size() - 1; i >= 0; i--) {
            if (key.equals(attributes.get(i).path("key").asText())) attributes.remove(i);
        }
        attributes.addObject().put("key", key).putObject("value").put("stringValue", value);
    }
    private static String first(String... values) {
        for (String value : values) if (value != null) return value;
        return null;
    }
}
