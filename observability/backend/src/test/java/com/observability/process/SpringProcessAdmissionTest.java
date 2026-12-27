package com.observability.process;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.observability.ingest.IngestMaskingPolicy;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class SpringProcessAdmissionTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String EMITTER = "mobile-ai-bank-agent";
    private static final String SERVICE = "mobile-ai-demo";
    private static final String SCOPE = "saa-wealth-recommend";
    private static final String IMPL = "3590ba0100362afcbe8ce191adb4ca526a2644690e33dbc3e3201adee24af6ad";
    private static final String SPAN = "0123456789abcdef";
    private static final Instant NOW = Instant.parse("2026-11-11T02:00:00Z");

    @Test
    void missingResourceProducerUsesUniqueExactSourceAndEmitterRecordId() throws Exception {
        var result = admit(validator(EMITTER), null, SERVICE, SCOPE, event());
        assertThat(result.accepted()).hasSize(1);
        assertThat(result.reasonCodes()).isEmpty();
    }

    @Test
    void serviceAliasCannotReplaceEmitterProducerInIdTuple() throws Exception {
        assertThat(admit(validator(SERVICE), null, SERVICE, SCOPE, event()).accepted()).isEmpty();
    }

    @Test
    void explicitWrongProducerNeverUsesLegacyFallback() throws Exception {
        var validator = validator(EMITTER);
        for (String producer : List.of("", SERVICE, "wrong")) {
            assertThat(admit(validator, producer, SERVICE, SCOPE, event()).accepted()).isEmpty();
        }
    }

    @Test
    void wrongServiceAndScopeNeverUseLegacyFallback() throws Exception {
        var validator = validator(EMITTER);
        assertThat(admit(validator, null, "other", SCOPE, event()).accepted()).isEmpty();
        assertThat(admit(validator, null, SERVICE, "other", event()).accepted()).isEmpty();
    }

    @Test
    void ambiguousSameSystemRejectsMissingProducer() throws Exception {
        assertThat(admit(validator(EMITTER, "second"), null, SERVICE, SCOPE, event()).accepted()).isEmpty();
    }

    @Test
    void wrongImplementationAndRawDisguisedAsSummaryAreRejected() throws Exception {
        var validator = validator(EMITTER);
        var wrongImpl = event().put("implementation_ref", "b".repeat(64));
        assertThat(admit(validator, null, SERVICE, SCOPE, wrongImpl).accepted()).isEmpty();

        var disguised = event();
        var data = (ObjectNode) disguised.get("data");
        String raw = "TEST_ONLY_RAW_SENTINEL";
        typed(data, "content_text", "TEXT", raw);
        typed(data, "content_sha256", "TEXT", hash(raw));
        assertThat(admit(validator, null, SERVICE, SCOPE, disguised).accepted()).isEmpty();
    }

    private static ProcessEventValidator validator(String... producers) {
        var config = JSON.createObjectNode().put("schema_version", "1");
        var sources = config.putArray("sources");
        for (String producer : producers) {
            var source = sources.addObject().put("system_key", "mbank-demo").put("producer", producer)
                    .put("service_name", SERVICE).put("scope_name", SCOPE).put("scope_version", "1")
                    .put("framework", "SAA").put("implementation_ref", IMPL);
            source.putArray("source_channels").add("SPRING_MODEL").add("SPRING_TOOL").add("SPRING_RULE");
            source.putArray("source_kinds").add("MODEL_STAGE").add("TOOL_EXECUTION").add("RULE_RESULT");
            source.putObject("readable_summary").put("source", "CAPTURE_SUMMARY")
                    .put("redaction_version", "saa-recommend-topics-v1");
        }
        var properties = new TraceProcessProperties();
        properties.setEnabled(true);
        properties.setProfileV1(config.toString());
        properties.validate();
        var profile = new ProcessSourceProfile(properties);
        profile.parse();
        return new ProcessEventValidator(profile, new IngestMaskingPolicy());
    }

    private static ObjectNode event() throws Exception {
        String invocation = "a".repeat(32) + SPAN;
        String instance = "w2-offline-fixture";
        String recordId = hash(JSON.writeValueAsString(List.of(EMITTER, instance, invocation, "SPRING_MODEL", "1")));
        var event = JSON.createObjectNode().put("schema_version", "1").put("record_id", recordId)
                .put("source_instance_id", instance).put("invocation_id", invocation)
                .put("source_channel", "SPRING_MODEL").put("source_kind", "MODEL_STAGE")
                .put("record_kind", "REASONING_OBSERVED").put("source_sequence", "1")
                .put("summary_code", "INDEPENDENT_REASONING_OBSERVED").put("offset_ms", "2")
                .put("offset_basis", "INVOCATION_START").put("clock_id", "monotonic-nanos")
                .put("implementation_ref", IMPL);
        var data = event.putObject("data");
        typed(data, "observed_fragments", "INTEGER", "3");
        typed(data, "first_offset_ms", "INTEGER", "1");
        typed(data, "last_offset_ms", "INTEGER", "2");
        String text = "推理片段提及：风险承受能力、波动风险。";
        typed(data, "content_state", "TEXT", "READABLE_SUMMARY");
        typed(data, "content_source", "TEXT", "CAPTURE_SUMMARY");
        typed(data, "content_text", "TEXT", text);
        typed(data, "content_sha256", "TEXT", hash(text));
        typed(data, "content_redaction_version", "TEXT", "saa-recommend-topics-v1");
        return event;
    }

    private static void typed(ObjectNode node, String key, String type, String value) {
        node.putObject(key).put("type", type).put("value", value);
    }

    private static String hash(String text) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
    }

    private static ProcessEventValidator.IngestOutcome admit(ProcessEventValidator validator, String producer,
            String service, String scope, ObjectNode event) {
        var raw = new ProcessEventValidator.RawEvent("obs.process.record.v1",
                Long.toString(NOW.toEpochMilli() * 1_000_000L), Map.of("obs.process.payload", event.toString()));
        var context = new ProcessEventValidator.SpanContext("mbank-demo", service, producer, scope, "1", SPAN);
        return validator.validateForIngest(List.of(raw), context, NOW);
    }
}
