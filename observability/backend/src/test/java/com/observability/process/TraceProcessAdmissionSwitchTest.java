package com.observability.process;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.observability.dto.OtlpTracePayload;
import com.observability.dto.ProcessEvidenceVO;
import com.observability.ingest.IngestMaskingPolicy;
import com.observability.ingest.RegisteredSystem;
import com.observability.ingest.SystemDirectory;
import com.observability.ingest.SystemResolver;
import com.observability.metrics.BackendMetricCatalog;
import com.observability.metrics.MetricCompatibilityGuard;
import com.observability.metrics.MetricIngestPort;
import com.observability.metrics.MetricRejectionLedger;
import com.observability.metrics.catalog.SemanticMappingRepository;
import com.observability.model.SpanEntity;
import com.observability.repository.LogRepository;
import com.observability.repository.MetricsAggRepository;
import com.observability.repository.SpanRepository;
import com.observability.service.OtlpParserService;
import com.observability.service.RedisMetricsService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 平台 CoT 过程采集准入开关 {@code observability.trace-process.require-d02-window} 单测。
 */
class TraceProcessAdmissionSwitchTest {

    private static final String SYSTEM_KEY = "mobile-bank-jiuwen-java";
    private static final String PRODUCER = "mobile-bank-jiuwen-java";
    private static final String SERVICE_NAME = "mobile-bank-jiuwen-java";
    private static final String SCOPE_NAME = "jiuwen-workflow-bank";
    private static final String SCOPE_VERSION = "1";
    private static final String IMPLEMENTATION_REF = "b".repeat(64);
    private static final String REDACTION_VERSION = "jiuwen-vendor-summary-v1";
    private static final Instant NOW = Instant.parse("2026-11-29T00:00:00Z");

    private static final String PROFILE_V1 = """
            {
              "schema_version": "1",
              "sources": [{
                "system_key": "%s",
                "producer": "%s",
                "service_name": "%s",
                "scope_name": "%s",
                "scope_version": "%s",
                "framework": "JIUWEN",
                "source_channels": ["JIUWEN_MODEL"],
                "source_kinds": ["MODEL_STAGE"],
                "implementation_ref": "%s",
                "readable_summary": {
                  "source": "VENDOR_SUMMARY",
                  "redaction_version": "%s"
                }
              }]
            }
            """.formatted(SYSTEM_KEY, PRODUCER, SERVICE_NAME, SCOPE_NAME, SCOPE_VERSION,
            IMPLEMENTATION_REF, REDACTION_VERSION);

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void requireD02WindowDefaultsToTrueAndBindsFalseFromConfig() {
        TraceProcessProperties defaults = new TraceProcessProperties();
        assertThat(defaults.isRequireD02Window()).isTrue();

        Binder defaultBinder = new Binder(new MapConfigurationPropertySource(Map.of(
                "observability.trace-process.enabled", "true",
                "observability.trace-process.profile-v1", PROFILE_V1)));
        TraceProcessProperties boundDefault = defaultBinder
                .bind("observability.trace-process", TraceProcessProperties.class)
                .get();
        assertThat(boundDefault.isEnabled()).isTrue();
        assertThat(boundDefault.isRequireD02Window()).isTrue();

        Binder relaxedBinder = new Binder(new MapConfigurationPropertySource(Map.of(
                "observability.trace-process.enabled", "true",
                "observability.trace-process.require-d02-window", "false",
                "observability.trace-process.profile-v1", PROFILE_V1)));
        TraceProcessProperties boundFalse = relaxedBinder
                .bind("observability.trace-process", TraceProcessProperties.class)
                .get();
        assertThat(boundFalse.isEnabled()).isTrue();
        assertThat(boundFalse.isRequireD02Window()).isFalse();
    }

