package com.observability.process;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.dto.ProcessEvidenceVO;
import com.observability.dto.ProcessEvidenceVO.ChannelStatus;
import com.observability.dto.ProcessEvidenceVO.EvidenceRefVO;
import com.observability.dto.ProcessEvidenceVO.ProcessRecordVO;
import com.observability.dto.ProcessEvidenceVO.SystemStatus;
import com.observability.model.SpanEntity;
import com.observability.repository.SpanRepository;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * 推理过程 typed Reader（设计 §8.3）。
 *
 * <p>无缓存、只读、一次按授权系统读取整条 Trace 的物理行，然后在单次快照内完成
 * 同身份去重、元数据/期限判定、来源诊断与批量上限控制。到期判据严格为
 * {@code now >= expires_at}；到期只表示不可读，不表示已删除。</p>
 *
 * <p>本类不包含访问控制决策：调用方必须在进入 Reader 前完成 Trace 级授权。</p>
 */
@Service
public class ProcessEventReader {

    public static final int MAX_SCAN_SPANS = 256;
    public static final int MAX_SCAN_BYTES = 1024 * 1024;
    public static final int MAX_RECORDS_PER_TRACE = 256;
    public static final int MAX_BYTES_PER_TRACE = 128 * 1024;

    public static final String CAPTURED = "CAPTURED";
    public static final String PARTIAL = "PARTIAL";
    public static final String DISABLED = "DISABLED";
    public static final String UNAVAILABLE = "UNAVAILABLE";
    public static final String EXPIRED = "EXPIRED";
    public static final String CONFLICT = "CONFLICT";

    public static final String NONE = "NONE";
    public static final String CAPTURE_DISABLED = "CAPTURE_DISABLED";
    public static final String METADATA_UNAVAILABLE = "METADATA_UNAVAILABLE";
    public static final String IDENTITY_CONFLICT = "IDENTITY_CONFLICT";
    public static final String QUERY_LIMIT_REACHED = "QUERY_LIMIT_REACHED";
    public static final String TEMPLATE_UNAVAILABLE = "TEMPLATE_UNAVAILABLE";
    public static final String SOURCE_NOT_EMITTED = "SOURCE_NOT_EMITTED";

    private static final Pattern SHA256 = Pattern.compile("[a-f0-9]{64}");

    private final SpanRepository spanRepository;
    private final ProcessEventValidator validator;
    private final ProcessSourceProfile profile;
    private final TraceProcessProperties properties;
    private final ObjectMapper objectMapper;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private ProcessDemoAdmission processDemoAdmission;

