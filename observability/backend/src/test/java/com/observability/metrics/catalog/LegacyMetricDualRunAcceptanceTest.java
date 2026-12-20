package com.observability.metrics.catalog;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.observability.ObservabilityBackendApplication;
import com.observability.dto.OtlpMetricPayload;
import com.observability.ingest.IngestMaskingPolicy;
import com.observability.legacyfixture.LegacyPreProfileOtlpParserService;
import com.observability.metrics.*;
import com.observability.repository.*;
import com.observability.service.OtlpParserService;
import com.observability.service.RedisMetricsService;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import java.util.function.ToIntFunction;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.*;

/** Complete historical parser, not a mirrored resolver, against the same current catalog/store.
 * Catches unit, ID, name, tag, histogram or disposition drift in either path. */
@SpringBootTest(classes = ObservabilityBackendApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {"observability.demo.seed-systems=true",
        "spring.jpa.hibernate.ddl-auto=none", "spring.sql.init.mode=never", "management.server.port=0",
        "observability.demo.seed-business-events=false", "observability.alerts.scheduler-enabled=false",
        "observability.metrics.cache.enabled=false", "observability.metrics.query-source=sql",
        "observability.rejection.flush-interval=PT24H", "spring.task.scheduling.enabled=false"})
class LegacyMetricDualRunAcceptanceTest {
    private static final String DB = "jdbc:h2:mem:legacy-dualrun-" + UUID.randomUUID()
            + ";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE";
    private static final String OLD_SHA = "d2b0435f5b177a967be845b86009ff1503022110ef53c8748d20cadc14ae1eb9";
    private static final String DURATION = "gen_ai.client.operation.duration";
    private static final String TTFT = "gen_ai.client.operation.time_to_first_chunk";
    private static final String TOKENS = "gen_ai.client.token.usage";
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> DB);
        registry.add("OBS_INGEST_TOKEN", () -> UUID.randomUUID().toString());
        registry.add("OBS_ACTUATOR_USERNAME", () -> "dualrun-ops");
        registry.add("OBS_ACTUATOR_PASSWORD", () -> UUID.randomUUID().toString());
        registry.add("OBS_BOOTSTRAP_ADMIN_USERNAME", () -> "dualrun-bootstrap");
        registry.add("OBS_BOOTSTRAP_ADMIN_PASSWORD", () -> "A-" + UUID.randomUUID() + "!9");
        registry.add("server.address", () -> "127.0.0.1");
    }
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired BackendMetricCatalog catalog;
    @Autowired MetricIngestPort ingestPort;
    @Autowired MetricCompatibilityGuard compatibility;
    @Autowired MetricsAggRepository aggregates;
    @Autowired SpanRepository spans;
    @Autowired LogRepository logs;
    @Autowired MetricRejectionLedger ledger;
    // No Redis summary or legacy dual-write is asserted; authoritative fact writes stay real.
    @MockBean RedisMetricsService redis;
    private ToIntFunction<OtlpMetricPayload> oldPath, newPath;
    private final List<Map<String, Object>> evidence = new ArrayList<>();

    record Sample(String id, String name, String instrument, String unit, double expected, Map<String, String> tags) { }
    record Pair(List<Map<String, Object>> oldRows, List<Map<String, Object>> newRows, List<String> differences) { }

    @BeforeEach void prepare() throws Exception {
        try (var connection = jdbc.getDataSource().getConnection()) {
            assertThat(connection.getMetaData().getURL()).startsWith("jdbc:h2:mem:legacy-dualrun-");
        }
        ledger.flush(); jdbc.update("DELETE FROM obs_metric_rejection"); clearFacts();
        oldPath = new LegacyPreProfileOtlpParserService(redis, aggregates, spans, logs, mapper,
                observation -> ingestPort.ingest(observation.withSystemKey("mbank-demo")),
                catalog, compatibility, false)::parseMetrics;
        // Bind both comparison inputs to the same explicit owner.
        newPath = new OtlpParserService(redis, aggregates, spans, logs, mapper,
                ingestPort, catalog, compatibility, false, com.observability.support.RegisteredOtlpFixture.resolver("legacy-compare-fixture"), null,
                new SemanticMappingRepository(catalog), ledger, new IngestMaskingPolicy(), false)::parseMetrics;
    }

    @Test void mape01CompleteHistoricalParserReconcilesAllRealtimeCandidatesAndInventories99Ids() throws Exception {
        List<BackendMetricCatalog.MetricCatalogEntry> entries = catalog.listCatalog();
        assertThat(entries.size()).isEqualTo(99);
        Map<String, Sample> samples = samples().stream().collect(Collectors.toMap(Sample::id, s -> s));
        Set<String> candidates = entries.stream().filter(this::comparable).map(BackendMetricCatalog.MetricCatalogEntry::metricId)
                .collect(Collectors.toSet());
        var currentOnly = Set.of("AGT-016", "AGT-017", "AGT-020", "REL-015");
        var expectedCandidates = new java.util.HashSet<>(samples.keySet());
        expectedCandidates.addAll(currentOnly);
        assertThat(candidates).containsExactlyInAnyOrderElementsOf(expectedCandidates);
        List<String> csv = new ArrayList<>();
        csv.add("metric_id,status,instrument,canonical_id,source_sample,old_disposition,new_disposition,old_value,new_value,delta,comparability_reason");
        int compared = 0, different = 0, waiting = 0, derived = 0;
        for (var entry : entries) {
            Sample sample = samples.get(entry.metricId());
            if (sample == null) {
                boolean waits = !entry.status().name().equals("AVAILABLE");
                boolean hasCurrentOnlySource = currentOnly.contains(entry.metricId());
                if (waits) waiting++; else if (!hasCurrentOnlySource) derived++;
                csv.add(csv(entry.metricId(), entry.status(), entry.instrument(), entry.canonicalMetricId(), "",
                        "NOT_COMPARABLE", "NOT_COMPARABLE", "", "", "", waits ? entry.status() : hasCurrentOnlySource ? "CURRENT_SOURCE_ONLY" : "DERIVED_NOT_RAW_OTLP"));
                continue;
            }
            Pair pair = runPair(sample, true);
            compared++; if (!pair.differences().isEmpty()) different++;
            csv.add(csv(entry.metricId(), entry.status(), entry.instrument(), entry.canonicalMetricId(), sample.name(),
                    "STORED", "STORED", pair.oldRows().get(0).get("metric_value"),
                    pair.newRows().get(0).get("metric_value"),
                    ((Number) pair.newRows().get(0).get("metric_value")).doubleValue()
                            - ((Number) pair.oldRows().get(0).get("metric_value")).doubleValue(), "COMPARABLE_RAW_REALTIME"));
        }
        Files.write(output().resolve("catalog-99.csv"), csv, StandardCharsets.UTF_8);
        evidence.add(Map.of("catalog_rows", entries.size(), "compared", compared, "different", different,
                "waiting", waiting, "derived_available", derived, "current_only", currentOnly.size(), "uncompared", waiting + derived + currentOnly.size()));
        assertThat(compared).isEqualTo(22); assertThat(different).isZero();
        assertThat(waiting).isEqualTo(41); assertThat(derived).isEqualTo(32);
        assertThat(csv).hasSize(100);
    }

    @Test void legacyNamesTtftVariantsAliasesAndMissingTypeUseIndependentDualPathOutputs() throws Exception {
        List<Sample> variants = new ArrayList<>(List.of(
                sample("RUN-005", "llm.operation.duration", "TIMER", "s", 1200),
                sample("RUN-005", DURATION, "TIMER", "ms", 1.2),
                sample("RUN-011", "llm.token.input", "COUNTER", "{token}", 7),
                sample("RUN-012", "llm.token.output", "COUNTER", "{token}", 7),
                new Sample("RUN-005", DURATION, "TIMER", "s", 1200,
                        Map.of("gen_ai.provider.name", "fixture", "gen_ai.system", "fixture"))));
        for (String name : List.of("first_token", "FiRsT_ToKeN", "first.token", "FiRsT.ToKeN",
                "time_to_first_chunk", "TiMe_To_FiRsT_ChUnK", "ttft", "TtFt")) {
            variants.add(sample("RUN-004", name, "TIMER", "s", 1200));
        }
        for (Sample sample : variants) runPair(sample, true);
        runPair(sample("", TOKENS, "COUNTER", "{token}", 7), false);
        runPair(new Sample("", DURATION, "TIMER", "s", 1200,
                Map.of("gen_ai.provider.name", "one", "gen_ai.system", "two")), false);
        ledger.flush();
        assertThat(jdbc.queryForObject("SELECT SUM(count_value) FROM obs_metric_rejection WHERE reason='UNMAPPED'", Long.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT SUM(count_value) FROM obs_metric_rejection WHERE reason='FIXED_TAG_MISMATCH'", Long.class)).isEqualTo(1);
    }

    @Test void comparisonDetectsChangedValueTagsAndMissingFactRatherThanOnlyRowCount() {
        var oldRows = List.<Map<String, Object>>of(Map.of("metric_id", "RUN-005", "metric_value", 1200d, "tags_json", Map.of("model", "one")));
        assertThat(differences(oldRows, oldRows)).isEmpty();
        assertThat(differences(oldRows, List.of(Map.of("metric_id", "RUN-005", "metric_value", 1.2d, "tags_json", Map.of("model", "one")))))
                .containsExactly("row[0].metric_value");
        assertThat(differences(oldRows, List.of(Map.of("metric_id", "RUN-005", "metric_value", 1200d, "tags_json", Map.of("model", "two")))))
                .containsExactly("row[0].tags_json");
        assertThat(differences(oldRows, List.of())).containsExactly("row_count");
    }

    @Test void mape05ExplicitQlt011IdentityWinsWithoutRenamingOrInventingDerivedRawFact() throws Exception {
        var mapping = new SemanticMappingRepository(catalog).require("legacy-default-v1")
                .resolve("first_token", Map.of("ai.metric.id", "QLT-011"));
        assertThat(mapping.metricId()).isEqualTo("QLT-011");
        assertThat(mapping.renameCanonicalTo()).isNull();
        Sample explicit = new Sample("QLT-011", "first_token", "TIMER", "s", 1200, Map.of("ai.metric.id", "QLT-011"));
        // Deliberate migration difference: the historical parser overrode this explicit ID.
        assertThat(oldPath.applyAsInt(mapper.treeToValue(payload(explicit), OtlpMetricPayload.class))).isEqualTo(1);
        var historicalOverride = facts();
        assertThat(historicalOverride).singleElement().satisfies(row -> {
            assertThat(row.get("metric_id")).isEqualTo("RUN-004");
            assertThat(row.get("canonical_name")).isEqualTo(TTFT);
            assertThat(((Number) row.get("metric_value")).doubleValue()).isEqualTo(1200);
        });
        clearFacts();
        assertThat(newPath.applyAsInt(mapper.treeToValue(payload(explicit), OtlpMetricPayload.class))).isEqualTo(1);
        assertThat(facts()).isEmpty();
        ledger.flush();
        var rejected = jdbc.queryForList("SELECT source_metric_name,reason,count_value FROM obs_metric_rejection");
        assertThat(rejected).singleElement().satisfies(row -> {
            assertThat(row.get("source_metric_name")).isEqualTo("first_token");
            assertThat(row.get("reason")).isEqualTo("NAME_MISMATCH");
            assertThat(((Number) row.get("count_value")).longValue()).isEqualTo(1);
        });
        // Without the explicit ID the same TTFT source really is accepted, ruling out a dead path.
        var control = sample("RUN-004", "first_token", "TIMER", "s", 1200);
        assertThat(newPath.applyAsInt(mapper.treeToValue(payload(control), OtlpMetricPayload.class))).isEqualTo(1);
        assertThat(facts()).singleElement().satisfies(row -> {
            assertThat(row.get("metric_id")).isEqualTo("RUN-004");
            assertThat(row.get("canonical_name")).isEqualTo(TTFT);
            assertThat(((Number) row.get("metric_value")).doubleValue()).isEqualTo(1200);
        });
        evidence.add(Map.of("explicit_id", mapping.metricId(), "rename_applied", false,
                "historical_override_sql", historicalOverride, "explicit_sql", List.of(),
                "explicit_rejection", rejected, "without_explicit_id_sql", facts()));
    }

    @Test void historicalFixtureHasOnlyAuditableMechanicalIsolationChanges() throws Exception {
        var source = new org.springframework.core.io.ClassPathResource("fixtures/legacy-preprofile-92afed9/OtlpParserService.source");
        String original = source.getContentAsString(StandardCharsets.UTF_8);
        assertThat(sha(original.getBytes(StandardCharsets.UTF_8))).isEqualTo(OLD_SHA);
        String transformed = original.replace("package com.observability.service;",
                        "package com.observability.legacyfixture;\n\nimport com.observability.service.RedisMetricsService;\nimport com.observability.service.SpanDurationNormalizer;")
                .replace("OtlpParserService", "LegacyPreProfileOtlpParserService").replace("@Service\n", "");
        String actual = Files.readString(Path.of("src/test/java/com/observability/legacyfixture/LegacyPreProfileOtlpParserService.java"));
        assertThat(actual).isEqualTo(transformed);
        evidence.add(Map.of("historical_commit", "92afed9b6daaec0125d6feb202be998b8a51e0fd", "original_sha256", OLD_SHA,
                "mechanically_isolated_sha256", sha(actual.getBytes(StandardCharsets.UTF_8))));
    }

    private Pair runPair(Sample sample, boolean accepted) throws Exception {
        String input = mapper.writeValueAsString(payload(sample));
        clearFacts(); int oldParsed = oldPath.applyAsInt(mapper.readValue(input, OtlpMetricPayload.class));
        List<Map<String, Object>> oldRows = facts();
        clearFacts(); int newParsed = newPath.applyAsInt(mapper.readValue(input, OtlpMetricPayload.class));
        List<Map<String, Object>> newRows = facts();
        Pair pair = new Pair(oldRows, newRows, differences(oldRows, newRows));
        evidence.add(Map.of("sample", sample, "input", mapper.readTree(input), "input_sha256", sha(input.getBytes(StandardCharsets.UTF_8)),
                "old_sql", oldRows, "new_sql", newRows, "differences", pair.differences(), "old_parsed", oldParsed, "new_parsed", newParsed));
        assertThat(oldParsed).isEqualTo(1); assertThat(newParsed).isEqualTo(1);
        assertThat(pair.differences()).as(sample.name()).isEmpty();
        for (var rows : List.of(oldRows, newRows)) {
            if (!accepted) { assertThat(rows).isEmpty(); continue; }
            assertThat(rows).singleElement().satisfies(row -> {
                assertThat(row.get("metric_id")).as(sample.name()).isEqualTo(sample.id());
                assertThat(row.get("canonical_name")).isEqualTo(canonical(sample));
                assertThat(((Number) row.get("metric_value")).doubleValue()).isEqualTo(sample.expected());
                assertThat(row.get("instrument_type")).isEqualTo(sample.instrument());
                assertThat(row.get("system_key")).isEqualTo("mbank-demo");
            });
        }
        return pair;
    }
    private List<Map<String, Object>> facts() {
        return jdbc.query("SELECT metric_id,canonical_name,metric_value,sample_count,sample_sum,p50,p95,p99,bucket_counts_json,explicit_bounds_json,tags_json,instrument_type,temporality,window_start,window_end,system_key,source,status FROM metric_fact ORDER BY metric_id", (rs, index) -> {
            Map<String, Object> row = new LinkedHashMap<>();
            for (String field : List.of("metric_id", "canonical_name", "metric_value", "sample_count", "sample_sum", "p50", "p95", "p99", "instrument_type", "temporality", "system_key", "source", "status")) row.put(field, rs.getObject(field));
            for (String field : List.of("bucket_counts_json", "explicit_bounds_json", "tags_json")) {
                String value = rs.getString(field);
                try { row.put(field, value == null ? null : mapper.readTree(value)); }
                catch (Exception e) { throw new IllegalStateException(e); }
            }
            for (String field : List.of("window_start", "window_end")) row.put(field, rs.getTimestamp(field).toInstant().toString());
            return row;
        });
    }
    private static List<String> differences(List<Map<String, Object>> oldRows, List<Map<String, Object>> newRows) {
        if (oldRows.size() != newRows.size()) return List.of("row_count");
        List<String> differences = new ArrayList<>();
        for (int i = 0; i < oldRows.size(); i++) {
            Set<String> fields = new TreeSet<>(oldRows.get(i).keySet()); fields.addAll(newRows.get(i).keySet());
            for (String field : fields) {
                Object oldField = oldRows.get(i).get(field);
                Object newField = newRows.get(i).get(field);
                if ("tags_json".equals(field) && newField instanceof ObjectNode storedTags) {
                    // The historical parser predates the server-owned range proof envelope.
                    ObjectNode comparableTags = storedTags.deepCopy();
                    comparableTags.remove("__obs_range_source_v1");
                    newField = comparableTags;
                }
                if (!Objects.equals(oldField, newField)) differences.add("row[" + i + "]." + field);
            }
        }
        return differences;
    }
    private ObjectNode payload(Sample sample) {
        Instant at = Instant.parse("2026-10-12T00:00:00Z");
        ObjectNode root = mapper.createObjectNode(), resource = root.putArray("resourceMetrics").addObject();
        resource.putObject("resource").putArray("attributes").addObject().put("key", "service.name").putObject("value").put("stringValue", "legacy-compare-fixture");
        ObjectNode metric = resource.putArray("scopeMetrics").addObject().putArray("metrics").addObject().put("name", sample.name()).put("unit", sample.unit());
        boolean timer = sample.instrument().equals("TIMER"), gauge = sample.instrument().equals("GAUGE");
        ObjectNode instrument = metric.putObject(timer ? "histogram" : gauge ? "gauge" : "sum");
        if (!gauge) instrument.put("aggregationTemporality", 1);
        if (!timer && !gauge) instrument.put("isMonotonic", true);
        ObjectNode point = instrument.putArray("dataPoints").addObject()
                .put("startTimeUnixNano", Long.toString(at.minusSeconds(60).toEpochMilli() * 1_000_000)).put("timeUnixNano", Long.toString(at.toEpochMilli() * 1_000_000));
        if (timer) { point.put("count", "1").put("sum", 1.2); point.putArray("bucketCounts").add("1"); point.putArray("explicitBounds"); }
        else point.put("asInt", gauge ? "3" : "7");
        var attributes = point.putArray("attributes");
        sample.tags().forEach((key, value) -> attributes.addObject().put("key", key).putObject("value").put("stringValue", value));
        return root;
    }
    private boolean comparable(BackendMetricCatalog.MetricCatalogEntry e) { return e.status().name().equals("AVAILABLE") && !e.instrument().equals("DERIVED"); }
    private void clearFacts() { jdbc.update("DELETE FROM metric_fact"); }
    private static Sample sample(String id, String name, String instrument, String unit, double expected) { return new Sample(id, name, instrument, unit, expected, Map.of()); }
    private static String canonical(Sample s) {
        return switch (s.id()) { case "RUN-005" -> DURATION; case "RUN-004" -> TTFT; case "RUN-011", "RUN-012" -> TOKENS; default -> s.name(); };
    }
    private static List<Sample> samples() {
        return List.of(
                sample("USG-002", "ai.agent.access.page.count", "COUNTER", "1", 7),
                sample("USG-003", "ai.agent.question.total.count", "COUNTER", "1", 7),
                sample("RUN-001", "ai.agent.turn.client.duration", "TIMER", "s", 1200),
                sample("RUN-002", "ai.agent.turn.server.duration", "TIMER", "s", 1200),
                sample("RUN-003", "ai.agent.turn.first.visible.content.duration", "TIMER", "s", 1200),
                sample("RUN-004", TTFT, "TIMER", "s", 1200),
                sample("RUN-017", "ai.agent.run.concurrency", "GAUGE", "1", 3),
                sample("RUN-005", DURATION, "TIMER", "s", 1200),
                sample("RUN-006", "db.vector.client.operation", "TIMER", "s", 1200),
                sample("RUN-007", "ai.agent.rag.rerank.duration", "TIMER", "s", 1200),
                sample("RUN-008", "ai.agent.rag.retrieval.total.duration", "TIMER", "s", 1200),
                new Sample("RUN-011", TOKENS, "COUNTER", "{token}", 7, Map.of("gen_ai.token.type", "input")),
                new Sample("RUN-012", TOKENS, "COUNTER", "{token}", 7, Map.of("gen_ai.token.type", "output")),
                sample("RUN-025", "ai.agent.turn.text.duration", "TIMER", "s", 1200),
                sample("AGT-001", "ai.agent.run.count", "COUNTER", "1", 7),
                sample("REL-016", "ai.agent.http.request.count", "COUNTER", "1", 7),
                sample("QLT-021", "ai.agent.feedback.thumb.up.count", "COUNTER", "条回答", 7),
                sample("QLT-022", "ai.agent.feedback.thumb.down.count", "COUNTER", "条回答", 7),
                sample("BUS-002", "ai.agent.fallback_or_chitchat.count", "COUNTER", "轮", 7),
                sample("BUS-001", "ai.agent.handoff.user.initiated.count", "COUNTER", "1", 7),
                sample("BUS-007", "ai.agent.suggestion.prompt.click.count", "COUNTER", "1", 7),
                sample("BUS-018", "ai.agent.business.guide.count", "COUNTER", "1", 7));
    }
    private static String csv(Object... fields) {
        return Arrays.stream(fields).map(v -> "\"" + String.valueOf(v).replace("\"", "\"\"") + "\"").collect(Collectors.joining(","));
    }
    private static String sha(byte[] bytes) throws Exception { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
    private Path output() throws Exception {
        Path root = Path.of("../../tmp/test/jiuwen-legacy-dualrun-20261012", System.getProperty("task1.evidenceRun", "run-" + System.currentTimeMillis())).toAbsolutePath().normalize();
        Files.createDirectories(root); return root;
    }
    @AfterEach void saveEvidence(TestInfo info) throws Exception {
        ledger.flush();
        mapper.writerWithDefaultPrettyPrinter().writeValue(output().resolve(info.getTestMethod().orElseThrow().getName() + ".json").toFile(),
                Map.of("test", info.getTestMethod().orElseThrow().getName(), "boundary", "complete historic/new parser, same current catalog/store, synthetic input, isolated H2; not historic dependency stack, shared deployment or UI",
                        "results", evidence, "new_path_rejections", jdbc.queryForList("SELECT source_metric_name,reason,count_value FROM obs_metric_rejection ORDER BY id")));
    }
}