    @Test
    void defaultRequireD02WindowTrueKeepsD02AdmissionBlockingAndStripsProcessPayload() throws Exception {
        Harness harness = createHarness(true, NOW);
        String traceId = "1".repeat(32);
        String spanId = "1".repeat(16);
        String summaryText = "模型基于稳健偏好筛选候选产品。";

        OtlpTracePayload wire = tracePayload(traceId, spanId, NOW, SCOPE_NAME, SCOPE_VERSION,
                IMPLEMENTATION_REF, summaryText, sha256(summaryText), "subject-ok");
        int parsed = harness.parser.parseTraces(wire);
        assertThat(parsed).isEqualTo(1);

        assertThat(harness.storedSpans).hasSize(1);
        String storedAttrs = harness.storedSpans.get(0).getAttributes();
        assertThat(storedAttrs).doesNotContain(ProcessVocabulary.SERVER_METADATA_KEY);
        assertThat(storedAttrs).doesNotContain(ProcessVocabulary.RECORD_EVENT_NAME);
        assertThat(harness.rejectionLedger.pendingCount(
                SYSTEM_KEY, ProcessVocabulary.RECORD_EVENT_NAME, "P0_UNBOUND")).isEqualTo(1);

        ProcessEvidenceVO evidence = harness.reader.read(traceId, Set.of(SYSTEM_KEY), NOW);
        assertThat(evidence.captureState()).isEqualTo(ProcessEventReader.UNAVAILABLE);
        assertThat(evidence.records()).isEmpty();
        assertThat(evidence.reasonCodes()).containsExactly(ProcessEventReader.SOURCE_NOT_EMITTED);

        ProcessDemoAdmission admissionSpy = spy(new ProcessDemoAdmission(
                harness.properties, new MockEnvironment(), harness.clock));
        admissionSpy.checkStartup();
        verify(admissionSpy).reserve(List.of());
    }

    @Test
    void requireD02WindowFalseAdmitsJiuwenModelStageVendorSummaryAndPreservesExpiryAndMasking() throws Exception {
        Harness harness = createHarness(false, NOW);
        ProcessDemoAdmission admissionSpy = spy(new ProcessDemoAdmission(
                harness.properties, new MockEnvironment(), harness.clock));
        admissionSpy.checkStartup();
        verify(admissionSpy, never()).reserve(anyList());

        String traceId = "2".repeat(32);
        String spanId = "2".repeat(16);
        String summaryText = "模型推理摘要：核对 R2 稳健型产品与流动性安排。";
        OtlpTracePayload wire = tracePayload(traceId, spanId, NOW, SCOPE_NAME, SCOPE_VERSION,
                IMPLEMENTATION_REF, summaryText, sha256(summaryText), "user-13812345678");

        int parsed = harness.parser.parseTraces(wire);
        assertThat(parsed).isEqualTo(1);
        assertThat(harness.storedSpans).hasSize(1);
        assertThat(harness.storedSpans.get(0).getAttributes()).contains(ProcessVocabulary.SERVER_METADATA_KEY);

        ProcessEvidenceVO evidence = harness.reader.read(traceId, Set.of(SYSTEM_KEY), NOW);
        assertThat(evidence.captureState()).isEqualTo(ProcessEventReader.CAPTURED);
        assertThat(evidence.reasonCodes()).containsExactly(ProcessEventReader.NONE);
        assertThat(evidence.records()).hasSize(1);

        ProcessEvidenceVO.ProcessRecordVO record = evidence.records().get(0);
        assertThat(record.sourceChannel()).isEqualTo("JIUWEN_MODEL");
        assertThat(record.sourceKind()).isEqualTo("MODEL_STAGE");
        assertThat(record.recordKind()).isEqualTo("REASONING_OBSERVED");
        assertThat(record.implementationRef()).isEqualTo(IMPLEMENTATION_REF);
        assertThat(record.subjectLabel()).isEqualTo("user-138****5678");
        assertThat(record.data().path("content_state").path("value").asText()).isEqualTo("READABLE_SUMMARY");
        assertThat(record.data().path("content_source").path("value").asText()).isEqualTo("VENDOR_SUMMARY");
        assertThat(record.data().path("content_text").path("value").asText()).isEqualTo(summaryText);
        assertThat(record.data().path("content_sha256").path("value").asText()).isEqualTo(sha256(summaryText));

        Instant expiresAt = Instant.parse(evidence.retention().expiresAt());
        assertThat(expiresAt).isEqualTo(NOW.plus(Duration.ofDays(7)));

        ProcessEvidenceVO beforeExpiry = harness.reader.read(traceId, Set.of(SYSTEM_KEY), expiresAt.minusMillis(1));
        assertThat(beforeExpiry.captureState()).isEqualTo(ProcessEventReader.CAPTURED);
        assertThat(beforeExpiry.records()).hasSize(1);

        ProcessEvidenceVO atExpiry = harness.reader.read(traceId, Set.of(SYSTEM_KEY), expiresAt);
        assertThat(atExpiry.captureState()).isEqualTo(ProcessEventReader.EXPIRED);
        assertThat(atExpiry.records()).isEmpty();
        assertThat(atExpiry.reasonCodes()).contains(ProcessEventValidator.RETENTION_EXPIRED);
    }

