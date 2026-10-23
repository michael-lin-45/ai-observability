package com.observability.session;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.ObservabilityBackendApplication;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.assertj.core.api.Assertions.assertThat;

/** Real HTTP and two fully closed/opened applications, never the shared durable database. */
class SessionBusinessResultHttpFileRestartTest {
    @TempDir Path scratch;
    private final String token = UUID.randomUUID().toString();
    private final String adminPassword = "Fixture-" + UUID.randomUUID() + "!aA1";
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    @Test void canonicalFactsAndConflictSurviveFileDatabaseAndApplicationRestart() throws Exception {
        String url = "jdbc:h2:file:" + scratch.resolve("owned-http").toString().replace('\\', '/')
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE";
        String frozen;
        try (var first = start(url)) {
            var jdbc = first.getBean(JdbcTemplate.class);
            jdbc.update("INSERT INTO obs_system_producer(producer,system_key,created_at) VALUES (?,?,CURRENT_TIMESTAMP)",
                    "http-file-owner", "jiuwenclaw");
            assertThat(post(first, event("http-file-owner", 100), token).statusCode()).isEqualTo(202);
            frozen = projection(jdbc);
            assertThat(frozen).contains("\"code_source\":\"TOOL_STATUS\"", "\"scope\":\"DEMO\"");
            assertThat(jdbc.queryForObject("SELECT system_key FROM session_fact_events", String.class))
                    .isEqualTo("jiuwenclaw");
        }
        assertThat(scratch.resolve("owned-http.mv.db")).exists();
        try (var second = start(url)) {
            var jdbc = second.getBean(JdbcTemplate.class);
            assertThat(projection(jdbc)).isEqualTo(frozen);
            var duplicate = post(second, event("http-file-owner", 100.0), token);
            assertThat(duplicate.statusCode()).isEqualTo(200);
            assertThat(post(second, event("http-file-owner", 200), token).statusCode()).isEqualTo(409);
            assertThat(post(second, event("http-file-owner", 100), "invalid-owned-token").statusCode()).isEqualTo(401);
            assertThat(post(second, event("unregistered-http-owner", 100), token).statusCode()).isEqualTo(400);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM session_fact_events", Long.class)).isEqualTo(1L);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM sessions WHERE system_key='UNKNOWN'", Long.class)).isZero();
            assertThat(projection(jdbc)).isEqualTo(frozen);
        }
    }

    private ServletWebServerApplicationContext start(String url) {
        return (ServletWebServerApplicationContext) new SpringApplicationBuilder(ObservabilityBackendApplication.class)
                .initializers(app -> app.getEnvironment().getPropertySources().addFirst(
                        new org.springframework.core.env.MapPropertySource("owned-http-credentials",
                                Map.of("OBS_INGEST_TOKEN", token, "OBS_BOOTSTRAP_ADMIN_USERNAME", "http-file-test-admin",
                                        "OBS_BOOTSTRAP_ADMIN_PASSWORD", adminPassword))))
                .run("--server.port=0", "--server.address=127.0.0.1", "--management.server.port=0",
                        "--spring.datasource.url=" + url, "--spring.jpa.hibernate.ddl-auto=none",
                        "--spring.sql.init.mode=never", "--observability.alerts.scheduler-enabled=false",
                        "--observability.metrics.cache.enabled=false");
    }

    private HttpResponse<String> post(ServletWebServerApplicationContext app, SessionEventIngestRequest event,
            String credential) throws Exception {
        byte[] body = app.getBean(ObjectMapper.class).writeValueAsBytes(event);
        return http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + app.getWebServer().getPort()
                        + "/api/v1/sessions/events"))
                .timeout(Duration.ofSeconds(20)).header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + credential).POST(HttpRequest.BodyPublishers.ofByteArray(body))
                .build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String projection(JdbcTemplate jdbc) {
        return jdbc.queryForObject("SELECT safe_projection_json FROM session_fact_events", String.class);
    }

    private static SessionEventIngestRequest event(String producer, Number balance) {
        Map<String,Object> operation = Map.of("operation_id", "op-http", "tool_call_id", "call-http", "attempt", 1,
                "tool_name", "query_balance", "outcome", "COMPLETED", "result_code", "COMPLETED",
                "code_source", "TOOL_STATUS", "receipt_kind", "DEMO_QUERY_RESULT",
                "receipt", Map.of("balance", balance, "currency", "CNY"));
        return new SessionEventIngestRequest("1.1", "a".repeat(64), "TURN_COMPLETED",
                Instant.parse("2026-10-23T01:00:00Z"), producer, "http-file-session", "http-file-turn", 1,
                null, null, null, null, "COMPLETED", null,
                Map.of("business_result_state", "AVAILABLE", "business_result", Map.of("schema_version", "1",
                        "scope", "DEMO", "summary", "COMPLETED", "operations", List.of(operation))));
    }
}
