package com.observability.process.maintenance;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.observability.ingest.ProcessAttributeReadPolicy;
import com.observability.process.ProcessVocabulary;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Pure projection for one already scoped and locked attributes value. */
public final class ProcessCleanupProjection {
    private static final String METADATA = ProcessVocabulary.SERVER_METADATA_KEY;
    private static final Set<String> TOMBSTONE_FIELDS =
            Set.of("schema_version", "expires_at", "template_version", "cleanup_state", "cleaned_at");

    private final ObjectMapper mapper;
    private final ObjectReader strictTree;

    public ProcessCleanupProjection(ObjectMapper mapper) {
        this.mapper = Objects.requireNonNull(mapper);
        this.strictTree = mapper.reader()
                .with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY,
                        DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }

    public enum Status {
        NO_PROCESS, NOT_DUE, ALREADY_REMOVED, READY_TO_UPDATE, BAD_ATTRIBUTES, BAD_METADATA, BAD_EVENTS
    }

    public record Result(Status status, String attributesForUpdate) {
        private static Result unchanged(Status status) {
            return new Result(status, null);
        }
    }

    public Result evaluate(String raw, Instant now) {
        Objects.requireNonNull(now);
        if (raw == null || raw.isBlank()) return Result.unchanged(Status.NO_PROCESS);

        ObjectNode root;
        try {
            if (!(strictTree.readTree(raw) instanceof ObjectNode object)) {
                return Result.unchanged(Status.BAD_ATTRIBUTES);
            }
            root = object;
        } catch (JsonProcessingException invalid) {
            return Result.unchanged(Status.BAD_ATTRIBUTES);
        }

        JsonNode stored = root.remove(METADATA);
        JsonNode meta;
        Instant expiresAt;
        String state;
        try {
            meta = stored == null ? null : stored.isTextual() ? strictTree.readTree(stored.textValue()) : stored;
            expiresAt = meta == null ? null : instant(meta, "expires_at");
            state = meta == null ? null : meta.path("cleanup_state").textValue();
            if (stored != null && (meta == null || !meta.isObject() || expiresAt == null
                    || !ProcessVocabulary.SCHEMA_VERSION.equals(meta.path("schema_version").textValue())
                    || !ProcessVocabulary.TEMPLATE_VERSION.equals(meta.path("template_version").textValue())
                    || !validState(meta, state, expiresAt))) {
                return Result.unchanged(Status.BAD_METADATA);
            }
        } catch (JsonProcessingException | DateTimeParseException invalid) {
            return Result.unchanged(Status.BAD_METADATA);
        }

        if ("ACTIVE".equals(state) && now.isBefore(expiresAt)) {
            return Result.unchanged(Status.NOT_DUE);
        }

        try {
            boolean foundPayload = strip(root);
            if (stored == null) {
                return Result.unchanged(foundPayload ? Status.BAD_METADATA : Status.NO_PROCESS);
            }
            if ("REMOVED".equals(state)) {
                return Result.unchanged(foundPayload ? Status.BAD_METADATA : Status.ALREADY_REMOVED);
            }
            ObjectNode tombstone = mapper.createObjectNode();
            tombstone.set("schema_version", meta.get("schema_version"));
            tombstone.set("expires_at", meta.get("expires_at"));
            tombstone.set("template_version", meta.get("template_version"));
            tombstone.put("cleanup_state", "REMOVED");
            tombstone.put("cleaned_at", now.toString());
            root.set(METADATA, stored.isTextual()
                    ? mapper.getNodeFactory().textNode(mapper.writeValueAsString(tombstone)) : tombstone);
            return new Result(Status.READY_TO_UPDATE, mapper.writeValueAsString(root));
        } catch (JsonProcessingException | InvalidEvents invalid) {
            return Result.unchanged(Status.BAD_EVENTS);
        }
    }

    private static boolean validState(JsonNode meta, String state, Instant expiry) {
        if ("ACTIVE".equals(state)) {
            return instant(meta, "first_accepted_at") != null
                    && meta.path("process_payload_sha256").asText("").matches("[a-f0-9]{64}");
        }
        if (!"REMOVED".equals(state) || meta.size() != TOMBSTONE_FIELDS.size()) return false;
        Instant cleanedAt = instant(meta, "cleaned_at");
        return TOMBSTONE_FIELDS.stream().allMatch(meta::has)
                && cleanedAt != null && !cleanedAt.isBefore(expiry);
    }

    private static Instant instant(JsonNode meta, String key) {
        String value = meta.path(key).textValue();
        return value == null ? null : Instant.parse(value);
    }

    private boolean strip(JsonNode node) throws JsonProcessingException, InvalidEvents {
        boolean changed = false;
        if (node instanceof ObjectNode object) {
            List<String> names = new ArrayList<>();
            object.fieldNames().forEachRemaining(names::add);
            for (String name : names) {
                if (ProcessAttributeReadPolicy.isProcessKey(name)) {
                    object.remove(name);
                    changed = true;
                } else if (ProcessAttributeReadPolicy.OTEL_EVENTS.equals(name)) {
                    changed |= stripEvents(object, name);
                } else {
                    changed |= strip(object.get(name));
                }
            }
        } else if (node instanceof ArrayNode array) {
            for (JsonNode element : array) changed |= strip(element);
        }
        return changed;
    }

    private boolean stripEvents(ObjectNode parent, String name) throws JsonProcessingException, InvalidEvents {
        JsonNode original = parent.get(name);
        JsonNode decoded = original.isTextual() ? strictTree.readTree(original.textValue()) : original;
        if (!(decoded instanceof ArrayNode events)) throw new InvalidEvents();

        boolean changed = false;
        for (int i = events.size() - 1; i >= 0; i--) {
            JsonNode event = events.get(i);
            if (!event.isObject() || !event.path("name").isTextual()) throw new InvalidEvents();
            if (ProcessAttributeReadPolicy.isProcessEventName(event.path("name").textValue())) {
                events.remove(i);
                changed = true;
            } else {
                changed |= strip(event);
            }
        }
        if (changed && original.isTextual()) parent.put(name, mapper.writeValueAsString(events));
        return changed;
    }

    private static final class InvalidEvents extends Exception {
    }
}
