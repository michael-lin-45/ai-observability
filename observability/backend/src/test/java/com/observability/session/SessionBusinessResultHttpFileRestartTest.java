package com.observability.session;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.ObservabilityBackendApplication;
import com.observability.model.AuthUser;
import com.observability.model.ObsUserSystemScope;
import com.observability.repository.AuthRoleRepository;
import com.observability.repository.AuthUserRepository;
import com.observability.repository.UserSystemScopeRepository;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import static org.assertj.core.api.Assertions.assertThat;

/** Real HTTP and two fully closed/opened applications, never the shared durable database. */
class SessionBusinessResultHttpFileRestartTest {
    @TempDir Path scratch;
    private final String token = UUID.randomUUID().toString();
    private final String adminPassword = "Fixture-" + UUID.randomUUID() + "!aA1";
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private final ObjectMapper json = new ObjectMapper();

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

    @Test void productExplanationReceiptPersistsAndRespectsAuthorizedReadback() throws Exception {
        String url = "jdbc:h2:file:" + scratch.resolve("owned-product-explanation")
                .toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE";
        String system = "mobile-bank-jiuwen-java";
        String producer = "http-product-explanation-owner";
        String sessionId = "http-product-explanation-session";
        String turnId = "http-product-explanation-turn";
        try (var app = start(url)) {
            var jdbc = app.getBean(JdbcTemplate.class);
            jdbc.update("MERGE INTO obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) KEY(system_key) VALUES (?,?,'ACTIVE','openjiuwen','[]',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",
                    system, "Owned Jiuwen bank");
            jdbc.update("INSERT INTO obs_system_producer(producer,system_key,created_at) VALUES (?,?,CURRENT_TIMESTAMP)",
                    producer, system);
            createViewer(app, "product-explanation-viewer", true, system);
            createViewer(app, "product-explanation-denied", false, system);

            var accepted = post(app, explanationEvent(producer, sessionId, turnId), token);
            assertThat(accepted.statusCode()).isEqualTo(202);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM session_fact_events WHERE producer=?",
                    Long.class, producer)).isEqualTo(1L);
            var stored = json.readTree(projectionFor(jdbc, producer))
                    .path("business_result").path("operations").get(0);
            assertThat(stored.path("receipt_kind").asText()).isEqualTo("DEMO_PRODUCT_EXPLANATION_RESULT_V1");
            assertThat(stored.path("receipt").path("product_code").asText()).isEqualTo("P-ALPHA");
            assertThat(stored.path("receipt").path("document_id").asText()).isEqualTo("DOC-V1");
            assertThat(stored.path("receipt").path("source_version").asText()).isEqualTo("2026.11");