    @Test
    void requireD02WindowFalseStillStrictlyEnforcesImplementationRefScopeShaAndRetention() throws Exception {
        Harness harness = createHarness(false, NOW);
        String summaryText = "模型推理摘要：边界治理校验测试。";

        // 1. implementation_ref mismatch -> INVALID_CONTENT
        String badRefTrace = "3".repeat(32);
        harness.parser.parseTraces(tracePayload(
                badRefTrace, "3".repeat(16), NOW, SCOPE_NAME, SCOPE_VERSION,
                "c".repeat(64), summaryText, sha256(summaryText), "subject-1"));
        assertThat(harness.reader.read(badRefTrace, Set.of(SYSTEM_KEY), NOW).records()).isEmpty();

        // 2. scope mismatch -> UNDECLARED_SOURCE
        String badScopeTrace = "4".repeat(32);
        harness.parser.parseTraces(tracePayload(
                badScopeTrace, "4".repeat(16), NOW, SCOPE_NAME, "99",
                IMPLEMENTATION_REF, summaryText, sha256(summaryText), "subject-2"));
        assertThat(harness.reader.read(badScopeTrace, Set.of(SYSTEM_KEY), NOW).records()).isEmpty();

        // 3. content_sha256 mismatch -> INVALID_CONTENT
        String badShaTrace = "5".repeat(32);
        harness.parser.parseTraces(tracePayload(
                badShaTrace, "5".repeat(16), NOW, SCOPE_NAME, SCOPE_VERSION,
                IMPLEMENTATION_REF, summaryText, "0".repeat(64), "subject-3"));
        assertThat(harness.reader.read(badShaTrace, Set.of(SYSTEM_KEY), NOW).records()).isEmpty();

        // 4. older than 7 days at ingest -> RETENTION_EXPIRED
        String expiredTrace = "6".repeat(32);
        Instant tooOld = NOW.minus(Duration.ofDays(7));
        harness.parser.parseTraces(tracePayload(
                expiredTrace, "6".repeat(16), tooOld, SCOPE_NAME, SCOPE_VERSION,
                IMPLEMENTATION_REF, summaryText, sha256(summaryText), "subject-4"));
        assertThat(harness.reader.read(expiredTrace, Set.of(SYSTEM_KEY), NOW).records()).isEmpty();

        assertThat(harness.rejectionLedger.pendingCount(
                SYSTEM_KEY, ProcessVocabulary.RECORD_EVENT_NAME, ProcessEventValidator.INVALID_CONTENT)).isEqualTo(2);
        assertThat(harness.rejectionLedger.pendingCount(
                SYSTEM_KEY, ProcessVocabulary.RECORD_EVENT_NAME, ProcessEventValidator.UNDECLARED_SOURCE)).isEqualTo(1);
        assertThat(harness.rejectionLedger.pendingCount(
                SYSTEM_KEY, ProcessVocabulary.RECORD_EVENT_NAME, ProcessEventValidator.RETENTION_EXPIRED)).isEqualTo(1);
    }

