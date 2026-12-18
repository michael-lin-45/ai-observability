package com.observability.ingest;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.observability.ObservabilityBackendApplication;
import com.observability.metrics.MetricRejectionLedger;
import com.observability.model.AuthUser;
import com.observability.repository.AuthRoleRepository;
import com.observability.repository.AuthUserRepository;
import com.observability.service.RedisMetricsService;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.util.*;

import static org.assertj.core.api.Assertions.*;

/** Fixed independent oracles through real OTLP HTTP -> SQL -> authenticated query/ledger. */
@SpringBootTest(classes = ObservabilityBackendApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.jpa.hibernate.ddl-auto=none", "spring.sql.init.mode=never", "management.server.port=0",
        "observability.demo.seed-business-events=false", "observability.alerts.scheduler-enabled=false",
        "observability.metrics.cache.enabled=false", "observability.metrics.query-source=sql",
        "observability.rejection.flush-interval=PT24H", "spring.task.scheduling.enabled=false"})
class MetricMappingHttpAcceptanceTest {
    private static final String DB = "jdbc:h2:mem:mapping-http-" + UUID.randomUUID()
            + ";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE";
    private static final String TOKEN = UUID.randomUUID().toString();
    private static final String OPS_USER = "mapping-ops-" + UUID.randomUUID();
    private static final String OPS_PASSWORD = UUID.randomUUID().toString();
    private static final String DURATION = "gen_ai.client.operation.duration";
    private static final String TTFT = "gen_ai.client.operation.time_to_first_chunk";
    private static final String TOKENS = "gen_ai.client.token.usage";

    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> DB);
        registry.add("OBS_INGEST_TOKEN", () -> TOKEN);
        registry.add("OBS_ACTUATOR_USERNAME", () -> OPS_USER);
        registry.add("OBS_ACTUATOR_PASSWORD", () -> OPS_PASSWORD);
        registry.add("OBS_BOOTSTRAP_ADMIN_USERNAME", () -> "mapping-bootstrap");
        registry.add("OBS_BOOTSTRAP_ADMIN_PASSWORD", () -> "A-" + UUID.randomUUID() + "!9");
        registry.add("server.address", () -> "127.0.0.1");
    }
    @LocalServerPort int port;
    @LocalManagementPort int managementPort;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired MetricRejectionLedger ledger;
    @Autowired AuthUserRepository users;
    @Autowired AuthRoleRepository roles;
    @Autowired PasswordEncoder encoder;
    // Only external recent-list side effects. No Redis-summary acceptance is claimed.
    @MockBean RedisMetricsService redis;
    private final HttpClient machine = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final List<Map<String, Object>> evidence = new ArrayList<>();
    private HttpClient human;
    private Instant at;
    private String system, service;

    @BeforeEach void prepare() throws Exception {
        try (var connection = jdbc.getDataSource().getConnection()) {
            assertThat(connection.getMetaData().getURL()).startsWith("jdbc:h2:mem:mapping-http-");
        }
        ledger.flush();
        for (String table : List.of("metric_fact", "obs_metric_rejection", "spans", "logs")) jdbc.update("DELETE FROM " + table);
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        system = "mapping-" + suffix; service = system + "-agent";
        jdbc.update("INSERT INTO obs_system(system_key,display_name,status,mapping_profile,resource_service_names,upstream_system_code,created_at,updated_at) VALUES (?,?,?,?,?,?,?,?)",
                system, system, "ACTIVE", "legacy-default-v1", mapper.writeValueAsString(List.of(service)),
                "MAPPING-" + suffix, Instant.now(), Instant.now());
        at = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MINUTES).minusSeconds(60);
        String name = "mapping-" + suffix, password = "A-" + UUID.randomUUID() + "!9";
        users.saveAndFlush(AuthUser.builder().username(name).displayName(name).enabled(true)
                .mustChangePassword(false).passwordHash(encoder.encode(password))
                .createdAt(Instant.now()).updatedAt(Instant.now())
                .roles(Set.of(roles.findByCode("SUPER_ADMIN").orElseThrow())).build());
        human = HttpClient.newBuilder().cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build();
        String csrf = send(human, port, "/api/v1/auth/csrf", null, null).at("/data/token").asText();
        String form = "username=" + name + "&password=" + URLEncoder.encode(password, StandardCharsets.UTF_8);
        var login = human.send(HttpRequest.newBuilder(uri(port, "/api/v1/auth/login"))
                .timeout(Duration.ofSeconds(20)).header("Content-Type", "application/x-www-form-urlencoded")
                .header("X-XSRF-TOKEN", csrf).POST(HttpRequest.BodyPublishers.ofString(form)).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(login.statusCode()).isEqualTo(200);
    }

    @AfterEach void saveEvidence(TestInfo info) throws Exception {
        ledger.flush();
        var snapshot = new LinkedHashMap<String, Object>();
        snapshot.put("test", info.getTestMethod().orElseThrow().getName());
        snapshot.put("boundary", "real HTTP/isolated H2/authenticated API; not shared deployment, UI or Redis summary");
        snapshot.put("responses", evidence);
        snapshot.put("metric_fact", jdbc.queryForList("SELECT metric_id,canonical_name,metric_value,sample_count,sample_sum,instrument_type,temporality,tags_json,system_key FROM metric_fact ORDER BY id"));
        snapshot.put("rejections", jdbc.queryForList("SELECT * FROM obs_metric_rejection ORDER BY id"));
        snapshot.put("spans", jdbc.queryForList("SELECT span_id,attributes FROM spans"));
        snapshot.put("logs", jdbc.queryForList("SELECT message,attributes FROM logs"));
        Path output = Path.of("../../tmp/test/jiuwen-mapping-20261012/",
                System.getProperty("task1.evidenceRun", "run-" + System.currentTimeMillis()),
                info.getTestMethod().orElseThrow().getName() + ".json").toAbsolutePath().normalize();
        Files.createDirectories(output.getParent());
        mapper.writerWithDefaultPrettyPrinter().writeValue(output.toFile(), snapshot);
    }

    @Test void mape02SixLegacyGroupsAreIngestedIndividuallyWithIndependentIdsAndUnits() throws Exception {
        // Each source is its own HTTP request and SQL assertion, not one mixed aggregate.
        checkFact("llm.operation.duration", "s", true, Map.of(), "RUN-005", DURATION, 1200);
        checkFact(DURATION, "s", true, Map.of(), "RUN-005", DURATION, 1200);
        checkFact("llm.token.input", "{token}", false, Map.of(), "RUN-011", TOKENS, 7);
        checkFact("llm.token.output", "{token}", false, Map.of(), "RUN-012", TOKENS, 7);
        checkFact("first_token", "s", true, Map.of(), "RUN-004", TTFT, 1200);
        checkFact(TTFT, "s", true, Map.of(), "RUN-004", TTFT, 1200);
        checkFact(TOKENS, "{token}", false, Map.of("gen_ai.token.type", "input"), "RUN-011", TOKENS, 7);
        checkFact(TOKENS, "{token}", false, Map.of("gen_ai.token.type", "output"), "RUN-012", TOKENS, 7);
        checkFact(DURATION, "ms", true, Map.of("ai.metric.id", "RUN-005"), "RUN-005", DURATION, 1.2);
        noRejections();
    }

    @Test void mape03EveryTtftVariantAndItsMixedCaseNormalizeToOneCanonicalName() throws Exception {
        for (String name : List.of("first_token", "FiRsT_ToKeN", "first.token", "FiRsT.ToKeN",
                "time_to_first_chunk", "TiMe_To_FiRsT_ChUnK", "ttft", "TtFt")) {
            checkFact(name, "s", true, Map.of(), "RUN-004", TTFT, 1200);
        }
        noRejections();
    }

    @Test void mape04TokenTypeInputOutputAndMissingHaveDistinctFactOrUnmappedDisposition() throws Exception {
        checkFact(TOKENS, "{token}", false, Map.of("gen_ai.token.type", "input"), "RUN-011", TOKENS, 7);
        checkFact(TOKENS, "{token}", false, Map.of("gen_ai.token.type", "output"), "RUN-012", TOKENS, 7);
        jdbc.update("DELETE FROM metric_fact");
        double before = unmappedCounter();
        ingest(metric(TOKENS, "{token}", false, Map.of()));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM metric_fact", Long.class)).isZero();
        assertRejection(TOKENS, "UNMAPPED");
        assertThat(unmappedCounter()).isEqualTo(before + 1);
    }

    @Test void mape06EqualProviderAliasesCollapseAndConflictingAliasesFailValidation() throws Exception {
        checkFact(DURATION, "s", true, Map.of("gen_ai.provider.name", "fixture-provider", "gen_ai.system", "fixture-provider"),
                "RUN-005", DURATION, 1200);
        JsonNode tags = mapper.readTree(jdbc.queryForObject("SELECT tags_json FROM metric_fact", String.class));
        assertThat(tags.path("provider").asText()).isEqualTo("fixture-provider");
        assertThat(tags.properties()).extracting(Map.Entry::getKey)
                .containsExactlyInAnyOrder("provider", "__obs_range_source_v1");
        assertThat(tags.has("gen_ai.system")).isFalse(); assertThat(tags.has("gen_ai.provider.name")).isFalse();
        jdbc.update("DELETE FROM metric_fact");
        ingest(metric(DURATION, "s", true, Map.of("gen_ai.provider.name", "one", "gen_ai.system", "two")));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM metric_fact", Long.class)).isZero();
        assertRejection(DURATION, "FIXED_TAG_MISMATCH");
    }

    @Test void mape07AllThreeLegacyNamesPersistTheirCanonicalNames() throws Exception {
        checkFact("llm.operation.duration", "s", true, Map.of(), "RUN-005", DURATION, 1200);
        checkFact("llm.token.input", "{token}", false, Map.of(), "RUN-011", TOKENS, 7);
        checkFact("llm.token.output", "{token}", false, Map.of(), "RUN-012", TOKENS, 7);
        noRejections();
    }

    @Test void mapv05CatalogGovernedCanonicalWithoutProfileIdStillPersists() throws Exception {
        checkFact("ai.agent.question.total.count", "1", false, Map.of(), "USG-003", "ai.agent.question.total.count", 7);
        JsonNode result = query("USG-003");
        assertThat(result.path("code").asInt(-1)).isZero();
        assertThat(result.at("/meta/applied_systems/0").asText()).isEqualTo(system);
        noRejections();
    }

    @Test void mapv06HealthAndMetricQueryPublishBothVersions() throws Exception {
        JsonNode health = send(machine, managementPort, "/actuator/health", null, operationsBasic());
        JsonNode details = health.at("/components/semanticMapping/details");
        assertThat(details.path("semantic_mapping_version").asText()).isEqualTo("2026-10-15.1");
        assertThat(details.path("catalog_version").asText()).isNotBlank();
        checkFact(DURATION, "s", true, Map.of(), "RUN-005", DURATION, 1200);
        JsonNode query = query("RUN-005");
        assertThat(query.at("/meta/semantic_mapping_version").asText()).isEqualTo("2026-10-15.1");
        assertThat(query.at("/meta/catalog_version").asText()).isEqualTo(details.path("catalog_version").asText());
        assertThat(query.path("code").asInt(-1)).isZero();
    }

    @Test void newOpenjiuwenMetricIsUnmappedAndVisibleToAdministration() throws Exception {
        jdbc.update("UPDATE obs_system SET mapping_profile='openjiuwen-v1' WHERE system_key=?", system);
        ingest(metric("openjiuwen.future.unpublished.counter", "1", false, Map.of()));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM metric_fact", Long.class)).isZero();
        assertRejection("openjiuwen.future.unpublished.counter", "UNMAPPED");
    }

    @Test void key08UnclassifiedOpenjiuwenAttributeIsDroppedFromSpanAndLogAndAccounted() throws Exception {
        jdbc.update("UPDATE obs_system SET mapping_profile='openjiuwen-v1' WHERE system_key=?", system);
        String key = "openjiuwen.future.unclassified_key";
        ObjectNode trace = mapper.createObjectNode(); ObjectNode rs = trace.putArray("resourceSpans").addObject();
        attr(rs.putObject("resource").putArray("attributes"), "service.name", service);
        ObjectNode span = rs.putArray("scopeSpans").addObject().putArray("spans").addObject()
                .put("traceId", "abcdef0123456789abcdef0123456789").put("spanId", "1234567890abcdef")
                .put("name", "mapping-key-control").put("kind", 1)
                .put("startTimeUnixNano", nanos(at)).put("endTimeUnixNano", nanos(at.plusMillis(10)));
        ArrayNode attributes = span.putArray("attributes"); attr(attributes, key, "synthetic-unknown-value");
        attr(attributes, "fixture.safe", "retained-control"); span.putObject("status").put("code", 1);
        assertThat(send(machine, port, "/v1/traces", trace, "Bearer " + TOKEN).at("/data/parsed").asInt()).isEqualTo(1);
        ObjectNode log = mapper.createObjectNode(); ObjectNode rl = log.putArray("resourceLogs").addObject();
        attr(rl.putObject("resource").putArray("attributes"), "service.name", service);
        ObjectNode record = rl.putArray("scopeLogs").addObject().putArray("logRecords").addObject()
                .put("traceId", "abcdef0123456789abcdef0123456789").put("spanId", "1234567890abcdef")
                .put("timeUnixNano", nanos(at)).put("severityText", "INFO");
        record.putObject("body").put("stringValue", "ordinary-control-log");
        ArrayNode logAttrs = record.putArray("attributes"); attr(logAttrs, key, "synthetic-unknown-value");
        attr(logAttrs, "fixture.safe", "retained-control");
        assertThat(send(machine, port, "/v1/logs", log, "Bearer " + TOKEN).at("/data/parsed").asInt()).isEqualTo(1);
        for (String table : List.of("spans", "logs")) {
            JsonNode stored = mapper.readTree(jdbc.queryForObject("SELECT attributes FROM " + table, String.class));
            assertThat(stored.has(key)).isFalse();
            assertThat(stored.path("fixture.safe").asText()).isEqualTo("retained-control");
            assertThat(stored.toString()).doesNotContain("synthetic-unknown-value");
        }
        assertRejection(key, "UNCLASSIFIED_KEY", 2);
    }

    private void checkFact(String source, String unit, boolean duration, Map<String, String> tags,
                           String expectedId, String expectedName, double expectedValue) throws Exception {
        jdbc.update("DELETE FROM metric_fact");
        ingest(metric(source, unit, duration, tags));
        var rows = jdbc.queryForList("SELECT * FROM metric_fact");
        assertThat(rows).as(source).hasSize(1);
        var row = rows.get(0);
        evidence.add(Map.of("source_metric", source, "source_unit", unit, "input_attributes", tags, "sql_fact", row));
        assertThat(row.get("metric_id")).as(source).isEqualTo(expectedId);
        assertThat(row.get("canonical_name")).as(source).isEqualTo(expectedName);
        assertThat(((Number) row.get("metric_value")).doubleValue()).as(source).isEqualTo(expectedValue);
        assertThat(row.get("system_key")).isEqualTo(system);
        assertThat(row.get("instrument_type")).isEqualTo(duration ? "TIMER" : "COUNTER");
        if (expectedId.equals("RUN-011") || expectedId.equals("RUN-012")) {
            assertThat(mapper.readTree(row.get("tags_json").toString()).path("gen_ai.token.type").asText())
                    .isEqualTo(expectedId.equals("RUN-011") ? "input" : "output");
        }
        if (duration) {
            assertThat(((Number) row.get("sample_sum")).doubleValue()).isEqualTo(expectedValue);
            assertThat(((Number) row.get("sample_count")).doubleValue()).isEqualTo(1);
        }
    }
    private void noRejections() {
        ledger.flush(); assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM obs_metric_rejection", Long.class)).isZero();
    }
    private void assertRejection(String source, String reason) throws Exception {
        assertRejection(source, reason, 1);
    }
    private void assertRejection(String source, String reason, long count) throws Exception {
        ledger.flush();
        assertThat(jdbc.queryForList("SELECT source_metric_name,reason,count_value FROM obs_metric_rejection"))
                .singleElement().satisfies(row -> {
                    assertThat(row.get("source_metric_name")).isEqualTo(source);
                    assertThat(row.get("reason")).isEqualTo(reason);
                    assertThat(((Number) row.get("count_value")).longValue()).isEqualTo(count);
                });
        JsonNode rows = send(human, port, "/api/v1/admin/metric-rejections?systemKey=" + system, null, null).at("/data/rows");
        assertThat(rows.size()).isEqualTo(1);
        assertThat(rows.get(0).path("reason").asText()).isEqualTo(reason);
    }
    private JsonNode query(String id) throws Exception {
        return send(human, port, "/api/v1/metrics/query?metricId=" + id + "&systemKey=" + system
                + "&step=5m&from=" + at.minusSeconds(120) + "&to=" + at.plusSeconds(60), null, null);
    }
    private String operationsBasic() {
        return "Basic " + Base64.getEncoder().encodeToString((OPS_USER + ":" + OPS_PASSWORD).getBytes(StandardCharsets.UTF_8));
    }
    private double unmappedCounter() throws Exception {
        JsonNode meter = send(machine, managementPort, "/actuator/metrics/obs.metric.unmapped.count", null, operationsBasic());
        assertThat(meter.path("name").asText()).isEqualTo("obs.metric.unmapped.count");
        assertThat(meter.at("/measurements/0/statistic").asText()).isEqualTo("COUNT");
        assertThat(meter.at("/measurements/0/value").isNumber()).isTrue();
        return meter.at("/measurements/0/value").asDouble();
    }
    private void ingest(ObjectNode metric) throws Exception {
        ObjectNode body = mapper.createObjectNode(); ObjectNode rs = body.putArray("resourceMetrics").addObject();
        ObjectNode resource = rs.putObject("resource"); attr(resource.putArray("attributes"), "service.name", service);
        rs.putArray("scopeMetrics").addObject().putArray("metrics").add(metric);
        JsonNode result = send(machine, port, "/v1/metrics", body, "Bearer " + TOKEN);
        assertThat(result.at("/data/parsed").asInt(-1)).isEqualTo(1);
    }
    private ObjectNode metric(String name, String unit, boolean duration, Map<String, String> tags) {
        ObjectNode metric = mapper.createObjectNode().put("name", name).put("unit", unit);
        ObjectNode instrument = metric.putObject(duration ? "histogram" : "sum").put("aggregationTemporality", 1);
        if (!duration) instrument.put("isMonotonic", true);
        ObjectNode point = instrument.putArray("dataPoints").addObject()
                .put("startTimeUnixNano", nanos(at.minusSeconds(60))).put("timeUnixNano", nanos(at));
        if (duration) { point.put("count", "1").put("sum", 1.2); point.putArray("bucketCounts").add("1"); point.putArray("explicitBounds"); }
        else point.put("asInt", "7");
        ArrayNode attributes = point.putArray("attributes"); tags.forEach((key, value) -> attr(attributes, key, value));
        return metric;
    }
    private void attr(ArrayNode attrs, String key, String value) { attrs.addObject().put("key", key).putObject("value").put("stringValue", value); }
    private String nanos(Instant instant) { return Long.toString(instant.toEpochMilli() * 1_000_000); }
    private URI uri(int targetPort, String path) { return URI.create("http://127.0.0.1:" + targetPort + path); }
    private JsonNode send(HttpClient client, int targetPort, String path, JsonNode body, String authorization) throws Exception {
        var request = HttpRequest.newBuilder(uri(targetPort, path)).timeout(Duration.ofSeconds(45));
        if (authorization != null) request.header("Authorization", authorization);
        if (body == null) request.GET();
        else request.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)));
        var response = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(path + ": " + response.body()).isEqualTo(200);
        JsonNode json = mapper.readTree(response.body());
        if (!path.contains("auth/")) evidence.add(Map.of("path", path, "status", response.statusCode(), "body", json));
        return json;
    }
}
