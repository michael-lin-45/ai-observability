package com.observability.ingest;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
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
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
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

/** Real servlet/SQL/query acceptance. Redis recent lists are excluded, never signed by this fixture. */
@SpringBootTest(classes = ObservabilityBackendApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.jpa.hibernate.ddl-auto=none", "spring.sql.init.mode=never", "management.server.port=0",
        "observability.demo.seed-business-events=false", "observability.alerts.scheduler-enabled=false",
        "observability.metrics.cache.enabled=false", "observability.metrics.query-source=sql",
        "observability.rejection.flush-interval=PT24H", "spring.task.scheduling.enabled=false"})
class GovernanceHttpAcceptanceTest {
    private static final String DB = "jdbc:h2:mem:governance-http-" + UUID.randomUUID()
            + ";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE";
    private static final String TOKEN = UUID.randomUUID().toString();
    private static final String TRACE = "abcd0123456789abcdef0123456789ab";
    private static final String SPAN = "1234567890abcdef";
    // Synthetic test data only. Independently written expected masks, not production-helper output.
    private static final String RAW = "手机号13800138000 身份证110101199001011234 银行卡6222021234567890 密钥sk-local92fixtureNOTREAL";
    private static final String MASKED = "手机号138****8000 身份证110***********1234 银行卡6222 **** **** 7890 密钥[REDACTED_KEY]";
    private static final String ORDINARY = "正常正文 王小明 北京A路 user@example.test 订单2026093012345678901 时间戳1756200000000";

    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> DB);
        registry.add("OBS_INGEST_TOKEN", () -> TOKEN);
        registry.add("OBS_BOOTSTRAP_ADMIN_USERNAME", () -> "governance-bootstrap");
        registry.add("OBS_BOOTSTRAP_ADMIN_PASSWORD", () -> "A-" + UUID.randomUUID() + "!9");
        registry.add("server.address", () -> "127.0.0.1");
    }
    @LocalServerPort int port;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired MetricRejectionLedger ledger;
    @Autowired AuthUserRepository users;
    @Autowired AuthRoleRepository roles;
    @Autowired PasswordEncoder encoder;
    @MockBean RedisMetricsService redis;
    private final HttpClient machine = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final List<Map<String, Object>> responses = new ArrayList<>();
    private HttpClient human;
    private Instant at;
    private String systemA, systemB, serviceA, serviceB;

    @BeforeEach void prepare() throws Exception {
        try (var connection = jdbc.getDataSource().getConnection()) {
            assertThat(connection.getMetaData().getURL()).startsWith("jdbc:h2:mem:governance-http-");
        }
        ledger.flush();
        for (String table : List.of("spans", "logs", "metric_fact", "obs_metric_rejection")) jdbc.update("DELETE FROM " + table);
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        systemA = "local92-a-" + suffix; systemB = "local92-b-" + suffix;
        serviceA = systemA + "-agent"; serviceB = systemB + "-agent";
        register(systemA, serviceA, "CODE-A-" + suffix);
        register(systemB, serviceB, "CODE-B-" + suffix);
        at = Instant.now().minusSeconds(60);
        String name = "governance-" + suffix, password = "A-" + UUID.randomUUID() + "!9";
        users.saveAndFlush(AuthUser.builder().username(name).displayName(name).enabled(true)
                .mustChangePassword(false).passwordHash(encoder.encode(password))
                .createdAt(Instant.now()).updatedAt(Instant.now())
                .roles(Set.of(roles.findByCode("SUPER_ADMIN").orElseThrow())).build());
        human = HttpClient.newBuilder().cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build();
        String csrf = mapper.readTree(send(human, "GET", "/api/v1/auth/csrf", null, null, 200))
                .path("data").path("token").asText();
        String form = "username=" + name + "&password=" + URLEncoder.encode(password, StandardCharsets.UTF_8);
        var login = human.send(HttpRequest.newBuilder(uri("/api/v1/auth/login"))
                .timeout(Duration.ofSeconds(20)).header("Content-Type", "application/x-www-form-urlencoded")
                .header("X-XSRF-TOKEN", csrf).POST(HttpRequest.BodyPublishers.ofString(form)).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(login.statusCode()).isEqualTo(200);
    }

    @AfterEach void saveEvidence(TestInfo info) throws Exception {
        ledger.flush();
        var snapshot = new LinkedHashMap<String, Object>();
        snapshot.put("test", info.getTestMethod().orElseThrow().getName());
        snapshot.put("boundary", "real HTTP, isolated H2 and authenticated query; Redis recent-list excluded");
        snapshot.put("responses", responses);
        for (String table : List.of("spans", "logs", "obs_metric_rejection"))
            snapshot.put(table, jdbc.queryForList("SELECT * FROM " + table));
        Path output = Path.of("../../tmp/test/jiuwen-local92-20261012/",
                System.getProperty("task1.evidenceRun", "run-" + System.currentTimeMillis()),
                info.getTestMethod().orElseThrow().getName() + ".json").toAbsolutePath().normalize();
        Files.createDirectories(output.getParent());
        mapper.writerWithDefaultPrettyPrinter().writeValue(output.toFile(), snapshot);
    }

    @Test void sec01And07OrdinaryAndToolValueAttributesAreMaskedBeforePersistenceAndQuery() throws Exception {
        ObjectNode payload = trace(serviceA, SPAN);
        ArrayNode attrs = attrs(payload);
        attr(attrs, "ordinary.attribute", RAW); attr(attrs, "result.free_text", RAW);
        parsed(post("/v1/traces", payload), 1);
        JsonNode stored = mapper.readTree(jdbc.queryForObject("SELECT attributes FROM spans", String.class));
        assertThat(stored.path("ordinary.attribute").asText()).isEqualTo(MASKED);
        assertThat(stored.path("result.free_text").asText()).isEqualTo(MASKED);
        JsonNode node = get("/api/v1/traces/" + TRACE).at("/data/spanTree/0");
        assertThat(node.at("/attributes/result.free_text").asText()).isEqualTo(MASKED);
        assertNoRaw(node.toString());
    }

    @Test void sec02LongPromptAndCompletionKeepTailAndUseDedicatedColumns() throws Exception {
        checkDedicated("ai.io.prompt", "io_prompt_masked", "ai.io.response", "io_response_masked");
    }

    @Test void sec03LongGraphInputAndOutputKeepTailAndUseDedicatedColumns() throws Exception {
        checkDedicated("graph.node.input", "graph_node_input", "graph.node.output", "graph_node_output");
    }

    private void checkDedicated(String inputKey, String inputColumn, String outputKey, String outputColumn) throws Exception {
        // >4096 and >32768: dedicated columns must not inherit the ordinary-attribute cap.
        String prefix = "正常长正文\n".repeat(6000), tail = "\n保留最终尾段_END";
        ObjectNode payload = trace(serviceA, SPAN);
        attr(attrs(payload), inputKey, prefix + RAW + tail);
        attr(attrs(payload), outputKey, "回复：" + prefix + RAW + tail);
        parsed(post("/api/v1/traces", payload), 1);
        assertThat(jdbc.queryForObject("SELECT " + inputColumn + " FROM spans", String.class)).isEqualTo(prefix + MASKED + tail);
        assertThat(jdbc.queryForObject("SELECT " + outputColumn + " FROM spans", String.class)).isEqualTo("回复：" + prefix + MASKED + tail);
        JsonNode attributes = mapper.readTree(jdbc.queryForObject("SELECT attributes FROM spans", String.class));
        assertThat(attributes.has(inputKey)).isFalse(); assertThat(attributes.has(outputKey)).isFalse();
        JsonNode queried = get("/api/v1/traces/" + TRACE).at("/data/spanTree/0/attributes");
        assertThat(queried.path(inputKey).asText()).isEqualTo(prefix + MASKED + tail);
        assertThat(queried.path(outputKey).asText()).isEqualTo("回复：" + prefix + MASKED + tail);
        assertNoRaw(queried.toString());
    }

    @Test void sec04And05LogMessageAndAttributesAreGovernedBeforeDatabaseWrite() throws Exception {
        ObjectNode payload = log(RAW);
        attr((ArrayNode) payload.at("/resourceLogs/0/scopeLogs/0/logRecords/0/attributes"), "free.result", RAW);
        parsed(post("/v1/logs", payload), 1);
        assertThat(jdbc.queryForObject("SELECT message FROM logs", String.class)).isEqualTo(MASKED);
        assertThat(mapper.readTree(jdbc.queryForObject("SELECT attributes FROM logs", String.class))
                .path("free.result").asText()).isEqualTo(MASKED);
        JsonNode query = get("/api/v1/logs?systemKey=" + systemA).path("data");
        assertThat(query.path("totalElements").asInt()).isEqualTo(1);
        assertThat(query.at("/content/0/message").asText()).isEqualTo(MASKED);
        assertNoRaw(query.toString());
    }

    @Test void ojSec05OrdinaryBodyOrderAndTimestampSurviveIngestAndRead() throws Exception {
        ObjectNode payload = trace(serviceA, SPAN);
        attr(attrs(payload), "ai.io.prompt", ORDINARY); attr(attrs(payload), "ai.io.response", ORDINARY);
        parsed(post("/v1/traces", payload), 1);
        parsed(post("/v1/logs", log(ORDINARY)), 1);
        assertThat(jdbc.queryForObject("SELECT io_prompt_masked FROM spans", String.class)).isEqualTo(ORDINARY);
        assertThat(jdbc.queryForObject("SELECT message FROM logs", String.class)).isEqualTo(ORDINARY);
        assertThat(get("/api/v1/traces/" + TRACE).at("/data/spanTree/0/ioPrompt").asText()).isEqualTo(ORDINARY);
        assertThat(get("/api/v1/logs?systemKey=" + systemA).at("/data/content/0/message").asText()).isEqualTo(ORDINARY);
    }

    @Test void code07TwoSystemsCannotClaimTheSameUpstreamCode() {
        String code = jdbc.queryForObject("SELECT upstream_system_code FROM obs_system WHERE system_key=?", String.class, systemA);
        String collisionSystem = systemB + "-collision";
        assertThatThrownBy(() -> register(collisionSystem, serviceB + "-collision", code))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class)
                .satisfies(error -> assertThat(error.getMessage()).containsIgnoringCase("unique"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM obs_system WHERE upstream_system_code=?", Long.class, code)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM obs_system WHERE system_key=?", Long.class, collisionSystem)).isZero();
    }

    @Test void adm04UnknownMetricBufferOverflowIsAccountedWithoutBusinessFacts() throws Exception {
        ObjectNode payload = mapper.createObjectNode();
        ObjectNode rs = payload.putArray("resourceMetrics").addObject(); rs.set("resource", resource(serviceA));
        ArrayNode metrics = rs.putArray("scopeMetrics").addObject().putArray("metrics");
        for (int i = 0; i < 2049; i++) {
            ObjectNode metric = metrics.addObject().put("name", "local92.unmapped." + i).put("unit", "1");
            ObjectNode sum = metric.putObject("sum").put("aggregationTemporality", 1).put("isMonotonic", true);
            sum.putArray("dataPoints").addObject().put("asInt", "1")
                    .put("startTimeUnixNano", nanos(at.minusSeconds(60))).put("timeUnixNano", nanos(at)).putArray("attributes");
        }
        parsed(post("/v1/metrics", payload), 2049);
        ledger.flush();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM metric_fact", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT SUM(count_value) FROM obs_metric_rejection WHERE system_key=? AND reason='UNMAPPED'", Long.class, systemA)).isEqualTo(2049);
        assertThat(jdbc.queryForObject("SELECT count_value FROM obs_metric_rejection WHERE system_key=? AND source_metric_name='__overflow__'", Long.class, systemA)).isEqualTo(1);
        assertThat(get("/api/v1/admin/metric-rejections?systemKey=" + systemA).at("/data/rows").size()).isEqualTo(2049);
    }

    @Test void sys10CrossSystemTraceKeepsBothAttributionsAndRequiresBothSystems() throws Exception {
        parsed(post("/v1/traces", trace(serviceA, SPAN)), 1);
        parsed(post("/v1/traces", trace(serviceB, "fedcba0987654321")), 1);
        ledger.flush();
        assertThat(jdbc.queryForList("SELECT system_key FROM spans ORDER BY system_key", String.class)).containsExactly(systemA, systemB);
        assertThat(jdbc.queryForObject("SELECT SUM(count_value) FROM obs_metric_rejection WHERE reason='CROSS_SYSTEM_TRACE'", Long.class)).isEqualTo(1);
        for (String system : List.of(systemA, systemB)) {
            JsonNode list = get("/api/v1/traces?systemKey=" + system).path("data");
            assertThat(list.path("totalElements").asInt()).isZero();
            assertThat(list.path("content")).isEmpty();
            assertThat(list.path("applied_systems").toString()).isEqualTo("[\"" + system + "\"]");
            send(human, "GET", "/api/v1/traces/" + TRACE + "?systemKey=" + system, null, null, 404);
        }

        // B09's fully authorized subset is readable once this isolated schema is migration-ready.
        if (jdbc.update("UPDATE obs_migration_state SET state='COMPLETED' WHERE migration_key='session-identity-v1'") == 0) {
            jdbc.update("INSERT INTO obs_migration_state(migration_key,batch_id,state,started_at,completed_at) "
                    + "VALUES ('session-identity-v1','governance-test','COMPLETED',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)");
        }
        String both = "?systemKeys=" + systemA + "&systemKeys=" + systemB;
        JsonNode list = get("/api/v1/traces" + both).path("data");
        assertThat(list.path("totalElements").asInt()).isEqualTo(1);
        assertThat(list.at("/content/0/traceId").asText()).isEqualTo(TRACE);
        JsonNode detail = get("/api/v1/traces/" + TRACE + both).path("data");
        assertThat(mapper.convertValue(detail.path("systemKeys"), String[].class))
                .containsExactlyInAnyOrder(systemA, systemB);
    }

    @Test void skew07And08DefaultDetectionWarnsOnceBeyondTenButDoesNotBlockIngest() throws Exception {
        Logger logger = (Logger) LoggerFactory.getLogger(MetricRejectionLedger.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>(); appender.start(); logger.addAppender(appender);
        try {
            ObjectNode payload = trace(serviceA, SPAN);
            ArrayNode spans = (ArrayNode) payload.at("/resourceSpans/0/scopeSpans/0/spans"); spans.removeAll();
            for (int i = 0; i < 12; i++) {
                ObjectNode span = (ObjectNode) trace(serviceA, String.format("%016x", i + 1)).at("/resourceSpans/0/scopeSpans/0/spans/0");
                span.put("name", "negative-" + i).put("endTimeUnixNano", nanos(at.minusMillis(10))); spans.add(span);
            }
            parsed(post("/v1/traces", payload), 12);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM spans WHERE duration_ms=-10 AND clock_skew_reason='CLOCK_SKEW_NEGATIVE_DURATION'", Long.class)).isEqualTo(12);
            ledger.flush();
            assertThat(jdbc.queryForObject("SELECT SUM(count_value) FROM obs_metric_rejection WHERE reason='CLOCK_SKEW_NEGATIVE_DURATION'", Long.class)).isEqualTo(12);
            assertThat(appender.list.stream().filter(e -> e.getFormattedMessage().contains("[ClockSkew] threshold exceeded"))
                    .toList()).singleElement().satisfies(event -> {
                        assertThat(event.getLevel()).isEqualTo(ch.qos.logback.classic.Level.WARN);
                        assertThat(event.getFormattedMessage()).contains("count=11", "threshold=10", "ingest continues");
                    });
            // A normal request after the threshold remains accepted and unmodified.
            parsed(post("/v1/traces", trace(serviceA, "eeeeeeeeeeeeeeee")), 1);
            assertThat(jdbc.queryForObject("SELECT duration_ms FROM spans WHERE span_id='eeeeeeeeeeeeeeee'", Long.class)).isEqualTo(10);
        } finally { logger.detachAppender(appender); appender.stop(); }
    }

    private void register(String system, String service, String code) throws Exception {
        jdbc.update("INSERT INTO obs_system(system_key,display_name,status,mapping_profile,resource_service_names,upstream_system_code,created_at,updated_at) VALUES (?,?,?,?,?,?,?,?)",
                system, system, "ACTIVE", "legacy-default-v1", mapper.writeValueAsString(List.of(service)), code, Instant.now(), Instant.now());
    }
    private URI uri(String path) { return URI.create("http://127.0.0.1:" + port + path); }
    private String send(HttpClient client, String method, String path, JsonNode body, String authorization, int status) throws Exception {
        var request = HttpRequest.newBuilder(uri(path)).timeout(Duration.ofSeconds(45));
        if (authorization != null) request.header("Authorization", authorization);
        if (body != null) request.header("Content-Type", "application/json");
        request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)));
        var response = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(path + ": " + response.body()).isEqualTo(status);
        if (!path.contains("auth/")) responses.add(Map.of("path", path, "status", status, "body", mapper.readTree(response.body())));
        return response.body();
    }
    private JsonNode post(String path, ObjectNode body) throws Exception { return mapper.readTree(send(machine, "POST", path, body, "Bearer " + TOKEN, 200)); }
    private JsonNode get(String path) throws Exception { return mapper.readTree(send(human, "GET", path, null, null, 200)); }
    private void parsed(JsonNode response, int value) { assertThat(response.at("/data/parsed").asInt(-1)).isEqualTo(value); }
    private static void assertNoRaw(String stored) { assertThat(stored).doesNotContain("13800138000", "110101199001011234", "6222021234567890", "sk-local92fixtureNOTREAL"); }
    private String nanos(Instant instant) { return Long.toString(instant.toEpochMilli() * 1_000_000); }
    private void attr(ArrayNode attrs, String key, String value) { attrs.addObject().put("key", key).putObject("value").put("stringValue", value); }
    private ObjectNode resource(String service) { ObjectNode result = mapper.createObjectNode(); attr(result.putArray("attributes"), "service.name", service); return result; }
    private ArrayNode attrs(ObjectNode payload) { return (ArrayNode) payload.at("/resourceSpans/0/scopeSpans/0/spans/0/attributes"); }
    private ObjectNode trace(String service, String spanId) {
        ObjectNode result = mapper.createObjectNode(); ObjectNode rs = result.putArray("resourceSpans").addObject(); rs.set("resource", resource(service));
        ObjectNode span = rs.putArray("scopeSpans").addObject().putArray("spans").addObject();
        span.put("traceId", TRACE).put("spanId", spanId).put("name", "L0-local92").put("kind", 1)
                .put("startTimeUnixNano", nanos(at)).put("endTimeUnixNano", nanos(at.plusMillis(10)));
        span.putObject("status").put("code", 1); attr(span.putArray("attributes"), "ai.agent.name", "local92-agent"); return result;
    }
    private ObjectNode log(String message) {
        ObjectNode result = mapper.createObjectNode(); ObjectNode rs = result.putArray("resourceLogs").addObject(); rs.set("resource", resource(serviceA));
        ObjectNode record = rs.putArray("scopeLogs").addObject().putArray("logRecords").addObject();
        record.put("traceId", TRACE).put("spanId", SPAN).put("severityText", "INFO").put("timeUnixNano", nanos(at));
        record.putObject("body").put("stringValue", message); record.putArray("attributes"); return result;
    }
}