    private Harness createHarness(boolean requireD02Window, Instant initialNow) {
        TraceProcessProperties properties = new TraceProcessProperties();
        properties.setEnabled(true);
        properties.setRetentionDays(7);
        properties.setRequireD02Window(requireD02Window);
        properties.setProfileV1(PROFILE_V1);

        ProcessSourceProfile profile = new ProcessSourceProfile(properties);
        profile.parse();
        IngestMaskingPolicy maskingPolicy = new IngestMaskingPolicy();
        ProcessEventValidator validator = new ProcessEventValidator(profile, maskingPolicy);

        AtomicReference<Instant> clockRef = new AtomicReference<>(initialNow);
        Clock clock = new Clock() {
            @Override
            public java.time.ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(java.time.ZoneId zone) {
                return Clock.fixed(clockRef.get(), zone);
            }

            @Override
            public Instant instant() {
                return clockRef.get();
            }
        };

        // Intentionally unbound p0Directory + post-D02 clock (2026-11-29 > 2026-11-10)
        ProcessDemoAdmission admission = new ProcessDemoAdmission(properties, new MockEnvironment(), clock);

        List<SpanEntity> storedSpans = new ArrayList<>();
        SpanRepository spanRepository = mock(SpanRepository.class);
        when(spanRepository.existsByTraceIdAndSpanId(anyString(), anyString())).thenAnswer(call -> {
            String traceId = call.getArgument(0);
            String spanId = call.getArgument(1);
            return storedSpans.stream().anyMatch(s -> traceId.equals(s.getTraceId()) && spanId.equals(s.getSpanId()));
        });
        when(spanRepository.save(any(SpanEntity.class))).thenAnswer(call -> {
            SpanEntity span = call.getArgument(0);
            storedSpans.add(span);
            return span;
        });
        when(spanRepository.findByTraceIdInAndSystemKeyIn(anyList(), anySet())).thenAnswer(call -> {
            List<String> traceIds = call.getArgument(0);
            Set<String> systems = call.getArgument(1);
            return storedSpans.stream()
                    .filter(s -> traceIds.contains(s.getTraceId()) && systems.contains(s.getSystemKey()))
                    .toList();
        });
        when(spanRepository.findDistinctSystemKeysByTraceId(anyString())).thenAnswer(call -> {
            String traceId = call.getArgument(0);
            return storedSpans.stream()
                    .filter(s -> traceId.equals(s.getTraceId()))
                    .map(SpanEntity::getSystemKey)
                    .distinct()
                    .toList();
        });

        SystemDirectory directory = mock(SystemDirectory.class);
        when(directory.systems()).thenReturn(List.of(
                new RegisteredSystem(SYSTEM_KEY, "legacy-default-v1", Set.of(SERVICE_NAME), "test", "ACTIVE")));
        when(directory.systemKeyForProducer(PRODUCER)).thenReturn(Optional.of(SYSTEM_KEY));

        MetricRejectionLedger ledger = MetricRejectionLedger.memoryOnly();
        BackendMetricCatalog catalog = new BackendMetricCatalog();
        OtlpParserService parser = new OtlpParserService(
                mock(RedisMetricsService.class),
                mock(MetricsAggRepository.class),
                spanRepository,
                mock(LogRepository.class),
                mapper,
                mock(MetricIngestPort.class),
                catalog,
                mock(MetricCompatibilityGuard.class),
                false,
                new SystemResolver(directory),
                directory,
                new SemanticMappingRepository(catalog),
                ledger,
                maskingPolicy,
                false);
        ReflectionTestUtils.setField(parser, "processEventValidator", validator);
        ReflectionTestUtils.setField(parser, "traceProcessProperties", properties);
        ReflectionTestUtils.setField(parser, "processDemoAdmission", admission);
        ReflectionTestUtils.setField(parser, "processRetentionClock", clock);

        ProcessEventReader reader = new ProcessEventReader(spanRepository, validator, profile, properties, mapper);
        ReflectionTestUtils.setField(reader, "processDemoAdmission", admission);

        return new Harness(properties, parser, reader, admission, storedSpans, ledger, clock);
    }

