package com.observability.security;

import com.observability.ObservabilityBackendApplication;
import com.observability.metrics.MetricAggregationTemporality;
import com.observability.metrics.MetricDataStatus;
import com.observability.metrics.MetricInstrument;
import com.observability.model.MetricFact;
import com.observability.model.Session;
import com.observability.model.SpanEntity;
import com.observability.repository.MetricFactRepository;
import com.observability.repository.SessionRepository;
import com.observability.repository.SpanRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.http.MediaType;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.Arrays;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Runtime configuration and persistence continuity guards for Task 2. */
@SpringBootTest(classes = ObservabilityBackendApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.MOCK,
        properties = {
                "spring.datasource.url=jdbc:h2:mem:task2-runtime;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
                "spring.datasource.username=sa",
                "spring.datasource.password=",
                "spring.jpa.hibernate.ddl-auto=none",
                "spring.sql.init.mode=never",
                "observability.demo.seed-business-events=false",
                "observability.alerts.scheduler-enabled=false",
                "observability.metrics.cache.enabled=false",
                "spring.task.scheduling.enabled=false"
        })
@AutoConfigureMockMvc
class RuntimeSurfaceSecurityTest {

    private static final String BOOTSTRAP_USERNAME = "e2e-auth-runtime-" + UUID.randomUUID();
    private static final String BOOTSTRAP_PASSWORD = randomPassword();

    @DynamicPropertySource
    static void dynamicSecurityProperties(DynamicPropertyRegistry registry) {
        registry.add("OBS_BOOTSTRAP_ADMIN_USERNAME", () -> BOOTSTRAP_USERNAME);
        registry.add("OBS_BOOTSTRAP_ADMIN_PASSWORD", () -> BOOTSTRAP_PASSWORD);
    }

    @Autowired
    private Environment environment;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private MetricFactRepository metricFactRepository;

    @Autowired
    private SessionRepository sessionRepository;

    @Autowired
    private SpanRepository spanRepository;

    @Test
    @DisplayName("H2 console is disabled while the H2/JPA business data source remains usable")
    void h2ConsoleDisabledAndJpaRepositoriesContinueWorking() throws Exception {
        assertThat(environment.getProperty("spring.h2.console.enabled", Boolean.class)).isFalse();
        MockHttpServletResponse console = mockMvc.perform(get("/h2-console"))
                .andReturn().getResponse();
        assertThat(console.getStatus()).isIn(401, 404);
        assertThat(console.getContentAsString())
                .doesNotContainIgnoringCase("h2 console", "jdbc:h2", "jdbc url", "database");

        Instant now = Instant.now();
        MetricFact metric = new MetricFact();
        metric.setFingerprint("task2-runtime-metric-" + now.toEpochMilli());
        metric.setMetricId("RUN-001");
        metric.setCanonicalName("ai.agent.turn.client.duration");
        metric.setWindowStart(now.minusSeconds(60));
        metric.setWindowEnd(now);
        metric.setAggWindow("1m");
        metric.setValue(42.0);
        metric.setSampleCount(1.0);
        metric.setSampleSum(42.0);
        metric.setInstrument(MetricInstrument.DISTRIBUTION_SUMMARY);
        metric.setTemporality(MetricAggregationTemporality.DELTA);
        metric.setSource("task2-test");
        metric.setStatus(MetricDataStatus.FRESH);
        metric.setObservedAt(now);
        metric.setIngestedAt(now);
        metricFactRepository.saveAndFlush(metric);
        assertThat(metricFactRepository.findByMetricIdAndWindowEndBetweenOrderByWindowEndAsc(
                "RUN-001", now.minusSeconds(120), now.plusSeconds(1))).hasSize(1);

        Session session = Session.builder()
                .sessionId("task2-runtime-session-" + now.toEpochMilli())
                .userId("task2-user")
                .channel("web")
                .startTime(now.minusSeconds(5))
                .status("COMPLETED")
                .build();
        sessionRepository.saveAndFlush(session);
        assertThat(sessionRepository.findBySessionId(session.getSessionId())).isPresent();

        SpanEntity span = new SpanEntity();
        span.setTraceId("task2-runtime-trace-" + now.toEpochMilli());
        span.setSpanId("task2-runtime-span");
        span.setServiceName("task2-test");
        span.setOperationName("GET /task2-runtime");
        span.setKind("SERVER");
        span.setStartTime(now.minusSeconds(2));
        span.setEndTime(now);
        span.setStatusCode("OK");
        span.setAttributes("{}");
        spanRepository.saveAndFlush(span);
        assertThat(spanRepository.findByTraceIdOrderByStartTimeAsc(span.getTraceId())).hasSize(1);
    }

