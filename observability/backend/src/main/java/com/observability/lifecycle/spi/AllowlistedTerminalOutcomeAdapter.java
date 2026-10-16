package com.observability.lifecycle.spi;

import com.fasterxml.jackson.core.JsonPointer;
import com.fasterxml.jackson.databind.JsonNode;
import com.observability.ingest.IngestMaskingPolicy;
import java.time.Instant;
import java.util.*;
import java.util.regex.Pattern;

/** Framework/domain-neutral transport projection. The exact OutcomeProfile still owns success. */
public final class AllowlistedTerminalOutcomeAdapter implements TerminalOutcomeAdapter<JsonNode> {
    private static final Set<String> REQUIRED = Set.of("schema_version", "operation_id", "attempt_id", "occurred_at");
    private static final Pattern CREDENTIAL = Pattern.compile("(?i)(authorization|cookie|password|secret|token|api[_-]?key)");
    private static final Pattern TECHNICAL_ID = Pattern.compile("[A-Za-z0-9_.:-]{1,128}");
    private static final Pattern TRACE_PARENT = Pattern.compile("00-[0-9a-f]{32}-[0-9a-f]{16}-0[01]");
    private final String domain, schema;
    private final TerminalSource source;
    private final Map<String, JsonPointer> fields;
    private final IngestMaskingPolicy masking;

    public AllowlistedTerminalOutcomeAdapter(String domain, String schema, TerminalSource source,
            Map<String, String> bodyBindings, IngestMaskingPolicy masking) {
        if (!safeId(domain) || !safeId(schema) || source == null || masking == null || bodyBindings == null
                || !bodyBindings.keySet().containsAll(REQUIRED) || bodyBindings.size() > 32) throw invalid();
        Map<String, JsonPointer> configured = new LinkedHashMap<>();
        try {
            for (var field : bodyBindings.entrySet()) {
                String name = field.getKey(), pointer = field.getValue();
                if (name == null || !name.matches("[A-Za-z][A-Za-z0-9_]{0,63}") || CREDENTIAL.matcher(name).find()
                        || pointer == null || pointer.length() > 256 || !pointer.startsWith("/body/")
                        || CREDENTIAL.matcher(pointer).find() || pointer.contains("~")) throw invalid();
                configured.put(name, JsonPointer.compile(pointer));
            }
        } catch (RuntimeException error) { throw invalid(); }
        this.domain = domain; this.schema = schema; this.source = source;
        this.fields = Map.copyOf(configured); this.masking = masking;
    }

    @Override public Optional<TerminalSignal> adapt(JsonNode payload) {
        if (payload == null || !payload.isObject() || !payload.path("body").isObject()) return Optional.empty();
        Map<String, String> selected = new LinkedHashMap<>();
        for (var binding : fields.entrySet()) {
            JsonNode value = payload.at(binding.getValue());
            if (value.isMissingNode() || value.isNull()) continue;
            if (!value.isValueNode() || value.asText().length() > 4096) throw invalid();
            selected.put(binding.getKey(), value.asText());
        }
        if (!selected.keySet().containsAll(REQUIRED)) return Optional.empty();
        if (!schema.equals(selected.get("schema_version")) || !safeId(selected.get("operation_id"))
                || !safeId(selected.get("attempt_id"))) throw invalid();
        Instant occurred;
        try { occurred = Instant.parse(selected.get("occurred_at")); }
        catch (RuntimeException malformed) { throw invalid(); }
        Map<String, String> safe = new LinkedHashMap<>();
        selected.forEach((key, value) -> { if (!REQUIRED.contains(key)) safe.put(key, masking.maskText(value)); });
        // Header propagation is narrow and explicitly validated. No query/path/header map is copied.
        JsonNode headers = payload.path("headers");
        if (headers.isObject()) {
            List<String> candidates = new ArrayList<>();
            headers.fields().forEachRemaining(entry -> {
                if ("traceparent".equalsIgnoreCase(entry.getKey()) && entry.getValue().isTextual()) candidates.add(entry.getValue().asText());
            });
            if (candidates.size() == 1) {
                String parent = candidates.get(0);
                if (TRACE_PARENT.matcher(parent).matches() && !parent.substring(3,35).equals("0".repeat(32))
                        && !parent.substring(36,52).equals("0".repeat(16))) safe.put("traceparent", parent);
            }
        }
        return Optional.of(new TerminalSignal(domain, schema, source, selected.get("operation_id"),
                selected.get("attempt_id"), occurred, safe));
    }

    private static boolean safeId(String value) {
        return value != null && TECHNICAL_ID.matcher(value).matches() && !IngestMaskingPolicy.wouldMaskText(value);
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("TERMINAL_TRANSPORT_INVALID"); }
}
