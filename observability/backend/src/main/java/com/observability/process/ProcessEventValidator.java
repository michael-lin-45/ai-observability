package com.observability.process;

import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.observability.ingest.IngestMaskingPolicy;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * 过程事件严格校验（设计 §6、§8）：摄入前校验并规范化，Reader 复验。
 *
 * <p>只接受事件名 {@code obs.process.record.v1} 与唯一字符串属性
 * {@code obs.process.payload}（严格 JSON 对象）。非法内容整条拒收并返回固定原因码，
 * 不保留原文、异常原文或未知键。</p>
 */
@Component
public class ProcessEventValidator {

    public static final String INVALID_SCHEMA = "INVALID_SCHEMA";
    public static final String INVALID_KIND_COMBINATION = "INVALID_KIND_COMBINATION";
    public static final String INVALID_ENCODING = "INVALID_ENCODING";
    public static final String INVALID_CONTENT = "INVALID_CONTENT";
    public static final String LIMIT_REACHED = "LIMIT_REACHED";
    public static final String UNDECLARED_SOURCE = "UNDECLARED_SOURCE";
    public static final String CHANNEL_NOT_BUILT = "CHANNEL_NOT_BUILT";
    public static final String CLOCK_INVALID = "CLOCK_INVALID";
    public static final String RETENTION_EXPIRED = "RETENTION_EXPIRED";

