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

/** Consolidated LOCAL46 contracts. Real owned Redis, HTTP and isolated SQL; no shared DB writes. */
@SpringBootTest(classes = ObservabilityBackendApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {"observability.demo.seed-systems=true",
        "spring.jpa.hibernate.ddl-auto=none", "spring.sql.init.mode=never", "management.server.port=0",
        "observability.demo.seed-business-events=false", "observability.alerts.scheduler-enabled=false",
        "observability.metrics.cache.enabled=false", "observability.metrics.query-source=sql",
        "observability.rejection.flush-interval=PT24H", "spring.task.scheduling.enabled=false", "observability.ingest.persist-span-events=true",
        "observability.source-capabilities={\"local46-ops\":{\"metrics\":{\"status\":\"WAITING_SOURCE\",\"reason\":\"UPSTREAM_SIGNAL_ABSENT\"},\"topology\":{\"status\":\"NOT_IMPLEMENTED\",\"reason\":\"QUERY_NOT_CONNECTED\"}}}"})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@org.springframework.context.annotation.Import(Local46HttpAcceptanceTest.MaskComparisonConfiguration.class)
@org.springframework.test.annotation.DirtiesContext(classMode = org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
@org.springframework.test.context.TestExecutionListeners(listeners = Local46HttpAcceptanceTest.OwnedRedisCleanup.class,
        mergeMode = org.springframework.test.context.TestExecutionListeners.MergeMode.MERGE_WITH_DEFAULTS)
class Local46HttpAcceptanceTest {
    @org.springframework.boot.test.context.TestConfiguration(proxyBeanMethods = false)
    static class MaskComparisonConfiguration {
        @org.springframework.context.annotation.Bean
        @org.springframework.context.annotation.Primary
        ComparisonMaskingPolicy comparisonMaskingPolicy() { return new ComparisonMaskingPolicy(); }
    }
    static class ComparisonMaskingPolicy extends IngestMaskingPolicy {
        volatile boolean enabled = true;
        final java.util.Set<String> observedKeys = java.util.concurrent.ConcurrentHashMap.newKeySet();
        @Override public String maskText(String raw) { return enabled ? super.maskText(raw) : raw; }
        @Override public String maskValue(String key, String raw) {
            observedKeys.add(key); return enabled ? super.maskValue(key, raw) : raw;
        }
    }
    private static final int REDIS_PORT;
    private static final Process OWNED_REDIS;
    static {
        try {
            try (var socket = new java.net.ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress())) {
                REDIS_PORT = socket.getLocalPort();
            }
            Path log = Path.of("../../tmp/test/jiuwen-local46-20261013/redis-" + REDIS_PORT + ".log").toAbsolutePath().normalize();
            Files.createDirectories(log.getParent());
            String executable = System.getProperty("local46.redis", "C:/Program Files/Redis/redis-server.exe");
            OWNED_REDIS = new ProcessBuilder(executable, "--bind", "127.0.0.1", "--port",
                    Integer.toString(REDIS_PORT), "--save", "", "--appendonly", "no")
                    .redirectErrorStream(true).redirectOutput(log.toFile()).start();
            long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(10);
            boolean connected = false;
            while (System.nanoTime() < deadline && OWNED_REDIS.isAlive()) {
                try (var socket = new java.net.Socket()) {
                    socket.connect(new InetSocketAddress("127.0.0.1", REDIS_PORT), 200);
                    connected = true; break;
                } catch (java.io.IOException notReady) { Thread.sleep(50); }
            }
            if (!connected) throw new IllegalStateException("Owned isolated Redis did not start");
            Runtime.getRuntime().addShutdownHook(new Thread(() -> OWNED_REDIS.destroy()));
        } catch (Exception error) { throw new ExceptionInInitializerError(error); }
    }
    public static class OwnedRedisCleanup extends org.springframework.test.context.support.AbstractTestExecutionListener {
        @Override public int getOrder() { return org.springframework.core.Ordered.HIGHEST_PRECEDENCE; }
        @Override public void afterTestClass(org.springframework.test.context.TestContext context) throws Exception {
            // afterTestClass listeners run in reverse order: AFTER_CLASS DirtiesContext closes Lettuce first.
            OWNED_REDIS.destroy();
            if (!OWNED_REDIS.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)) OWNED_REDIS.destroyForcibly();
        }
    }
    private static final String DB = "jdbc:h2:mem:local46-http-" + UUID.randomUUID()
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
        registry.add("spring.data.redis.host", () -> "127.0.0.1");
        registry.add("spring.data.redis.port", () -> REDIS_PORT);
        registry.add("observability.metrics.cache.namespace", () -> "local46:" + TOKEN);
        registry.add("OBS_INGEST_TOKEN", () -> TOKEN);
        registry.add("OBS_BOOTSTRAP_ADMIN_USERNAME", () -> "local46-bootstrap");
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
    @Autowired RedisMetricsService redis;
    @Autowired com.observability.metrics.catalog.SemanticMappingHealthIndicator semanticHealth;
    @Autowired com.observability.service.MetricsQueryService queryService;
    @Autowired ComparisonMaskingPolicy comparisonMasking;
    private final HttpClient machine = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final List<Map<String, Object>> responses = new ArrayList<>();
    private HttpClient human;
    private Instant at;
    private String systemA, systemB, serviceA, serviceB;

    @BeforeEach void prepare() throws Exception {
        responses.clear();
        try (var connection = jdbc.getDataSource().getConnection()) {
            assertThat(connection.getMetaData().getURL()).startsWith("jdbc:h2:mem:local46-http-");
        }
        ledger.flush();
        for (String table : List.of("spans", "logs", "metric_fact", "obs_metric_rejection")) jdbc.update("DELETE FROM " + table);
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        systemA = "local46-a-" + suffix; systemB = "local46-b-" + suffix;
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
        snapshot.put("boundary", "real HTTP, isolated H2, owned real Redis and authenticated query");
        snapshot.put("responses", responses);
        snapshot.put("realRedisPort", REDIS_PORT);
        if (!info.getTestMethod().orElseThrow().getName().startsWith("sto08")) {
            snapshot.put("redisRecentLogs", redis.getRecentLogs());
            for (String table : List.of("spans", "logs", "metric_fact", "obs_metric_rejection"))
                snapshot.put(table, jdbc.queryForList("SELECT * FROM " + table));
        } // The OFF comparator is synthetic, isolated and intentionally never exported as raw evidence.
        Path output = Path.of("../../tmp/test/jiuwen-local46-20261013/",
                System.getProperty("task1.evidenceRun", "run-" + System.currentTimeMillis()),
                info.getTestMethod().orElseThrow().getName() + ".json").toAbsolutePath().normalize();
        Files.createDirectories(output.getParent());
        mapper.writerWithDefaultPrettyPrinter().writeValue(output.toFile(), snapshot);
    }


    @Test void log04RealRedisDatabaseAndAuthenticatedQueryContainOnlyFourTierMasks() throws Exception {
        ObjectNode payload = log(RAW);
        attr((ArrayNode) payload.at("/resourceLogs/0/scopeLogs/0/logRecords/0/attributes"), "free.result", RAW);
        parsed(post("/v1/logs", payload), 1);
        assertThat(jdbc.queryForObject("SELECT message FROM logs", String.class)).isEqualTo(MASKED);
        assertThat(mapper.readTree(jdbc.queryForObject("SELECT attributes FROM logs", String.class))
                .path("free.result").asText()).isEqualTo(MASKED);
        JsonNode query = get("/api/v1/logs?systemKey=" + systemA);
        assertThat(query.at("/data/content/0/message").asText()).isEqualTo(MASKED);
        assertNoRaw(query.toString());
        assertThat(OWNED_REDIS.isAlive()).isTrue();
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        List<String> recentLogs = redis.getRecentLogs();
        while (recentLogs.isEmpty() && System.nanoTime() < deadline) {
            Thread.sleep(20);
            recentLogs = redis.getRecentLogs();
        }
        assertThat(recentLogs).isNotEmpty().anySatisfy(raw -> {
            try { assertThat(mapper.readTree(raw).path("message").asText()).isEqualTo(MASKED); }
            catch (Exception error) { throw new AssertionError(error); }
        });
        recentLogs.forEach(Local46HttpAcceptanceTest::assertNoRaw);
    }

    @Test void session06MalformedSiblingIsQuarantinedWhileGoodItemsAndRetryContinue() throws Exception {
        String producer = "local46-p-" + UUID.randomUUID().toString().substring(0, 8);
        jdbc.update("INSERT INTO obs_system_producer(producer,system_key,created_at) VALUES (?,?,?)", producer, systemA, Instant.now());
        ArrayNode batch = mapper.createArrayNode();
        batch.add(sessionEvent(producer, "batch-good-1", 1));
        batch.add(sessionEvent(producer, "batch-malformed", 2).put("occurred_at", "not-an-instant"));
        batch.add(sessionEvent(producer, "batch-good-3", 3));
        JsonNode response = mapper.readTree(send(machine, "POST", "/api/v1/sessions/events/batch", batch, "Bearer " + TOKEN, 207));
        assertThat(response.at("/data/results/0/http_status").asInt()).isEqualTo(202);
        assertThat(response.at("/data/results/1/http_status").asInt()).isEqualTo(422);
        assertThat(response.at("/data/results/2/http_status").asInt()).isEqualTo(202);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM session_fact_events WHERE producer=?", Long.class, producer)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM session_event_quarantine WHERE producer=? AND reason_code='MALFORMED_PAYLOAD'", Long.class, producer)).isEqualTo(1);
        JsonNode quarantined = get("/api/v1/admin/session-event-quarantine?systemKey=" + systemA);
        assertThat(quarantined.at("/data/rows/0/reason_code").asText()).isEqualTo("MALFORMED_PAYLOAD");
        assertThat(quarantined.toString()).doesNotContain("not-an-instant", "safe_projection");
        JsonNode retry = mapper.readTree(send(machine, "POST", "/api/v1/sessions/events/batch", batch, "Bearer " + TOKEN, 207));
        assertThat(retry.at("/data/results/0/http_status").asInt()).isEqualTo(200);
        assertThat(retry.at("/data/results/2/http_status").asInt()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM session_event_quarantine WHERE producer=?", Long.class, producer)).isEqualTo(1);
        // The additive machine endpoint cannot borrow the signed-in human session or bypass bearer auth.
        send(human, "POST", "/api/v1/sessions/events/batch", batch, null, 401);
        send(machine, "POST", "/api/v1/sessions/events/batch", batch, "Bearer invalid", 401);
    }

    @Test void contextReferenceReadMasksProducerMetadataWithoutRewritingDurableFacts() throws Exception {
        String producer = "local46-context-" + UUID.randomUUID().toString().substring(0,8);
        jdbc.update("INSERT INTO obs_system_producer(producer,system_key,created_at) VALUES (?,?,?)", producer, systemA, Instant.now());
        ObjectNode event = sessionEvent(producer,"context-sensitive-reference",1).put("event_type","CONTEXT_COMMITTED");
        event.putObject("safe_projection").put("context_version",RAW).put("caused_by_event_id",RAW).put("epoch",RAW);
        seedHistoricalContextReference(event);
        String stored = jdbc.queryForObject("SELECT safe_projection_json FROM session_fact_events WHERE producer=?",String.class,producer);
        JsonNode detail = get("/api/v1/sessions/local46-batch?systemKey=" + systemA + "&producer=" + producer);
        assertThat(detail.at("/data/contextChain/0/contextVersion").asText()).isEqualTo(MASKED);
        assertThat(detail.at("/data/contextChain/0/causedByEventId").asText()).isEqualTo(MASKED);
        assertThat(detail.at("/data/contextChain/0/epoch").asText()).isEqualTo(MASKED);
        assertNoRaw(detail.toString());
        assertThat(jdbc.queryForObject("SELECT safe_projection_json FROM session_fact_events WHERE producer=?",String.class,producer)).isEqualTo(stored);
        ObjectNode numeric = sessionEvent(producer,"context-numeric-reference",2).put("event_type","CONTEXT_COMMITTED");
        numeric.putObject("safe_projection").put("context_version",13800138000L).put("caused_by_event_id",13800138000L).put("epoch",13800138000L);
        seedHistoricalContextReference(numeric);
        JsonNode numericRead = get("/api/v1/sessions/local46-batch?systemKey=" + systemA + "&producer=" + producer);
        for (String field : List.of("contextVersion","causedByEventId","epoch"))
            assertThat(numericRead.at("/data/contextChain/1/"+field).asText()).isEqualTo("138****8000");
        assertNoRaw(numericRead.toString());
        ObjectNode ordinary = sessionEvent(producer,"context-ordinary-number",3).put("event_type","CONTEXT_COMMITTED");
        ordinary.putObject("safe_projection").put("context_version",7).put("epoch",0);
        send(machine,"POST","/api/v1/sessions/events",ordinary,"Bearer " + TOKEN,202);
        JsonNode unchanged = get("/api/v1/sessions/local46-batch?systemKey=" + systemA + "&producer=" + producer);
        assertThat(unchanged.at("/data/contextChain/2/contextVersion").isIntegralNumber()).isTrue();
        assertThat(unchanged.at("/data/contextChain/2/contextVersion").asInt()).isEqualTo(7);
        assertThat(unchanged.at("/data/contextChain/2/epoch").asInt()).isZero();
        for (String representation : List.of("13800138000.0", "1.3800138e10")) {
            int sequence = representation.contains("e") ? 5 : 4;
            ObjectNode floating = sessionEvent(producer,"context-floating-" + sequence,sequence)
                    .put("event_type","CONTEXT_COMMITTED");
            ObjectNode projection = floating.putObject("safe_projection");
            for (String field : List.of("context_version","caused_by_event_id","epoch"))
                projection.set(field, mapper.readTree(representation));
            seedHistoricalContextReference(floating);
            JsonNode result = get("/api/v1/sessions/local46-batch?systemKey=" + systemA + "&producer=" + producer);
            for (String field : List.of("contextVersion","causedByEventId","epoch"))
                assertThat(result.at("/data/contextChain/" + (sequence-1) + "/"+field).asText())
                        .as("numeric metadata representation %s, field %s",representation,field).isEqualTo("138****8000");
        }
    }

    private ObjectNode sessionEvent(String producer, String id, int sequence) {
        ObjectNode event = mapper.createObjectNode().put("schema_version", "1.0").put("event_id", id)
                .put("event_type", "TURN_COMPLETED").put("occurred_at", at.toString()).put("producer", producer)
                .put("session_id", "local46-batch").put("turn_id", "turn-" + sequence).put("sequence", sequence)
                .put("status", "COMPLETED");
        event.putObject("safe_projection").put("output_summary", ORDINARY);
        return event;
    }

    /** Seed only this disposable DB's legacy row; production no longer accepts new unsafe references. */
    private void seedHistoricalContextReference(ObjectNode historical) throws Exception {
        JsonNode denied=mapper.readTree(send(machine,"POST","/api/v1/sessions/events",historical,"Bearer "+TOKEN,400));
        assertThat(denied.at("/data/reason_code").asText()).isEqualTo("UNSAFE_PROJECTION_REFERENCE");
        String producer=historical.path("producer").asText(), eventId=historical.path("event_id").asText();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM session_fact_events WHERE producer=? AND event_id=?",
                Long.class,producer,eventId)).isZero();
        ObjectNode safe=historical.deepCopy();
        safe.putObject("safe_projection").put("context_version","legacy-safe-"+eventId).put("epoch",1);
        send(machine,"POST","/api/v1/sessions/events",safe,"Bearer "+TOKEN,202);
        jdbc.update("UPDATE session_fact_events SET safe_projection_json=? WHERE producer=? AND event_id=?",
                mapper.writeValueAsString(historical.path("safe_projection")),producer,eventId);
    }

    @Test void quarantineMetadataReadMasksHistoricalIdentifiersAndDoesNotCrossSystemScope() throws Exception {
        jdbc.update("INSERT INTO session_event_quarantine(schema_version,event_id,producer,system_key,session_id,payload_digest,reason_code,received_at) VALUES (?,?,?,?,?,?,?,?)",
                "0.0", "13800138000", "sk-local92fixtureNOTREAL", systemA, "110101199001011234", "a".repeat(64), "UNSUPPORTED_SCHEMA", Instant.now());
        jdbc.update("INSERT INTO session_event_quarantine(schema_version,event_id,producer,system_key,session_id,payload_digest,reason_code,received_at) VALUES (?,?,?,?,?,?,?,?)",
                "0.0", "other-event", "other-producer", systemB, "foreign-session", "b".repeat(64), "UNSUPPORTED_SCHEMA", Instant.now());
        JsonNode result = get("/api/v1/admin/session-event-quarantine?systemKey=" + systemA);
        assertThat(result.at("/data/rows").size()).isEqualTo(1);
        String body = result.toString();
        assertNoRaw(body);
        assertThat(body).doesNotContain("foreign-session", "other-producer");
        assertThat(result.at("/data/rows/0/event_id").asText()).isEqualTo("138****8000");
        assertThat(result.at("/data/rows/0/session_id").asText()).isEqualTo("110***********1234");
        assertThat(result.at("/data/rows/0/producer").asText()).isEqualTo("[REDACTED_KEY]");
        // A read-side fix cannot silently rewrite audit identities in storage.
        assertThat(jdbc.queryForObject("SELECT event_id FROM session_event_quarantine WHERE system_key=?", String.class, systemA)).isEqualTo("13800138000");
    }

    @Test void sourceCapabilityHttpIsScopeBoundAndOpsOnlyMetricsWaitForActualAiSource() throws Exception {
        register("local46-ops", "local46-ops-agent", "LOCAL46-OPS");
        JsonNode capability = get("/api/v1/source-capabilities?systemKey=local46-ops");
        assertThat(capability.at("/data/applied_systems/0").asText()).isEqualTo("local46-ops");
        assertThat(capability.at("/data/rows/0/features/metrics/status").asText()).isEqualTo("WAITING_SOURCE");
        assertThat(capability.at("/data/rows/0/features/topology/reason").asText()).isEqualTo("QUERY_NOT_CONNECTED");
        JsonNode sourceMetrics = capability.at("/data/metric_dispositions/openjiuwen-v1");
        assertThat(sourceMetrics.size()).isEqualTo(21);
        assertThat(sourceMetrics.get(0).path("name").asText()).isEqualTo("jiuwenclaw.request.duration");
        assertThat(sourceMetrics.get(0).path("disposition").asText()).isEqualTo("WAITING_CATALOG_ID");
        assertThat(sourceMetrics.get(0).path("readiness").asText()).isEqualTo("WAITING_SOURCE");
        assertThat(capability.toString()).doesNotContain(systemA, systemB);
        send(machine, "GET", "/api/v1/source-capabilities?systemKey=local46-ops", null, null, 401);
        send(human, "GET", "/api/v1/source-capabilities?systemKey=never-authorized", null, null, 403);
        parsed(post("/v1/metrics", metricPayload("local46-ops-agent", "jvm.memory.used", "By", false, Map.of())), 1);
        ledger.flush();
        assertThat(jdbc.queryForObject("SELECT reason FROM obs_metric_rejection WHERE system_key='local46-ops' AND source_metric_name='jvm.memory.used'", String.class)).isEqualTo("UNMAPPED");
        var query = new com.observability.metrics.MetricQuery("RUN-005", "gen_ai.client.operation.duration",
                at.minusSeconds(120), Instant.now(), "5m", Map.of(), "local46-ops")
                .withGrantedSystemKeys(List.of("local46-ops"));
        var result = queryService.queryGoverned(query);
        assertThat(result.status()).isEqualTo(com.observability.metrics.MetricDataStatus.WAITING_SOURCE);
        assertThat(result.points()).isEmpty();
        assertThat(result.source()).contains("UPSTREAM_SIGNAL_ABSENT");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM metric_fact WHERE system_key='local46-ops'", Long.class)).isZero();
    }

    @Test void sto08ActualThousandSpanRequestsCompareMaskOnOffInSameProcessWithNoProductionBypass() throws Exception {
        var samples = new ArrayList<Map<String, Object>>();
        var on = new ArrayList<Double>(); var off = new ArrayList<Double>();
        try {
            for (int pair = -2; pair < 8; pair++) {
                // Order alternates by pair, fixed before measurements; no failures/outliers discarded.
                for (boolean enabled : pair % 2 == 0 ? List.of(false, true) : List.of(true, false)) {
                    comparisonMasking.enabled = enabled;
                    comparisonMasking.observedKeys.clear();
                    String traceId = UUID.randomUUID().toString().replace("-", "");
                    ObjectNode payload = trace(serviceA, "0000000000000001");
                    ArrayNode spanArray = (ArrayNode) payload.at("/resourceSpans/0/scopeSpans/0/spans");
                    ObjectNode template = (ObjectNode) spanArray.get(0).deepCopy();
                    template.put("traceId", traceId);
                    attr((ArrayNode)template.get("attributes"), "ai.io.prompt", RAW + " " + ORDINARY);
                    attr((ArrayNode)template.get("attributes"), "openjiuwen.unclassified.local46", "ignored-" + "x".repeat(256));
                    spanArray.removeAll();
                    for (int i = 1; i <= 1000; i++) spanArray.add(template.deepCopy().put("spanId", String.format("%016x", i)));
                    long started = System.nanoTime();
                    parsed(post("/v1/traces", payload), 1000);
                    double millis = (System.nanoTime() - started) / 1_000_000d;
                    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM spans WHERE trace_id=?", Long.class, traceId)).isEqualTo(1000);
                    String prompt = jdbc.queryForObject("SELECT io_prompt_masked FROM spans WHERE trace_id=? LIMIT 1", String.class, traceId);
                    assertThat(prompt).contains(enabled ? "138****8000" : "13800138000");
                    assertThat(comparisonMasking.observedKeys).contains("ai.io.prompt").doesNotContain("openjiuwen.unclassified.local46");
                    samples.add(Map.of("pair", pair, "warmup", pair < 0, "maskEnabled", enabled, "spans", 1000, "elapsedMs", millis));
                    if (pair >= 0) (enabled ? on : off).add(millis);
                }
            }
        } finally { comparisonMasking.enabled = true; }
        double meanOn = on.stream().mapToDouble(Double::doubleValue).average().orElseThrow();
        double meanOff = off.stream().mapToDouble(Double::doubleValue).average().orElseThrow();
        var sortedOn = on.stream().sorted().toList(); var sortedOff = off.stream().sorted().toList();
        double medianOn = (sortedOn.get(3) + sortedOn.get(4)) / 2, medianOff = (sortedOff.get(3) + sortedOff.get(4)) / 2;
        var evidence = Map.of("samples", samples, "meanIncreasePct", (meanOn / meanOff - 1) * 100,
                "medianIncreasePct", (medianOn / medianOff - 1) * 100, "sameJvm", true,
                "productionDisableFlag", false, "isolatedH2AndOwnedRedis", true, "warmupPairs", 2, "measuredPairs", 8);
        Path output = Path.of("../../tmp/test/jiuwen-local46-20261013/sto08-" + System.currentTimeMillis() + ".json").toAbsolutePath().normalize();
        Files.createDirectories(output.getParent()); mapper.writerWithDefaultPrettyPrinter().writeValue(output.toFile(), evidence);
        assertThat(meanOn / meanOff).as("all 8 measured pairs, mean increase <=20 percent").isLessThanOrEqualTo(1.20);
        assertThat(medianOn / medianOff).as("median increase <=20 percent").isLessThanOrEqualTo(1.20);
    }

    @Test void metric03Key09And10SecondsConvertOnceAndUnpublishedRequestDurationStaysRejected() throws Exception {
        parsed(post("/v1/metrics", metricPayload(serviceA, "gen_ai.client.operation.duration", "s", true, Map.of())), 1);
        var fact = jdbc.queryForList("SELECT * FROM metric_fact").get(0);
        assertThat(fact.get("metric_id")).isEqualTo("RUN-005");
        assertThat(((Number) fact.get("metric_value")).doubleValue()).isEqualTo(1200);
        assertThat(((Number) fact.get("sample_sum")).doubleValue()).isEqualTo(1200);
        assertThat(((Number) fact.get("sample_count")).doubleValue()).isEqualTo(1);
        parsed(post("/v1/metrics", metricPayload(serviceA, "jiuwenclaw.request.duration", "s", true, Map.of())), 1);
        ledger.flush();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM metric_fact", Long.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT reason FROM obs_metric_rejection WHERE source_metric_name='jiuwenclaw.request.duration'", String.class))
                .isEqualTo("UNMAPPED");
        assertThat(get("/api/v1/admin/metric-rejections?systemKey=" + systemA).at("/data/rows/0/source_metric_name").asText())
                .isEqualTo("jiuwenclaw.request.duration");
        JsonNode result = get("/api/v1/metrics/query?metricId=RUN-005&systemKey=" + systemA
                + "&step=5m&from=" + at.minusSeconds(600) + "&to=" + at.plusSeconds(600));
        assertThat(result.toString()).contains("1200");
    }

    @Test void py05AllTwentyOneActualUpstreamInventoryNamesHaveStoredOrRejectedEvidence() throws Exception {
        String[] names = {
            "jiuwenclaw.request.duration", "jiuwenclaw.request.count", "jiuwenclaw.request.error.count",
            "jiuwenclaw.agent.duration", "gen_ai.client.operation.duration", "gen_ai.client.operation.count",
            "gen_ai.client.token.usage", "gen_ai.tool.duration", "gen_ai.tool.call.count", "gen_ai.tool.error.count",
            "jiuwenclaw.session.active", "jiuwenclaw.session.created.count", "jiuwenclaw.session.state",
            "jiuwenclaw.session.stuck", "jiuwenclaw.session.stuck_age_ms", "gen_ai.skill.call.count",
            "gen_ai.skill.duration", "gen_ai.skill.error.count", "gen_ai.tool.token.usage",
            "gen_ai.skill.token.usage", "gen_ai.client.token.first_token_duration"
        };
        String configuredInventory = System.getProperty("local46.upstream.inventory");
        byte[] inventoryBytes = configuredInventory == null
                ? new org.springframework.core.io.ClassPathResource("fixtures/local46/jiuwenswarm-expected-metrics.py")
                        .getContentAsByteArray()
                : Files.readAllBytes(Path.of(configuredInventory).toRealPath());
        if (configuredInventory != null) {
            String expectedSha = System.getProperty("local46.upstream.inventorySha256", "");
            assertThat(expectedSha).as("explicit upstream inventory must be SHA-bound").matches("[a-f0-9]{64}");
            String actualSha = java.util.HexFormat.of().formatHex(
                    java.security.MessageDigest.getInstance("SHA-256").digest(inventoryBytes));
            assertThat(actualSha).as("exact actual upstream inventory").isEqualTo(expectedSha);
        }
        String inventory = new String(inventoryBytes, StandardCharsets.UTF_8);
        int begin = inventory.indexOf("EXPECTED_METRICS = {");
        assertThat(begin).as("upstream fixture declares EXPECTED_METRICS").isNotNegative();
        int end = inventory.indexOf("}", begin);
        assertThat(end).as("upstream fixture closes EXPECTED_METRICS").isGreaterThan(begin);
        String declared = inventory.substring(begin, end);
        for (String name : names) assertThat(declared).contains("\"" + name + "\"");
        Map<String, String> expected = Map.of(
                "jiuwenclaw.request.count", "REL-016",
                "gen_ai.client.operation.duration", "RUN-005",
                "gen_ai.client.token.usage", "RUN-011",
                "gen_ai.skill.call.count", "AGT-016",
                "gen_ai.skill.duration", "AGT-017",
                "gen_ai.skill.error.count", "AGT-016",
                "gen_ai.client.token.first_token_duration", "RUN-004");
        JsonNode manifest = mapper.readTree(Files.readString(Path.of("src/main/resources/semantic-mapping/openjiuwen-disposition-v1.json")));
        for (String name : names) {
            jdbc.update("DELETE FROM metric_fact"); jdbc.update("DELETE FROM obs_metric_rejection");
            JsonNode spec = java.util.stream.StreamSupport.stream(manifest.path("metrics").spliterator(), false)
                    .filter(row -> row.path("name").asText().equals(name)).findFirst().orElseThrow();
            boolean duration = spec.path("kind").asText().equals("histogram");
            ObjectNode payload = metricPayload(serviceA, name, spec.path("unit").asText(), duration,
                    name.equals("gen_ai.client.token.usage") ? Map.of("gen_ai.token.type", "input") : Map.of());
            if (spec.path("kind").asText().equals("observable_gauge")) {
                ObjectNode instrument = (ObjectNode) payload.at("/resourceMetrics/0/scopeMetrics/0/metrics/0");
                JsonNode sum = instrument.remove("sum");
                ObjectNode gauge = instrument.putObject("gauge"); gauge.set("dataPoints", sum.path("dataPoints"));
            }
            parsed(post("/v1/metrics", payload), 1);
            ledger.flush();
            if (expected.containsKey(name)) {
                assertThat(jdbc.queryForList("SELECT metric_id FROM metric_fact", String.class))
                        .as("catalog fact for %s", name).containsExactly(expected.get(name));
                assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM obs_metric_rejection", Long.class)).isZero();
            } else {
                assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM metric_fact", Long.class))
                        .as("fact count for unmapped %s", name).isZero();
                assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM obs_metric_rejection WHERE source_metric_name=?", Long.class, name))
                        .as("rejection ledger count for %s", name).isEqualTo(1);
            }
            responses.add(Map.of("inventoryName", name, "facts", jdbc.queryForList("SELECT * FROM metric_fact"),
                    "rejections", jdbc.queryForList("SELECT * FROM obs_metric_rejection")));
        }
        assertThat(names).hasSize(21);
    }

    @Test void metric06Java06AndAdm01OperationalMeasurementsNeverLightAiOrCreateNullCatalogIds() throws Exception {
        for (String service : List.of(serviceA, serviceB)) {
            for (String name : List.of("jvm.memory.used", "process.cpu.usage", "http.server.requests"))
                parsed(post("/v1/metrics", metricPayload(service, name, "1", false, Map.of())), 1);
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM metric_fact", Long.class)).isZero();
        JsonNode waiting = get("/api/v1/metrics/query?metricId=RUN-005&systemKey=" + systemA
                + "&step=5m&from=" + at.minusSeconds(120) + "&to=" + at.plusSeconds(60));
        assertThat(waiting.toString()).doesNotContain("\"value\":0.0");
        for (String service : List.of(serviceA, serviceB))
            parsed(post("/v1/metrics", metricPayload(service, "gen_ai.client.operation.duration", "s", true, Map.of())), 1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM metric_fact", Long.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM metric_fact WHERE metric_id IS NULL", Long.class)).isZero();
        assertThat(jdbc.queryForList("SELECT DISTINCT metric_id FROM metric_fact", String.class)).containsExactly("RUN-005");
    }

    @Test void sec09TwoDistinctUsersStayDistinctWhileRepeatedIdentityCanBeFiltered() throws Exception {
        for (int i = 0; i < 3; i++) {
            ObjectNode payload = trace(serviceA, String.format("%016x", i + 1));
            ((ObjectNode) payload.at("/resourceSpans/0/scopeSpans/0/spans/0")).put("traceId", String.format("%032x", i + 1));
            attr(attrs(payload), "user.id", i == 2 ? "13899998000" : "13800138000");
            parsed(post("/v1/traces", payload), 1);
        }
        List<String> identities = jdbc.queryForList("SELECT attributes FROM spans ORDER BY span_id", String.class)
                .stream().map(raw -> { try { return mapper.readTree(raw).path("user.id").asText(); }
                    catch (Exception error) { throw new AssertionError(error); } }).toList();
        assertThat(identities.get(0)).matches("[a-f0-9]{32}");
        assertThat(identities.get(1)).isEqualTo(identities.get(0));
        assertThat(identities.get(2)).isNotEqualTo(identities.get(0));
        JsonNode filtered = get("/api/v1/traces?systemKey=" + systemA + "&userId=" + identities.get(0));
        assertThat(filtered.at("/data/totalElements").asInt()).isEqualTo(2);
        assertNoRaw(filtered.toString());
    }

    @Test void sec10EventsOnReportsLcMaskingRequirementAndSec11PreservesOrdinaryBodies() throws Exception {
        var health = semanticHealth.health();
        assertThat(health.getDetails()).containsEntry("persist_span_events", true);
        assertThat(health.getDetails().get("span_event_masking").toString()).contains("L-c", "required");
        ObjectNode payload = trace(serviceA, SPAN);
        for (String key : List.of("gen_ai.input.messages", "gen_ai.output.messages", "gen_ai.tool.result", "gen_ai.system_instructions"))
            attr(attrs(payload), key, ORDINARY);
        parsed(post("/v1/traces", payload), 1);
        JsonNode stored = mapper.readTree(jdbc.queryForObject("SELECT attributes FROM spans", String.class));
        for (String key : List.of("gen_ai.input.messages", "gen_ai.output.messages", "gen_ai.tool.result", "gen_ai.system_instructions"))
            assertThat(stored.path(key).asText()).isEqualTo(ORDINARY);
        JsonNode detail = get("/api/v1/traces/" + TRACE);
        assertThat(detail.toString()).contains(ORDINARY);
        String config = Files.readString(Path.of("../otel-collector/config-demo.yaml"));
        for (String key : List.of("gen_ai.input.messages", "gen_ai.output.messages", "gen_ai.tool.result", "gen_ai.system_instructions"))
            assertThat(config).doesNotContain("delete_key(attributes, \"" + key + "\")");
    }

    private ObjectNode metricPayload(String service, String name, String unit, boolean duration, Map<String, String> tags) {
        ObjectNode payload = mapper.createObjectNode();
        ObjectNode rs = payload.putArray("resourceMetrics").addObject(); rs.set("resource", resource(service));
        ObjectNode metric = rs.putArray("scopeMetrics").addObject().putArray("metrics").addObject().put("name", name).put("unit", unit);
        ObjectNode instrument = metric.putObject(duration ? "histogram" : "sum").put("aggregationTemporality", 1);
        if (!duration) instrument.put("isMonotonic", true);
        ObjectNode point = instrument.putArray("dataPoints").addObject().put("startTimeUnixNano", nanos(at.minusSeconds(60))).put("timeUnixNano", nanos(at));
        if (duration) { point.put("count", "1").put("sum", 1.2); point.putArray("bucketCounts").add("1"); point.putArray("explicitBounds"); }
        else point.put("asInt", "7");
        ArrayNode attributes = point.putArray("attributes"); tags.forEach((key, value) -> attr(attributes, key, value));
        return payload;
    }

    private void register(String system, String service, String code) throws Exception {
        jdbc.update("INSERT INTO obs_system(system_key,display_name,status,mapping_profile,resource_service_names,upstream_system_code,created_at,updated_at) VALUES (?,?,?,?,?,?,?,?)",
                system, system, "ACTIVE", "openjiuwen-v1", mapper.writeValueAsString(List.of(service)), code, Instant.now(), Instant.now());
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
