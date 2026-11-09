package com.observability.process;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.observability.ObservabilityBackendApplication;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.net.Proxy;
import java.net.ProxySelector;
import java.net.SocketAddress;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * TEST_ONLY：本用例用夹具构造一条「含 content_* 的 READABLE_SUMMARY」近到期推理记录，
 * 验证到期后内容字段在 API（processEvidence）/ AttrsTab（span.attributes）/ otel.events 三出口均不可读。
 * 夹具摘要文本由本用例自带，不代表真实供应商摘要，也不构成真实正控。
 */
@SpringBootTest(classes = ObservabilityBackendApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.jpa.hibernate.ddl-auto=none", "spring.sql.init.mode=never",
                "observability.demo.seed-business-events=false", "observability.alerts.scheduler-enabled=false",
                "observability.metrics.cache.enabled=false", "spring.task.scheduling.enabled=false",
                "management.server.port=0", "server.address=127.0.0.1", "spring.data.redis.port=1",
                "spring.data.redis.connect-timeout=50ms", "spring.data.redis.timeout=50ms",
                "observability.rejection.flush-interval=PT24H"})
@Import(ProcessExpiryContentHttpAcceptanceTest.TestClockConfiguration.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ProcessExpiryContentHttpAcceptanceTest {
    static final String RUN = UUID.randomUUID().toString();
    static final String INGEST = UUID.randomUUID().toString();
    static final String ADMIN = "process-expiry-admin";
    static final String PASSWORD = "P-" + RUN + "!9a";
    static final String SYSTEM = "mbank-demo";
    static final String PRODUCER = "mobile-ai-bank-agent";
    static final String SCOPE = "saa-wealth-recommend";
    /** 夹具摘要：无真实业务内容、无 PII。 */
    static final String TEST_ONLY_TEXT = "推理片段提及：风险承受能力、波动风险。";
    static final String IMPLEMENTATION = "a".repeat(64);
    static final String PROFILE = "{\"schema_version\":\"1\",\"sources\":[{\"system_key\":\"" + SYSTEM + "\","
            + "\"producer\":\"" + PRODUCER + "\",\"service_name\":\"" + PRODUCER + "\","
            + "\"scope_name\":\"" + SCOPE + "\",\"scope_version\":\"1\",\"framework\":\"SAA\","
            + "\"source_channels\":[\"SPRING_MODEL\",\"SPRING_PLANNER\",\"SPRING_TOOL\",\"SPRING_RULE\",\"SPRING_GRAPH\"],"
            + "\"source_kinds\":[\"MODEL_CALL\",\"MODEL_STAGE\",\"DECLARED_PLAN\",\"TOOL_EXECUTION\",\"RULE_RESULT\","
            + "\"MODEL_EXPLANATION\",\"RUNTIME_STEP\"],\"implementation_ref\":\"" + IMPLEMENTATION + "\","
            + "\"readable_summary\":{\"source\":\"CAPTURE_SUMMARY\",\"redaction_version\":\"saa-recommend-topics-v1\"}}]}";

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> "jdbc:h2:mem:process-expiry-" + RUN + ";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE");
        registry.add("OBS_BOOTSTRAP_ADMIN_USERNAME", () -> ADMIN);
        registry.add("OBS_BOOTSTRAP_ADMIN_PASSWORD", () -> PASSWORD);
        registry.add("OBS_INGEST_TOKEN", () -> INGEST);
        registry.add("observability.trace-process.enabled", () -> "true");
        registry.add("observability.trace-process.profile-v1", () -> PROFILE);
    }

    @LocalServerPort
    int port;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    ObjectMapper mapper;
    String sessionCookie;

    final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3))
            .proxy(new ProxySelector() {
                @Override
                public List<Proxy> select(URI uri) {
                    return List.of(Proxy.NO_PROXY);
                }

                @Override
                public void connectFailed(URI uri, SocketAddress address, java.io.IOException error) {
                }
            }).build();

    @Autowired MutableClock clock;
    @MockitoBean ProcessDemoAdmission admission;

    @TestConfiguration
    static class TestClockConfiguration {
        @Bean
        @Primary
        @Qualifier("processRetentionClock")
        MutableClock processFixtureClock() {
            return new MutableClock();
        }
    }

    static final class MutableClock extends Clock {
        private volatile Instant now = Instant.now();

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(now, zone); }
        @Override public Instant instant() { return now; }
    }

    @BeforeAll
    void prepareAdmin() {
        // mbank-demo 与 producer 映射由 DemoSystemRegistrar 在启动时登记，这里不重复插入。
        jdbc.update("UPDATE auth_user SET must_change_password=false WHERE username=?", ADMIN);
    }

    @org.junit.jupiter.api.BeforeEach
    void allowIsolatedFixtureWrites() {
        org.mockito.Mockito.when(admission.reserve(org.mockito.ArgumentMatchers.anyList()))
                .thenReturn(ProcessDemoAdmission.Decision.READY);
    }

    URI uri(String path) {
        return URI.create("http://127.0.0.1:" + port + path);
    }

    @Test
    void nearExpiryReadableSummaryBecomesUnreadableOnAllThreeExits() throws Exception {
        clock.now = Instant.now();
        String trace = id();
        String spanId = id().substring(0, 16);
        long eventTime = clock.instant().minus(Duration.ofDays(7)).plusSeconds(3600).toEpochMilli() * 1_000_000L;
        String body = traceJson(trace, spanId, eventTime, payload(trace, spanId));

        HttpResponse<byte[]> ingest = client.send(HttpRequest.newBuilder(uri("/v1/traces"))
                        .timeout(Duration.ofSeconds(12))
                        .header("Authorization", "Bearer " + INGEST)
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofByteArray(body.getBytes(StandardCharsets.UTF_8))).build(),
                HttpResponse.BodyHandlers.ofByteArray());
        assertThat(ingest.statusCode()).as("TEST_ONLY 夹具摄入").isEqualTo(200);

        JsonNode first = authenticatedDetail(trace);
        Instant expiresAt = Instant.parse(first.path("processEvidence").path("retention").path("expiresAt").asText());
        clock.now = expiresAt.minusMillis(1);
        JsonNode before = authenticatedDetail(trace);
        JsonNode evidence = before.path("processEvidence");
        assertThat(evidence.path("captureState").asText()).as("到期前夹具内容可读（正控前置）").isEqualTo("CAPTURED");
        JsonNode records = evidence.path("records");
        assertThat(records).hasSize(1);
        JsonNode data = records.get(0).path("data");
        assertThat(data.path("content_state").path("value").asText()).isEqualTo("READABLE_SUMMARY");
        assertThat(data.path("content_source").path("value").asText()).isEqualTo("CAPTURE_SUMMARY");
        assertThat(data.path("content_text").path("value").asText()).isEqualTo(TEST_ONLY_TEXT);
        // 到期前 AttrsTab / otel.events 两个旁路出口也不得暴露过程内容。
        assertRawExitsDoNotExposeContent(before);

        clock.now = expiresAt;
        assertExpired(authenticatedDetail(trace));
        clock.now = expiresAt.plusMillis(1);
        assertExpired(authenticatedDetail(trace));
    }

    void assertExpired(JsonNode after) throws Exception {
        JsonNode evidenceAfter = after.path("processEvidence");
        assertThat(evidenceAfter.path("captureState").asText()).isEqualTo("EXPIRED");
        assertThat(evidenceAfter.path("records")).isEmpty();
        assertThat(reasonCodes(evidenceAfter)).contains("RETENTION_EXPIRED");

        // 三出口：API detail（含 processEvidence）、span attributes、otel.events 均不可读。
        String raw = after.toString();
        assertThat(raw)
                .doesNotContain(TEST_ONLY_TEXT)
                .doesNotContain(sha256(TEST_ONLY_TEXT))
                .doesNotContain("content_text")
                .doesNotContain("content_source")
                .doesNotContain("READABLE_SUMMARY")
                .doesNotContain("obs.process.record.v1")
                .doesNotContain("obs.process.payload")
                .doesNotContain("obs.process.server.v1");
        assertRawExitsDoNotExposeContent(after);
    }

    @Test
    void unboundDemoStripsProcessAtIngestButPreservesRegularEvents() throws Exception {
        clock.now = Instant.now();
        org.mockito.Mockito.when(admission.reserve(org.mockito.ArgumentMatchers.anyList()))
                .thenReturn(ProcessDemoAdmission.Decision.P0_UNBOUND);
        String trace = id();
        String span = id().substring(0, 16);
        String wire = traceJson(trace, span, clock.instant().toEpochMilli() * 1_000_000L, payload(trace, span));
        var ingest = client.send(HttpRequest.newBuilder(uri("/v1/traces"))
                .header("Authorization", "Bearer " + INGEST).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(wire)).build(), HttpResponse.BodyHandlers.discarding());
        assertThat(ingest.statusCode()).isEqualTo(200);
        JsonNode detail = authenticatedDetail(trace);
        assertThat(detail.path("processEvidence").path("records")).isEmpty();
        assertRawExitsDoNotExposeContent(detail);
        assertThat(jdbc.queryForObject("select attributes from spans where span_id=?", String.class, span))
                .contains("exception-test-only").doesNotContain("obs.process.", TEST_ONLY_TEXT);
    }

    @Test
    void rejectsSummaryWhenActualOtlpScopeDoesNotMatchTheProfile() throws Exception {
        clock.now = Instant.now();
        String trace = id();
        String span = id().substring(0, 16);
        String wire = traceJson(trace, span, clock.instant().toEpochMilli() * 1_000_000L, payload(trace, span));
        String wrongScope = wire.replace("\"name\":\"" + SCOPE + "\"", "\"name\":\"wealth-interpret\"");
        assertThat(wrongScope).isNotEqualTo(wire);
        var ingest = client.send(HttpRequest.newBuilder(uri("/v1/traces"))
                .header("Authorization", "Bearer " + INGEST).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(wrongScope)).build(), HttpResponse.BodyHandlers.discarding());
        assertThat(ingest.statusCode()).isEqualTo(200);
        JsonNode detail = authenticatedDetail(trace);
        assertThat(detail.path("processEvidence").path("records")).isEmpty();
        assertRawExitsDoNotExposeContent(detail);
    }

    @Test
    void javaAgentExportsSyntheticRecommendationToAuthenticatedTrace(@TempDir Path sandbox) throws Exception {
        String cpFile = System.getenv("REASONING_TEST_ONLY_CLASSPATH_FILE");
        Assumptions.assumeTrue(cpFile != null && !cpFile.isBlank(), "isolated root test classpath not provided");
        clock.now = Instant.now();
        Path agent = Path.of("..", "opentelemetry-javaagent.jar").toAbsolutePath().normalize();
        assertThat(agent).isRegularFile();
        String classpath = Files.readString(Path.of(cpFile)).strip().replace('\\', '/');
        Path args = sandbox.resolve("bank-test.args");
        Files.writeString(args, "-javaagent:\"" + agent.toString().replace('\\', '/') + "\"\n"
                + "-Dfile.encoding=UTF-8\n-cp\n\"" + classpath + "\"\n"
                + "com.mobileagent.app.observability.RecommendationReasoningTransportTest\n");
        Path output = sandbox.resolve("bank-test.log");
        Path javaBinary = Path.of(System.getProperty("java.home"), "bin", "java");
        ProcessBuilder child = new ProcessBuilder(javaBinary.toString(), "@" + args.toAbsolutePath())
                .redirectErrorStream(true).redirectOutput(output.toFile());
        var env = child.environment();
        env.keySet().removeIf(key -> key.startsWith("OTEL_")
                || List.of("JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "JDK_JAVA_OPTIONS").contains(key));
        env.put("OTEL_SERVICE_NAME", PRODUCER);
        env.put("OTEL_TRACES_EXPORTER", "otlp");
        env.put("OTEL_LOGS_EXPORTER", "none");
        env.put("OTEL_METRICS_EXPORTER", "none");
        env.put("OTEL_EXPORTER_OTLP_PROTOCOL", "http/protobuf");
        env.put("OTEL_EXPORTER_OTLP_TRACES_ENDPOINT", uri("/v1/traces").toString());
        env.put("OTEL_EXPORTER_OTLP_TRACES_HEADERS", "Authorization=Bearer%20" + INGEST);
        env.put("OTEL_BSP_SCHEDULE_DELAY", "100");
        var process = child.start();
        try {
            assertThat(process.waitFor(50, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            String log = Files.readString(output);
            assertThat(process.exitValue()).as("TEST_ONLY bank JVM: %s", log).isZero();
            var id = java.util.regex.Pattern.compile("TEST_ONLY_TRACE_ID=([a-f0-9]{32})").matcher(log);
            assertThat(id.find()).isTrue();
            String trace = id.group(1);
            JsonNode detail = authenticatedDetail(trace);
            JsonNode evidence = detail.path("processEvidence");
            assertThat(evidence.path("captureState").asText())
                    .as("process reasons %s", evidence.path("reasonCodes")).isEqualTo("CAPTURED");
            JsonNode records = evidence.path("records");
            assertThat(records).hasSize(6);
            var byKind = new java.util.HashMap<String, JsonNode>();
            int reasoning = 0;
            for (JsonNode record : records) {
                String kind = record.path("recordKind").asText();
                if ("REASONING_OBSERVED".equals(kind)) reasoning++;
                else byKind.put(kind, record);
            }
            assertThat(reasoning).isEqualTo(3);
            assertThat(byKind.keySet()).containsExactlyInAnyOrder("TOOL_STARTED", "TOOL_COMPLETED", "RULE_EVALUATED");
            JsonNode rule = byKind.get("RULE_EVALUATED");
            assertThat(rule.path("sourceChannel").asText()).isEqualTo("SPRING_RULE");
            assertThat(rule.path("ruleId").asText()).isEqualTo("SAA_RISK_BRANCH");
            assertThat(rule.path("actual").path("value").asText()).isEqualTo("稳健");
            assertThat(rule.path("data").path("output_count").path("value").asInt()).isEqualTo(3);
            assertThat(rule.path("causeRecordId").asText())
                    .isEqualTo(byKind.get("TOOL_STARTED").path("recordId").asText());
            records.forEach(record -> {
                if (!"REASONING_OBSERVED".equals(record.path("recordKind").asText())) return;
                assertThat(record.path("sourceChannel").asText()).isEqualTo("SPRING_MODEL");
                var data = record.path("data");
                assertThat(data.path("observed_fragments").path("value").asInt()).isEqualTo(1);
                assertThat(data.path("content_source").path("value").asText()).isEqualTo("CAPTURE_SUMMARY");
                assertThat(data.path("content_text").path("value").asText()).isEqualTo(TEST_ONLY_TEXT);
            });
            assertThat(detail.toString()).doesNotContain("TEST_ONLY_PRIVATE_SOURCE_9471");
            String ordinary = authenticatedQuery("/api/v1/traces/" + trace + "?includeProcess=false");
            assertThat(ordinary).doesNotContain(TEST_ONLY_TEXT, "obs.process.record.v1", "TEST_ONLY_PRIVATE_SOURCE_9471");
            System.out.println("[TEST_ONLY] Java agent OTLP → authenticated trace " + trace
                    + " reasoningRecords=" + reasoning + " executionFacts=" + byKind.size());
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
    }

    JsonNode authenticatedDetail(String trace) throws Exception {
        String path = "/api/v1/traces/" + trace + "?systemKey=" + SYSTEM + "&includeProcess=true";
        String body = authenticatedQuery(path);
        JsonNode response = mapper.readTree(body);
        assertThat(response.path("code").asInt()).as("detail "+path).isEqualTo(0);
        return response.path("data");
    }

    String authenticatedQuery(String path) throws Exception {
        if (sessionCookie == null) {
            var csrf = client.send(HttpRequest.newBuilder(uri("/api/v1/auth/csrf")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(csrf.statusCode()).isEqualTo(200);
            String token = mapper.readTree(csrf.body()).path("data").path("token").asText();
            String csrfCookie = cookie(csrf, "XSRF-TOKEN");
            var login = client.send(HttpRequest.newBuilder(uri("/api/v1/auth/login"))
                            .header("Cookie", csrfCookie).header("X-XSRF-TOKEN", token)
                            .header("Content-Type", "application/x-www-form-urlencoded")
                            .POST(HttpRequest.BodyPublishers.ofString("username=" + ADMIN + "&password="
                                    + URLEncoder.encode(PASSWORD, StandardCharsets.UTF_8))).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(login.statusCode()).isEqualTo(200);
            sessionCookie = cookie(login, "OBSSESSION");
        }
        var response = client.send(HttpRequest.newBuilder(uri(path)).timeout(Duration.ofSeconds(12))
                .header("Cookie", sessionCookie).GET().build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as("authenticated query " + path).isEqualTo(200);
        assertThat(response.headers().firstValue("cache-control")).hasValueSatisfying(value -> assertThat(value).contains("no-store"));
        return response.body();
    }

    static String cookie(HttpResponse<?> response, String name) {
        return response.headers().allValues("set-cookie").stream()
                .filter(value -> value.startsWith(name + "="))
                .map(value -> value.split(";", 2)[0])
                .findFirst().orElseThrow();
    }

    void assertRawExitsDoNotExposeContent(JsonNode detail) {
        for (String list : List.of("spanTree", "collectedSpans")) {
            for (JsonNode span : detail.path(list)) {
                JsonNode attributes = span.path("attributes");
                Iterator<String> keys = attributes.fieldNames();
                while (keys.hasNext()) {
                    assertThat(keys.next()).doesNotStartWith("obs.process.");
                }
                String events = attributes.path("otel.events").asText("");
                assertThat(events)
                        .doesNotContain(TEST_ONLY_TEXT)
                        .doesNotContain("obs.process.record.v1")
                        .doesNotContain("obs.process.payload");
                assertThat(events).contains("exception-test-only");
            }
        }
    }

    static List<String> reasonCodes(JsonNode evidence) {
        List<String> codes = new java.util.ArrayList<>();
        evidence.path("reasonCodes").forEach(node -> codes.add(node.asText()));
        return codes;
    }

    ObjectNode payload(String trace, String spanId) throws Exception {
        String invocationId = trace + spanId;
        String sequence = "1";
        String recordId = sha256(mapper.writeValueAsString(List.of(PRODUCER, "svc-expiry-content-01",
                invocationId, "SPRING_MODEL", sequence)));

        ObjectNode data = mapper.createObjectNode();
        typed(data, "observed_fragments", "INTEGER", "5");
        typed(data, "first_offset_ms", "INTEGER", "1800");
        typed(data, "last_offset_ms", "INTEGER", "2300");
        typed(data, "content_state", "TEXT", "READABLE_SUMMARY");
        typed(data, "content_source", "TEXT", "CAPTURE_SUMMARY");
        typed(data, "content_text", "TEXT", TEST_ONLY_TEXT);
        typed(data, "content_sha256", "TEXT", sha256(TEST_ONLY_TEXT));
        typed(data, "content_redaction_version", "TEXT", "saa-recommend-topics-v1");

        ObjectNode payload = mapper.createObjectNode();
        payload.put("schema_version", "1");
        payload.put("implementation_ref", IMPLEMENTATION);
        payload.put("record_id", recordId);
        payload.put("source_instance_id", "svc-expiry-content-01");
        payload.put("source_channel", "SPRING_MODEL");
        payload.put("source_kind", "MODEL_STAGE");
        payload.put("record_kind", "REASONING_OBSERVED");
        payload.put("invocation_id", invocationId);
        payload.put("source_sequence", sequence);
        payload.put("summary_code", "INDEPENDENT_REASONING_OBSERVED");
        payload.put("subject_label", "TEST_ONLY-expiry-content");
        payload.put("offset_ms", "2300");
        payload.put("offset_basis", "INVOCATION_START");
        payload.put("clock_id", "monotonic-nanos");
        payload.set("data", data);
        return payload;
    }

    static void typed(ObjectNode data, String key, String type, String value) {
        ObjectNode node = data.putObject(key);
        node.put("type", type);
        node.put("value", value);
    }

    String traceJson(String trace, String spanId, long eventTime, ObjectNode payload) throws Exception {
        String resource = "{\"attributes\":[{\"key\":\"service.name\",\"value\":{\"stringValue\":\"" + PRODUCER + "\"}}]}";
        String scope = "{\"name\":\"" + SCOPE + "\",\"version\":\"1\"}";
        String normalEvent = "{\"name\":\"exception-test-only\",\"timeUnixNano\":\"" + (eventTime + 1_000_000L)
                + "\",\"attributes\":[{\"key\":\"exception.message\",\"value\":{\"stringValue\":\"TEST_ONLY non-process event\"}}]}";
        String processEvent = "{\"name\":\"obs.process.record.v1\",\"timeUnixNano\":\"" + eventTime
                + "\",\"attributes\":[{\"key\":\"obs.process.payload\",\"value\":{\"stringValue\":"
                + mapper.writeValueAsString(payload.toString()) + "}}]}";
        String span = "{\"traceId\":\"" + trace + "\",\"spanId\":\"" + spanId + "\",\"parentSpanId\":\"\","
                + "\"name\":\"gen_ai.wealth.interpret.reasoning\",\"kind\":1,"
                + "\"startTimeUnixNano\":\"" + (eventTime - 1_000_000_000L) + "\","
                + "\"endTimeUnixNano\":\"" + eventTime + "\",\"status\":{\"code\":1},"
                + "\"attributes\":[{\"key\":\"gen_ai.system\",\"value\":{\"stringValue\":\"openai\"}}],"
                + "\"events\":[" + processEvent + "," + normalEvent + "]}";
        return "{\"resourceSpans\":[{\"resource\":" + resource + ",\"scopeSpans\":[{\"scope\":" + scope
                + ",\"spans\":[" + span + "]}]}]}";
    }

    static String id() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    static String sha256(String text) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
    }
}
