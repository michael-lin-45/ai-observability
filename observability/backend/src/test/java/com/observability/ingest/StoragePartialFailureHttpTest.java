package com.observability.ingest;

import com.fasterxml.jackson.databind.*;
import com.observability.ObservabilityBackendApplication;
import com.observability.metrics.MetricRejectionLedger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import java.net.*;
import java.net.http.*;
import java.time.*;
import java.util.*;
import static org.assertj.core.api.Assertions.assertThat;

/** Real TCP/JSON/controller/parser/JPA/H2 failure; never touches the shared file database. */
@SpringBootTest(classes = ObservabilityBackendApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {"observability.demo.seed-systems=true",
        "spring.datasource.url=jdbc:h2:mem:sto-false;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=", "spring.jpa.hibernate.ddl-auto=none",
        "spring.sql.init.mode=never", "management.server.port=0", "observability.metrics.cache.enabled=false",
        "observability.alerts.scheduler-enabled=false", "observability.demo.seed-business-events=false",
        "observability.ingest.partial-failure-tolerant=false", "logging.level.root=WARN",
        "spring.data.redis.port=1", "spring.data.redis.timeout=5ms", "spring.data.redis.connect-timeout=5ms"
})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class StoragePartialFailureHttpTest {
    private static final String TOKEN = UUID.randomUUID().toString();
    @DynamicPropertySource static void security(DynamicPropertyRegistry registry) {
        registry.add("OBS_INGEST_TOKEN", () -> TOKEN);
        registry.add("OBS_INGEST_SYSTEMS", () -> "mbank-demo");
        registry.add("OBS_BOOTSTRAP_ADMIN_USERNAME", () -> "storage-http-admin");
        registry.add("OBS_BOOTSTRAP_ADMIN_PASSWORD", () -> "Storage-Test-" + UUID.randomUUID() + "aA1!");
    }
    @LocalServerPort int port;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired MetricRejectionLedger ledger;
    @Autowired Environment environment;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @Test void bothAliasesExposeReal999OneFailureAndReplayWithoutDuplicatingNormalRows() throws Exception {
        // Positive control for c506cde3 (OtlpParserService L988): span names > 128 bytes are safely bounded to <= 128 UTF-8 bytes and persisted.
        String truncTrace = UUID.randomUUID().toString().replace("-", "");
        String longName = "trunc-span-" + truncTrace + "x".repeat(250);
        var truncResp = post("/v1/traces", singleSpanPayload(truncTrace, longName));
        assertThat(truncResp.statusCode()).isEqualTo(200);
        String storedName = jdbc.queryForObject("select operation_name from spans where trace_id=?", String.class, truncTrace);
        assertThat(storedName).isNotNull();
        assertThat(storedName.getBytes(java.nio.charset.StandardCharsets.UTF_8).length).isLessThanOrEqualTo(128);

        // Reliably inject a single-row persistence failure at the isolated H2 spans table boundary without weakening production 128B bounding.
        jdbc.execute("alter table spans add constraint chk_test_partial_bad_span check (operation_name not like 'storage-bad-%')");
        try {
            boolean tolerant = environment.getProperty("observability.ingest.partial-failure-tolerant", Boolean.class, false);
            JsonNode firstResponse = null, firstReplay = null, firstMalformed = null, firstEmpty = null;
            for (String endpoint : List.of("/v1/traces", "/api/v1/traces")) {
                String trace = UUID.randomUUID().toString().replace("-", "");
                String badName = "storage-bad-" + trace;
                String payload = payload(trace, badName);
                var response = post(endpoint, payload);
                if (firstResponse == null) firstResponse = stableBody(response);
                else assertThat(stableBody(response)).as("alias response contract").isEqualTo(firstResponse);
                if (tolerant) {
                    assertThat(response.statusCode()).isEqualTo(200);
                    assertThat(mapper.readTree(response.body()).path("data").path("parsed").asInt()).isEqualTo(999);
                    assertThat(mapper.readTree(response.body()).path("data").path("failed").asInt()).isEqualTo(1);
                    assertThat(mapper.readTree(response.body()).path("data").path("partial").asBoolean()).isTrue();
                } else {
                    assertThat(response.statusCode()).isEqualTo(500);
                }
                assertThat(jdbc.queryForObject("select count(*) from spans where trace_id=?", Integer.class, trace)).isEqualTo(999);
                ledger.flush();
                assertThat(failures(badName)).isEqualTo(1L);
                var replay = post(endpoint, payload);
                if (firstReplay == null) firstReplay = stableBody(replay);
                else assertThat(stableBody(replay)).as("alias replay contract").isEqualTo(firstReplay);
                assertThat(jdbc.queryForObject("select count(*) from spans where trace_id=?", Integer.class, trace)).isEqualTo(999);
                if (tolerant) {
                    var data = mapper.readTree(replay.body()).path("data");
                    assertThat(replay.statusCode()).isEqualTo(200);
                    assertThat(data.path("parsed").asInt()).isZero();
                    assertThat(data.path("failed").asInt()).isEqualTo(1);
                    assertThat(data.path("partial").asBoolean()).isTrue();
                } else assertThat(replay.statusCode()).isEqualTo(500);
                ledger.flush();
                assertThat(failures(badName)).isEqualTo(2L);
                var malformed = post(endpoint, "{");
                assertThat(malformed.statusCode()).isEqualTo(400);
                if (firstMalformed == null) firstMalformed = stableBody(malformed);
                else assertThat(stableBody(malformed)).as("alias malformed contract").isEqualTo(firstMalformed);
                var empty = post(endpoint, "{\"resourceSpans\":[]}");
                if (firstEmpty == null) firstEmpty = stableBody(empty);
                else assertThat(stableBody(empty)).as("alias empty contract").isEqualTo(firstEmpty);
                assertThat(empty.statusCode()).isEqualTo(200);
                assertThat(mapper.readTree(empty.body()).path("data").path("failed").asInt()).isZero();
            }
        } finally {
            jdbc.execute("alter table spans drop constraint if exists chk_test_partial_bad_span");
        }
    }

    private JsonNode stableBody(HttpResponse<String> response) throws Exception {
        var body = (com.fasterxml.jackson.databind.node.ObjectNode) mapper.readTree(response.body());
        // Transport metadata legitimately differs between calls; no business fields removed.
        body.remove(List.of("timestamp", "path"));
        return body;
    }

    private long failures(String name) {
        String bounded = name.substring(0, Math.min(name.length(), 192));
        return jdbc.queryForObject("select count_value from obs_metric_rejection where system_key='mbank-demo' and source_metric_name=? and reason='PERSIST_FAILED'", Long.class, bounded);
    }
    private HttpResponse<String> post(String path, String body) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(60)).header("Authorization", "Bearer " + TOKEN)
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString());
    }
    private String singleSpanPayload(String trace, String name) throws Exception {
        return mapper.writeValueAsString(Map.of("resourceSpans", List.of(Map.of(
                "resource", Map.of("attributes", List.of(Map.of("key", "service.name", "value", Map.of("stringValue", "mobile-ai-bank-agent")))),
                "scopeSpans", List.of(Map.of("spans", List.of(Map.of(
                        "traceId", trace, "spanId", String.format("%016x", 1),
                        "name", name, "kind", 1,
                        "startTimeUnixNano", "1791676800000000000", "endTimeUnixNano", "1791676800010000000"))))))));
    }
    private String payload(String trace, String badName) throws Exception {
        var spans = new ArrayList<Map<String,Object>>();
        for (int i=0; i<1000; i++) spans.add(Map.of("traceId",trace,"spanId",String.format("%016x",i+1),
                "name",i==500 ? badName : "normal-"+i,"kind",1,
                "startTimeUnixNano","1791676800000000000","endTimeUnixNano","1791676800010000000"));
        return mapper.writeValueAsString(Map.of("resourceSpans",List.of(Map.of(
                "resource",Map.of("attributes",List.of(Map.of("key","service.name","value",Map.of("stringValue","mobile-ai-bank-agent")))),
                "scopeSpans",List.of(Map.of("spans",spans))))));
    }
}
