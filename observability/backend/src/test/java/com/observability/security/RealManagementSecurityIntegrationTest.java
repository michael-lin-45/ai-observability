package com.observability.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.ObservabilityBackendApplication;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.env.Environment;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@SpringBootTest(classes = ObservabilityBackendApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "spring.jpa.hibernate.ddl-auto=none",
                "spring.sql.init.mode=never",
                "observability.demo.seed-business-events=false",
                "observability.alerts.scheduler-enabled=false",
                "observability.metrics.cache.enabled=false",
                "spring.task.scheduling.enabled=false",
                "management.server.port=0",
                "management.server.address=127.0.0.1"
        })
class RealManagementSecurityIntegrationTest {

    private static final String BOOTSTRAP_USERNAME = "e2e-http-admin-" + UUID.randomUUID();
    private static final String BOOTSTRAP_PASSWORD = randomPassword();
    private static final String OPERATIONS_USERNAME = "e2e-ops-" + UUID.randomUUID();
    private static final String OPERATIONS_PASSWORD = randomPassword();

    @DynamicPropertySource
    static void dynamicProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> "jdbc:h2:mem:task2-http-" + UUID.randomUUID()
                + ";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE");
        registry.add("spring.datasource.username", () -> "sa");
        registry.add("spring.datasource.password", () -> "");
        registry.add("OBS_BOOTSTRAP_ADMIN_USERNAME", () -> BOOTSTRAP_USERNAME);
        registry.add("OBS_BOOTSTRAP_ADMIN_PASSWORD", () -> BOOTSTRAP_PASSWORD);
        registry.add("OBS_ACTUATOR_USERNAME", () -> OPERATIONS_USERNAME);
        registry.add("OBS_ACTUATOR_PASSWORD", () -> OPERATIONS_PASSWORD);
        registry.add("server.address", () -> "127.0.0.1");
    }

    @LocalServerPort
    private int applicationPort;

    @LocalManagementPort
    private int managementPort;

    @Autowired
    private Environment environment;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private OperationsBasicAuthenticationProvider operationsProvider;

    @SpyBean
    private DatabaseUserDetailsService userDetailsService;

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    @Test
    @DisplayName("the actual loopback management socket separates health, diagnostics, and browser sessions")
    void managementSocketEnforcesIndependentOperationsAuthentication() throws Exception {
        assertThat(environment.getProperty("management.server.address")).isEqualTo("127.0.0.1");
        assertThat(managementPort).isGreaterThan(0);

        HttpResponse<String> health = getManagement("/actuator/health", null, null);
        assertThat(health.statusCode()).isEqualTo(200);
        assertThat(health.body()).contains("\"status\"").doesNotContain("components", "details");

        assertThat(getManagement("/actuator/info", null, null).statusCode()).isEqualTo(401);
        assertThat(getManagement("/actuator/metrics", null, null).statusCode()).isEqualTo(401);
        assertThat(getManagement("/actuator/info", basic("wrong", randomPassword()), null).statusCode())
                .isEqualTo(401);
        assertThat(getManagement("/actuator/info", basic(OPERATIONS_USERNAME, OPERATIONS_PASSWORD), null)
                .statusCode()).isEqualTo(200);
        assertThat(getManagement("/actuator/metrics", basic(OPERATIONS_USERNAME, OPERATIONS_PASSWORD), null)
                .statusCode()).isEqualTo(200);

        String browserSession = loginAndReadSessionCookie();
        assertThat(getManagement("/actuator/info", null, browserSession).statusCode()).isEqualTo(401);
    }

    @Test
    @DisplayName("operations Basic never falls through to the interactive user store")
    void operationsProbeDoesNotTouchBrowserAccounts() throws Exception {
        // 9092 上的凭据试探不能顺手消耗浏览器账号的失败计数：共享默认 manager 时，
        // 运维 provider 抛 BadCredentials 后 ProviderManager 会继续问下一个
        // （自动装配的 DaoAuthenticationProvider），等于把 9092 变成锁号的另一条入口。
        HttpResponse<String> denied = getManagement("/actuator/info",
                basic("e2e-ops-nobody", randomPassword()), null);
        // 浏览器会话打诊断端点：同样只该被运维 provider 拒绝，不该去查交互账号
        HttpResponse<String> browserSession = getManagement("/actuator/info", null,
                "OBSSESSION=nonsense-session");
        assertThat(denied.statusCode()).isEqualTo(401);
        assertThat(browserSession.statusCode()).isEqualTo(401);
        verify(userDetailsService, never()).loadUserByUsername(anyString());
    }

    @Test
    @DisplayName("an operations provider with empty credentials fails closed")
    void emptyOperationsProviderFailsClosed() {
        OperationsBasicAuthenticationProvider empty =
                new OperationsBasicAuthenticationProvider("", "");
        assertThatThrownBy(() -> empty.authenticate(
                new UsernamePasswordAuthenticationToken("user", randomPassword())))
                .isInstanceOf(BadCredentialsException.class);
        assertThatThrownBy(() -> operationsProvider.authenticate(
                new UsernamePasswordAuthenticationToken("user", randomPassword())))
                .isInstanceOf(BadCredentialsException.class)
                .withFailMessage("the dynamically configured provider must not accept arbitrary credentials");
    }

    @Test
    @DisplayName("AUTH-CFG-003: 匿名打到业务端口的 /health 只给总体状态，不给依赖细节")
    void anonymousHealthProbeOnTheBusinessPortStaysSummaryOnly() throws Exception {
        HttpResponse<String> health = httpClient.send(
                HttpRequest.newBuilder(applicationUri("/health")).timeout(Duration.ofSeconds(5))
                        .GET().build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));

        assertThat(health.statusCode()).isEqualTo(200);
        JsonNode body = objectMapper.readTree(health.body());
        assertThat(body.path("data").path("status").asText()).isNotBlank();
        // 细节会告诉外部探测者"哪一层依赖挂了"，业务端口一律不给
        String lower = health.body().toLowerCase();
        for (String leak : List.of("datasource", "redis", "diskspace", "disk_free",
                "version", "trace", "exception", "\"details\"")) {
            assertThat(lower).as("业务端口 health 泄露了 " + leak).doesNotContain(leak);
        }
    }

    private HttpResponse<String> getManagement(String path, String authorization, String sessionCookie)
            throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(managementUri(path))
                .timeout(Duration.ofSeconds(5))
                .GET();
        if (authorization != null) {
            request.header("Authorization", authorization);
        }
        if (sessionCookie != null) {
            request.header("Cookie", sessionCookie);
        }
        return httpClient.send(request.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private String loginAndReadSessionCookie() throws Exception {
        HttpResponse<String> csrf = httpClient.send(
                HttpRequest.newBuilder(applicationUri("/api/v1/auth/csrf")).GET().build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        JsonNode data = objectMapper.readTree(csrf.body()).path("data");
        String token = data.path("token").asText();
        String csrfCookie = findCookie(csrf, "XSRF-TOKEN");
        String form = "username=" + encode(BOOTSTRAP_USERNAME)
                + "&password=" + encode(BOOTSTRAP_PASSWORD);
        HttpRequest login = HttpRequest.newBuilder(applicationUri("/api/v1/auth/login"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Cookie", csrfCookie)
                .header("X-XSRF-TOKEN", token)
                .POST(HttpRequest.BodyPublishers.ofString(form))
                .build();
        HttpResponse<String> response = httpClient.send(login,
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        assertThat(response.statusCode()).isEqualTo(200);
        return findCookie(response, "OBSSESSION");
    }

    private URI applicationUri(String path) {
        return URI.create("http://127.0.0.1:" + applicationPort + path);
    }

    private URI managementUri(String path) {
        return URI.create("http://127.0.0.1:" + managementPort + path);
    }

    private static String basic(String username, String password) {
        String value = username + ":" + password;
        return "Basic " + Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    private static String findCookie(HttpResponse<?> response, String name) {
        return response.headers().allValues("Set-Cookie").stream()
                .map(value -> value.substring(0, value.indexOf(';') < 0 ? value.length() : value.indexOf(';')))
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
