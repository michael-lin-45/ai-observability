package com.observability.ingest;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.dto.OtlpTracePayload;
import com.observability.metrics.BackendMetricCatalog;
import com.observability.metrics.MetricCompatibilityGuard;
import com.observability.metrics.MetricIngestPort;
import com.observability.metrics.MetricObservation;
import com.observability.metrics.MetricQuery;
import com.observability.metrics.MetricRejectionLedger;
import com.observability.metrics.catalog.SemanticMappingProfile;
import com.observability.metrics.catalog.SemanticMappingRepository;
import com.observability.repository.LogRepository;
import com.observability.repository.MetricsAggRepository;
import com.observability.repository.SpanRepository;
import com.observability.service.OtlpParserService;
import com.observability.service.RedisMetricsService;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.sql.Timestamp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class T0aBackendContractTest {

    @Test
    void sys01SchemaIsIdempotentAndBackfillsMbankDemo() {
        EmbeddedDatabase database = database();
        try {
            JdbcTemplate jdbc = new JdbcTemplate(database);
            for (String table : List.of("OBS_SYSTEM", "OBS_SYSTEM_PRODUCER", "OBS_METRIC_REJECTION", "GRAPH_TOPOLOGY")) {
                assertThat(count(jdbc, "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_NAME = ?", table))
                        .isEqualTo(1);
            }
            String attributesType = jdbc.queryForObject(
                    "SELECT DATA_TYPE FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_NAME = 'SPANS' AND COLUMN_NAME = 'ATTRIBUTES'",
                    String.class);
            assertThat(attributesType.toUpperCase()).contains("LARGE OBJECT");
            assertThat(jdbc.queryForObject("SELECT system_key FROM obs_system WHERE system_key = 'mbank-demo'", String.class))
                    .isEqualTo("mbank-demo");

            Timestamp now = Timestamp.from(Instant.parse("2026-09-22T00:00:00Z"));
            jdbc.update("""
                    INSERT INTO metric_fact (
                      fingerprint, metric_id, canonical_name, window_start, window_end,
                      agg_window, metric_value, tags_json, instrument_type, temporality,
                      source, status, observed_at, ingested_at, system_key
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                    "fp-1", "RUN-005", "gen_ai.client.operation.duration", now, now,
                    "raw", 420.0, "{}", "TIMER", "CUMULATIVE", "otlp", "FRESH", now, now, "mbank-demo");
            assertThat(jdbc.queryForObject("SELECT system_key FROM metric_fact WHERE fingerprint = 'fp-1'", String.class))
                    .isEqualTo("mbank-demo");
            assertThatThrownBy(() -> jdbc.update("""
                    INSERT INTO metric_fact (
                      fingerprint, metric_id, canonical_name, window_start, window_end,
                      agg_window, metric_value, tags_json, instrument_type, temporality,
                      source, status, observed_at, ingested_at, system_key
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                    "fp-1", "RUN-005", "gen_ai.client.operation.duration", now, now,
                    "raw", 420.0, "{}", "TIMER", "CUMULATIVE", "otlp", "FRESH", now, now, "mbank-demo"))
                    .isInstanceOf(DataIntegrityViolationException.class);
            jdbc.update("""
                    INSERT INTO metric_fact (
                      fingerprint, metric_id, canonical_name, window_start, window_end,
                      agg_window, metric_value, tags_json, instrument_type, temporality,
                      source, status, observed_at, ingested_at, system_key
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                    "fp-1", "RUN-005", "gen_ai.client.operation.duration", now, now,
                    "raw", 420.0, "{}", "TIMER", "CUMULATIVE", "otlp", "FRESH", now, now, "probe-demo");
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM metric_fact WHERE fingerprint = 'fp-1'", Integer.class))
                    .isEqualTo(2);

            jdbc.update("INSERT INTO obs_system_producer (producer, system_key, created_at) VALUES ('probe-producer','probe-demo', CURRENT_TIMESTAMP)");
            assertThatThrownBy(() -> jdbc.update(
                    "INSERT INTO obs_system_producer (producer, system_key, created_at) VALUES ('probe-producer','mbank-demo', CURRENT_TIMESTAMP)"))
                    .isInstanceOf(DataIntegrityViolationException.class);
        } finally {
            database.shutdown();
        }
    }

    @Test
    void sys07ServiceNameWinsOverEnvironmentMismatch() {
        SystemResolver resolver = resolver();
        SystemResolution hit = resolver.resolveResource("obs-probe-agent",
                Map.of("deployment.environment.name", "other"));
        assertThat(hit.systemKey()).isEqualTo("probe-demo");
        assertThat(hit.reasonCode()).isEqualTo(SystemResolution.MATCHED);

        SystemResolution missing = resolver.resolveResource("ghost-agent", Map.of());
        assertThat(missing.systemKey()).isEqualTo(SystemResolution.UNKNOWN);
        assertThat(missing.reasonCode()).isEqualTo(SystemResolution.UNREGISTERED);

        assertThat(resolver.resolveProducer("probe-producer").systemKey()).isEqualTo("probe-demo");
        assertThat(resolver.resolveProducer("orphan-producer").systemKey()).isEqualTo(SystemResolution.UNKNOWN);
    }

    @Test
    void fp03FingerprintIgnoresSystemKey() {
        Instant start = Instant.parse("2026-09-22T00:00:00Z");
        Instant end = start.plusSeconds(60);
        MetricObservation first = MetricObservation.createRaw(
                "RUN-005", "gen_ai.client.operation.duration", start, end, "raw",
                1.0, 1.0, 1.0, null, null, null, List.of(), List.of(), Map.of(),
                com.observability.metrics.MetricInstrument.GAUGE,
                com.observability.metrics.MetricAggregationTemporality.GAUGE,
                "otlp", com.observability.metrics.MetricDataStatus.FRESH, end);
        MetricObservation second = first.withSystemKey("probe-demo");
        assertThat(second.fingerprint()).isEqualTo(first.fingerprint());
        assertThat(second.systemKey()).isEqualTo("probe-demo");
    }

    @Test
    void mapeLegacyProfileMatchesTheOldHardCodedChain() {
        SemanticMappingProfile profile = new SemanticMappingRepository(new BackendMetricCatalog())
                .require("legacy-default-v1");
        assertThat(profile.resolve("llm.operation.duration", Map.of()).metricId()).isEqualTo("RUN-005");
        assertThat(profile.resolve("llm.operation.duration", Map.of()).renameCanonicalTo())
                .isEqualTo("gen_ai.client.operation.duration");
        assertThat(profile.resolve("llm.token.input", Map.of()).metricId()).isEqualTo("RUN-011");
        assertThat(profile.resolve("llm.token.output", Map.of()).metricId()).isEqualTo("RUN-012");
        for (String name : List.of("first_token", "first.token", "time_to_first_chunk", "TTFT")) {
            assertThat(profile.resolve(name, Map.of()).metricId()).isEqualTo("RUN-004");
            assertThat(profile.resolve(name, Map.of()).renameCanonicalTo())
                    .isEqualTo("gen_ai.client.operation.time_to_first_chunk");
        }
        assertThat(profile.resolve("gen_ai.client.token.usage", Map.of("gen_ai.token.type", "input")).metricId())
                .isEqualTo("RUN-011");
        assertThat(profile.resolve("gen_ai.client.token.usage", Map.of("gen_ai.token.type", "output")).metricId())
                .isEqualTo("RUN-012");
        assertThat(profile.resolve("gen_ai.client.token.usage", Map.of()).mapped()).isFalse();
        assertThat(profile.resolve("anything", Map.of("ai.metric.id", "QLT-011")).metricId()).isEqualTo("QLT-011");
        assertThat(profile.resolve("ttft-sample", Map.of("ai.metric.id", "QLT-011")).renameCanonicalTo()).isNull();
    }

    @Test
    void mapvRejectsBrokenProfilesAtLoad() {
        BackendMetricCatalog catalog = new BackendMetricCatalog();
        assertThatThrownBy(() -> SemanticMappingRepository.fromYaml("""
                profile: broken-id
                match_rules:
                  - source_name: nope
                    match: exact
                    metric_id: NOT-A-REAL-ID
                """, catalog))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("broken-id")
                .hasMessageContaining("rule 1")
                .hasMessageContaining("NOT-A-REAL-ID");
        assertThatThrownBy(() -> SemanticMappingRepository.fromYaml("""
                profile: duplicate-name
                match_rules:
                  - source_name: same.name
                    match: exact
                    metric_id: RUN-005
                  - source_name: same.name
                    match: exact
                    metric_id: RUN-004
                """, catalog))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("same.name");
        assertThatThrownBy(() -> SemanticMappingRepository.fromYaml("""
                profile: empty-variants
                match_rules:
                  - source_name: first_token
                    match: substring_any
                    variants: []
                    metric_id: RUN-004
                """, catalog))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("variants");
        assertThatThrownBy(() -> SemanticMappingRepository.fromYaml("""
                profile: bad-regex
                match_rules:
                  - source_name: "("
                    match: regex
                    regex: "("
                    metric_id: RUN-005
                """, catalog))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("bad-regex")
                .hasMessageContaining("rule 1");
        assertThatThrownBy(() -> SemanticMappingRepository.fromYaml("""
                profile: contradicted
                forbidden_metrics: [RUN-004]
                match_rules:
                  - source_name: ttft
                    match: exact
                    metric_id: RUN-004
                """, catalog))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("forbidden metric")
                .hasMessageContaining("RUN-004");
        assertThatThrownBy(() -> SemanticMappingRepository.fromYaml("""
                profile: bad-session
                source_namespace:
                  alias_groups:
                    session:
                      from: langsmith.trace.session_id
                      reject: [langsmith.trace.session_id]
                """, catalog))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("rejects session source")
                .hasMessageContaining("langsmith.trace.session_id");
    }

    @Test
    void v9LangchainDraftExpressesPrefixStripAndPythonRepr() {
        SemanticMappingProfile profile = new SemanticMappingRepository(new BackendMetricCatalog())
                .require("langchain-v1");
        assertThat(profile.stripPrefixes()).contains("langsmith.metadata.", "gen_ai.");
        assertThat(profile.valueFormats()).containsEntry("langgraph_triggers",
                com.observability.metrics.catalog.ValueFormat.PYTHON_REPR);
        assertThat(profile.resolve("gen_ai.client.operation.duration", Map.of()).metricId()).isEqualTo("RUN-005");
        assertThat(profile.resolve("gen_ai.client.token.usage", Map.of("gen_ai.token.type", "input")).metricId())
                .isEqualTo("RUN-011");
        assertThat(profile.aliasTargets()).containsEntry("langsmith.metadata.session_id", "session");
        assertThat(profile.aliasTargets()).doesNotContainKey("langsmith.trace.session_id");
        assertThat(profile.resolve("time_to_first_token", Map.of()).mapped()).isFalse();

        PythonReprParser.ParseResult parsed = PythonReprParser.parse("('__pregel_pull__', 'node_a')");
        assertThat(parsed.fallback()).isFalse();
        assertThat(parsed.fields()).containsEntry("0", "__pregel_pull__").containsEntry("1", "node_a");
        assertThat(PythonReprParser.parse("__import__('os')").fallback()).isTrue();
    }

    @Test
    void openJiuwenProfileDoesNotUseTheForbiddenIds() throws Exception {
        String yaml = Files.readString(Path.of(
                "src/main/resources/semantic-mapping/openjiuwen-v1.yaml"), StandardCharsets.UTF_8);
        assertThat(yaml).doesNotContain("metric_id: REL-005");
        assertThat(yaml).doesNotContain("metric_id: REL-001");
        assertThat(yaml).doesNotContain("TBD__");
        SemanticMappingProfile profile = new SemanticMappingRepository(new BackendMetricCatalog())
                .require("openjiuwen-v1");
        assertThat(profile.resolve("jiuwenclaw.request.duration", Map.of()).mapped()).isFalse();
        assertThat(profile.resolve("jiuwenclaw.agent.duration", Map.of()).mapped()).isFalse();
        // R-74: RUN-002 is a TIMER/ms, not an error counter.
        assertThat(profile.resolve("jiuwenclaw.request.error.count", Map.of()).mapped()).isFalse();
    }

    @Test
    void secMasksPiiAndLeavesOrderNumbersAndNames() {
        IngestMaskingPolicy policy = new IngestMaskingPolicy();
        assertThat(policy.maskText("call 13812345678 now")).isEqualTo("call 138****5678 now");
        assertThat(policy.maskText("id 11010519900101123X end")).contains("110***********123X");
        assertThat(policy.maskText("card 6222021234561234 end")).contains("6222 **** **** 1234");
        assertThat(policy.maskText("key sk-live-secret-key")).isEqualTo("key [REDACTED_KEY]");
        assertThat(policy.maskText("张三住在上海市南京西路100号 zhang@example.com 订单 1234567890123456789"))
                .isEqualTo("张三住在上海市南京西路100号 zhang@example.com 订单 1234567890123456789");
        String dialogue = "请帮我查余额，不要转账";
        assertThat(policy.maskText(dialogue)).isEqualTo(dialogue);
    }

    @Test
    void secSpanGovernedColumnKeepsMaskedBody() throws Exception {
        SpanRepository spans = mock(SpanRepository.class);
        OtlpParserService parser = new OtlpParserService(
                mock(RedisMetricsService.class), mock(MetricsAggRepository.class), spans, mock(LogRepository.class),
                new ObjectMapper(), mock(MetricIngestPort.class), new BackendMetricCatalog(),
                mock(MetricCompatibilityGuard.class), false,
                com.observability.support.RegisteredOtlpFixture.resolver("mobile-bank-demo"), null,
                new com.observability.metrics.catalog.SemanticMappingRepository(new BackendMetricCatalog()),
                com.observability.metrics.MetricRejectionLedger.memoryOnly(), new com.observability.ingest.IngestMaskingPolicy(), false);
        String prompt = "余额查询 13812345678 " + "x".repeat(5000);
        String json = """
                {"resourceSpans":[{"resource":{"attributes":[{"key":"service.name","value":{"stringValue":"mobile-bank-demo"}}]},
                  "scopeSpans":[{"spans":[{
                    "traceId":"abc","spanId":"def","name":"chat",
                    "startTimeUnixNano":"1000000","endTimeUnixNano":"2000000",
                    "attributes":[
                      {"key":"ai.io.prompt","value":{"stringValue":"%s"}},
                      {"key":"gen_ai.input.messages","value":{"stringValue":"你好，请查余额"}}
                    ]
                  }]}]}]}
                """.formatted(prompt.replace("\\", "\\\\").replace("\"", "\\\""));
        OtlpTracePayload payload = new ObjectMapper().readValue(json, OtlpTracePayload.class);
        org.mockito.ArgumentCaptor<com.observability.model.SpanEntity> saved =
                org.mockito.ArgumentCaptor.forClass(com.observability.model.SpanEntity.class);
        org.mockito.Mockito.when(spans.existsByTraceIdAndSpanId(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
                .thenReturn(false);
        org.mockito.Mockito.when(spans.save(saved.capture())).thenAnswer(invocation -> invocation.getArgument(0));
        org.mockito.Mockito.when(spans.findDistinctSystemKeysByTraceId(org.mockito.ArgumentMatchers.any()))
                .thenReturn(List.of("mbank-demo"));
        assertThat(parser.parseTraces(payload)).isEqualTo(1);
        com.observability.model.SpanEntity entity = saved.getValue();
        assertThat(entity.getIoPromptMasked()).contains("138****5678");
        assertThat(entity.getIoPromptMasked()).doesNotContain("13812345678");
        assertThat(entity.getIoPromptMasked().length()).isGreaterThan(4096);
        assertThat(entity.getAttributes()).contains("你好，请查余额");
        assertThat(entity.getAttributes()).doesNotContain("ai.io.prompt");
    }

    @Test
    void sto04PartialFailureKeepsTheRestAndRecordsPersistFailed() throws Exception {
        SpanRepository spans = mock(SpanRepository.class);
        MetricRejectionLedger ledger = MetricRejectionLedger.memoryOnly();
        BackendMetricCatalog catalog = new BackendMetricCatalog();
        OtlpParserService parser = new OtlpParserService(
                mock(RedisMetricsService.class), mock(MetricsAggRepository.class), spans, mock(LogRepository.class),
                new ObjectMapper(), mock(MetricIngestPort.class), catalog, mock(MetricCompatibilityGuard.class), false,
                new SystemResolver(demoDirectory()), demoDirectory(), new SemanticMappingRepository(catalog),
                ledger, new IngestMaskingPolicy(), true);
        org.mockito.Mockito.when(spans.existsByTraceIdAndSpanId(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
                .thenReturn(false);
        org.mockito.Mockito.when(spans.findDistinctSystemKeysByTraceId(org.mockito.ArgumentMatchers.any()))
                .thenReturn(List.of());
        org.mockito.Mockito.when(spans.save(org.mockito.ArgumentMatchers.any())).thenAnswer(invocation -> {
            com.observability.model.SpanEntity entity = invocation.getArgument(0);
            if ("bad".equals(entity.getSpanId())) {
                throw new IllegalStateException("column overflow");
            }
            return entity;
        });
        String json = """
                {"resourceSpans":[{"resource":{"attributes":[{"key":"service.name","value":{"stringValue":"mobile-bank-demo"}}]},
                  "scopeSpans":[{"spans":[
                    {"traceId":"t1","spanId":"ok","name":"chat","startTimeUnixNano":"1000000","endTimeUnixNano":"2000000"},
                    {"traceId":"t1","spanId":"bad","name":"chat","startTimeUnixNano":"1000000","endTimeUnixNano":"2000000"}
                  ]}]}]}
                """;
        OtlpTracePayload payload = new ObjectMapper().readValue(json, OtlpTracePayload.class);
        OtlpParserService.ParseOutcome outcome = parser.parseTracesOutcome(payload);
        assertThat(outcome.parsed()).isEqualTo(1);
        assertThat(outcome.failed()).isEqualTo(1);
        assertThat(outcome.partial()).isTrue();
        assertThat(ledger.pendingCount("mbank-demo", "chat", "PERSIST_FAILED")).isEqualTo(1);
    }

    @Test
    void admLedgerAggregatesAndOverflowsWithoutBlocking() {
        MetricRejectionLedger ledger = new MetricRejectionLedger(null, 2);
        ledger.record("probe-demo", "a", "UNMAPPED", null);
        ledger.record("probe-demo", "a", "UNMAPPED", null);
        ledger.record("probe-demo", "b", "UNMAPPED", null);
        ledger.record("probe-demo", "c", "UNMAPPED", null);
        assertThat(ledger.pendingCount("probe-demo", "a", "UNMAPPED")).isEqualTo(2);
        assertThat(ledger.pendingCount("probe-demo", MetricRejectionLedger.OVERFLOW, "UNMAPPED")).isEqualTo(1);
        assertThat(ledger.unmappedCount("probe-demo")).isGreaterThan(0);
        ledger.record("probe-demo", "ghost", "UNREGISTERED_SYSTEM", null);
        assertThat(ledger.pendingCount("probe-demo", "ghost", "UNMAPPED")).isZero();
    }

    @Test
    void collectorAndRulesKeepEnvironmentAndSystemKey() throws Exception {
        String demo = Files.readString(Path.of("../otel-collector/config-demo.yaml"), StandardCharsets.UTF_8);
        assertThat(demo).contains("action: insert");
        assertThat(demo).doesNotContain("action: upsert");
        assertThat(demo).doesNotContain("delete_key(span.attributes, \"gen_ai.input.messages\")");
        assertThat(demo).contains("replace_pattern");
        String rules = Files.readString(Path.of("../prometheus/recording-rules.yml"), StandardCharsets.UTF_8);
        assertThat(rules).contains("system_key");
        assertThat(rules).doesNotContain("without (system_key");
    }

    @Test
    void qryUnknownSystemKeyIsRejectedByTheQueryContract() {
        Instant now = Instant.parse("2026-09-22T00:00:00Z");
        assertThatThrownBy(() -> new MetricQuery(
                "RUN-005", "gen_ai.client.operation.duration", now, now.plusSeconds(60), "5m", Map.of(), "bad key"))
                .isInstanceOf(IllegalArgumentException.class);
        MetricQuery query = new MetricQuery(
                "RUN-005", "gen_ai.client.operation.duration", now, now.plusSeconds(60), "5m", Map.of())
                .withSystemKey("probe-demo");
        assertThat(query.systemKey()).isEqualTo("probe-demo");
    }

    private static SystemResolver resolver() {
        return new SystemResolver(demoDirectory());
    }

    private static SystemDirectory demoDirectory() {
        return new SystemDirectory() {
            @Override
            public List<RegisteredSystem> systems() {
                return List.of(
                        new RegisteredSystem("mbank-demo", "legacy-default-v1",
                                Set.of("mobile-ai-bank-agent", "mobile-bank-demo"), "demo", "ACTIVE"),
                        new RegisteredSystem("probe-demo", "legacy-default-v1",
                                Set.of("obs-probe-agent"), "probe", "ACTIVE"));
            }

            @Override
            public Optional<String> systemKeyForProducer(String producer) {
                return "probe-producer".equals(producer) ? Optional.of("probe-demo") : Optional.empty();
            }
        };
    }

    private static EmbeddedDatabase database() {
        EmbeddedDatabase database = new EmbeddedDatabaseBuilder()
                .generateUniqueName(true)
                .setType(EmbeddedDatabaseType.H2)
                .build();
        ResourceDatabasePopulator schema = new ResourceDatabasePopulator(new ClassPathResource("schema.sql"), new ClassPathResource("db/seed-demo-systems.sql"));
        schema.execute(database);
        schema.execute(database);
        return database;
    }

    private static int count(JdbcTemplate jdbc, String sql, String arg) {
        Integer value = jdbc.queryForObject(sql, Integer.class, arg);
        return value == null ? 0 : value;
    }
}