    public ProcessEventReader(SpanRepository spanRepository, ProcessEventValidator validator,
                              ProcessSourceProfile profile, TraceProcessProperties properties,
                              ObjectMapper objectMapper) {
        this.spanRepository = spanRepository;
        this.validator = validator;
        this.profile = profile;
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    public ProcessEvidenceVO read(String traceId, Set<String> authorizedSystemKeys, Instant now) {
        if (processDemoAdmission != null && processDemoAdmission.hides(traceId)) {
            return unavailable("SOURCE_STATUS_UNKNOWN");
        }
        Instant evaluatedAt = now.truncatedTo(ChronoUnit.MILLIS);
        Set<String> authorized = authorizedSystemKeys == null ? Set.of() : authorizedSystemKeys;
        if (traceId == null || authorized.isEmpty()) {
            return emptyEvidence(evaluatedAt, CAPTURE_DISABLED, List.of(CAPTURE_DISABLED), Map.of());
        }
        List<SpanEntity> rows = spanRepository.findByTraceIdInAndSystemKeyIn(List.of(traceId), authorized);
        return readRows(rows, authorized, evaluatedAt);
    }

    /** 审计失败或读取异常时的固定不可用结果：普通详情仍可返回，但不返回过程内容。 */
    public ProcessEvidenceVO unavailable(String reasonCode) {
        return new ProcessEvidenceVO(
                ProcessVocabulary.SCHEMA_VERSION,
                capabilities(Set.of(), Map.of(), List.of(), Set.of()),
                List.of(),
                UNAVAILABLE,
                List.of(reasonCode),
                limits(),
                null);
    }

    private ProcessEvidenceVO readRows(List<SpanEntity> rowsIn, Set<String> authorized, Instant evaluatedAt) {
        Set<String> reasons = new TreeSet<>();
        List<SpanEntity> rows = new ArrayList<>(rowsIn);
        rows.sort(Comparator.comparing(SpanEntity::getStartTime, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(SpanEntity::getSpanId, Comparator.nullsLast(Comparator.naturalOrder())));

        boolean limitReached = false;
        long scanBytes = 0;
        List<SpanEntity> scan = new ArrayList<>();
        for (SpanEntity row : rows) {
            long bytes = utf8(row.getAttributes()).length;
            if (scan.size() >= MAX_SCAN_SPANS || scanBytes + bytes > MAX_SCAN_BYTES) {
                limitReached = true;
                break;
            }
            scan.add(row);
            scanBytes += bytes;
        }

        Map<String, List<SpanEntity>> groups = new LinkedHashMap<>();
        for (SpanEntity row : scan) {
            groups.computeIfAbsent(row.getSpanId(), k -> new ArrayList<>()).add(row);
        }

        Set<String> visibleSpanIds = new LinkedHashSet<>();
        for (SpanEntity row : scan) {
            visibleSpanIds.add(row.getSpanId());
        }

        boolean metadataMissing = false;
        boolean expired = false;
        boolean conflict = false;
        boolean undeclared = false;
        boolean templateMissing = false;
        List<Pending> pending = new ArrayList<>();
        Map<String, String> recordSystem = new HashMap<>();
        Map<String, String> parentBySpan = new HashMap<>();
        Instant earliestExpiry = null;

        for (Map.Entry<String, List<SpanEntity>> group : groups.entrySet()) {
            List<SpanEntity> physical = group.getValue();
            List<Metadata> metadata = new ArrayList<>();
            JsonNode singleAttributes = null;
            boolean hasProcess = false;
            boolean unauthorizedPresence = false;
            for (SpanEntity row : physical) {
                if (!authorized.contains(row.getSystemKey())) {
                    unauthorizedPresence = true;
                }
                String raw = row.getAttributes();
                JsonNode attributes = attributesTree(raw);
                singleAttributes = attributes;
                hasProcess |= attributes == null ? raw != null && raw.contains("obs.process.")
                        : hasProcessMaterial(attributes);
                metadata.add(parseMetadata(attributes));
            }
            if (!hasProcess) continue;
            if (unauthorizedPresence) {
                // 未授权物理行只参与拒绝判定，不参与内容与身份输出。
                conflict = true;
                reasons.add(IDENTITY_CONFLICT);
                continue;
            }
            Metadata meta;
            SpanEntity row;
            if (physical.size() > 1) {
                if (metadata.stream().anyMatch(m -> m == null || m.expiresAt() == null)) {
                    metadataMissing = true;
                    reasons.add(METADATA_UNAVAILABLE);
                    continue;
                }
                if (metadata.stream().anyMatch(m -> m.cleaned() || !evaluatedAt.isBefore(m.expiresAt()))) {
                    expired = true;
                    reasons.add(ProcessEventValidator.RETENTION_EXPIRED);
                    continue;
                }
                // 设计 §9.2：同身份多物理行即使内容一致也始终 CONFLICT，不返回过程内容。
                // 「取最早期限」只用于到期优先判定（上一分支已覆盖），不据此恢复可见性。
                conflict = true;
                reasons.add(IDENTITY_CONFLICT);
                continue;
            } else {
                meta = metadata.get(0);
                row = physical.get(0);
            }
            if (meta == null) {
                metadataMissing = true;
                reasons.add(METADATA_UNAVAILABLE);
                continue;
            }
            if (meta.cleaned() || !evaluatedAt.isBefore(meta.expiresAt())) {
                expired = true;
                reasons.add(ProcessEventValidator.RETENTION_EXPIRED);
                continue;
            }
            if (!meta.conflicts().isEmpty()) {
                conflict = true;
                reasons.add(IDENTITY_CONFLICT);
                continue;
            }
            parentBySpan.put(row.getSpanId(), row.getParentSpanId());
            ProcessEventValidator.ReadOutcome outcome = validator.validateForRead(
                    singleAttributes, new ProcessEventValidator.SpanContext(
                            row.getSystemKey(), row.getServiceName(), meta.producer(), meta.scopeName(), meta.scopeVersion(),
                            row.getSpanId()),
                    evaluatedAt);
            if (outcome.reasonCodes().contains(ProcessEventValidator.UNDECLARED_SOURCE)
                    || outcome.reasonCodes().contains(ProcessEventValidator.CHANNEL_NOT_BUILT)) {
                undeclared = true;
            }
            for (String reason : outcome.reasonCodes()) {
                reasons.add(reason);
            }
            String templateVersion = meta.templateVersion();
            if (!ProcessVocabulary.TEMPLATE_VERSION.equals(templateVersion)) {
                templateMissing = true;
                reasons.add(TEMPLATE_UNAVAILABLE);
            }
            for (int i = 0; i < outcome.records().size(); i++) {
                ProcessEventValidator.ValidatedRecord record = outcome.records().get(i);
                int bytes = i < outcome.recordBytes().size() ? outcome.recordBytes().get(i) : 0;
                JsonNode evidence = ReasoningFragmentEvidence.matches(meta.fragmentEvidence(), record,
                        row.getTraceId(), row.getSpanId(), meta.fragmentProviderCallId())
                        ? meta.fragmentEvidence() : null;
                pending.add(new Pending(row.getSpanId(), row.getSystemKey(), record, meta, bytes, evidence));
                recordSystem.put(record.recordId(), row.getSystemKey());
                if (earliestExpiry == null || meta.expiresAt().isBefore(earliestExpiry)) {
                    earliestExpiry = meta.expiresAt();
                }
            }
        }

        // 总记录数与字节预算：按读取顺序前缀保留。
        List<Pending> kept = new ArrayList<>();
        int bytes = 0;
        for (Pending item : pending) {
            if (kept.size() >= MAX_RECORDS_PER_TRACE || bytes + item.bytes() > MAX_BYTES_PER_TRACE) {
                limitReached = true;
                break;
            }
            kept.add(item);
            bytes += item.bytes();
        }
        if (limitReached) {
            reasons.add(QUERY_LIMIT_REACHED);
        }

        Set<String> availableRecordIds = new LinkedHashSet<>();
        kept.forEach(item -> availableRecordIds.add(item.record().recordId()));

        List<ProcessRecordVO> records = new ArrayList<>();
        for (Pending item : kept) {
            ProcessEventValidator.ValidatedRecord record = item.record();
            String summary = templateMissing ? null : summary(record);
            if (summary == null && !templateMissing) {
                templateMissing = true;
                reasons.add(TEMPLATE_UNAVAILABLE);
            }
            List<EvidenceRefVO> refs = refs(record, visibleSpanIds, availableRecordIds);
            records.add(new ProcessRecordVO(
                    record.recordId(),
                    item.spanId(),
                    record.sourceChannel(),
                    record.sourceKind(),
                    record.recordKind(),
                    record.invocationId(),
                    record.sourceSequence(),
                    record.summaryCode(),
                    summary,
                    record.subjectLabel(),
                    record.ruleId(),
                    record.operator(),
                    record.result(),
                    record.actual(),
                    record.expected(),
                    record.data(),
                    record.causeRecordId(),
                    refs,
                    record.implementationRef(),
                    occurredAt(record.eventTimeNanos()),
                    item.fragmentEvidence()));
        }

        records = enforceSerializedBudget(records, reasons);
        Map<String, ProcessRecordVO> reasoningRecords = records.stream()
                .filter(record -> "REASONING_OBSERVED".equals(record.recordKind()))
                .collect(java.util.stream.Collectors.toMap(ProcessRecordVO::recordId, record -> record,
                        (first, duplicate) -> first));
        if (records.removeIf(record -> {
            if (!"EXPLANATION_PUBLISHED".equals(record.recordKind())) return false;
            ProcessRecordVO cause = reasoningRecords.get(record.causeRecordId());
            return cause == null || !java.util.Objects.equals(recordSystem.get(cause.recordId()),
                    recordSystem.get(record.recordId())) || !(cause.spanId().equals(record.spanId())
                    || cause.spanId().equals(parentBySpan.get(record.spanId())));
        })) {
            reasons.add(ProcessEventValidator.INVALID_CONTENT);
        }

        boolean hasRecords = !records.isEmpty();
        String captureState;
        if (hasRecords) {
            captureState = (reasons.isEmpty() && !limitReached && !metadataMissing && !expired && !conflict && !undeclared)
                    ? CAPTURED : PARTIAL;
        } else if (expired) {
            captureState = EXPIRED;
        } else if (conflict) {
            captureState = CONFLICT;
        } else if (metadataMissing || undeclared) {
            captureState = UNAVAILABLE;
        } else if (!properties.isEnabled()) {
            captureState = DISABLED;
            reasons.add(CAPTURE_DISABLED);
        } else {
            captureState = UNAVAILABLE;
            reasons.add(SOURCE_NOT_EMITTED);
        }

        List<String> reasonCodes = reasons.isEmpty() && hasRecords ? List.of(NONE) : new ArrayList<>(reasons);
        if (hasRecords && reasonCodes.isEmpty()) {
            reasonCodes = List.of(NONE);
        }
        ProcessEvidenceVO.Retention retention = hasRecords && earliestExpiry != null
                ? new ProcessEvidenceVO.Retention(evaluatedAt.toString(),
                earliestExpiry.truncatedTo(ChronoUnit.MILLIS).toString(),
                templateMissing ? null : ProcessVocabulary.TEMPLATE_VERSION)
                : null;

        return new ProcessEvidenceVO(
                ProcessVocabulary.SCHEMA_VERSION,
                capabilities(authorized, recordSystem, kept, rows.stream().map(SpanEntity::getSystemKey)
                        .filter(authorized::contains).collect(java.util.stream.Collectors.toSet())),
                records,
                captureState,
                reasonCodes,
                limits(),
                retention);
    }

    private List<ProcessRecordVO> enforceSerializedBudget(List<ProcessRecordVO> records, Set<String> reasons) {
        List<ProcessRecordVO> current = new ArrayList<>(records);
        while (!current.isEmpty() && serializedBytes(current) > MAX_BYTES_PER_TRACE) {
            current.remove(current.size() - 1);
            reasons.add(QUERY_LIMIT_REACHED);
        }
        return current;
    }

    private int serializedBytes(List<ProcessRecordVO> records) {
        try {
            return utf8(objectMapper.writeValueAsString(records)).length;
        } catch (Exception e) {
            return Integer.MAX_VALUE;
        }
    }

    private ProcessEvidenceVO.Capabilities capabilities(Set<String> authorizedSystems,
                                                        Map<String, String> recordSystem,
                                                        List<Pending> kept,
                                                        Set<String> traceSystems) {
        Set<String> capturedSystems = new LinkedHashSet<>(recordSystem.values());
        Set<String> capturedChannels = new LinkedHashSet<>();
        kept.forEach(item -> capturedChannels.add(item.record().sourceChannel()));

        List<SystemStatus> systems = new ArrayList<>();
        for (String systemKey : new TreeSet<>(authorizedSystems)) {
            String status;
            if (!profile.isConfigured()) {
                status = "NOT_IMPLEMENTED";
            } else if (!profile.configuredSystemKeys().contains(systemKey)) {
                status = ProcessEventValidator.UNDECLARED_SOURCE;
            } else if (capturedSystems.contains(systemKey)) {
                status = CAPTURED;
            } else {
                status = ProcessEventValidator.CHANNEL_NOT_BUILT;
            }
            systems.add(new SystemStatus(systemKey, status));
        }

        List<ChannelStatus> channels = new ArrayList<>();
        Set<String> declaredChannels = new LinkedHashSet<>();
        for (ProcessSourceProfile.Source source : profile.sources()) {
            if (authorizedSystems.contains(source.systemKey())) {
                declaredChannels.addAll(source.channels());
            }
        }
        for (String channel : ProcessVocabulary.channelOrder()) {
            if (!declaredChannels.contains(channel)) {
                continue;
            }
            channels.add(new ChannelStatus(channel,
                    capturedChannels.contains(channel) ? CAPTURED : ProcessEventValidator.CHANNEL_NOT_BUILT));
        }
        boolean enabled = properties.isEnabled();
        Boolean reasoningEnabled = null;
        if (!enabled) {
            reasoningEnabled = false;
        } else if (!traceSystems.isEmpty()) {
            reasoningEnabled = profile.sources().stream()
                    .filter(source -> traceSystems.contains(source.systemKey()))
                    .anyMatch(source -> source.allows("SPRING_MODEL", "REASONING_OBSERVED")
                            || source.allows("JIUWEN_MODEL", "REASONING_OBSERVED"));
        }
        return new ProcessEvidenceVO.Capabilities(enabled, systems, channels, "NOT_PROVEN", reasoningEnabled);
    }

    private ProcessEvidenceVO emptyEvidence(Instant evaluatedAt, String state, List<String> reasons,
                                            Map<String, String> recordSystem) {
        return new ProcessEvidenceVO(
                ProcessVocabulary.SCHEMA_VERSION,
                capabilities(Set.of(), recordSystem, List.of(), Set.of()),
                List.of(),
                state,
                reasons,
                limits(),
                null);
    }

    private ProcessEvidenceVO.Limits limits() {
        return new ProcessEvidenceVO.Limits(
                MAX_RECORDS_PER_TRACE,
                MAX_BYTES_PER_TRACE,
                MAX_SCAN_SPANS,
                MAX_SCAN_BYTES,
                ProcessEventValidator.MAX_RECORDS_PER_SPAN,
                ProcessEventValidator.MAX_PROCESS_BYTES_PER_SPAN);
    }

    private boolean hasProcessMaterial(JsonNode attributes) {
        if (attributes == null) return false;
        if (attributes.has(ProcessVocabulary.SERVER_METADATA_KEY)) return true;
        JsonNode events = attributes.path("otel.events");
        if (events.isTextual()) {
            try {
                events = objectMapper.readTree(events.asText());
            } catch (Exception e) {
                return false;
            }
        }
        if (events != null && events.isArray()) {
            for (JsonNode event : events) {
                if (ProcessVocabulary.RECORD_EVENT_NAME.equals(event.path("name").asText())) return true;
            }
        }
        return false;
    }

    private record Metadata(Instant expiresAt, String templateVersion, List<String> conflicts, boolean cleaned,
                            String producer, String scopeName, String scopeVersion, String fragmentProviderCallId,
                            JsonNode fragmentEvidence) {
    }

    private Metadata parseMetadata(JsonNode root) {
        if (root == null) return null;
        JsonNode node = root.get(ProcessVocabulary.SERVER_METADATA_KEY);
        if (node == null || !node.isTextual()) {
            return null;
        }
        try {
            JsonNode meta = objectMapper.readTree(node.asText());
            if (meta == null || !meta.isObject()
                    || !ProcessVocabulary.SCHEMA_VERSION.equals(text(meta, "schema_version"))) {
                return null;
            }
            String expires = text(meta, "expires_at");
            if (expires == null) {
                return null;
            }
            Instant expiresAt;
            try {
                expiresAt = Instant.parse(expires);
            } catch (Exception e) {
                return null;
            }
            String sha = text(meta, "process_payload_sha256");
            if (sha == null || !SHA256.matcher(sha).matches()) {
                return null;
            }
            String cleanupState = text(meta, "cleanup_state");
            boolean cleaned = "CLEANED".equals(cleanupState);
            List<String> conflicts = new ArrayList<>();
            JsonNode conflictNode = meta.get("conflicts");
            if (conflictNode != null && conflictNode.isArray()) {
                conflictNode.forEach(c -> conflicts.add(c.path("reason").asText("")));
            }
            String producer = text(meta, "source_producer");
            String scopeName = text(meta, "source_scope_name");
            String scopeVersion = text(meta, "source_scope_version");
            if ((meta.has("source_producer") && producer == null)
                    || (meta.has("source_scope_name") && scopeName == null)
                    || (meta.has("source_scope_version") && scopeVersion == null)) {
                return null;
            }
            return new Metadata(expiresAt, text(meta, "template_version"), conflicts, cleaned,
                    producer, scopeName, scopeVersion,
                    text(meta, "fragment_provider_call_id"), meta.get(ReasoningFragmentEvidence.METADATA_KEY));
        } catch (Exception e) {
            return null;
        }
    }

    private JsonNode attributesTree(String rawAttributes) {
        if (rawAttributes == null || rawAttributes.isBlank()) {
            return null;
        }
        try {
            JsonNode node = objectMapper.readTree(rawAttributes);
            return node != null && node.isObject() ? node : null;
        } catch (Exception e) {
            return null;
        }
    }

    private String summary(ProcessEventValidator.ValidatedRecord record) {
        String name = dataText(record.data(), "name");
        String fragments = dataValue(record.data(), "observed_fragments");
        return switch (record.recordKind()) {
            case "MODEL_STARTED" -> "模型调用开始" + suffix(name);
            case "MODEL_COMPLETED" -> "模型调用完成" + suffix(name);
            case "MODEL_FAILED" -> "模型调用失败" + suffix(name);
            case "MODEL_CANCELLED" -> "模型调用取消" + suffix(name);
            case "REASONING_OBSERVED" -> "独立推理阶段元数据（来源未证明） · 片段 " + (fragments == null ? "0" : fragments);
            case "PLAN_DECLARED" -> "公开计划 · " + firstNonNull(
                    dataText(record.data(), "public_label"), dataText(record.data(), "intent"),
                    dataText(record.data(), "step_id"), "未提供");
            case "TOOL_STARTED" -> "工具调用开始" + suffix(name);
            case "TOOL_COMPLETED" -> "工具调用完成" + suffix(name);
            case "TOOL_FAILED" -> "工具调用失败" + suffix(name);
            case "RULE_EVALUATED" -> "规则判定 · " + record.ruleId() + " " + record.operator() + " → " + record.result();
            case "EXPLANATION_PUBLISHED" -> "公开解释 · " + firstNonNull(
                    dataText(record.data(), "public_explanation"), "未提供");
            case "STEP_STARTED" -> "运行步骤开始" + suffix(name);
            case "STEP_COMPLETED" -> "运行步骤完成" + suffix(name);
            case "STEP_FAILED" -> "运行步骤失败" + suffix(name);
            case "STEP_WAITING" -> "运行步骤等待" + suffix(name);
            case "PRESENTATION_OBSERVED" -> "轮次呈现观测 · 片段 " + (fragments == null ? "0" : fragments);
            case "REASONING_MIRROR_OBSERVED" -> "网关镜像观测 · 非空 "
                    + firstNonNull(dataValue(record.data(), "nonempty"), "false")
                    + "，片段 " + (fragments == null ? "0" : fragments);
            default -> null;
        };
    }

    private static String suffix(String name) {
        return name == null || name.isEmpty() ? "" : " · " + name;
    }

    private static String firstNonNull(String... values) {
        for (String value : values) {
            if (value != null && !value.isEmpty()) {
                return value;
            }
        }
        return null;
    }

    private static String dataText(JsonNode data, String key) {
        JsonNode typed = data == null ? null : data.get(key);
        String value = typed == null ? null : text(typed, "value");
        return value;
    }

    private static String dataValue(JsonNode data, String key) {
        return dataText(data, key);
    }

    private List<EvidenceRefVO> refs(ProcessEventValidator.ValidatedRecord record,
                                     Set<String> visibleSpanIds, Set<String> recordIds) {
        JsonNode refs = record.evidenceRefs();
        if (refs == null || !refs.isArray()) {
            return List.of();
        }
        List<EvidenceRefVO> out = new ArrayList<>();
        for (JsonNode ref : refs) {
            String kind = text(ref, "kind");
            String value = text(ref, "ref");
            boolean available;
            if ("SPAN".equals(kind)) {
                available = visibleSpanIds.contains(value);
            } else if ("SOURCE_RECORD".equals(kind)) {
                available = recordIds.contains(value);
            } else {
                available = false;
            }
            out.add(new EvidenceRefVO(kind, available ? value : null, available));
        }
        return out;
    }

    private static String occurredAt(long eventNanos) {
        Instant event = Instant.ofEpochSecond(eventNanos / 1_000_000_000L, eventNanos % 1_000_000_000L);
        return event.truncatedTo(ChronoUnit.MILLIS).toString();
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value != null && value.isTextual() ? value.asText() : null;
    }

    private static byte[] utf8(String value) {
        return (value == null ? "" : value).getBytes(StandardCharsets.UTF_8);
    }

    private record Pending(String spanId, String systemKey,
                           ProcessEventValidator.ValidatedRecord record, Metadata metadata, int bytes,
                           JsonNode fragmentEvidence) {
    }
}
