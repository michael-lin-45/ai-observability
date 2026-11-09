package com.observability.process;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** A bounded companion packet. Its scope and expiry are inherited from the admitted process record. */
public final class ReasoningFragmentEvidence {
    public static final String EVENT_NAME = "obs.process.fragment-evidence.v1";
    public static final String CALL_ATTRIBUTE = "obs.process.provider_call_id";
    public static final String METADATA_KEY = "fragment_evidence_v1";
    public static final String INVALID = "INVALID_FRAGMENT_EVIDENCE";
    private static final int MAX_FRAGMENTS = 128;
    private static final int MAX_WIRE_CHARS = 14 * 1024;
    private static final String REASONING_RECORD = "REASONING_OBSERVED";
    private static final Set<String> FIELDS = Set.of("algorithm", "sourcePath", "providerCallId",
            "traceId", "spanId", "invocationId", "recordId", "fragments");
    private static final Set<String> SOURCES = Set.of("choices[0].delta.reasoning", "choices[0].message.reasoning");
    private static final Pattern CALL_ID = Pattern.compile("(?:chatcmpl-)?[a-f0-9-]{16,64}");
    private static final Pattern HMAC = Pattern.compile("[a-f0-9]{64}");

    private ReasoningFragmentEvidence() {}

    public static JsonNode admit(ObjectMapper mapper, List<ProcessEventValidator.RawEvent> packets,
                                 ProcessEventValidator.IngestOutcome outcome, String traceId, String spanId,
                                 String providerCallId) {
        if (packets.size() != 1) return null;
        var attributes = packets.get(0).attributes();
        String wire = attributes.get(ProcessVocabulary.PAYLOAD_KEY);
        if (attributes.size() != 1 || wire == null || wire.length() > MAX_WIRE_CHARS) return null;
        try {
            JsonNode packet = mapper.reader()
                    .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS,
                            DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
                    .readTree(wire);
            int bytes = mapper.writeValueAsBytes(packet).length
                    + outcome.accepted().stream().mapToInt(ProcessEventValidator.AcceptedEvent::bytes).sum();
            if (bytes > ProcessEventValidator.MAX_PROCESS_BYTES_PER_SPAN) return null;
            for (var accepted : outcome.accepted()) {
                if (matches(packet, accepted.record(), traceId, spanId, providerCallId)) return packet;
            }
            return null;
        } catch (java.io.IOException e) {
            return null;
        }
    }

    public static boolean matches(JsonNode packet, ProcessEventValidator.ValidatedRecord record,
                                  String traceId, String spanId, String providerCallId) {
        if (traceId == null || spanId == null || providerCallId == null || packet == null || !packet.isObject()
                || packet.size() != FIELDS.size() || record.data() == null
                || !REASONING_RECORD.equals(record.recordKind()) || !"SPRING_MODEL".equals(record.sourceChannel())) {
            return false;
        }
        for (String field : FIELDS) {
            if (!packet.has(field) || (!"fragments".equals(field) && !packet.path(field).isTextual())) return false;
        }
        if (!"HMAC-SHA-256".equals(packet.path("algorithm").asText())
                || !SOURCES.contains(packet.path("sourcePath").asText())
                || !CALL_ID.matcher(providerCallId).matches()
                || !providerCallId.equals(packet.path("providerCallId").asText())
                || !traceId.equals(packet.path("traceId").asText())
                || !spanId.equals(packet.path("spanId").asText())
                || !(traceId + spanId).equals(record.invocationId())
                || !record.invocationId().equals(packet.path("invocationId").asText())
                || !record.recordId().equals(packet.path("recordId").asText())) return false;
        JsonNode fragments = packet.path("fragments");
        if (!fragments.isArray() || fragments.isEmpty() || fragments.size() > MAX_FRAGMENTS
                || !Integer.toString(fragments.size()).equals(record.data().path("observed_fragments").path("value").asText())) {
            return false;
        }
        for (JsonNode fragment : fragments) {
            JsonNode length = fragment.path("utf8Bytes");
            JsonNode hmac = fragment.path("hmacSha256");
            if (!fragment.isObject() || fragment.size() != 2 || !length.isIntegralNumber()
                    || !length.canConvertToInt() || length.asInt() < 1 || length.asInt() > 65536
                    || !hmac.isTextual() || !HMAC.matcher(hmac.asText()).matches()) return false;
        }
        return true;
    }
}
