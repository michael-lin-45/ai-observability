package com.observability.process.maintenance;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.observability.process.ProcessVocabulary;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static com.observability.process.maintenance.ProcessCleanupProjection.Status.*;
import static org.assertj.core.api.Assertions.assertThat;

class ProcessCleanupProjectionTest {
    private static final String META = ProcessVocabulary.SERVER_METADATA_KEY;
    private static final Instant EXPIRES = Instant.parse("2026-11-09T04:30:00Z");
    private final ObjectMapper mapper = new ObjectMapper();
    private final ProcessCleanupProjection projection = new ProcessCleanupProjection(mapper);

    @Test
    void removesOnlyExpiredProcessDataAndKeepsTheFirstTombstone() throws Exception {
        for (boolean textEvents : List.of(false, true)) {
            ObjectNode root = attributes(textEvents);
            String raw = root.toString();
            var before = projection.evaluate(raw, EXPIRES.minusMillis(1));
            assertThat(before.status()).isEqualTo(NOT_DUE);
            assertThat(before.attributesForUpdate()).isNull();

            var result = projection.evaluate(raw, EXPIRES);
            assertThat(result.status()).isEqualTo(READY_TO_UPDATE);
            JsonNode resultTree = mapper.readTree(result.attributesForUpdate());
            assertThat(resultTree.get("gen_ai.request.model")).isEqualTo(root.get("gen_ai.request.model"));
            assertThat(resultTree.path("nested")).isEqualTo(mapper.readTree("{\"plain\":[42]}"));
            JsonNode events = resultTree.path("otel.events");
            assertThat(events.isTextual()).isEqualTo(textEvents);
            assertThat(textEvents ? mapper.readTree(events.textValue()) : events)
                    .isEqualTo(mapper.readTree("[{\"name\":\"ordinary\",\"attributes\":{\"keep\":true}}]"));

            assertThat(resultTree.path(META).isTextual()).isTrue();
            JsonNode tombstone = mapper.readTree(resultTree.path(META).textValue());
            assertThat(tombstone.size()).isEqualTo(5);
            assertThat(tombstone.path("cleanup_state").asText()).isEqualTo("REMOVED");
            assertThat(tombstone.path("cleaned_at").asText()).isEqualTo(EXPIRES.toString());
            assertThat(tombstone.path("expires_at").asText()).isEqualTo(EXPIRES.toString());
            assertThat(tombstone.path("template_version").asText()).isEqualTo(ProcessVocabulary.TEMPLATE_VERSION);
            assertThat(result.attributesForUpdate()).doesNotContain("canary", "process_payload_sha256");
            var retry = projection.evaluate(result.attributesForUpdate(), EXPIRES.plusSeconds(90));
            assertThat(retry.status()).isEqualTo(ALREADY_REMOVED);
            assertThat(retry.attributesForUpdate()).isNull();
        }
    }

    @Test
    void refusesMalformedInputsAndProcessWithoutServerMetadata() throws Exception {
        assertUnchanged("{\"x\":1,\"x\":2}", BAD_ATTRIBUTES);
        assertUnchanged("{} {}", BAD_ATTRIBUTES);
        assertUnchanged("{\"ordinary\":1}", NO_PROCESS);
        assertUnchanged("{\"obs.process.payload\":\"canary\"}", BAD_METADATA);
        ObjectNode root = attributes(true);
        root.put("otel.events", "[{\"name\":\"ordinary\",\"name\":\"obs.process.record.v1\"}]");
        assertUnchanged(root.toString(), BAD_EVENTS);
        root.put(META, "{\"schema_version\":\"1\",\"expires_at\":\"bad\"}");
        assertUnchanged(root.toString(), BAD_METADATA);
    }

    @Test
    void refusesTombstoneWithResidualProcessPayload() throws Exception {
        var cleaned = projection.evaluate(attributes(false).toString(), EXPIRES.plusMillis(1));
        ObjectNode dirty = (ObjectNode) mapper.readTree(cleaned.attributesForUpdate());
        dirty.put("obs.process.payload", "canary");
        assertUnchanged(dirty.toString(), BAD_METADATA);
    }

    private void assertUnchanged(String raw, ProcessCleanupProjection.Status status) {
        var result = projection.evaluate(raw, EXPIRES);
        assertThat(result.status()).isEqualTo(status);
        assertThat(result.attributesForUpdate()).isNull();
    }

    private ObjectNode attributes(boolean textEvents) throws Exception {
        ObjectNode root = mapper.createObjectNode();
        root.put("gen_ai.request.model", "ordinary-model");
        root.putObject("nested").put("obs.process.payload", "canary").putArray("plain").add(42);
        var events = mapper.readTree("""
                [{"name":"obs.process.record.v1","attributes":{"payload":"canary"}},
                 {"name":"ordinary","attributes":{"keep":true,"obs.process.copy":"canary"}}]
                """);
        if (textEvents) root.put("otel.events", events.toString());
        else root.set("otel.events", events);
        ObjectNode meta = mapper.createObjectNode();
        meta.put("schema_version", ProcessVocabulary.SCHEMA_VERSION);
        meta.put("template_version", ProcessVocabulary.TEMPLATE_VERSION);
        meta.put("first_accepted_at", EXPIRES.minusSeconds(604800).toString());
        meta.put("expires_at", EXPIRES.toString());
        meta.put("process_payload_sha256", "a".repeat(64));
        meta.put("cleanup_state", "ACTIVE");
        root.put(META, meta.toString());
        return root;
    }
}