    public static final int MAX_PAYLOAD_BYTES = 2048;
    private static final int MAX_VENDOR_SUMMARY_BYTES = 4 * 1024;
    private static final int MAX_VENDOR_SUMMARY_PAYLOAD_BYTES = 8 * 1024;
    public static final int MAX_DIRECT_FIELDS = 32;
    public static final int MAX_DATA_KEYS = 8;
    public static final int MAX_REFS = 4;
    public static final int MAX_RECORDS_PER_SPAN = 32;
    public static final int MAX_PROCESS_BYTES_PER_SPAN = 16 * 1024;
    public static final int MAX_EVENTS_PER_SPAN = 64;
    public static final int MAX_EVENT_BYTES_PER_SPAN = 64 * 1024;
    public static final int MAX_TEXT_CODEPOINTS = 256;
    public static final int MAX_REDACTION_VERSION_CHARS = 64;
    public static final int MAX_IDENTIFIER_LENGTH = 128;

    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}");
    private static final Pattern SHA256 = Pattern.compile("[a-f0-9]{64}");
    private static final Pattern UNSIGNED_DECIMAL = Pattern.compile("(0|[1-9][0-9]{0,18})");
    private static final Pattern POSITIVE_DECIMAL = Pattern.compile("[1-9][0-9]{0,18}");
    private static final Pattern SIGNED_INTEGER = Pattern.compile("(0|-?[1-9][0-9]{0,18})");
    private static final Pattern DECIMAL = Pattern.compile("-?[0-9]+(\\.[0-9]{1,6})?");

    private static final Set<String> REQUIRED_FIELDS = Set.of(
            "schema_version", "record_id", "source_instance_id", "source_channel", "source_kind",
            "record_kind", "invocation_id", "source_sequence", "summary_code");

    private static final Set<String> OPTIONAL_FIELDS = Set.of(
            "execution_id", "tool_call_id", "step_id", "graph_run_id", "session_id", "turn_id",
            "offset_basis", "clock_id", "model_role", "attempt", "offset_ms", "cause_record_id",
            "subject_label", "subject_ref", "implementation_ref", "rule_id", "operator", "result",
            "actual", "expected", "data", "evidence_refs");

    public record SpanContext(String systemKey, String serviceName, String producer, String scopeName,
                              String scopeVersion, String spanId) {
        public SpanContext(String systemKey, String serviceName, String scopeName, String scopeVersion, String spanId) {
            this(systemKey, serviceName, null, scopeName, scopeVersion, spanId);
        }
    }

    public record RawEvent(String name, String timeUnixNano, Map<String, String> attributes) {
    }

    public record ValidatedRecord(
            String recordId, String sourceChannel, String sourceKind, String recordKind,
            String invocationId, String sourceSequence, String summaryCode, String subjectLabel,
            String ruleId, String operator, String result, JsonNode actual, JsonNode expected,
            JsonNode data, String causeRecordId, JsonNode evidenceRefs, String implementationRef,
            long eventTimeNanos, String canonicalPayload) {
    }

    public record AcceptedEvent(JsonNode storedEvent, ValidatedRecord record, int bytes) {
    }

    public record IngestOutcome(List<JsonNode> storedEvents, List<AcceptedEvent> accepted,
                                List<String> reasonCodes, int rejected, int dropped,
                                String canonicalSha, Instant earliestAcceptedEventTime,
                                int expiredRecords) {
        public boolean hasAccepted() {
            return !accepted.isEmpty();
        }
    }

    public record ReadOutcome(List<ValidatedRecord> records, List<String> reasonCodes,
                              List<Integer> recordBytes) {
    }

    private final ProcessSourceProfile profile;
    private final IngestMaskingPolicy maskingPolicy;
    private final ObjectMapper strictMapper;

    public ProcessEventValidator(ProcessSourceProfile profile, IngestMaskingPolicy maskingPolicy) {
        this.profile = profile;
        this.maskingPolicy = maskingPolicy;
        this.strictMapper = JsonMapper.builder()
                .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .build();
    }

    /**
     * 摄入校验：返回按原顺序保留的事件（非过程事件清理保留键后原样保留），
     * 以及过程记录的有限元数据（最早期限、规范 SHA、计数与原因码）。
     */
    public IngestOutcome validateForIngest(List<RawEvent> events, SpanContext ctx, Instant receivedAt) {
        List<JsonNode> stored = new ArrayList<>();
        List<AcceptedEvent> accepted = new ArrayList<>();
        Set<String> reasons = new LinkedHashSet<>();
        int rejected = 0;
        int dropped = 0;
        int expired = 0;
        long processBytes = 0;
        boolean hasProcessEvent = events.stream()
                .anyMatch(e -> e != null && ProcessVocabulary.RECORD_EVENT_NAME.equals(e.name()));

        // 新 profile Span 的全部事件预算：64 条 / 64KiB，按完整事件前缀保留。
        List<RawEvent> budgeted = new ArrayList<>();
        long eventBytes = 0;
        int eventCount = 0;
        for (RawEvent event : events) {
            if (event == null) {
                continue;
            }
            JsonNode storedEvent = toStoredEvent(event);
            int bytes = utf8(storedEvent.toString()).length;
            if (hasProcessEvent && (eventCount >= MAX_EVENTS_PER_SPAN || eventBytes + bytes > MAX_EVENT_BYTES_PER_SPAN)) {
                reasons.add(LIMIT_REACHED);
                dropped++;
                continue;
            }
            budgeted.add(event);
            eventCount++;
            eventBytes += bytes;
            if (eventCount >= MAX_EVENTS_PER_SPAN) {
                reasons.add(LIMIT_REACHED);
            }
        }

        ProcessSourceProfile.Source source = resolveSource(ctx, false);
        if (source == null) {
            reasons.add(profile.isConfigured() ? UNDECLARED_SOURCE : CHANNEL_NOT_BUILT);
        }

        for (RawEvent event : budgeted) {
            if (!ProcessVocabulary.RECORD_EVENT_NAME.equals(event.name())) {
                if (event.name() != null && event.name().startsWith("obs.process.")) {
                    // 未知过程事件名：丢弃内容。
                    reasons.add(INVALID_SCHEMA);
                    rejected++;
                    continue;
                }
                stored.add(toStoredEvent(stripReservedEventAttributes(event)));
                continue;
            }
            if (source == null) {
                rejected++;
                continue;
            }
            ValidationResult result = validatePayload(event, ctx, source, receivedAt);
            if (!result.valid) {
                reasons.addAll(result.reasons);
                rejected++;
                continue;
            }
            ValidatedRecord record = result.record;
            if (record == null) {
                reasons.addAll(result.reasons);
                rejected++;
                continue;
            }
            Instant eventTime = Instant.ofEpochSecond(
                    record.eventTimeNanos() / 1_000_000_000L,
                    record.eventTimeNanos() % 1_000_000_000L);
            Instant expires = eventTime.plus(Duration.ofDays(7));
            if (!receivedAt.isBefore(expires)) {
                // 已到期入站只保存无内容墓碑，不保存过程内容。
                reasons.add(RETENTION_EXPIRED);
                expired++;
                rejected++;
                continue;
            }
            int bytes = utf8(result.canonicalPayload).length;
            if (accepted.size() >= MAX_RECORDS_PER_SPAN || processBytes + bytes > MAX_PROCESS_BYTES_PER_SPAN) {
                reasons.add(LIMIT_REACHED);
                rejected++;
                continue;
            }
            processBytes += bytes;
            JsonNode storedEvent = processEventNode(record.canonicalPayload(), event.timeUnixNano());
            accepted.add(new AcceptedEvent(storedEvent, record, bytes));
            stored.add(storedEvent);
        }

        String sha = canonicalSha(accepted);
        Instant earliest = accepted.stream()
                .map(a -> Instant.ofEpochSecond(a.record().eventTimeNanos() / 1_000_000_000L,
                        a.record().eventTimeNanos() % 1_000_000_000L))
                .min(Comparator.naturalOrder())
                .orElse(null);
        return new IngestOutcome(stored, accepted, new ArrayList<>(reasons), rejected, dropped, sha, earliest, expired);
    }

    /** Reader 从原 attributes JSON 树读取过程事件；不经过 parseAttributes 字符串拍平路径。 */
    public ReadOutcome validateForRead(JsonNode rootAttributes, SpanContext ctx, Instant now) {
        List<ValidatedRecord> records = new ArrayList<>();
        List<Integer> sizes = new ArrayList<>();
        Set<String> reasons = new LinkedHashSet<>();
        if (rootAttributes == null || !rootAttributes.isObject()) {
            return new ReadOutcome(records, new ArrayList<>(reasons), sizes);
        }
        ArrayNode events = extractEvents(rootAttributes, reasons);
        ProcessSourceProfile.Source source = resolveSource(ctx, true);
        if (source == null) {
            reasons.add(profile.isConfigured() ? UNDECLARED_SOURCE : CHANNEL_NOT_BUILT);
            return new ReadOutcome(records, new ArrayList<>(reasons), sizes);
        }
        int processCount = 0;
        int processBytes = 0;
        for (JsonNode event : events) {
            String name = event.path("name").asText("");
            if (!ProcessVocabulary.RECORD_EVENT_NAME.equals(name)) {
                continue;
            }
            Map<String, String> attributes = eventAttributes(event, reasons);
            String payload = attributes == null ? null : attributes.get(ProcessVocabulary.PAYLOAD_KEY);
            if (payload == null) {
                reasons.add(INVALID_SCHEMA);
                continue;
            }
            String time = event.path("timeUnixNano").asText(null);
            RawEvent raw = new RawEvent(name, time, attributes);
            ValidationResult result = validatePayload(raw, ctx, source, now);
            if (!result.valid || result.record == null) {
                reasons.addAll(result.reasons);
                continue;
            }
            int bytes = utf8(result.canonicalPayload).length;
            if (processCount >= MAX_RECORDS_PER_SPAN || processBytes + bytes > MAX_PROCESS_BYTES_PER_SPAN) {
                reasons.add(LIMIT_REACHED);
                break;
            }
            processCount++;
            processBytes += bytes;
            records.add(result.record);
            sizes.add(bytes);
        }
        return new ReadOutcome(records, new ArrayList<>(reasons), sizes);
    }

    private ProcessSourceProfile.Source resolveSource(SpanContext ctx, boolean allowLegacy) {
        if (ctx == null) {
            return null;
        }
        if (ctx.producer() != null) {
            return profile.resolve(ctx.systemKey(), ctx.serviceName(), ctx.producer(),
                    ctx.scopeName(), ctx.scopeVersion()).orElse(null);
        }
        return (allowLegacy
                ? profile.resolveLegacyRead(ctx.systemKey(), ctx.serviceName(), ctx.scopeName(), ctx.scopeVersion())
                : profile.resolveLegacyIngest(ctx.systemKey(), ctx.serviceName(), ctx.scopeName(), ctx.scopeVersion()))
                .orElse(null);
    }

    private ArrayNode extractEvents(JsonNode rootAttributes, Set<String> reasons) {
        JsonNode events = rootAttributes.get("otel.events");
        if (events == null || events.isNull()) {
            return strictMapper.createArrayNode();
        }
        if (events.isTextual()) {
            try {
                events = strictMapper.readTree(events.asText());
            } catch (Exception e) {
                reasons.add(INVALID_ENCODING);
                return strictMapper.createArrayNode();
            }
        }
        if (!events.isArray()) {
            reasons.add(INVALID_ENCODING);
            return strictMapper.createArrayNode();
        }
        return (ArrayNode) events;
    }

    private Map<String, String> eventAttributes(JsonNode event, Set<String> reasons) {
        JsonNode attributes = event.get("attributes");
        if (attributes == null || !attributes.isObject()) {
            reasons.add(INVALID_SCHEMA);
            return null;
        }
        Map<String, String> map = new LinkedHashMap<>();
        attributes.fields().forEachRemaining(entry -> {
            if (ProcessVocabulary.PAYLOAD_KEY.equals(entry.getKey()) && entry.getValue().isTextual()) {
                map.put(entry.getKey(), entry.getValue().asText());
            } else if (entry.getValue().isTextual()) {
                map.put(entry.getKey(), entry.getValue().asText());
            }
        });
        return map;
    }

    private record ValidationResult(boolean valid, List<String> reasons, ValidatedRecord record,
                                    String canonicalPayload) {
        static ValidationResult reject(String reason) {
            return new ValidationResult(false, List.of(reason), null, null);
        }

        static ValidationResult ok(ValidatedRecord record, String canonicalPayload) {
            return new ValidationResult(true, List.of(), record, canonicalPayload);
        }
    }

    private ValidationResult validatePayload(RawEvent event, SpanContext ctx,
                                             ProcessSourceProfile.Source source, Instant reference) {
        if (event.timeUnixNano() == null || event.timeUnixNano().isBlank()) {
            return ValidationResult.reject(CLOCK_INVALID);
        }
        long eventNanos;
        try {
            eventNanos = Long.parseLong(event.timeUnixNano());
        } catch (NumberFormatException e) {
            return ValidationResult.reject(CLOCK_INVALID);
        }
        if (eventNanos <= 0) {
            return ValidationResult.reject(CLOCK_INVALID);
        }
        Instant eventTime = Instant.ofEpochSecond(eventNanos / 1_000_000_000L, eventNanos % 1_000_000_000L);
        if (eventTime.isAfter(reference.plusSeconds(60))) {
            return ValidationResult.reject(CLOCK_INVALID);
        }
        if (event.attributes() == null || event.attributes().size() != 1
                || !event.attributes().containsKey(ProcessVocabulary.PAYLOAD_KEY)) {
            return ValidationResult.reject(INVALID_SCHEMA);
        }
        String payload = event.attributes().get(ProcessVocabulary.PAYLOAD_KEY);
        if (payload == null || payload.isBlank()) {
            return ValidationResult.reject(INVALID_SCHEMA);
        }
        int payloadBytes = utf8(payload).length;
        boolean vendorSource = "VENDOR_SUMMARY".equals(source.readableSummarySource()) && matchesScope(source, ctx);
        if (payloadBytes > (vendorSource ? MAX_VENDOR_SUMMARY_PAYLOAD_BYTES : MAX_PAYLOAD_BYTES)) {
            return ValidationResult.reject(INVALID_CONTENT);
        }
        JsonNode root;
        try {
            root = strictMapper.readTree(payload);
        } catch (Exception e) {
            return ValidationResult.reject(INVALID_ENCODING);
        }
        if (root == null || !root.isObject()) {
            return ValidationResult.reject(INVALID_SCHEMA);
        }
        if (root.size() > MAX_DIRECT_FIELDS) {
            return ValidationResult.reject(INVALID_CONTENT);
        }
        if (!allLeavesTextual(root)) {
            return ValidationResult.reject(INVALID_ENCODING);
        }
        for (String field : fieldNames(root)) {
            if (!REQUIRED_FIELDS.contains(field) && !OPTIONAL_FIELDS.contains(field)) {
                return ValidationResult.reject(INVALID_SCHEMA);
            }
        }
        for (String field : REQUIRED_FIELDS) {
            if (!root.has(field)) {
                return ValidationResult.reject(INVALID_SCHEMA);
            }
        }
        if (!ProcessVocabulary.SCHEMA_VERSION.equals(text(root, "schema_version"))) {
            return ValidationResult.reject(INVALID_SCHEMA);
        }
        String sourceChannel = text(root, "source_channel");
        String sourceKind = text(root, "source_kind");
        String recordKind = text(root, "record_kind");
        String summaryCode = text(root, "summary_code");
        if (!ProcessVocabulary.CHANNELS.contains(sourceChannel)
                || !ProcessVocabulary.KINDS_BY_SOURCE.containsKey(sourceKind)
                || !ProcessVocabulary.ALL_RECORD_KINDS.contains(recordKind)) {
            return ValidationResult.reject(INVALID_KIND_COMBINATION);
        }
        if (!ProcessVocabulary.KINDS_BY_SOURCE.get(sourceKind).contains(recordKind)
                || !ProcessVocabulary.CHANNELS_BY_SOURCE.get(sourceKind).contains(sourceChannel)) {
            return ValidationResult.reject(INVALID_KIND_COMBINATION);
        }
        if (!source.allows(sourceChannel, recordKind)
                || "REASONING_OBSERVED".equals(recordKind) && !matchesScope(source, ctx)) {
            return ValidationResult.reject(UNDECLARED_SOURCE);
        }
        if (!ProcessVocabulary.SUMMARY_BY_KIND.get(recordKind).equals(summaryCode)) {
            return ValidationResult.reject(INVALID_KIND_COMBINATION);
        }
        String recordId = text(root, "record_id");
        if (recordId == null || !SHA256.matcher(recordId).matches()) {
            return ValidationResult.reject(INVALID_SCHEMA);
        }
        String sourceInstanceId = identifier(root, "source_instance_id");
        String invocationId = identifier(root, "invocation_id");
        if (sourceInstanceId == null || invocationId == null) {
            return ValidationResult.reject(INVALID_SCHEMA);
        }
        String sequence = text(root, "source_sequence");
        if (sequence == null || !POSITIVE_DECIMAL.matcher(sequence).matches()) {
            return ValidationResult.reject(INVALID_SCHEMA);
        }
        for (String idField : List.of("execution_id", "tool_call_id", "step_id", "graph_run_id",
                "session_id", "turn_id", "clock_id", "model_role")) {
            if (root.has(idField) && identifier(root, idField) == null) {
                return ValidationResult.reject(INVALID_SCHEMA);
            }
        }
        if (root.has("attempt") && !UNSIGNED_DECIMAL.matcher(text(root, "attempt")).matches()) {
            return ValidationResult.reject(INVALID_SCHEMA);
        }
        if (root.has("offset_ms") && !UNSIGNED_DECIMAL.matcher(text(root, "offset_ms")).matches()) {
            return ValidationResult.reject(INVALID_SCHEMA);
        }
        if ((root.has("cause_record_id") || "EXPLANATION_PUBLISHED".equals(recordKind))
                && identifier(root, "cause_record_id") == null) {
            return ValidationResult.reject(INVALID_SCHEMA);
        }
        if (root.has("subject_label") && !validText(root, "subject_label", MAX_IDENTIFIER_LENGTH)) {
            return ValidationResult.reject(INVALID_CONTENT);
        }
        if (root.has("subject_ref") && !validText(root, "subject_ref", MAX_IDENTIFIER_LENGTH)) {
            return ValidationResult.reject(INVALID_CONTENT);
        }
        if (root.has("implementation_ref")) {
            String ref = text(root, "implementation_ref");
            if (ref == null || !SHA256.matcher(ref).matches()) {
                return ValidationResult.reject(INVALID_SCHEMA);
            }
        }
        if (!validateRecordId(recordId, source, sourceInstanceId, invocationId, sourceChannel, sequence)) {
            return ValidationResult.reject(INVALID_SCHEMA);
        }
        if (!validateRuleFields(root, recordKind)) {
            return ValidationResult.reject(INVALID_SCHEMA);
        }
        JsonNode data = root.get("data");
        if (data != null && (!validateData(data, recordKind)
                || "REASONING_OBSERVED".equals(recordKind) && !validateSummaryApproval(data, root, source, ctx))) {
            return ValidationResult.reject(INVALID_CONTENT);
        }
        int payloadLimit = vendorSource && "REASONING_OBSERVED".equals(recordKind) && isVendorSummary(root.path("data"))
                ? MAX_VENDOR_SUMMARY_PAYLOAD_BYTES : MAX_PAYLOAD_BYTES;
        if (payloadBytes > payloadLimit) {
            return ValidationResult.reject(INVALID_CONTENT);
        }
        JsonNode refs = root.get("evidence_refs");
        if (refs != null && !validateRefs(refs)) {
            return ValidationResult.reject(INVALID_CONTENT);
        }
        if (!validateOffsets(root, sourceChannel, data)) {
            return ValidationResult.reject(INVALID_SCHEMA);
        }

        JsonNode governed = root.deepCopy();
        govern(governed);
        JsonNode canonical = canonicalize(governed);
        String canonicalJson;
        try {
            canonicalJson = strictMapper.writeValueAsString(canonical);
        } catch (Exception e) {
            return ValidationResult.reject(INVALID_ENCODING);
        }
        if (utf8(canonicalJson).length > payloadLimit) {
            return ValidationResult.reject(INVALID_CONTENT);
        }
        ValidatedRecord record = new ValidatedRecord(
                recordId,
                sourceChannel,
                sourceKind,
                recordKind,
                invocationId,
                sequence,
                summaryCode,
                text(canonical, "subject_label"),
                text(canonical, "rule_id"),
                text(canonical, "operator"),
                text(canonical, "result"),
                canonical.get("actual"),
                canonical.get("expected"),
                canonical.get("data"),
                text(canonical, "cause_record_id"),
                canonical.get("evidence_refs"),
                text(canonical, "implementation_ref"),
                eventNanos,
                canonicalJson);
        return ValidationResult.ok(record, canonicalJson);
    }

    private boolean validateRecordId(String recordId, ProcessSourceProfile.Source source,
                                     String sourceInstanceId, String invocationId,
                                     String sourceChannel, String sequence) {
        ArrayNode tuple = strictMapper.createArrayNode();
        tuple.add(source.producer());
        tuple.add(sourceInstanceId);
        tuple.add(invocationId);
        tuple.add(sourceChannel);
        tuple.add(sequence);
        String tupleJson;
        try {
            tupleJson = strictMapper.writeValueAsString(tuple);
        } catch (Exception e) {
            return false;
        }
        return sha256(tupleJson).equals(recordId);
    }

    private boolean validateRuleFields(JsonNode root, String recordKind) {
        boolean ruleKind = "RULE_EVALUATED".equals(recordKind);
        if (!ruleKind) {
            for (String field : List.of("rule_id", "operator", "result", "actual", "expected")) {
                if (root.has(field)) {
                    return false;
                }
            }
            return true;
        }
        String ruleId = text(root, "rule_id");
        String operator = text(root, "operator");
        String result = text(root, "result");
        if (ruleId == null || !ProcessVocabulary.RULE_IDS.contains(ruleId)) {
            return false;
        }
        if ("EQUALS".equals(operator)) {
            if (!Set.of("MATCHED", "NOT_MATCHED").contains(result)) {
                return false;
            }
            return validateTyped(root.get("actual")) && validateTyped(root.get("expected"));
        }
        if ("BRANCH_TAKEN".equals(operator)) {
            if (!Set.of("BRANCH_TAKEN", "NOT_EVALUATED").contains(result)) {
                return false;
            }
            // 分支判定不是实际值比较；actual/expected 若出现仍按类型校验。
            JsonNode actual = root.get("actual");
            JsonNode expected = root.get("expected");
            return (actual == null || validateTyped(actual)) && (expected == null || validateTyped(expected));
        }
        return false;
    }

    private boolean validateTyped(JsonNode node) {
        return validateTyped(node, MAX_TEXT_CODEPOINTS);
    }

    private boolean validateTyped(JsonNode node, int maxTextCodePoints) {
        if (node == null || !node.isObject() || node.size() != 2 || !node.has("type") || !node.has("value")) {
            return false;
        }
        String type = text(node, "type");
        String value = text(node, "value");
        if (type == null || value == null || value.isEmpty() || !ProcessVocabulary.VALUE_TYPES.contains(type)) {
            return false;
        }
        return switch (type) {
            case "TEXT" -> validText(value, maxTextCodePoints);
            case "INTEGER" -> SIGNED_INTEGER.matcher(value).matches() && !"-0".equals(value);
            case "DECIMAL" -> validDecimal(value);
            case "BOOLEAN" -> "true".equals(value) || "false".equals(value);
            default -> false;
        };
    }

    private boolean validDecimal(String value) {
        if (value == null || !DECIMAL.matcher(value).matches() || value.startsWith("+") || value.contains("e")
                || value.contains("E")) {
            return false;
        }
        String unsigned = value.startsWith("-") ? value.substring(1) : value;
        String[] parts = unsigned.split("\\.");
        String integerPart = parts[0];
        String fraction = parts.length > 1 ? parts[1] : null;
        if (integerPart.isEmpty() || (integerPart.startsWith("0") && integerPart.length() > 1)) {
            return false;
        }
        if ("0".equals(integerPart) && (fraction == null || fraction.isEmpty())) {
            // 0 与 0.xxx 合法；-0 非法。
            return !value.startsWith("-");
        }
        int digits = integerPart.replaceFirst("^0(?!$)", "").length() + (fraction == null ? 0 : fraction.length());
        if (digits > 18) {
            return false;
        }
        if (fraction != null && (fraction.isEmpty() || fraction.endsWith("0") || fraction.length() > 6)) {
            return false;
        }
        return true;
    }

    private boolean validateData(JsonNode data, String recordKind) {
        if (!data.isObject() || data.size() > MAX_DATA_KEYS) {
            return false;
        }
        Set<String> allowed = ProcessVocabulary.DATA_KEYS_BY_KIND.get(recordKind);
        boolean vendorSummary = "REASONING_OBSERVED".equals(recordKind) && isVendorSummary(data);
        for (String key : fieldNames(data)) {
            if (!allowed.contains(key)) {
                return false;
            }
            JsonNode typed = data.get(key);
            int maxTextCodePoints = vendorSummary && "content_text".equals(key)
                    ? MAX_VENDOR_SUMMARY_BYTES : MAX_TEXT_CODEPOINTS;
            if (!validateTyped(typed, maxTextCodePoints)) {
                return false;
            }
            String type = text(typed, "type");
            String value = text(typed, "value");
            if (ProcessVocabulary.INTEGER_DATA_KEYS.contains(key)) {
                if (!"INTEGER".equals(type) || !UNSIGNED_DECIMAL.matcher(value).matches()) {
                    return false;
                }
            } else if ("nonempty".equals(key)) {
                if (!"BOOLEAN".equals(type)) {
                    return false;
                }
            } else if (!"TEXT".equals(type)) {
                return false;
            }
            if ("public_explanation".equals(key) && !validText(value, MAX_TEXT_CODEPOINTS)) {
                return false;
            }
        }
        return "REASONING_OBSERVED".equals(recordKind) ? validateReasoningContent(data) : true;
    }

    /**
     * 设计 v0.8 §6.4 内容层：READABLE_SUMMARY 必须四要素齐全且哈希自洽；
     * METADATA_ONLY（或缺省）只允许元数据键，不得夹带任何内容键。
     */
    boolean validateReasoningContent(JsonNode data) {
        String state = data.has("content_state") ? text(data.get("content_state"), "value") : "METADATA_ONLY";
        if (!ProcessVocabulary.CONTENT_STATES.contains(state)) {
            return false;
        }
        for (String key : ProcessVocabulary.CONTENT_KEYS) {
            if (data.has(key) && "METADATA_ONLY".equals(state)) {
                return false;
            }
        }
        if ("METADATA_ONLY".equals(state)) {
            return true;
        }
        String source = data.has("content_source") ? text(data.get("content_source"), "value") : null;
        String content = data.has("content_text") ? text(data.get("content_text"), "value") : null;
        String sha = data.has("content_sha256") ? text(data.get("content_sha256"), "value") : null;
        String version = data.has("content_redaction_version")
                ? text(data.get("content_redaction_version"), "value") : null;
        if (source == null || !ProcessVocabulary.CONTENT_SOURCES.contains(source)) {
            return false;
        }
        boolean vendorSummary = "VENDOR_SUMMARY".equals(source);
        if (!validText(content, vendorSummary ? MAX_VENDOR_SUMMARY_BYTES : MAX_TEXT_CODEPOINTS)
                || content.startsWith("\uFEFF")
                || vendorSummary && utf8(content).length > MAX_VENDOR_SUMMARY_BYTES) {
            return false;
        }
        if (sha == null || !SHA256.matcher(sha).matches() || !sha.equals(sha256Hex(content))) {
            return false;
        }
        return version != null && !version.isBlank() && version.length() <= MAX_REDACTION_VERSION_CHARS;
    }

    private static boolean isVendorSummary(JsonNode data) {
        return "READABLE_SUMMARY".equals(data.path("content_state").path("value").asText())
                && "VENDOR_SUMMARY".equals(data.path("content_source").path("value").asText());
    }

    boolean validateSummaryApproval(JsonNode data, JsonNode event, ProcessSourceProfile.Source source, SpanContext ctx) {
        if (!"READABLE_SUMMARY".equals(data.path("content_state").path("value").asText())) {
            return true;
        }
        String origin = text(data.get("content_source"), "value");
        String version = text(data.get("content_redaction_version"), "value");
        if (!matchesScope(source, ctx)
                || source.implementationRef() == null || !source.implementationRef().equals(text(event, "implementation_ref"))
                || !java.util.Objects.equals(origin, source.readableSummarySource())
                || !java.util.Objects.equals(version, source.readableSummaryVersion())) {
            return false;
        }
        if ("CAPTURE_SUMMARY".equals(origin)) {
            return "saa-recommend-topics-v1".equals(version)
                    && isControlledTopicSummary(text(data.get("content_text"), "value"));
        }
        return true;
    }

    private static boolean matchesScope(ProcessSourceProfile.Source source, SpanContext ctx) {
        return source.scopeName().equals(ctx.scopeName()) && source.scopeVersion().equals(ctx.scopeVersion());
    }

    private static final List<String> SUMMARY_TOPICS = List.of("风险承受能力", "波动风险", "持有期限", "流动性", "收益");

    private static boolean isControlledTopicSummary(String text) {
        String prefix = "推理片段提及：";
        if (!text.startsWith(prefix) || !text.endsWith("。")) {
            return false;
        }
        int previous = -1;
        for (String topic : text.substring(prefix.length(), text.length() - 1).split("、", -1)) {
            int index = SUMMARY_TOPICS.indexOf(topic);
            if (index <= previous) return false;
            previous = index;
        }
        return true;
    }

    private static String sha256Hex(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private boolean validateRefs(JsonNode refs) {
        if (!refs.isArray() || refs.size() > MAX_REFS) {
            return false;
        }
        for (JsonNode ref : refs) {
            if (!ref.isObject() || ref.size() != 2 || !ref.has("kind") || !ref.has("ref")) {
                return false;
            }
            String kind = text(ref, "kind");
            if (!"SPAN".equals(kind) && !"SOURCE_RECORD".equals(kind)) {
                return false;
            }
            if (identifier(ref, "ref") == null) {
                return false;
            }
        }
        return true;
    }

    private boolean validateOffsets(JsonNode root, String channel, JsonNode data) {
        boolean hasOffset = root.has("offset_ms");
        boolean hasBasis = root.has("offset_basis");
        boolean hasClock = root.has("clock_id");
        if (hasBasis != hasClock) {
            return false;
        }
        if (hasOffset || hasBasis) {
            if (!hasOffset || !hasBasis) {
                return false;
            }
            String basis = text(root, "offset_basis");
            if (!ProcessVocabulary.offsetBasisByChannel(channel).contains(basis)) {
                return false;
            }
        }
        if (data != null && data.isObject()) {
            boolean dataOffset = data.has("first_offset_ms") || data.has("last_offset_ms");
            if (dataOffset && (!hasBasis || !hasClock)) {
                return false;
            }
        }
        return true;
    }

    private void govern(JsonNode node) {
        if (node.isObject()) {
            ObjectNode obj = (ObjectNode) node;
            List<String> names = new ArrayList<>();
            obj.fieldNames().forEachRemaining(names::add);
            for (String name : names) {
                JsonNode child = obj.get(name);
                if (child.isTextual()) {
                    String value = child.asText();
                    if (isGovernableText(name)) {
                        String masked = maskingPolicy.maskText(value);
                        obj.put(name, masked == null ? "" : masked);
                    }
                } else {
                    govern(child);
                }
            }
        } else if (node.isArray()) {
            for (JsonNode item : node) {
                govern(item);
            }
        }
    }

    private static boolean isGovernableText(String field) {
        if (Set.of("schema_version", "record_id", "source_instance_id", "source_channel", "source_kind",
                "record_kind", "invocation_id", "source_sequence", "summary_code", "offset_basis",
                "clock_id", "model_role", "attempt", "offset_ms", "cause_record_id", "rule_id",
                "operator", "result", "type", "kind").contains(field)) {
            return false;
        }
        return true;
    }

    private JsonNode canonicalize(JsonNode node) {
        if (node.isObject()) {
            TreeMap<String, JsonNode> sorted = new TreeMap<>();
            node.fields().forEachRemaining(entry -> sorted.put(entry.getKey(), canonicalize(entry.getValue())));
            ObjectNode out = strictMapper.createObjectNode();
            for (Map.Entry<String, JsonNode> entry : sorted.entrySet()) {
                out.set(entry.getKey(), entry.getValue());
            }
            return out;
        }
        if (node.isArray()) {
            ArrayNode out = strictMapper.createArrayNode();
            for (JsonNode item : node) {
                out.add(canonicalize(item));
            }
            return out;
        }
        return node;
    }

    private JsonNode toStoredEvent(RawEvent event) {
        ObjectNode node = strictMapper.createObjectNode();
        node.put("name", event.name() == null ? "" : maskingPolicy.maskText(event.name()));
        if (event.timeUnixNano() != null) {
            node.put("timeUnixNano", event.timeUnixNano());
        }
        if (event.attributes() != null && !event.attributes().isEmpty()) {
            ObjectNode attrs = strictMapper.createObjectNode();
            event.attributes().forEach(attrs::put);
            node.set("attributes", attrs);
        }
        return node;
    }

    private RawEvent stripReservedEventAttributes(RawEvent event) {
        if (event.attributes() == null || event.attributes().isEmpty()) {
            return event;
        }
        Map<String, String> safe = new LinkedHashMap<>();
        event.attributes().forEach((key, value) -> {
            if (key != null && !key.startsWith("obs.process.")) {
                safe.put(key, value);
            }
        });
        return new RawEvent(event.name(), event.timeUnixNano(), safe);
    }

    private JsonNode processEventNode(String canonicalPayload, String timeUnixNano) {
        ObjectNode node = strictMapper.createObjectNode();
        node.put("name", ProcessVocabulary.RECORD_EVENT_NAME);
        if (timeUnixNano != null) {
            node.put("timeUnixNano", timeUnixNano);
        }
        ObjectNode attrs = strictMapper.createObjectNode();
        attrs.put(ProcessVocabulary.PAYLOAD_KEY, canonicalPayload);
        node.set("attributes", attrs);
        return node;
    }

    private String canonicalSha(List<AcceptedEvent> accepted) {
        List<ValidatedRecord> sorted = accepted.stream().map(AcceptedEvent::record)
                .sorted(Comparator.comparing(ValidatedRecord::recordId)).toList();
        ArrayNode canonical = strictMapper.createArrayNode();
        for (ValidatedRecord record : sorted) {
            try {
                canonical.add(strictMapper.readTree(record.canonicalPayload()));
            } catch (Exception e) {
                return "";
            }
        }
        try {
            return sha256(strictMapper.writeValueAsString(canonical));
        } catch (Exception e) {
            return "";
        }
    }

    private static boolean allLeavesTextual(JsonNode node) {
        if (node.isObject() || node.isArray()) {
            for (JsonNode child : node) {
                if (!allLeavesTextual(child)) {
                    return false;
                }
            }
            return true;
        }
        return node.isTextual();
    }

    private static Set<String> fieldNames(JsonNode node) {
        Set<String> names = new LinkedHashSet<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value != null && value.isTextual() ? value.asText() : null;
    }

    private static String identifier(JsonNode node, String field) {
        String value = text(node, field);
        if (value == null || !IDENTIFIER.matcher(value).matches()) {
            return null;
        }
        return value;
    }

    private static boolean validText(JsonNode node, String field, int max) {
        String value = text(node, field);
        return value != null && !value.isEmpty() && validText(value, max);
    }

    private static boolean validText(String value, int max) {
        if (value == null || value.isEmpty()) {
            return false;
        }
        int codePoints = value.codePointCount(0, value.length());
        if (codePoints > max) {
            return false;
        }
        return wellFormed(value);
    }

    private static boolean wellFormed(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (Character.isHighSurrogate(c)) {
                if (i + 1 >= value.length() || !Character.isLowSurrogate(value.charAt(i + 1))) {
                    return false;
                }
                i++;
            } else if (Character.isLowSurrogate(c)) {
                return false;
            }
        }
        return true;
    }

    private static byte[] utf8(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    private static String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }
}