    private OtlpTracePayload tracePayload(String traceId, String spanId, Instant eventTime,
                                          String scopeName, String scopeVersion,
                                          String implementationRef, String contentText,
                                          String contentSha256, String subjectLabel) throws Exception {
        String invocationId = traceId + spanId;
        String sequence = "1";
        String recordId = sha256(mapper.writeValueAsString(List.of(
                PRODUCER, "svc-jiuwen-01", invocationId, "JIUWEN_MODEL", sequence)));

        ObjectNode data = mapper.createObjectNode();
        typed(data, "observed_fragments", "INTEGER", "3");
        typed(data, "first_offset_ms", "INTEGER", "120");
        typed(data, "last_offset_ms", "INTEGER", "480");
        typed(data, "content_state", "TEXT", "READABLE_SUMMARY");
        typed(data, "content_source", "TEXT", "VENDOR_SUMMARY");
        typed(data, "content_text", "TEXT", contentText);
        typed(data, "content_sha256", "TEXT", contentSha256);
        typed(data, "content_redaction_version", "TEXT", REDACTION_VERSION);

        ObjectNode payload = mapper.createObjectNode();
        payload.put("schema_version", "1");
        payload.put("implementation_ref", implementationRef);
        payload.put("record_id", recordId);
        payload.put("source_instance_id", "svc-jiuwen-01");
        payload.put("source_channel", "JIUWEN_MODEL");
        payload.put("source_kind", "MODEL_STAGE");
        payload.put("record_kind", "REASONING_OBSERVED");
        payload.put("invocation_id", invocationId);
        payload.put("source_sequence", sequence);
        payload.put("summary_code", "INDEPENDENT_REASONING_OBSERVED");
        payload.put("subject_label", subjectLabel);
        payload.put("offset_ms", "480");
        payload.put("offset_basis", "INVOCATION_START");
        payload.put("clock_id", "monotonic-nanos");
        payload.set("data", data);

        long eventNanos = eventTime.getEpochSecond() * 1_000_000_000L + eventTime.getNano();
        long startNanos = eventNanos - 1_000_000_000L;

        ObjectNode root = mapper.createObjectNode();
        ObjectNode resourceSpan = root.putArray("resourceSpans").addObject();
        var resourceAttrs = resourceSpan.putObject("resource").putArray("attributes");
        resourceAttrs.addObject().put("key", "service.name").putObject("value").put("stringValue", SERVICE_NAME);
        resourceAttrs.addObject().put("key", "producer.id").putObject("value").put("stringValue", PRODUCER);

        ObjectNode scopeSpan = resourceSpan.putArray("scopeSpans").addObject();
        scopeSpan.putObject("scope").put("name", scopeName).put("version", scopeVersion);

        ObjectNode span = scopeSpan.putArray("spans").addObject();
        span.put("traceId", traceId);
        span.put("spanId", spanId);
        span.put("parentSpanId", "");
        span.put("name", "jiuwen.model.stage");
        span.put("kind", 1);
        span.put("startTimeUnixNano", Long.toString(startNanos));
        span.put("endTimeUnixNano", Long.toString(eventNanos));
        span.putObject("status").put("code", 1);
        span.putArray("attributes").addObject()
                .put("key", "gen_ai.system").putObject("value").put("stringValue", "openai");

        ObjectNode event = span.putArray("events").addObject();
        event.put("name", ProcessVocabulary.RECORD_EVENT_NAME);
        event.put("timeUnixNano", Long.toString(eventNanos));
        event.putArray("attributes").addObject()
                .put("key", ProcessVocabulary.PAYLOAD_KEY)
                .putObject("value").put("stringValue", payload.toString());

        return mapper.convertValue(root, OtlpTracePayload.class);
    }

    private static void typed(ObjectNode data, String key, String type, String value) {
        ObjectNode node = data.putObject(key);
        node.put("type", type);
        node.put("value", value);
    }

    private static String sha256(String text) throws Exception {
        return HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
    }

    private record Harness(
            TraceProcessProperties properties,
            OtlpParserService parser,
            ProcessEventReader reader,
            ProcessDemoAdmission admission,
            List<SpanEntity> storedSpans,
            MetricRejectionLedger rejectionLedger,
            Clock clock) {
    }
}
