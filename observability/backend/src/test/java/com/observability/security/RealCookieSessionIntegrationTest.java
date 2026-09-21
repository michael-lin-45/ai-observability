package com.observability.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.ObservabilityBackendApplication;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(classes = ObservabilityBackendApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "spring.jpa.hibernate.ddl-auto=none",
                "spring.sql.init.mode=never",
                "observability.demo.seed-business-events=false",
                "observability.alerts.scheduler-enabled=false",
                "observability.metrics.cache.enabled=false",
                "spring.task.scheduling.enabled=false"
        })
class RealCookieSessionIntegrationTest {

    private static final String BOOTSTRAP_USERNAME = "e2e-cookie-admin-" + UUID.randomUUID();
    private static final String BOOTSTRAP_PASSWORD = randomPassword();

    @DynamicPropertySource
    static void dynamicProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> "jdbc:h2:mem:task2-cookie-" + UUID.randomUUID()
                + ";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE");
        registry.add("spring.datasource.username", () -> "sa");
        registry.add("spring.datasource.password", () -> "");
        registry.add("OBS_BOOTSTRAP_ADMIN_USERNAME", () -> BOOTSTRAP_USERNAME);
        registry.add("OBS_BOOTSTRAP_ADMIN_PASSWORD", () -> BOOTSTRAP_PASSWORD);
        registry.add("server.address", () -> "127.0.0.1");
    }

    @LocalServerPort
    private int applicationPort;

    @Autowired
    private ObjectMapper objectMapper;

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    @Test
    @DisplayName("real servlet responses expose safe cookie attributes and auth no-store/replay behavior")
    void realCookieAndAuthResponseContract() throws Exception {
        HttpResponse<String> csrf = get("/api/v1/auth/csrf", null);
        assertThat(csrf.statusCode()).isEqualTo(200);
        assertThat(csrf.headers().firstValue("Cache-Control").orElse(""))
                .contains("no-store");
        String csrfToken = objectMapper.readTree(csrf.body()).path("data").path("token").asText();
        String csrfCookie = findCookie(csrf, "XSRF-TOKEN");

        HttpResponse<String> login = postForm("/api/v1/auth/login",
                "username=" + encode(BOOTSTRAP_USERNAME) + "&password=" + encode(BOOTSTRAP_PASSWORD),
                csrfCookie, csrfToken);
        assertThat(login.statusCode()).isEqualTo(200);
        assertThat(login.headers().firstValue("Cache-Control").orElse(""))
                .contains("no-store");
        String sessionCookie = findCookie(login, "OBSSESSION");
        assertThat(findSetCookie(login, "OBSSESSION")).contains("Path=/", "HttpOnly", "SameSite=Lax")
                .doesNotContain("Secure");

        assertThat(get("/api/v1/auth/me", sessionCookie).statusCode()).isEqualTo(200);

        HttpResponse<String> logout = post("/api/v1/auth/logout", sessionCookie + "; " + csrfCookie,
                csrfToken);
        assertThat(logout.statusCode()).isEqualTo(200);
        assertThat(logout.headers().firstValue("Cache-Control").orElse(""))
                .contains("no-store");
        assertThat(get("/api/v1/auth/me", sessionCookie).statusCode()).isEqualTo(401);
        assertThat(post("/api/v1/auth/logout", sessionCookie + "; " + csrfCookie, csrfToken)
                .statusCode()).isIn(401, 403);
    }

    private HttpResponse<String> get(String path, String cookie) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(applicationUri(path))
                .timeout(Duration.ofSeconds(5))
                .GET();
        if (cookie != null) {
            request.header("Cookie", cookie);
        }
        return httpClient.send(request.build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private HttpResponse<String> post(String path, String cookie, String csrfToken) throws Exception {
        return httpClient.send(HttpRequest.newBuilder(applicationUri(path))
                        .timeout(Duration.ofSeconds(5))
                        .header("Cookie", cookie)
                        .header("X-XSRF-TOKEN", csrfToken)
                        .POST(HttpRequest.BodyPublishers.noBody())
                        .build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private HttpResponse<String> postForm(String path, String form, String cookie, String csrfToken)
            throws Exception {
        return httpClient.send(HttpRequest.newBuilder(applicationUri(path))
                        .timeout(Duration.ofSeconds(5))
                        .header("Content-Type", "application/x-www-form-urlencoded")
                        .header("Cookie", cookie)
                        .header("X-XSRF-TOKEN", csrfToken)
                        .POST(HttpRequest.BodyPublishers.ofString(form))
                        .build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private URI applicationUri(String path) {
        return URI.create("http://127.0.0.1:" + applicationPort + path);
    }

    private static String findCookie(HttpResponse<?> response, String name) {
        return findSetCookie(response, name).split(";", 2)[0];
    }

    private static String findSetCookie(HttpResponse<?> response, String name) {
        return response.headers().allValues("Set-Cookie").stream()
                .filter(value -> value.startsWith(name + "="))
                .findFirst()
                .orElseThrow();
    }

    private static String encode(String value) {
        return java.net.URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static String randomPassword() {
        return "P" + UUID.randomUUID().toString().replace("-", "") + "a9!";
    }
}
