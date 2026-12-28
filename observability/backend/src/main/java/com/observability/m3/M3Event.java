package com.observability.m3;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.ingest.CanonicalJson;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Set;

/** 81A v1. Only opaque, pre-minimized identifiers cross this boundary. */
record M3Event(String actor, String answer, String app, String event, long occurredUs, long point,
               String priorEvent, long priorRevision, String producer, String rating, String release,
               String request, long sequence, String session, String signal, String source,
               String system, String tenant, String turn, long version) {
    static final String UUID = "[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}";
    static final String KEY = "[a-f0-9]{64}";
    static final Set<String> SIGNALS = Set.of("session", "presented", "feedback");
    private static final Set<String> NUMBERS = Set.of("occurredUs", "point", "priorRevision", "sequence", "version");
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    static M3Event parse(byte[] body) throws IOException {
        if (body.length > 4096) throw new IllegalArgumentException();
        // Decode explicitly. Do not autodetect UTF-16 or accept a BOM.
        JsonNode tree = JSON.readTree(new String(body, StandardCharsets.UTF_8));
        if (!tree.isObject() || tree.size() != 20) throw new IllegalArgumentException();
        for (var field : M3Event.class.getRecordComponents()) {
            var node = tree.path(field.getName());
            if (NUMBERS.contains(field.getName()) ? !node.isIntegralNumber() || !node.canConvertToLong()
                    : !node.isTextual()) throw new IllegalArgumentException();
        }
        M3Event event = JSON.treeToValue(tree, M3Event.class);
        event.validate();
        return event;
    }

    private void validate() {
        if (!actor.matches(KEY) || !answer.matches(KEY) || !event.matches(KEY) || !request.matches(KEY)
                || !session.matches(KEY) || !source.matches(KEY) || !turn.matches(KEY)
                || !tenant.matches(UUID) || !app.matches(UUID) || !release.matches(UUID)
                || !producer.matches("[a-zA-Z0-9_.-]{1,64}") || !system.matches("[a-zA-Z0-9_.-]{1,64}")
                || !SIGNALS.contains(signal) || point != 0 || occurredUs <= 0 || sequence <= 0 || version <= 0
                || priorRevision < 0 || (!priorEvent.isEmpty() && !priorEvent.matches(KEY))
                || !Set.of("", "like", "dislike").contains(rating)) throw new IllegalArgumentException();
    }

    boolean validTransition() {
        if (signal.equals("feedback")) return !rating.isEmpty() && (priorEvent.isEmpty() == (priorRevision == 0));
        return rating.isEmpty() && priorEvent.isEmpty() && priorRevision == 0 && version == 1;
    }

    boolean sameAnswer(M3Event other) {
        return actor.equals(other.actor) && answer.equals(other.answer) && session.equals(other.session)
                && request.equals(other.request) && turn.equals(other.turn);
    }

    Instant occurredAt() {
        return Instant.ofEpochSecond(occurredUs / 1_000_000, (occurredUs % 1_000_000) * 1_000);
    }

    String projectedRating() {
        return switch (rating) {
            case "like" -> "satisfied";
            case "dislike" -> "unsatisfied";
            default -> throw new IllegalStateException();
        };
    }

    String digest() {
        return CanonicalJson.sha256Hex(CanonicalJson.canonicalize(JSON.valueToTree(this)));
    }

    String commitKey() {
        return CanonicalJson.sha256Hex(String.join(":", tenant, system, app, producer, signal, event, "0"));
    }

    String businessKey() {
        return CanonicalJson.sha256Hex(String.join(":", tenant, system, app, signal, answer, Long.toString(version)));
    }
}
