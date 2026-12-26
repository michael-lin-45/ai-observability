package com.observability.process;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.observability.ObservabilityBackendApplication;
import com.observability.model.AuthRole;
import com.observability.model.AuthUser;
import com.observability.model.ObsUserSystemScope;
import com.observability.repository.AuthPermissionRepository;
import com.observability.repository.AuthRoleRepository;
import com.observability.repository.AuthUserRepository;
import com.observability.repository.UserSystemScopeRepository;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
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
        properties = {"observability.demo.seed-systems=true","spring.jpa.hibernate.ddl-auto=none", "spring.sql.init.mode=never",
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
    static final String VENDOR_SYSTEM = "fixture-vendor-summary";
    static final String VENDOR_PRODUCER = "fixture-vendor-producer";
    static final String MULTI_SYSTEM = "fixture-multi-source";
    static final String ROOT_PRODUCER = "fixture-root-producer";
    static final String LEAF_PRODUCER = "fixture-leaf-producer";
    static final String ROOT_SERVICE = "fixture-root";
    static final String LEAF_SERVICE = "fixture-leaf";
    /** 夹具摘要：无真实业务内容、无 PII。 */
    static final String TEST_ONLY_TEXT = "推理片段提及：风险承受能力、波动风险。";
    static final String IMPLEMENTATION = "a".repeat(64);
    static final String PROFILE = "{\"schema_version\":\"1\",\"sources\":[{\"system_key\":\"" + SYSTEM + "\","
            + "\"producer\":\"" + PRODUCER + "\",\"service_name\":\"" + PRODUCER + "\","
            + "\"scope_name\":\"" + SCOPE + "\",\"scope_version\":\"1\",\"framework\":\"SAA\","
            + "\"source_channels\":[\"SPRING_MODEL\",\"SPRING_PLANNER\",\"SPRING_TOOL\",\"SPRING_RULE\",\"SPRING_GRAPH\"],"
            + "\"source_kinds\":[\"MODEL_CALL\",\"MODEL_STAGE\",\"DECLARED_PLAN\",\"TOOL_EXECUTION\",\"RULE_RESULT\","
            + "\"MODEL_EXPLANATION\",\"RUNTIME_STEP\"],\"implementation_ref\":\"" + IMPLEMENTATION + "\","
            + "\"readable_summary\":{\"source\":\"CAPTURE_SUMMARY\",\"redaction_version\":\"saa-recommend-topics-v1\"}},"
            + "{\"system_key\":\"" + VENDOR_SYSTEM + "\",\"producer\":\"" + VENDOR_PRODUCER + "\","
            + "\"service_name\":\"" + VENDOR_PRODUCER + "\",\"scope_name\":\"" + SCOPE + "\",\"scope_version\":\"1\","
            + "\"framework\":\"SAA\",\"source_channels\":[\"SPRING_MODEL\"],\"source_kinds\":[\"MODEL_STAGE\"],"
            + "\"implementation_ref\":\"" + IMPLEMENTATION + "\","
            + "\"readable_summary\":{\"source\":\"VENDOR_SUMMARY\",\"redaction_version\":\"fixture-redact-v1\"}},"
            + modelSource(ROOT_SERVICE, ROOT_PRODUCER, "fixture-root-scope", "1") + ","
            + modelSource(LEAF_SERVICE, LEAF_PRODUCER, "fixture-leaf-scope", "2") + ","
            + modelSource(ROOT_SERVICE, VENDOR_PRODUCER, "fixture-root-scope", "1") + "]}";

    private static String modelSource(String service, String producer, String scope, String version) {
        return "{\"system_key\":\"" + MULTI_SYSTEM + "\",\"producer\":\"" + producer + "\","
                + "\"service_name\":\"" + service + "\",\"scope_name\":\"" + scope + "\","
                + "\"scope_version\":\"" + version + "\",\"framework\":\"JIUWEN\","
                + "\"source_channels\":[\"JIUWEN_MODEL\"],\"source_kinds\":[\"MODEL_STAGE\"]}";
    }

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
    @Autowired
    ProcessEventValidator validator;
    @Autowired AuthPermissionRepository permissions;
    @Autowired AuthRoleRepository roles;
    @Autowired AuthUserRepository users;
    @Autowired UserSystemScopeRepository scopes;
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
        jdbc.update("INSERT INTO obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) "
                + "VALUES(?,?,'ACTIVE','default',?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",
                VENDOR_SYSTEM, VENDOR_SYSTEM, "[\"" + VENDOR_PRODUCER + "\"]");
        jdbc.update("INSERT INTO obs_system_producer(producer,system_key,created_at) VALUES(?,?,CURRENT_TIMESTAMP)",
                VENDOR_PRODUCER, VENDOR_SYSTEM);
        jdbc.update("INSERT INTO obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) "
                + "VALUES(?,?,'ACTIVE','default',?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",
                MULTI_SYSTEM, MULTI_SYSTEM, "[\"" + ROOT_SERVICE + "\",\"" + LEAF_SERVICE + "\"]");
        for (String producer : List.of(ROOT_PRODUCER, LEAF_PRODUCER)) {
            jdbc.update("INSERT INTO obs_system_producer(producer,system_key,created_at) VALUES(?,?,CURRENT_TIMESTAMP)",
                    producer, MULTI_SYSTEM);
        }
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
    void metadataContractAcceptsThreeKeysAndRejectsContentKeysWithoutDegrading() throws Exception {
        clock.now = Instant.now();
        String trace = id();
        String span = id().substring(0, 16);
        ObjectNode valid = payload(trace, span);
        ObjectNode data = (ObjectNode) valid.get("data");
        data.remove(List.of("content_state", "content_source", "content_text", "content_sha256", "content_redaction_version"));
        JsonNode evidence = ingestAndRead(trace, span, SYSTEM, PRODUCER, valid).path("processEvidence");
        assertThat(evidence.path("capabilities").path("reasoningCaptureEnabled").asBoolean()).isTrue();
        assertThat(evidence.path("records")).hasSize(1);
        assertThat(evidence.path("records").get(0).path("data").properties())
                .extracting(java.util.Map.Entry::getKey)
                .containsExactlyInAnyOrder("observed_fragments", "first_offset_ms", "last_offset_ms");

        for (String key : List.of("content_source", "content_text", "content_sha256", "content_redaction_version")) {
            String rejectedTrace = id();
            String rejectedSpan = id().substring(0, 16);
            ObjectNode invalid = payload(rejectedTrace, rejectedSpan);
            ObjectNode fields = (ObjectNode) invalid.get("data");
            fields.remove(List.of("content_source", "content_text", "content_sha256", "content_redaction_version"));
            typed(fields, "content_state", "TEXT", "METADATA_ONLY");
            typed(fields, key, "TEXT", "invalid-content-fixture");
            assertInvalidContent(rejectedSpan, SYSTEM, PRODUCER, invalid);
            JsonNode detail = ingestAndRead(rejectedTrace, rejectedSpan, SYSTEM, PRODUCER, invalid);
            assertThat(detail.path("processEvidence").path("records")).isEmpty();
            assertRawExitsDoNotExposeContent(detail);
        }
    }

    @Test
    void readsBothSourcesWithinOneSystemAndRejectsCrossedResourceIdentity() throws Exception {
        clock.now = Instant.now();
        assertJiuwenSource(ROOT_SERVICE, ROOT_PRODUCER, "fixture-root-scope", "1", ROOT_PRODUCER, true);
        assertJiuwenSource(LEAF_SERVICE, LEAF_PRODUCER, "fixture-leaf-scope", "2", LEAF_PRODUCER, true);
        assertJiuwenSource(ROOT_SERVICE, LEAF_PRODUCER, "fixture-root-scope", "1", ROOT_PRODUCER, false);
        assertJiuwenSource(ROOT_SERVICE, ROOT_PRODUCER, "fixture-leaf-scope", "2", ROOT_PRODUCER, false);
        assertJiuwenSource(LEAF_SERVICE, LEAF_PRODUCER, "fixture-leaf-scope", "1", LEAF_PRODUCER, false);
        // Same-system vendor service + producer: lands in VENDOR_SYSTEM, invisible (404) in MULTI_SYSTEM, 0 process records for unregistered scope.
        assertJiuwenSource(VENDOR_PRODUCER, VENDOR_PRODUCER, "fixture-root-scope", "1", VENDOR_PRODUCER, false);
        // Crossed resource identity: ROOT_SERVICE (MULTI_SYSTEM) + VENDOR_PRODUCER (VENDOR_SYSTEM) must be rejected 403 with 0 spans persisted.
        assertJiuwenSource(ROOT_SERVICE, VENDOR_PRODUCER, "fixture-root-scope", "1", VENDOR_PRODUCER, false);
        assertJiuwenSource(ROOT_SERVICE, "", "fixture-root-scope", "1", ROOT_PRODUCER, false);
        assertJiuwenSource(ROOT_SERVICE, null, "fixture-root-scope", "1", ROOT_PRODUCER, false);
    }

    private String assertJiuwenSource(String service, String producer, String scope, String version,
                                    String recordProducer, boolean accepted) throws Exception {
        String trace = id();
        String span = id().substring(0, 16);
        ObjectNode record = payload(trace, span);
        record.put("source_channel", "JIUWEN_MODEL");
        record.put("record_id", sha256(mapper.writeValueAsString(List.of(recordProducer,
                record.path("source_instance_id").asText(), record.path("invocation_id").asText(),
                "JIUWEN_MODEL", record.path("source_sequence").asText()))));
        ObjectNode data = (ObjectNode) record.path("data");
        data.remove(List.of("content_source", "content_text", "content_sha256", "content_redaction_version"));
        typed(data, "content_state", "TEXT", "METADATA_ONLY");
        ObjectNode wire = (ObjectNode) mapper.readTree(traceJson(trace, span,
                clock.instant().toEpochMilli() * 1_000_000L, record));
        ObjectNode scopeNode = (ObjectNode) wire.at("/resourceSpans/0/scopeSpans/0/scope");
        scopeNode.put("name", scope).put("version", version);
        var attrs = (com.fasterxml.jackson.databind.node.ArrayNode) wire.at("/resourceSpans/0/resource/attributes");
        ((ObjectNode) attrs.get(0).path("value")).put("stringValue", service);
        if (producer != null) {
            attrs.addObject().put("key", "producer.id").putObject("value").put("stringValue", producer);
        }
        var response = client.send(HttpRequest.newBuilder(uri("/v1/traces"))
                .header("Authorization", "Bearer " + INGEST).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(wire.toString())).build(), HttpResponse.BodyHandlers.discarding());
        boolean crossedSystems = ROOT_SERVICE.equals(service) && VENDOR_PRODUCER.equals(producer);
        if ("".equals(producer) || crossedSystems) {
            assertThat(response.statusCode()).isEqualTo(403);
            assertThat(jdbc.queryForObject("select count(*) from spans where trace_id=?", Long.class, trace)).isZero();
            return trace;
        }
        assertThat(response.statusCode()).isEqualTo(200);
        boolean vendor = VENDOR_PRODUCER.equals(producer);
        JsonNode detail = authenticatedDetail(trace, vendor ? VENDOR_SYSTEM : MULTI_SYSTEM);
        if (vendor) {
            assertThat(queryAs(sessionCookie, "/api/v1/traces/" + trace
                    + "?systemKey=" + MULTI_SYSTEM + "&includeProcess=true").statusCode()).isEqualTo(404);
        }
        JsonNode records = detail.path("processEvidence").path("records");
        assertThat(records).as("%s/%s/%s/%s", service, producer, scope, version).hasSize(accepted ? 1 : 0);
        if (accepted) {
            assertThat(records.get(0).path("recordId").asText()).isEqualTo(record.path("record_id").asText());
        }
        assertThat(detail.path("collectedSpans")).isNotEmpty();
        assertThat(detail.toString()).doesNotContain("source_producer", "obs.process.server.v1");
        assertRawExitsDoNotExposeContent(detail);
        return trace;
    }

    @Test
    void scopedReadersUseSameSystemForBothProducers() throws Exception {
        clock.now = Instant.now();
        String rootTrace = assertJiuwenSource(ROOT_SERVICE, ROOT_PRODUCER, "fixture-root-scope", "1", ROOT_PRODUCER, true);
        String leafTrace = assertJiuwenSource(LEAF_SERVICE, LEAF_PRODUCER, "fixture-leaf-scope", "2", LEAF_PRODUCER, true);
        String target = scopedSession("target", MULTI_SYSTEM, "OBS_TRACE_READ");
        String foreign = scopedSession("foreign", VENDOR_SYSTEM, "OBS_TRACE_READ");
        String noTrace = scopedSession("no-trace", MULTI_SYSTEM, "OBS_METRICS_READ");
        for (String trace : List.of(rootTrace, leafTrace)) {
            String detail = "/api/v1/traces/" + trace + "?includeProcess=true&systemKey=" + MULTI_SYSTEM;
            var allowed = queryAs(target, detail);
            assertThat(allowed.statusCode()).isEqualTo(200);
            assertThat(allowed.headers().firstValue("cache-control")).hasValueSatisfying(v -> assertThat(v).contains("no-store"));
            var records = mapper.readTree(allowed.body()).at("/data/processEvidence/records");
            assertThat(records).hasSize(1);
            assertThat(records.get(0).path("recordId").asText())
                    .isEqualTo(authenticatedDetail(trace, MULTI_SYSTEM).at("/processEvidence/records/0/recordId").asText());
            var outside = queryAs(foreign, detail);
            var unknown = queryAs(foreign, "/api/v1/traces/" + id() + "?includeProcess=true");
            assertThat(outside.statusCode()).isEqualTo(404);
            assertThat(outside.headers().firstValue("cache-control")).hasValueSatisfying(v -> assertThat(v).contains("no-store"));
            assertThat(queryAs(foreign, "/api/v1/traces/" + trace + "?includeProcess=true").statusCode()).isEqualTo(404);
            assertThat(queryAs(foreign, "/api/v1/traces/" + id() + "?includeProcess=true&systemKey="
                    + MULTI_SYSTEM).statusCode()).isEqualTo(404);
            assertThat(unknown.statusCode()).isEqualTo(404);
            assertThat(mapper.readTree(outside.body()).path("code")).isEqualTo(mapper.readTree(unknown.body()).path("code"));
            assertThat(mapper.readTree(outside.body()).path("message")).isEqualTo(mapper.readTree(unknown.body()).path("message"));
            assertThat(queryAs(noTrace, detail).statusCode()).isEqualTo(403);
        }
        System.out.printf("AGENT2 ACL root=%s leaf=%s each=200,404,403; auth/me exact grants checked%n", rootTrace, leafTrace);
    }

    @Test
    void onlyAbsentHistoricalScopeMayUseUniqueLegacySource() throws Exception {
        clock.now = Instant.now();
        String trace = id();
        String span = id().substring(0, 16);
        ObjectNode started = payload(trace, span);
        started.put("source_kind", "MODEL_CALL").put("record_kind", "MODEL_STARTED").put("summary_code", "MODEL_STARTED");
        started.remove("data");
        var initial = ingestAndRead(trace, span, SYSTEM, PRODUCER, started);
        assertThat(initial.at("/processEvidence/records")).hasSize(1);
        ObjectNode attrs = storedAttributes(trace, span);
        String key = ProcessVocabulary.SERVER_METADATA_KEY;
        ObjectNode meta = (ObjectNode) mapper.readTree(attrs.path(key).asText());
        meta.remove(List.of("source_producer", "source_scope_name", "source_scope_version"));
        assertThat(persistMetadataAndRead(trace, span, SYSTEM, attrs, meta)).hasSize(1);

        ObjectNode explicitNull = meta.deepCopy().putNull("source_scope_name").putNull("source_scope_version");
        ObjectNode wrongTypes = meta.deepCopy().put("source_scope_name", 3).put("source_scope_version", false);
        ObjectNode partial = meta.deepCopy().put("source_scope_name", SCOPE);
        var nullRecords = persistMetadataAndRead(trace, span, SYSTEM, attrs, explicitNull);
        var malformedRecords = persistMetadataAndRead(trace, span, SYSTEM, attrs, wrongTypes);
        var partialRecords = persistMetadataAndRead(trace, span, SYSTEM, attrs, partial);
        System.out.printf("AGENT2 legacy trace=%s span=%s absent=1 explicitNull=%d wrongTypes=%d partial=%d%n",
                trace, span, nullRecords.size(), malformedRecords.size(), partialRecords.size());
        org.assertj.core.api.SoftAssertions.assertSoftly(check -> {
            check.assertThat(nullRecords).as("explicit null scope").isEmpty();
            check.assertThat(malformedRecords).as("wrong scope JSON types").isEmpty();
            check.assertThat(partialRecords).as("partial scope").isEmpty();
        });
    }

    @Test
    void historicalSourceWithTwoMatchingProducersStaysHidden() throws Exception {
        clock.now = Instant.now();
        String trace = assertJiuwenSource(ROOT_SERVICE, ROOT_PRODUCER, "fixture-root-scope", "1", ROOT_PRODUCER, true);
        String span = jdbc.queryForObject("SELECT span_id FROM spans WHERE trace_id=?", String.class, trace);
        ObjectNode attrs = storedAttributes(trace, span);
        ObjectNode meta = (ObjectNode) mapper.readTree(attrs.path(ProcessVocabulary.SERVER_METADATA_KEY).asText());
        meta.remove("source_producer");
        assertThat(persistMetadataAndRead(trace, span, MULTI_SYSTEM, attrs, meta)).isEmpty();
        System.out.printf("AGENT2 ambiguous legacy trace=%s span=%s records=0%n", trace, span);
    }

    private ObjectNode storedAttributes(String trace, String span) throws Exception {
        return (ObjectNode) mapper.readTree(jdbc.queryForObject(
                "SELECT attributes FROM spans WHERE trace_id=? AND span_id=?", String.class, trace, span));
    }

    private JsonNode persistMetadataAndRead(String trace, String span, String system, ObjectNode attrs, ObjectNode meta) throws Exception {
        attrs.put(ProcessVocabulary.SERVER_METADATA_KEY, meta.toString());
        assertThat(jdbc.update("UPDATE spans SET attributes=? WHERE trace_id=? AND span_id=?",
                attrs.toString(), trace, span)).isEqualTo(1);
        var detail = authenticatedDetail(trace, system);
        assertThat(detail.path("collectedSpans")).isNotEmpty();
        assertThat(detail.toString()).doesNotContain(ProcessVocabulary.SERVER_METADATA_KEY);
        return detail.at("/processEvidence/records");
    }

    private String scopedSession(String username, String system, String permission) throws Exception {
        Instant now = Instant.now();
        var role = roles.saveAndFlush(AuthRole.builder().code("AGENT2_" + username).name(username)
                .systemRole(false).createdAt(now).updatedAt(now)
                .permissions(new java.util.LinkedHashSet<>(List.of(permissions.findById(permission).orElseThrow())))
                .build());
        var user = users.saveAndFlush(AuthUser.builder().username(username).displayName(username)
                .passwordHash(PasswordEncoderFactories.createDelegatingPasswordEncoder().encode(PASSWORD))
                .enabled(true).mustChangePassword(false).failedAttempts(0).authVersion(0)
                .passwordChangedAt(now).createdAt(now).updatedAt(now)
                .roles(new java.util.LinkedHashSet<>(List.of(role))).build());
        scopes.saveAndFlush(ObsUserSystemScope.builder().userId(user.getId()).systemKey(system)
                .grantedBy("private-reason-acl").createdAt(now).build());
        String session = loginAs(username);
        var me = queryAs(session, "/api/v1/auth/me");
        assertThat(me.statusCode()).isEqualTo(200);
        var identity = mapper.readTree(me.body()).path("data");
        assertThat(identity.path("readableSystemKeys").toString()).isEqualTo(mapper.createArrayNode().add(system).toString());
        assertThat(identity.path("permissions").toString()).isEqualTo(mapper.createArrayNode().add(permission).toString());
        return session;
    }

    private String loginAs(String username) throws Exception {
        var csrf = client.send(HttpRequest.newBuilder(uri("/api/v1/auth/csrf")).GET().build(), HttpResponse.BodyHandlers.ofString());
        assertThat(csrf.statusCode()).isEqualTo(200);
        String token = mapper.readTree(csrf.body()).at("/data/token").asText();
        var response = client.send(HttpRequest.newBuilder(uri("/api/v1/auth/login"))
                .header("Cookie", cookie(csrf, "XSRF-TOKEN")).header("X-XSRF-TOKEN", token)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString("username=" + username + "&password="
                        + URLEncoder.encode(PASSWORD, StandardCharsets.UTF_8))).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        return cookie(response, "OBSSESSION");
    }

    private HttpResponse<String> queryAs(String session, String path) throws Exception {
        return client.send(HttpRequest.newBuilder(uri(path)).timeout(Duration.ofSeconds(12))
                .header("Cookie", session).GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void vendorSummaryUsesItsOwnProfileAndRejectsSourceHashAndLengthFailures() throws Exception {
        clock.now = Instant.now();
        for (String text : List.of("字", "字".repeat(257), "字".repeat(1365) + "a")) {
            String trace = id();
            String span = id().substring(0, 16);
            ObjectNode vendor = vendorPayload(trace, span, text);
            JsonNode records = ingestAndRead(trace, span, VENDOR_SYSTEM, VENDOR_PRODUCER, vendor)
                    .path("processEvidence").path("records");
            assertThat(records).hasSize(1);
            JsonNode data = records.get(0).path("data");
            assertThat(data.path("content_source").path("value").asText()).isEqualTo("VENDOR_SUMMARY");
            assertThat(data.path("content_sha256").path("value").asText()).isEqualTo(sha256(text));
            assertThat(data.path("content_text").path("value").asText()).isEqualTo(text);
        }
        for (String failure : List.of("missing", "illegal", "hash", "empty", "text_budget", "payload_budget",
                "bom", "explanation")) {
            String trace = id();
            String span = id().substring(0, 16);
            ObjectNode invalid = vendorPayload(trace, span, switch (failure) {
                case "empty" -> "";
                case "text_budget" -> "字".repeat(1365) + "ab";
                case "payload_budget" -> "\"".repeat(4096);
                case "bom" -> "\uFEFF字";
                default -> "有效夹具摘要";
            });
            ObjectNode data = (ObjectNode) invalid.get("data");
            switch (failure) {
                case "missing" -> data.remove("content_source");
                case "illegal" -> typed(data, "content_source", "TEXT", "INVALID_SOURCE");
                case "hash" -> typed(data, "content_sha256", "TEXT", "0".repeat(64));
                case "explanation" -> typed(data, "content_source", "TEXT", "POSTHOC_MODEL_EXPLANATION");
                default -> { }
            }
            assertInvalidContent(span, VENDOR_SYSTEM, VENDOR_PRODUCER, invalid);
            JsonNode detail = ingestAndRead(trace, span, VENDOR_SYSTEM, VENDOR_PRODUCER, invalid);
            assertThat(detail.path("processEvidence").path("records")).isEmpty();
            assertRawExitsDoNotExposeContent(detail);
        }
    }

    @Test
    void posthocExplanationRequiresVisibleReasoningCauseAndUsesOnlyItsPublicField() throws Exception {
        clock.now = Instant.now();
        String trace = id();
        String span = id().substring(0, 16);
        ObjectNode reasoning = payload(trace, span);
        ObjectNode explanation = explanation(trace, span, reasoning.path("record_id").asText());
        JsonNode records = ingestAndRead(trace, span, SYSTEM, PRODUCER, reasoning, explanation)
                .path("processEvidence").path("records");
        assertThat(records).hasSize(2);
        JsonNode posthoc = java.util.stream.StreamSupport.stream(records.spliterator(), false)
                .filter(row -> row.path("recordKind").asText().equals("EXPLANATION_PUBLISHED"))
                .findFirst().orElseThrow();
        assertThat(posthoc.path("causeRecordId").asText()).isEqualTo(reasoning.path("record_id").asText());
        assertThat(posthoc.path("data").path("public_explanation").path("value").asText()).isEqualTo("TEST_ONLY 事后解释");
        assertThat(posthoc.path("data").has("content_text")).isFalse();

        String orphanTrace = id();
        String orphanSpan = id().substring(0, 16);
        ObjectNode orphan = explanation(orphanTrace, orphanSpan, reasoning.path("record_id").asText());
        JsonNode hidden = ingestAndRead(orphanTrace, orphanSpan, SYSTEM, PRODUCER, orphan).path("processEvidence");
        assertThat(hidden.path("records")).isEmpty();
        assertThat(reasonCodes(hidden)).contains(ProcessEventValidator.INVALID_CONTENT);

        String rejectedTrace = id();
        String rejectedSpan = id().substring(0, 16);
        ObjectNode invalid = explanation(rejectedTrace, rejectedSpan, reasoning.path("record_id").asText());
        typed((ObjectNode) invalid.path("data"), "content_text", "TEXT", "不能冒充摘要");
        assertInvalidContent(rejectedSpan, SYSTEM, PRODUCER, invalid);
    }

    private ObjectNode explanation(String trace, String span, String cause) throws Exception {
        String invocation = trace + span;
        ObjectNode result = mapper.createObjectNode().put("schema_version", "1")
                .put("record_id", sha256(mapper.writeValueAsString(List.of(PRODUCER, "svc-expiry-content-01",
                        invocation, "SPRING_MODEL", "2"))))
                .put("source_instance_id", "svc-expiry-content-01").put("source_channel", "SPRING_MODEL")
                .put("source_kind", "MODEL_EXPLANATION").put("record_kind", "EXPLANATION_PUBLISHED")
                .put("invocation_id", invocation).put("source_sequence", "2").put("summary_code", "PUBLIC_EXPLANATION")
                .put("cause_record_id", cause);
        typed(result.putObject("data"), "public_explanation", "TEXT", "TEST_ONLY 事后解释");
        return result;
    }

    @Test
    void authenticatesRealSourceReplayAndKeepsEvidenceBoundToItsVisibleRecord() throws Exception {
        String input = System.getenv("OBS_R07_REPLAY_INPUT");
        Assumptions.assumeTrue(input != null, "isolated real-source replay input not provided");
        verifySourceThroughAuthenticatedTrace(input);
    }

    @Test
    void authenticatesNativeSourceAndPublishedExplanationUsingOriginalCause() throws Exception {
        String input = System.getenv("OBS_R07_NATIVE_REPLAY_INPUT");
        Assumptions.assumeTrue(input != null && Files.isRegularFile(Path.of(input)),
                "isolated native pair input not provided");
        verifySourceThroughAuthenticatedTrace(input);
    }

    private void verifySourceThroughAuthenticatedTrace(String input) throws Exception {
        JsonNode original = mapper.readTree(Files.readAllBytes(Path.of(input)));
        ObjectNode packet = (ObjectNode) original.path("packet");
        ObjectNode record = (ObjectNode) original.path("record");
        String trace = packet.path("traceId").asText();
        String span = packet.path("spanId").asText();
        String call = packet.path("providerCallId").asText();
        // Replay against the capture timeline. Wall time would reject old, otherwise
        // valid native events on arrival and skip the read-before-expiry assertions.
        long sourceNanos = original.path("source_record_time_nanos").asLong(0);
        long publishedNanos = original.path("posthoc").path("wire_event_time_nanos").asLong(0);
        if (sourceNanos > 0) {
            long latest = Math.max(sourceNanos, publishedNanos);
            clock.now = Instant.ofEpochSecond(latest / 1_000_000_000L, latest % 1_000_000_000L)
                    .plusMillis(1);
        } else {
            clock.now = Instant.now();
        }
        Instant admittedAt = clock.instant();
        ingestReplay(trace, span, "", SCOPE, call, record, packet, "", sourceNanos);
        JsonNode sourceDetail = authenticatedDetail(trace, SYSTEM);
        var sourceEvidence = sourceDetail.path("processEvidence");
        assertThat(sourceEvidence.path("records").size())
                .as("replayed record visible, state=%s, reasons=%s",
                        sourceEvidence.path("captureState").asText(), reasonCodes(sourceEvidence))
                .isPositive();
        JsonNode sourceRecord = sourceEvidence.path("records").get(0);
        assertThat(sourceRecord.path("data")).isEqualTo(record.path("data"));
        assertThat(sourceRecord.path("fragmentEvidence")).isEqualTo(packet);
        assertThat(sourceRecord.path("fragmentEvidence").path("fragments"))
                .hasSize(record.path("data").path("observed_fragments").path("value").asInt());
        assertRawExitsDoNotExposeContent(sourceDetail);
        String path = "/api/v1/traces/" + trace + "?systemKey=" + SYSTEM;
        var unauthorized = client.send(HttpRequest.newBuilder(uri(path + "&includeProcess=true")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(unauthorized.statusCode()).isIn(401, 403);
        assertThat(unauthorized.body()).doesNotContain(call, packet.path("fragments").get(0).path("hmacSha256").asText());
        String ordinary = authenticatedQuery(path);
        assertThat(ordinary).doesNotContain("fragmentEvidence", "fragment_evidence_v1", call);

        JsonNode published = original.path("posthoc");
        if (!published.isMissingNode()) {
            String explanationSpan = original.path("decision").path("explanation_span").asText();
            String cause = packet.path("recordId").asText();
            ObjectNode explanation = published.has("wire_record")
                    ? (ObjectNode) mapper.readTree(published.path("wire_record").asText())
                    : explanation(trace, explanationSpan, cause);
            assertThat(explanation.path("cause_record_id").asText()).isEqualTo(cause);
            String text = published.path("public_explanation").asText();
            assertThat(sha256(text)).isEqualTo(published.path("public_explanation_sha256").asText());
            if (published.has("wire_record")) {
                assertThat(explanation.path("data").path("public_explanation").path("value").asText())
                        .isEqualTo(text);
            } else {
                typed((ObjectNode) explanation.path("data"), "public_explanation", "TEXT", text);
            }
            ingestReplay(trace, explanationSpan, span, SCOPE, null, explanation, null, "",
                    published.path("wire_event_time_nanos").asLong(0));
            JsonNode positive = authenticatedDetail(trace, SYSTEM).path("processEvidence").path("records");
            assertThat(positive).hasSize(2);
            JsonNode actual = findRecord(positive, "EXPLANATION_PUBLISHED");
            assertThat(actual.path("causeRecordId").asText()).isEqualTo(cause);
            assertThat(actual.path("data")).isEqualTo(explanation.path("data"));
            assertThat(actual.has("fragmentEvidence")).isFalse();

            String unrelatedSpan = id().substring(0, 16);
            ObjectNode otherReasoning = payload(trace, unrelatedSpan);
            ((ObjectNode) otherReasoning.path("data")).retain("observed_fragments", "first_offset_ms", "last_offset_ms");
            ingestReplay(trace, unrelatedSpan, "", SCOPE, null, otherReasoning, null, "");
            String wrongSpan = id().substring(0, 16);
            ObjectNode wrongCause = explanation(trace, wrongSpan, otherReasoning.path("record_id").asText());
            ingestReplay(trace, wrongSpan, span, SCOPE, null, wrongCause, null, "");
            JsonNode afterWrongCause = authenticatedDetail(trace, SYSTEM).path("processEvidence");
            assertThat(afterWrongCause.path("records")).hasSize(3);
            assertThat(findRecord(afterWrongCause.path("records"), "EXPLANATION_PUBLISHED")).isEqualTo(actual);
            assertThat(reasonCodes(afterWrongCause)).contains(ProcessEventValidator.INVALID_CONTENT);
        }

        String browser = System.getenv("OBS_R07_BROWSER_RUNNER");
        if (browser != null) {
            var process = new ProcessBuilder("node", browser, input).inheritIO();
            process.environment().put("OBS_R07_PORT", Integer.toString(port));
            process.environment().put("OBS_R07_USERNAME", ADMIN);
            process.environment().put("OBS_R07_PASSWORD", PASSWORD);
            Process child = process.start();
            try {
                assertThat(child.waitFor(70, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                assertThat(child.exitValue()).isZero();
            } finally {
                if (child.isAlive()) child.destroyForcibly();
            }
        }
        clock.now = admittedAt.plus(Duration.ofDays(7));
        JsonNode expired = authenticatedDetail(trace, SYSTEM);
        assertThat(expired.path("processEvidence").path("captureState").asText()).isEqualTo("EXPIRED");
        assertThat(expired.path("processEvidence").path("records")).isEmpty();
        assertThat(expired.toString()).doesNotContain(call, packet.path("fragments").get(0).path("hmacSha256").asText());
        assertRawExitsDoNotExposeContent(expired);
    }

    @Test
    void rejectsMismatchedAndDuplicateFragmentPacketsWithoutRemovingReasoning() throws Exception {
        clock.now = Instant.now();
        String call = "d46918212a1f48ae8a4a65e3dba3d1a4";
        for (String fault : List.of("call", "span", "trace", "invocation", "record", "scope", "missing",
                "duplicate-event", "duplicate-attribute")) {
            String trace = id();
            String span = id().substring(0, 16);
            ObjectNode record = payload(trace, span);
            ObjectNode data = (ObjectNode) record.path("data");
            data.retain("observed_fragments", "first_offset_ms", "last_offset_ms");
            typed(data, "observed_fragments", "INTEGER", "1");
            ObjectNode packet = mapper.createObjectNode().put("algorithm", "HMAC-SHA-256")
                    .put("sourcePath", "choices[0].delta.reasoning").put("providerCallId", call)
                    .put("traceId", trace).put("spanId", span).put("invocationId", trace + span)
                    .put("recordId", record.path("record_id").asText());
            packet.putArray("fragments").addObject().put("utf8Bytes", 5).put("hmacSha256", "f".repeat(64));
            switch (fault) {
                case "call" -> packet.put("providerCallId", "0".repeat(32));
                case "span" -> packet.put("spanId", "0".repeat(16));
                case "trace" -> packet.put("traceId", "0".repeat(32));
                case "invocation" -> packet.put("invocationId", "0".repeat(48));
                case "record" -> packet.put("recordId", "0".repeat(64));
                default -> { }
            }
            ingestReplay(trace, span, "", "scope".equals(fault) ? "wrong-source-scope" : SCOPE, call,
                    record, "missing".equals(fault) ? null : packet, fault);
            JsonNode detail = authenticatedDetail(trace, SYSTEM);
            JsonNode records = detail.path("processEvidence").path("records");
            assertThat(records).as(fault).hasSize("scope".equals(fault) ? 0 : 1);
            assertThat(detail.toString()).as(fault).doesNotContain("fragmentEvidence", "f".repeat(64), call);
            assertRawExitsDoNotExposeContent(detail);
        }
    }

    private JsonNode findRecord(JsonNode rows, String kind) {
        return java.util.stream.StreamSupport.stream(rows.spliterator(), false)
                .filter(row -> kind.equals(row.path("recordKind").asText())).findFirst().orElseThrow();
    }

    private void ingestReplay(String trace, String span, String parent, String scope, String providerCallId,
                              ObjectNode record, ObjectNode packet, String fault) throws Exception {
        ingestReplay(trace, span, parent, scope, providerCallId, record, packet, fault, 0);
    }

    private void ingestReplay(String trace, String span, String parent, String scope, String providerCallId,
                              ObjectNode record, ObjectNode packet, String fault, long originalTime) throws Exception {
        long time = originalTime == 0 ? clock.instant().toEpochMilli() * 1_000_000L : originalTime;
        ObjectNode wire = (ObjectNode) mapper.readTree(traceJson(trace, span, time, record));
        ObjectNode scopeSpan = (ObjectNode) wire.path("resourceSpans").get(0).path("scopeSpans").get(0);
        ((ObjectNode) scopeSpan.path("scope")).put("name", scope);
        ObjectNode otlpSpan = (ObjectNode) scopeSpan.path("spans").get(0);
        otlpSpan.put("parentSpanId", parent);
        if (providerCallId != null) {
            ((com.fasterxml.jackson.databind.node.ArrayNode) otlpSpan.path("attributes")).addObject()
                    .put("key", ReasoningFragmentEvidence.CALL_ATTRIBUTE).putObject("value")
                    .put("stringValue", providerCallId);
        }
        if (packet != null) {
            var events = (com.fasterxml.jackson.databind.node.ArrayNode) otlpSpan.path("events");
            ObjectNode event = events.addObject().put("name", ReasoningFragmentEvidence.EVENT_NAME)
                    .put("timeUnixNano", Long.toString(time));
            var attributes = event.putArray("attributes");
            attributes.addObject().put("key", ProcessVocabulary.PAYLOAD_KEY).putObject("value")
                    .put("stringValue", packet.toString());
            if ("duplicate-event".equals(fault)) events.add(event.deepCopy());
            if ("duplicate-attribute".equals(fault)) attributes.add(attributes.get(0).deepCopy());
        }
        var response = client.send(HttpRequest.newBuilder(uri("/v1/traces"))
                .header("Authorization", "Bearer " + INGEST).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(wire.toString())).build(), HttpResponse.BodyHandlers.discarding());
        assertThat(response.statusCode()).isEqualTo(200);
    }

    private ObjectNode vendorPayload(String trace, String span, String text) throws Exception {
        ObjectNode result = payload(trace, span);
        result.put("record_id", sha256(mapper.writeValueAsString(List.of(VENDOR_PRODUCER, "svc-expiry-content-01",
                trace + span, "SPRING_MODEL", "1"))));
        ObjectNode fields = (ObjectNode) result.get("data");
        typed(fields, "content_source", "TEXT", "VENDOR_SUMMARY");
        typed(fields, "content_text", "TEXT", text);
        typed(fields, "content_sha256", "TEXT", sha256(text));
        typed(fields, "content_redaction_version", "TEXT", "fixture-redact-v1");
        return result;
    }

    private void assertInvalidContent(String span, String system, String producer, ObjectNode payload) {
        var context = new ProcessEventValidator.SpanContext(system, producer, SCOPE, "1", span);
        var raw = new ProcessEventValidator.RawEvent("obs.process.record.v1",
                Long.toString(clock.instant().toEpochMilli() * 1_000_000L),
                java.util.Map.of("obs.process.payload", payload.toString()));
        var validation = validator.validateForIngest(List.of(raw), context, clock.instant());
        assertThat(validation.accepted()).isEmpty();
        assertThat(validation.rejected()).isEqualTo(1);
        assertThat(validation.reasonCodes()).containsExactly(ProcessEventValidator.INVALID_CONTENT);
    }

    private JsonNode ingestAndRead(String trace, String span, String system, String producer, ObjectNode... payloads)
            throws Exception {
        String wire = traceJson(trace, span, clock.instant().toEpochMilli() * 1_000_000L, payloads)
                .replace("\"stringValue\":\"" + PRODUCER + "\"", "\"stringValue\":\"" + producer + "\"");
        var response = client.send(HttpRequest.newBuilder(uri("/v1/traces"))
                .header("Authorization", "Bearer " + INGEST).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(wire)).build(), HttpResponse.BodyHandlers.discarding());
        assertThat(response.statusCode()).isEqualTo(200);
        return authenticatedDetail(trace, system);
    }

    @Test
    void javaAgentExportsSyntheticRecommendationToAuthenticatedTrace(@TempDir Path sandbox) throws Exception {
        String trace = runRecommendationFixture(sandbox, "");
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
    }

    @Test
    void javaAgentExportsNormalRecommendationExplanationToAuthenticatedTrace(@TempDir Path sandbox) throws Exception {
        String trace = runRecommendationFixture(sandbox, "posthoc");
        JsonNode evidence = authenticatedDetail(trace).path("processEvidence");
        assertThat(evidence.path("captureState").asText()).isEqualTo("CAPTURED");
        var reasons = new java.util.HashMap<String, JsonNode>();
        var explanations = new java.util.ArrayList<JsonNode>();
        evidence.path("records").forEach(record -> {
            if ("REASONING_OBSERVED".equals(record.path("recordKind").asText())) {
                reasons.put(record.path("recordId").asText(), record);
            } else if ("EXPLANATION_PUBLISHED".equals(record.path("recordKind").asText())) {
                explanations.add(record);
            }
        });
        assertThat(explanations).hasSize(2).allSatisfy(record -> {
            JsonNode cause = reasons.get(record.path("causeRecordId").asText());
            assertThat(cause).isNotNull();
            assertThat(cause.path("data").size()).isEqualTo(3);
            assertThat(record.path("spanId").asText()).isNotEqualTo(cause.path("spanId").asText());
            assertThat(record.path("data").size()).isEqualTo(1);
            assertThat(record.path("data").path("public_explanation").path("value").asText())
                    .isEqualTo("产品查询采用「稳健」风险筛选。选择前请核对产品风险、期限和申赎条件。");
        });
        String ordinary = authenticatedQuery("/api/v1/traces/" + trace + "?includeProcess=false");
        assertThat(ordinary).doesNotContain("产品查询采用", "EXPLANATION_PUBLISHED", "TEST_ONLY_PRIVATE_SOURCE_9471");
        System.out.println("[TEST_ONLY] Java agent posthoc → authenticated trace " + trace
                + " explanations=" + explanations.size());
    }

    private String runRecommendationFixture(Path sandbox, String mode) throws Exception {
        String cpFile = System.getenv("REASONING_TEST_ONLY_CLASSPATH_FILE");
        Assumptions.assumeTrue(cpFile != null && !cpFile.isBlank(), "isolated root test classpath not provided");
        clock.now = Instant.now();
        Path agent = Path.of("..", "opentelemetry-javaagent.jar").toAbsolutePath().normalize();
        assertThat(agent).isRegularFile();
        String classpath = Files.readString(Path.of(cpFile)).strip().replace('\\', '/');
        Path args = sandbox.resolve("bank-test.args");
        Files.writeString(args, "-javaagent:\"" + agent.toString().replace('\\', '/') + "\"\n"
                + "-Dfile.encoding=UTF-8\n-cp\n\"" + classpath + "\"\n"
                + "com.mobileagent.app.observability.RecommendationReasoningTransportTest\n" + mode + "\n");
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
            return trace;
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
    }

    JsonNode authenticatedDetail(String trace) throws Exception {
        return authenticatedDetail(trace, SYSTEM);
    }

    JsonNode authenticatedDetail(String trace, String system) throws Exception {
        String path = "/api/v1/traces/" + trace + "?systemKey=" + system + "&includeProcess=true";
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

    String traceJson(String trace, String spanId, long eventTime, ObjectNode... payloads) throws Exception {
        String resource = "{\"attributes\":[{\"key\":\"service.name\",\"value\":{\"stringValue\":\"" + PRODUCER + "\"}}]}";
        String scope = "{\"name\":\"" + SCOPE + "\",\"version\":\"1\"}";
        String normalEvent = "{\"name\":\"exception-test-only\",\"timeUnixNano\":\"" + (eventTime + 1_000_000L)
                + "\",\"attributes\":[{\"key\":\"exception.message\",\"value\":{\"stringValue\":\"TEST_ONLY non-process event\"}}]}";
        var processEvents = new java.util.ArrayList<String>();
        for (ObjectNode payload : payloads) {
            processEvents.add("{\"name\":\"obs.process.record.v1\",\"timeUnixNano\":\"" + eventTime
                    + "\",\"attributes\":[{\"key\":\"obs.process.payload\",\"value\":{\"stringValue\":"
                    + mapper.writeValueAsString(payload.toString()) + "}}]}");
        }
        String span = "{\"traceId\":\"" + trace + "\",\"spanId\":\"" + spanId + "\",\"parentSpanId\":\"\","
                + "\"name\":\"gen_ai.wealth.interpret.reasoning\",\"kind\":1,"
                + "\"startTimeUnixNano\":\"" + (eventTime - 1_000_000_000L) + "\","
                + "\"endTimeUnixNano\":\"" + eventTime + "\",\"status\":{\"code\":1},"
                + "\"attributes\":[{\"key\":\"gen_ai.system\",\"value\":{\"stringValue\":\"openai\"}}],"
                + "\"events\":[" + String.join(",", processEvents) + "," + normalEvent + "]}";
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
