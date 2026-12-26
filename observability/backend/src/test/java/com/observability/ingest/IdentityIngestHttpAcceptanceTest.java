package com.observability.ingest;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.observability.ObservabilityBackendApplication;
import com.observability.metrics.MetricRejectionLedger;
import com.observability.service.RedisMetricsService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInfo;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Full machine HTTP -> identity resolution -> SQL. No shared DB, Collector or Redis acceptance. */
@SpringBootTest(classes = ObservabilityBackendApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.jpa.hibernate.ddl-auto=none", "spring.sql.init.mode=never",
        "observability.demo.seed-business-events=false", "observability.alerts.scheduler-enabled=false",
        "observability.metrics.cache.enabled=false", "observability.metrics.query-source=sql",
        "observability.rejection.flush-interval=PT24H", "spring.task.scheduling.enabled=false"})
class IdentityIngestHttpAcceptanceTest {
    private static final String DB = "jdbc:h2:mem:identity-http-" + UUID.randomUUID()
            + ";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE";
    private static final String TOKEN = UUID.randomUUID().toString();
    private static final String OPERATIONS_USER = "identity-ops-" + UUID.randomUUID();
    private static final String OPERATIONS_PASSWORD = UUID.randomUUID().toString();
    private static final String TRACE = "0123456789abcdef0123456789abcdef";
    private static final String SPAN = "0123456789abcdef";
    private static final String SERVICE = "obs-probe-agent";
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> DB);
        registry.add("OBS_INGEST_TOKEN", () -> TOKEN);
        registry.add("OBS_ACTUATOR_USERNAME", () -> OPERATIONS_USER);
        registry.add("OBS_ACTUATOR_PASSWORD", () -> OPERATIONS_PASSWORD);
        registry.add("management.server.port", () -> "0");
        registry.add("OBS_BOOTSTRAP_ADMIN_USERNAME", () -> "identity-admin");
        registry.add("OBS_BOOTSTRAP_ADMIN_PASSWORD", () -> "A-" + UUID.randomUUID() + "!9");
        registry.add("server.address", () -> "127.0.0.1");
    }
    @LocalServerPort int port;
    @LocalManagementPort int managementPort;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired MetricRejectionLedger ledger;
    // Only the external recent-list side effect is replaced. All ingest and persistence is real.
    @MockBean RedisMetricsService redis;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final List<Map<String, Object>> evidence = new ArrayList<>();
    private Instant at;

    @BeforeEach void prepare() throws Exception {
        try (var connection = jdbc.getDataSource().getConnection()) {
            assertThat(connection.getMetaData().getURL()).startsWith("jdbc:h2:mem:identity-http-");
        }
        ledger.flush();
        for (String table : List.of("reliable_fact_outbox", "session_turns", "sessions", "session_fact_events",
                "session_event_inbox", "session_event_quarantine", "spans", "logs", "metric_fact", "obs_metric_rejection",
                "observation_identity_quarantine")) {
            jdbc.update("DELETE FROM " + table);
        }
        jdbc.update("DELETE FROM obs_system_producer WHERE producer = 'probe-producer'");
        jdbc.update("DELETE FROM obs_system WHERE system_key IN ('probe-demo','code-demo')");
        register("probe-demo", "[\"obs-probe-agent\"]", null);
        register("code-demo", "[]", "ICBC-MBANK");
        jdbc.update("INSERT INTO obs_system_producer(producer,system_key,created_at) VALUES (?,?,?)",
                "probe-producer", "probe-demo", Instant.now());
        at = Instant.now().minusSeconds(30);
    }

    @AfterEach void saveEvidence(TestInfo info) throws Exception {
        ledger.flush();
        var snapshot = new LinkedHashMap<String, Object>();
        snapshot.put("test", info.getTestMethod().orElseThrow().getName());
        snapshot.put("boundary", "isolated-H2-real-HTTP; Redis recent-list stub only; no original UI");
        snapshot.put("requests", evidence);
        for (String table : List.of("spans", "metric_fact", "logs", "session_event_inbox", "session_fact_events",
                "session_event_quarantine", "obs_metric_rejection", "observation_identity_quarantine")) {
            snapshot.put(table, jdbc.queryForList("SELECT * FROM " + table));
        }
        Path directory = Path.of("../../tmp/test/jiuwen-task6/identity-1011/",
                System.getProperty("task1.evidenceRun", "run-" + System.currentTimeMillis())).toAbsolutePath().normalize();
        Files.createDirectories(directory);
        mapper.writerWithDefaultPrettyPrinter().writeValue(directory.resolve(
                info.getTestMethod().orElseThrow().getName() + ".json").toFile(), snapshot);
        // Publishable SQL/response evidence excludes the deliberately unsafe synthetic input fixtures.
        var reviewed = new LinkedHashMap<String, Object>(snapshot);
        reviewed.put("requests", evidence.stream().map(request -> {
            var safe = new LinkedHashMap<String, Object>(request);
            safe.remove("input"); safe.put("inputOmitted", true); return safe;
        }).toList());
        Path reviewedDirectory = directory.resolve("reviewed"); Files.createDirectories(reviewedDirectory);
        mapper.writerWithDefaultPrettyPrinter().writeValue(reviewedDirectory.resolve(
                info.getTestMethod().orElseThrow().getName() + ".json").toFile(), reviewed);
    }

    @Test void code01And05ExplicitResourceCodeWinsAcrossAllThreeSignals() throws Exception {
        // 1. Positive group: unregistered service with explicit registered resource system_code routes all 3 signals to code-demo.
        sendThree("unregistered-code-agent", "ICBC-MBANK");
        assertThree("code-demo");
        assertThat(rejected("UNREGISTERED_SYSTEM")).isZero();

        // 2. Conflicting identity group (c506cde3 / TelemetryIngestScope L64-71):
        // registered service (probe-demo) combined with explicit resource code for another system (code-demo) must be rejected 403 with zero new business rows.
        post("/v1/traces", trace(SERVICE, "ICBC-MBANK"), 403);
        post("/v1/logs", log(SERVICE, "ICBC-MBANK"), 403);
        post("/v1/metrics", metric(SERVICE, "ICBC-MBANK"), 403);
        assertThree("code-demo");
        assertThat(quarantineCount(SystemResolution.CONFLICTING_IDENTITY)).isEqualTo(3);
    }

    @Test void code02AndOjIdent02UnknownCodeNeverFallsBackToKnownService() throws Exception {
        // 1. Known service + unknown explicit code -> conflicting identity (403, 0 business rows, quarantined as CONFLICTING_SYSTEM_IDENTITY).
        post("/v1/traces", trace(SERVICE, "NOT-REGISTERED"), 403);
        post("/v1/logs", log(SERVICE, "NOT-REGISTERED"), 403);
        post("/v1/metrics", metric(SERVICE, "NOT-REGISTERED"), 403);
        for (String table : List.of("spans", "logs", "metric_fact")) {
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Long.class)).isZero();
        }
        assertThat(quarantineCount(SystemResolution.CONFLICTING_IDENTITY)).isEqualTo(3);
        assertThat(rejected("UNMAPPED")).isZero();

        // 2. Truly unregistered service + unknown explicit code -> unregistered (403, 0 business rows, quarantined as UNREGISTERED).
        post("/v1/traces", trace("unregistered-unknown-agent", "NOT-REGISTERED"), 403);
        post("/v1/logs", log("unregistered-unknown-agent", "NOT-REGISTERED"), 403);
        post("/v1/metrics", metric("unregistered-unknown-agent", "NOT-REGISTERED"), 403);
        for (String table : List.of("spans", "logs", "metric_fact")) {
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Long.class)).isZero();
        }
        assertThat(quarantineCount(SystemResolution.UNREGISTERED)).isEqualTo(3);
        assertThat(rejected("UNMAPPED")).isZero();
    }

    @Test void code06AuditRecordCodeWinsWithoutUsingLocationAsIdentity() throws Exception {
        ObjectNode payload = log(SERVICE, null);
        ArrayNode attrs = (ArrayNode) payload.at("/resourceLogs/0/scopeLogs/0/logRecords/0/attributes");
        attr(attrs, "system_code", "ICBC-MBANK");
        attr(attrs, "data_center", "not-a-system");
        attr(attrs, "node", "also-not-a-system");
        assertParsed(post("/v1/logs", payload), 1);
        assertThat(jdbc.queryForList("SELECT system_key FROM logs", String.class)).containsExactly("code-demo");
    }

    @Test void sys02TraceUsesRegisteredServiceInsteadOfLegacyDefault() throws Exception {
        assertParsed(post("/v1/traces", trace(SERVICE, null)), 1);
        assertThat(jdbc.queryForList("SELECT system_key FROM spans", String.class)).containsExactly("probe-demo");
    }

    @Test void sys03MetricAndLogUseRegisteredService() throws Exception {
        assertParsed(post("/v1/metrics", metric(SERVICE, null)), 1);
        assertParsed(post("/v1/logs", log(SERVICE, null)), 1);
        assertThat(jdbc.queryForList("SELECT system_key FROM metric_fact", String.class)).containsExactly("probe-demo");
        assertThat(jdbc.queryForList("SELECT system_key FROM logs", String.class)).containsExactly("probe-demo");
    }

    @Test void sys04SnakeCaseSessionProducerOwnsFactAndDuplicateRemainsIdempotent() throws Exception {
        ObjectNode event = session("probe-producer");
        assertThat(event.size()).isEqualTo(15);
        JsonNode accepted = post("/api/v1/sessions/events", event, 202);
        assertThat(accepted.path("data").path("ingest_status").asText()).isEqualTo("ACCEPTED");
        JsonNode duplicate = post("/api/v1/sessions/events", event, 200);
        assertThat(duplicate.path("data").path("ingest_status").asText()).isEqualTo("DUPLICATE");
        for (String table : List.of("session_fact_events", "session_event_inbox", "sessions")) {
            assertThat(jdbc.queryForList("SELECT system_key FROM " + table, String.class)).containsExactly("probe-demo");
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM session_fact_events WHERE producer=? AND event_id=?",
                Long.class, "probe-producer", "identity-event")).isEqualTo(1);
        assertThat(rejected("UNREGISTERED_SYSTEM")).isZero();
    }

    @Test void machineRoutesRejectMissingAndWrongCredentialBeforeAnyFactWrite() throws Exception {
        String graph = "token-denied-graph";
        String system = "probe-demo";
        var definition = Map.of("graphId", graph, "system", system, "version", "v1",
                "nodes", List.of(Map.of("id", "start", "label", "Token probe")), "edges", List.of());
        var event = session("probe-producer");
        var metric = metric(SERVICE, null);
        var trace = trace(SERVICE, null);
        var log = log(SERVICE, null);
        var routes = Map.ofEntries(
                Map.entry("/v1/metrics", metric), Map.entry("/api/v1/metrics", metric),
                Map.entry("/v1/traces", trace), Map.entry("/api/v1/traces", trace),
                Map.entry("/v1/logs", log), Map.entry("/api/v1/logs", log),
                Map.entry("/api/v1/sessions/events", event),
                Map.entry("/api/v1/sessions/events/batch", mapper.createArrayNode().add(event)),
                Map.entry("/api/v1/business-events", mapper.createObjectNode().put("event_id", "token-denied-business")
                        .put("event_type", "mbank_page_view").put("page", "home").put("system_key", system)),
                Map.entry("/api/v1/graph-topologies", mapper.<JsonNode>valueToTree(Map.of(
                        "systemKey", system, "graphId", graph, "source", "static_api", "definition", definition))),
                Map.entry("/api/v1/graph-runs", mapper.<JsonNode>valueToTree(Map.of(
                        "systemKey", system, "graphId", graph, "runId", "token-denied-run",
                        "contentHash", "0".repeat(64), "executions", List.of(
                                Map.of("executionId", "token-denied-exec", "nodeId", "start", "index", 0))))));
        var tables = List.of("metric_fact", "spans", "logs", "session_event_inbox",
                "session_fact_events", "session_event_quarantine", "business_events", "graph_topology",
                "graph_run_binding", "graph_run_execution", "reliable_fact_outbox",
                "obs_metric_rejection", "observation_identity_quarantine");
        var before = rowCounts(tables);
        for (var route : routes.entrySet()) {
            String path = route.getKey();
            for (boolean present : List.of(false, true)) {
                var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                        .timeout(Duration.ofSeconds(15)).header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(route.getValue().toString()));
                if (present) request.header("Authorization", "Bearer " + UUID.randomUUID());
                var response = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
                var body = mapper.readTree(response.body());
                evidence.add(Map.of("path", path, "credential", present ? "wrong" : "missing",
                        "status", response.statusCode(), "body", body));
                assertThat(response.statusCode()).as(path).isEqualTo(401);
                assertThat(body.path("code").asInt()).as(path).isEqualTo(401001);
                assertThat(rowCounts(tables)).as(path).isEqualTo(before);
            }
        }
    }

    private Map<String, Long> rowCounts(List<String> tables) {
        var counts = new LinkedHashMap<String, Long>();
        for (String table : tables) {
            counts.put(table, jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Long.class));
        }
        return counts;
    }

    @Test void unsupportedSchemaIsQuarantinedForSingleAndMixedBatch() throws Exception {
        ObjectNode unsupportedSingle = session("probe-producer")
                .put("event_id", "unsupported-single").put("schema_version", "99.0");
        JsonNode rejected = post("/api/v1/sessions/events", unsupportedSingle, 422);
        assertThat(rejected.path("data").path("ingest_status").asText()).isEqualTo("QUARANTINED");
        ObjectNode unsupportedBatch = unsupportedSingle.deepCopy().put("event_id", "unsupported-batch");
        JsonNode batch = post("/api/v1/sessions/events/batch",
                mapper.createArrayNode().add(session("probe-producer")).add(unsupportedBatch), 207);
        var items = batch.path("data").path("results");
        assertThat(items.size()).isEqualTo(2);
        assertThat(items.get(0).path("http_status").asInt()).isEqualTo(202);
        assertThat(items.get(0).at("/result/data/ingest_status").asText()).isEqualTo("ACCEPTED");
        assertThat(items.get(1).path("http_status").asInt()).isEqualTo(422);
        assertThat(items.get(1).at("/result/data/ingest_status").asText()).isEqualTo("QUARANTINED");
        assertThat(jdbc.queryForList("SELECT event_id FROM session_fact_events", String.class))
                .containsExactly("identity-event");
        assertThat(jdbc.queryForList(
                "SELECT event_id FROM session_event_quarantine WHERE producer=? AND reason_code=?",
                String.class, "probe-producer", "UNSUPPORTED_SCHEMA"))
                .containsExactlyInAnyOrder("unsupported-single", "unsupported-batch");
    }

    @Test void sys05UnknownProducerCannotEnterAnyRealSystem() throws Exception {
        assertThat(post("/api/v1/sessions/events", session("orphan-producer"), 400)
                .path("data").path("ingest_status").asText()).isEqualTo("REJECTED");
        assertThat(jdbc.queryForList("SELECT system_key FROM session_fact_events", String.class)).isEmpty();
        assertThat(jdbc.queryForList("SELECT system_key FROM session_event_inbox", String.class)).isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM sessions", Long.class)).isZero();
        ledger.flush();
        assertThat(rejected("UNREGISTERED_SYSTEM")).isEqualTo(1);
    }

    @Test void sys06UnknownServiceSeparatesIdentityFromUnmappedMetricReason() throws Exception {
        double baseline = readUnmappedCounter();
        post("/v1/metrics", metric("ghost-agent", null), 403);
        assertThat(jdbc.queryForList("SELECT system_key FROM metric_fact", String.class)).isEmpty();
        ledger.flush();
        assertThat(quarantineCount("UNREGISTERED")).isEqualTo(1);
        assertThat(rejected("UNMAPPED")).isZero();
        assertThat(ledger.unmappedCount("UNKNOWN")).isZero();
        assertThat(readUnmappedCounter()).isEqualTo(baseline);

        // Positive control: a counter that is absent or stuck at zero must not pass this case.
        ObjectNode unmapped = metric(SERVICE, null);
        ((ObjectNode) unmapped.at("/resourceMetrics/0/scopeMetrics/0/metrics/0"))
                .put("name", "identity.probe.not.mapped");
        assertParsed(post("/v1/metrics", unmapped), 1);
        assertThat(readUnmappedCounter()).isEqualTo(baseline + 1);
        ledger.flush(); ledger.flush();
        assertThat(rejected("UNMAPPED")).isEqualTo(1);
        assertThat(readUnmappedCounter()).isEqualTo(baseline + 1);
        assertThat(jdbc.queryForList("SELECT system_key FROM metric_fact", String.class)).isEmpty();
    }

    private double readUnmappedCounter() throws Exception {
        String path = "/actuator/metrics/obs.metric.unmapped.count";
        String authorization = "Basic " + Base64.getEncoder().encodeToString(
                (OPERATIONS_USER + ":" + OPERATIONS_PASSWORD).getBytes(StandardCharsets.UTF_8));
        HttpResponse<String> response = client.send(HttpRequest.newBuilder(
                        URI.create("http://127.0.0.1:" + managementPort + path))
                .timeout(Duration.ofSeconds(10)).header("Authorization", authorization).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        JsonNode json = mapper.readTree(response.body());
        evidence.add(Map.of("managementPath", path, "status", response.statusCode(), "body", json));
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(json.path("name").asText()).isEqualTo("obs.metric.unmapped.count");
        assertThat(json.path("measurements").size()).isEqualTo(1);
        JsonNode measurement = json.path("measurements").get(0);
        assertThat(measurement.path("statistic").asText()).isEqualTo("COUNT");
        assertThat(measurement.path("value").isNumber()).isTrue();
        return measurement.path("value").asDouble();
    }

    @Test void ident03ConflictingAliasesNeverEnterTraceProjection() throws Exception {
        useJiuwenProfile();
        ObjectNode body = trace(SERVICE, null);
        ArrayNode attrs = (ArrayNode) body.at("/resourceSpans/0/scopeSpans/0/spans/0/attributes");
        attr(attrs, "openjiuwen.session.id", "different-session");
        assertParsed(post("/v1/traces", body), 0);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM spans", Long.class)).isZero();
        assertThat(quarantineCount("CONFLICTING_SESSION_ALIAS")).isEqualTo(1);
    }

    @Test void ident03ValidSiblingSurvivesConflictingAliasInBothHttpEntrypoints() throws Exception {
        useJiuwenProfile();
        ObjectNode body = trace(SERVICE, null);
        ArrayNode spans = (ArrayNode) body.at("/resourceSpans/0/scopeSpans/0/spans");
        ObjectNode bad = spans.get(0).deepCopy();
        bad.put("spanId", "ffffffffffffffff");
        attr((ArrayNode) bad.path("attributes"), "openjiuwen.session.id", "other");
        spans.add(bad);
        assertParsed(post("/v1/traces", body), 1);
        assertParsed(post("/api/v1/traces", body), 0); // valid span retry is idempotent
        assertThat(jdbc.queryForList("SELECT span_id FROM spans", String.class)).containsExactly(SPAN);
        assertThat(quarantineCount("CONFLICTING_SESSION_ALIAS")).isEqualTo(1);
    }

    @Test void ident04WrongLanguageIsDurablyQuarantinedWithCompleteGovernedStructure() throws Exception {
        useJiuwenProfile();
        ObjectNode body = log(SERVICE, null);
        ArrayNode attrs = (ArrayNode) body.at("/resourceLogs/0/resource/attributes");
        attr(attrs, "producer_flavor", "oj-java-develop");
        attr(attrs, "service_language", "python");
        ObjectNode record = (ObjectNode) body.at("/resourceLogs/0/scopeLogs/0/logRecords/0");
        record.putObject("futureField").put("text", "phone 13800138000").put("password", "fixture-private-password");
        assertParsed(post("/v1/logs", body), 0);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM logs", Long.class)).isZero();
        assertThat(quarantineCount("UNSUPPORTED_PRODUCER_COMBINATION")).isEqualTo(1);
        String stored = jdbc.queryForObject("SELECT payload_json FROM observation_identity_quarantine", String.class);
        JsonNode envelope = mapper.readTree(stored);
        assertThat(envelope.at("/item/futureField/text").asText()).isEqualTo("phone 138****8000");
        assertThat(envelope.at("/item/futureField/password").asText()).isEqualTo("[REDACTED_SECRET]");
        assertThat(envelope.at("/item/body/stringValue").asText()).isEqualTo("identity probe audit");
    }

    @Test void ident04BadMetricPointCannotWriteAnyNormalFactOrLegacyCounter() throws Exception {
        useJiuwenProfile();
        ObjectNode body = metric(SERVICE, null);
        ArrayNode attrs = (ArrayNode) body.at("/resourceMetrics/0/scopeMetrics/0/metrics/0/sum/dataPoints/0/attributes");
        attr(attrs, "producer_flavor", "oj-python-highcode");
        attr(attrs, "service_language", "java");
        assertParsed(post("/v1/metrics", body), 1); // parsed remains traversal count, not persisted count
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM metric_fact", Long.class)).isZero();
        assertThat(quarantineCount("UNSUPPORTED_PRODUCER_COMBINATION")).isEqualTo(1);
    }

    private void useJiuwenProfile() {
        jdbc.update("UPDATE obs_system SET mapping_profile='openjiuwen-v1' WHERE system_key='probe-demo'");
    }

    @Test void normalizedMetricRetriesAreIdempotentAndUnsupportedInstrumentParsedCountStaysZero() throws Exception {
        useJiuwenProfile();
        ObjectNode body = metric(SERVICE, null);
        ArrayNode attributes = (ArrayNode) body.at("/resourceMetrics/0/scopeMetrics/0/metrics/0/sum/dataPoints/0/attributes");
        attr(attributes, "session.id", " metric-business "); attr(attributes, "openjiuwen.session.id", "metric-business");
        attr(attributes, "producer_flavor", "oj-python-highcode"); attr(attributes, "service_language", "python");
        assertParsed(post("/v1/metrics", body), 1);
        String fingerprint = jdbc.queryForObject("SELECT fingerprint FROM metric_fact", String.class);
        assertParsed(post("/api/v1/metrics", body), 1);
        assertThat(jdbc.queryForList("SELECT fingerprint FROM metric_fact", String.class)).containsExactly(fingerprint);
        ObjectNode unsupported = metric(SERVICE, null);
        ObjectNode metric = (ObjectNode) unsupported.at("/resourceMetrics/0/scopeMetrics/0/metrics/0");
        JsonNode summary = metric.remove("sum"); metric.set("summary", summary);
        ArrayNode badAttrs = (ArrayNode) summary.at("/dataPoints/0/attributes");
        attr(badAttrs, "session.id", "a"); attr(badAttrs, "openjiuwen.session.id", "b");
        JsonNode response = post("/v1/metrics", unsupported);
        assertParsed(response, 0); // old parser traverses only sum/gauge/histogram
        assertThat(response.at("/data/quarantined").asInt()).isEqualTo(1);
        assertThat(quarantineCount("CONFLICTING_SESSION_ALIAS")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM metric_fact", Long.class)).isEqualTo(1);
    }

    @Test void malformedRejectedItemIsBadRequestBeforeAnyQuarantineWrite() throws Exception {
        useJiuwenProfile(); ObjectNode body = log(SERVICE, null);
        ObjectNode item = (ObjectNode) body.at("/resourceLogs/0/scopeLogs/0/logRecords/0");
        attr((ArrayNode) item.path("attributes"), "session.id", "a");
        attr((ArrayNode) item.path("attributes"), "openjiuwen.session.id", "b");
        item.putObject("timeUnixNano").put("invalid", true);
        post("/v1/logs", body, 400); post("/api/v1/logs", body, 400);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM observation_identity_quarantine", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM logs", Long.class)).isZero();
    }

    @Test void malformedTypedEnvelopeRemainsBadRequestOnBothRoutes() throws Exception {
        useJiuwenProfile();
        ObjectNode body = mapper.createObjectNode().put("resourceLogs", "not-an-array");
        ObjectNode nested = log(SERVICE, null);
        attr((ArrayNode) nested.at("/resourceLogs/0/resource/attributes"), "session.id", "from-resource");
        ((ObjectNode) nested.at("/resourceLogs/0/scopeLogs/0/logRecords/0")).put("attributes", "not-an-array");
        for (JsonNode invalid : List.of(body, mapper.nullNode(), mapper.createArrayNode(), mapper.getNodeFactory().numberNode(42), nested)) {
            post("/v1/logs", invalid, 400);
            post("/api/v1/logs", invalid, 400);
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM logs", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM observation_identity_quarantine", Long.class)).isZero();
    }

    @Test void quarantineStorageFailureIsNotAcknowledgedOrWrittenToNormalProjection() throws Exception {
        useJiuwenProfile();
        ObjectNode body = trace(SERVICE, null);
        attr((ArrayNode) body.at("/resourceSpans/0/scopeSpans/0/spans/0/attributes"), "openjiuwen.session.id", "conflict");
        jdbc.execute("ALTER TABLE observation_identity_quarantine RENAME TO identity_quarantine_http_offline");
        try {
            post("/v1/traces", body, 500);
            post("/api/v1/traces", body, 500);
        } finally {
            jdbc.execute("ALTER TABLE identity_quarantine_http_offline RENAME TO observation_identity_quarantine");
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM spans", Long.class)).isZero();
        assertParsed(post("/v1/traces", body), 0);
        assertThat(quarantineCount("CONFLICTING_SESSION_ALIAS")).isEqualTo(1);
    }

    @Test void registeredJavaAndPythonDeclarationsEnterNormalTablesThroughBothRoutes() throws Exception {
        useJiuwenProfile();
        ObjectNode python = trace(SERVICE, null);
        ArrayNode resource = (ArrayNode) python.at("/resourceSpans/0/resource/attributes");
        attr(resource, "producer_flavor", "oj-python-highcode"); attr(resource, "service_language", "python");
        attr(resource, "source_schema", "otlp-json-v1");
        attr((ArrayNode) python.at("/resourceSpans/0/scopeSpans/0/spans/0/attributes"), "openjiuwen.session.id", " identity-session ");
        assertParsed(post("/v1/traces", python), 1);
        ObjectNode java = log(SERVICE, null);
        ArrayNode attributes = (ArrayNode) java.at("/resourceLogs/0/scopeLogs/0/logRecords/0/attributes");
        attr(attributes, "producer_flavor", "oj-java-develop"); attr(attributes, "service_language", "java");
        attr(attributes, "source_schema", "java-http-v1"); attr(attributes, "conversation_id", "java-business");
        assertParsed(post("/api/v1/logs", java), 1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM observation_identity_quarantine", Long.class)).isZero();
        assertThat(jdbc.queryForList("SELECT system_key FROM logs", String.class)).containsExactly("probe-demo");
        assertThat(jdbc.queryForObject("SELECT attributes FROM logs", String.class)).contains("java-business", "obs.identity.session_sources");
    }

    @Test void badMetricSiblingRetainsOnlyItsPointAndFullMetricMetadata() throws Exception {
        useJiuwenProfile();
        ObjectNode body = metric(SERVICE, null);
        ObjectNode instrument = (ObjectNode) body.at("/resourceMetrics/0/scopeMetrics/0/metrics/0");
        instrument.putObject("futureMetadata").put("revision", "r1");
        ArrayNode points = (ArrayNode) instrument.at("/sum/dataPoints");
        ObjectNode bad = points.get(0).deepCopy(); bad.put("asInt", "999");
        ArrayNode attributes = (ArrayNode) bad.path("attributes");
        attr(attributes, "session.id", "one"); attr(attributes, "openjiuwen.session.id", "two");
        points.add(bad);
        assertParsed(post("/v1/metrics", body), 2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM metric_fact", Long.class)).isEqualTo(1);
        JsonNode stored = mapper.readTree(jdbc.queryForObject("SELECT payload_json FROM observation_identity_quarantine", String.class));
        assertThat(stored.at("/item/futureMetadata/revision").asText()).isEqualTo("r1");
        assertThat(stored.at("/item/sum/dataPoints").size()).isEqualTo(1);
        assertThat(stored.at("/item/sum/dataPoints/0/asInt").asText()).isEqualTo("999");
        assertThat(stored.at("/item/sum/aggregationTemporality").asInt()).isEqualTo(2);
    }

    private long quarantineCount(String reason) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM observation_identity_quarantine WHERE reason_code=?",
                Long.class, reason);
    }

    private void register(String system, String services, String code) {
        jdbc.update("INSERT INTO obs_system(system_key,display_name,status,mapping_profile,resource_service_names,"
                        + "upstream_system_code,created_at,updated_at) VALUES (?,?,?,?,?,?,?,?)",
                system, system, "ACTIVE", "legacy-default-v1", services, code, Instant.now(), Instant.now());
    }
    private long rejected(String reason) {
        return jdbc.queryForObject("SELECT COALESCE(SUM(count_value),0) FROM obs_metric_rejection WHERE reason=?",
                Long.class, reason);
    }
    private void assertThree(String expected) {
        for (String table : List.of("spans", "metric_fact", "logs")) {
            assertThat(jdbc.queryForList("SELECT system_key FROM " + table, String.class)).as(table).containsExactly(expected);
        }
    }
    private void sendThree(String service, String code) throws Exception {
        assertParsed(post("/v1/traces", trace(service, code)), 1);
        assertParsed(post("/v1/metrics", metric(service, code)), 1);
        assertParsed(post("/v1/logs", log(service, code)), 1);
    }
    private void assertParsed(JsonNode response, int count) {
        assertThat(response.path("code").asInt(-1)).isZero();
        assertThat(response.path("data").path("parsed").asInt(-1)).isEqualTo(count);
    }
    private JsonNode post(String path, ObjectNode body) throws Exception { return post(path, body, 200); }
    private JsonNode post(String path, JsonNode body, int expectedStatus) throws Exception {
        HttpResponse<String> response = client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(30)).header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + TOKEN)
                .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body))).build(),
                HttpResponse.BodyHandlers.ofString());
        JsonNode json = mapper.readTree(response.body());
        evidence.add(Map.of("path", path, "input", body.deepCopy(), "status", response.statusCode(), "body", json));
        assertThat(response.statusCode()).as(path + ": " + response.body()).isEqualTo(expectedStatus);
        return json;
    }
    private ObjectNode resource(String service, String code) {
        ObjectNode result = mapper.createObjectNode();
        ArrayNode attrs = result.putArray("attributes");
        attr(attrs, "service.name", service);
        if (code != null) attr(attrs, "system_code", code);
        return result;
    }
    private void attr(ArrayNode attrs, String key, String value) {
        attrs.addObject().put("key", key).putObject("value").put("stringValue", value);
    }
    private String nanos(Instant instant) { return Long.toString(instant.toEpochMilli() * 1_000_000); }
    private ObjectNode trace(String service, String code) {
        ObjectNode result = mapper.createObjectNode();
        ObjectNode resource = result.putArray("resourceSpans").addObject();
        resource.set("resource", resource(service, code));
        ObjectNode span = resource.putArray("scopeSpans").addObject().putArray("spans").addObject();
        span.put("traceId", TRACE).put("spanId", SPAN).put("name", "identity-probe").put("kind", 1)
                .put("startTimeUnixNano", nanos(at)).put("endTimeUnixNano", nanos(at.plusMillis(10)));
        span.putObject("status").put("code", 1);
        attr(span.putArray("attributes"), "session.id", "identity-session");
        return result;
    }
    private ObjectNode metric(String service, String code) {
        ObjectNode result = mapper.createObjectNode();
        ObjectNode resource = result.putArray("resourceMetrics").addObject();
        resource.set("resource", resource(service, code));
        ObjectNode metric = resource.putArray("scopeMetrics").addObject().putArray("metrics").addObject();
        metric.put("name", "gen_ai.client.token.usage").put("unit", "{token}");
        ObjectNode sum = metric.putObject("sum").put("aggregationTemporality", 2).put("isMonotonic", true);
        ObjectNode point = sum.putArray("dataPoints").addObject().put("asInt", "7")
                .put("startTimeUnixNano", nanos(at.minusSeconds(60))).put("timeUnixNano", nanos(at));
        attr(point.putArray("attributes"), "gen_ai.token.type", "input");
        return result;
    }
    private ObjectNode log(String service, String code) {
        ObjectNode result = mapper.createObjectNode();
        ObjectNode resource = result.putArray("resourceLogs").addObject();
        resource.set("resource", resource(service, code));
        ObjectNode record = resource.putArray("scopeLogs").addObject().putArray("logRecords").addObject();
        record.put("traceId", TRACE).put("spanId", SPAN).put("severityText", "INFO").put("timeUnixNano", nanos(at));
        record.putObject("body").put("stringValue", "identity probe audit");
        record.putArray("attributes");
        return result;
    }
    private ObjectNode session(String producer) {
        ObjectNode result = mapper.createObjectNode();
        result.put("schema_version", "1.0").put("event_id", "identity-event").put("event_type", "SESSION_STARTED")
                .put("occurred_at", at.toString()).put("producer", producer).put("session_id", "identity-session")
                .putNull("turn_id").put("sequence", 1).put("trace_id", TRACE).putNull("graph_run_id")
                .putNull("resume_of_graph_run_id").putNull("graph_id").put("status", "STARTED").putNull("payload_ref");
        result.putObject("safe_projection").put("channel", "identity-probe");
        return result;
    }
}