            var authorized = login(app, "product-explanation-viewer");
            var denied = login(app, "product-explanation-denied");
            String path = "/api/v1/sessions/" + sessionId + "?systemKey=" + system + "&producer=" + producer;
            var response = authorized.send(HttpRequest.newBuilder(URI.create(
                            "http://127.0.0.1:" + app.getWebServer().getPort() + path))
                    .GET().build(), HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(200);
            var detail = json.readTree(response.body()).path("data");
            assertThat(detail.path("sessionId").asText()).isEqualTo(sessionId);
            assertThat(detail.path("systemKey").asText()).isEqualTo(system);
            assertThat(detail.path("producer").asText()).isEqualTo(producer);
            assertThat(detail.path("turns")).hasSize(1);
            var turn = detail.path("turns").get(0);
            assertThat(turn.path("turnId").asText()).isEqualTo(turnId);
            assertThat(turn.path("businessResultState").asText()).isEqualTo("AVAILABLE");
            var operation = turn.path("businessResult").path("operations").get(0);
            assertThat(operation.path("toolName").asText()).isEqualTo("shared_product_knowledge");
            assertThat(operation.path("outcome").asText()).isEqualTo("COMPLETED");
            assertThat(operation.path("codeSource").asText()).isEqualTo("TOOL_STATUS");
            assertThat(operation.path("receiptKind").asText()).isEqualTo("DEMO_PRODUCT_EXPLANATION_RESULT_V1");
            assertThat(operation.path("receipt").path("product_code").asText()).isEqualTo("P-ALPHA");
            assertThat(operation.path("receipt").path("document_id").asText()).isEqualTo("DOC-V1");
            assertThat(operation.path("receipt").path("source_version").asText()).isEqualTo("2026.11");

            var foreign = denied.send(HttpRequest.newBuilder(URI.create(
                            "http://127.0.0.1:" + app.getWebServer().getPort() + path))
                    .GET().build(), HttpResponse.BodyHandlers.ofString());
            assertThat(foreign.statusCode()).isEqualTo(404);
            assertThat(foreign.body()).doesNotContain("P-ALPHA", "DOC-V1", "2026.11");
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

    private void createViewer(ServletWebServerApplicationContext app, String username, boolean grant, String system) {
        var roles = app.getBean(AuthRoleRepository.class);
        var users = app.getBean(AuthUserRepository.class);
        var user = users.saveAndFlush(AuthUser.builder().username(username).displayName("owned viewer")
                .passwordHash(app.getBean(PasswordEncoder.class).encode(adminPassword)).enabled(true)
                .mustChangePassword(false).authVersion(0).failedAttempts(0).createdAt(Instant.now())
                .updatedAt(Instant.now()).roles(Set.of(roles.findByCode("VIEWER").orElseThrow())).build());
        if (grant) {
            app.getBean(UserSystemScopeRepository.class).saveAndFlush(ObsUserSystemScope.builder()
                    .userId(user.getId()).systemKey(system).createdAt(Instant.now())
                    .grantedBy("owned test").build());
        }
    }

    private HttpClient login(ServletWebServerApplicationContext app, String username) throws Exception {
        var client = HttpClient.newBuilder().cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build();
        String base = "http://127.0.0.1:" + app.getWebServer().getPort();
        var csrf = client.send(HttpRequest.newBuilder(URI.create(base + "/api/v1/auth/csrf"))
                .GET().build(), HttpResponse.BodyHandlers.ofString());
        String csrfToken = json.readTree(csrf.body()).path("data").path("token").asText();
        var response = client.send(HttpRequest.newBuilder(URI.create(base + "/api/v1/auth/login"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("X-XSRF-TOKEN", csrfToken)
                .POST(HttpRequest.BodyPublishers.ofString("username=" + username + "&password="
                        + URLEncoder.encode(adminPassword, StandardCharsets.UTF_8)))
                .build(), HttpResponse.BodyHandlers.ofString());
        assertThat(csrf.statusCode()).isEqualTo(200);
        assertThat(response.statusCode()).isEqualTo(200);
        return client;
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

    private static SessionEventIngestRequest explanationEvent(String producer, String sessionId, String turnId) {
        Map<String, Object> operation = Map.of("operation_id", "op-explanation-http",
                "tool_call_id", "call-explanation-http", "attempt", 1,
                "tool_name", "shared_product_knowledge", "outcome", "COMPLETED",
                "result_code", "COMPLETED", "code_source", "TOOL_STATUS",
                "receipt_kind", "DEMO_PRODUCT_EXPLANATION_RESULT_V1",
                "receipt", Map.of("product_code", "P-ALPHA", "document_id", "DOC-V1", "source_version", "2026.11"));
        return new SessionEventIngestRequest("1.1", "b".repeat(64), "TURN_COMPLETED",
                Instant.parse("2026-11-26T01:00:00Z"), producer, sessionId, turnId, 1,
                null, null, null, null, "COMPLETED", null,
                Map.of("business_result_state", "AVAILABLE", "business_result", Map.of(
                        "schema_version", "1", "scope", "DEMO", "summary", "COMPLETED",
                        "operations", List.of(operation))));
    }

    private static String projectionFor(JdbcTemplate jdbc, String producer) {
        return jdbc.queryForObject("SELECT safe_projection_json FROM session_fact_events WHERE producer=?",
                String.class, producer);
    }
}