    @Test
    @DisplayName("9090 health is anonymous and returns only the minimal UP status")
    void healthIsMinimalAndAnonymous() throws Exception {
        MockHttpServletResponse response = mockMvc.perform(get("/health"))
                .andExpect(status().isOk())
                .andReturn().getResponse();
        JsonNode body = objectMapper.readTree(response.getContentAsString());
        assertThat(body.path("code").asInt()).isZero();
        assertThat(body.path("data").path("status").asText()).isEqualTo("UP");
        assertThat(body.path("data").fieldNames()).toIterable()
                .containsExactly("status");
        assertThat(response.getContentType()).contains(MediaType.APPLICATION_JSON_VALUE);
    }

    @Test
    @DisplayName("runtime configuration keeps 9090 public health and moves actuator to loopback 9092")
    void managementSurfaceContractIsExplicit() {
        assertThat(environment.getProperty("server.port")).isEqualTo("9090");
        assertThat(environment.getProperty("server.address")).isEqualTo("127.0.0.1");
        assertThat(environment.getProperty("management.server.address")).isEqualTo("127.0.0.1");
        assertThat(environment.getProperty("management.server.port")).isEqualTo("9092");
        assertThat(environment.getProperty("management.endpoint.health.show-details"))
                .isEqualTo("when-authorized");
        Set<String> exposed = Set.of(environment.getProperty("management.endpoints.web.exposure.include", "")
                .split(","));
        assertThat(exposed).containsExactlyInAnyOrder("health", "info", "metrics");
        assertThat(environment.getProperty("management.server.ssl.enabled", Boolean.class, false)).isFalse();
    }

    @Test
    @DisplayName("browser session cookie and timeout are explicitly bounded")
    void sessionCookieContractIsExplicit() {
        assertThat(environment.getProperty("server.servlet.session.cookie.name")).isEqualTo("OBSSESSION");
        assertThat(environment.getProperty("server.servlet.session.cookie.http-only", Boolean.class)).isTrue();
        assertThat(environment.getProperty("server.servlet.session.cookie.same-site")).isEqualTo("lax");
        assertThat(environment.getProperty("server.servlet.session.cookie.path")).isEqualTo("/");
        assertThat(environment.getProperty("server.servlet.session.cookie.secure", Boolean.class)).isFalse();
        assertThat(environment.getProperty("server.servlet.session.timeout")).isEqualTo("30m");
        assertThat(environment.getProperty("OBS_SESSION_COOKIE_SECURE")).isNull();
    }

    @Test
    @DisplayName("management diagnostics use independent operations credentials and fail closed when absent")
    void independentOperationsCredentialsAreConfigured() {
        assertThat(environment.getProperty("OBS_ACTUATOR_USERNAME")).isNull();
        assertThat(environment.getProperty("OBS_ACTUATOR_PASSWORD")).isNull();
        assertThat(environment.getProperty("management.security.username")).isBlank();
        assertThat(environment.getProperty("management.security.password")).isBlank();
    }

    private static String randomPassword() {
        return "P" + UUID.randomUUID().toString().replace("-", "") + "a9!";
    }
}
