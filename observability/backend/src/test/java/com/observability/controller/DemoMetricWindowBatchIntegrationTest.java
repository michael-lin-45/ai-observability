package com.observability.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.observability.ObservabilityBackendApplication;
import com.observability.metrics.BackendMetricCatalog;
import com.observability.metrics.MetricAggregationTemporality;
import com.observability.metrics.MetricDataStatus;
import com.observability.metrics.MetricIngestResult;
import com.observability.metrics.MetricInstrument;
import com.observability.metrics.MetricObservation;
import com.observability.metrics.SqlMetricQueryAdapter;
import com.observability.model.AuthUser;
import com.observability.model.ObsUserSystemScope;
import com.observability.repository.AuthRoleRepository;
import com.observability.repository.AuthUserRepository;
import com.observability.repository.MetricFactRepository;
import com.observability.repository.UserSystemScopeRepository;
import com.observability.support.MockMvcWithoutNonBlockingTransport;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(classes = ObservabilityBackendApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.MOCK,
        properties = {"observability.demo.seed-systems=true",
                "spring.jpa.hibernate.ddl-auto=none",
                "spring.sql.init.mode=never",
                "spring.data.redis.host=127.0.0.1",
                "spring.data.redis.port=1",
                "observability.metrics.query-source=sql",
                "observability.metrics.cache.enabled=false",
                "observability.metrics.demo-window-7d.enabled=true",
                "observability.alerts.scheduler-enabled=false",
                "observability.demo.seed-business-events=false"
        })
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Import(MockMvcWithoutNonBlockingTransport.class)
class DemoMetricWindowBatchIntegrationTest {

    private static final String SYSTEM_A = "mbank-demo";
    private static final String SYSTEM_B = "mobile-bank-jiuwen-java";
    private static final String METRIC = "RUN-011";
    private static final String BATCH = "/api/v1/metrics/query/batch";
    private static final String DATABASE = "jdbc:h2:mem:demo-window-" + UUID.randomUUID()
            + ";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE";

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper json;
    @Autowired private AuthUserRepository users;
    @Autowired private AuthRoleRepository roles;
    @Autowired private UserSystemScopeRepository scopes;
    @Autowired private PasswordEncoder encoder;
    @Autowired private BackendMetricCatalog catalog;
    @Autowired private SqlMetricQueryAdapter sql;
    @Autowired private MetricFactRepository facts;

    @DynamicPropertySource
    static void dynamicProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> DATABASE);
        registry.add("spring.datasource.username", () -> "sa");
        registry.add("spring.datasource.password", () -> "");
        registry.add("OBS_BOOTSTRAP_ADMIN_USERNAME", () -> "week-bootstrap-" + UUID.randomUUID());
        registry.add("OBS_BOOTSTRAP_ADMIN_PASSWORD", () -> "P@" + UUID.randomUUID() + "!9");
    }

    @Test
    void optedInWeekReturnsRealScopedStaleFactsAndPreservesExistingQueryContracts() throws Exception {
        MockHttpSession viewerA = loginViewer(SYSTEM_A);
        MockHttpSession viewerB = loginViewer(SYSTEM_B);
        assertThat(body(mvc.perform(get("/api/v1/auth/me").session(viewerA))
                .andExpect(status().isOk()).andReturn()).at("/data/featureFlags/demoMetricWindow7d").asBoolean())
                .isTrue();

        Instant to = Instant.ofEpochSecond(Instant.now().getEpochSecond() / 300 * 300);
        Instant from = to.minus(Duration.ofDays(7));
        Instant historical = to.minus(Duration.ofDays(2));
        ingestTokenFact(SYSTEM_A, historical, 7.0);
        ingestTokenFact(SYSTEM_B, historical, 700.0);
        long persistedFacts = facts.count();

        ObjectNode weekly = request(List.of(METRIC, "RUN-026", "GOV-016"), from, to);
        weekly.put("displayWindow", "DEMO_7D");
        JsonNode resultA = body(mvc.perform(batch(viewerA, weekly)).andExpect(status().isOk()).andReturn());
        JsonNode resultB = body(mvc.perform(batch(viewerB, weekly)).andExpect(status().isOk()).andReturn());
        assertHistoricalPoint(resultA, SYSTEM_A, historical, 7.0);
        assertHistoricalPoint(resultB, SYSTEM_B, historical, 700.0);
        assertThat(resultA.at("/data/GOV-016/status").asText()).isEqualTo("WAITING_EXTERNAL");
        assertThat(resultA.at("/data/RUN-026/status").asText()).isEqualTo("WAITING_SOURCE");
        assertThat(resultA.at("/data/RUN-026/points").isEmpty()).isTrue();
        assertThat(resultA.at("/data/GOV-016/points").isEmpty()).isTrue();

        weekly.put("systemKey", SYSTEM_B);
        mvc.perform(batch(viewerA, weekly)).andExpect(status().isForbidden());

        JsonNode unmarked = body(mvc.perform(batch(viewerA, request(List.of(METRIC), from, to)))
                .andExpect(status().isOk()).andReturn());
        assertThat(unmarked.path("code").asInt()).isZero();
        JsonNode single = body(mvc.perform(get("/api/v1/metrics/query").session(viewerA)
                        .param("metricId", METRIC).param("from", from.toString()).param("to", to.toString())
                        .param("displayWindow", "DEMO_7D"))
                .andExpect(status().isOk()).andReturn());
        assertThat(single.path("code").asInt()).isEqualTo(400);
        var regular = request(List.of(METRIC), to.minus(Duration.ofHours(24)), to);
        JsonNode normal = body(mvc.perform(batch(viewerA, regular)).andExpect(status().isOk()).andReturn());
        assertThat(normal.path("code").asInt()).isZero();
        assertThat(normal.at("/data/" + METRIC + "/window").asText()).isEqualTo("5m");
        assertThat(normal.at("/data/" + METRIC + "/status").asText()).isEqualTo("NO_DATA");

        List<String> ids = catalog.listCatalog().stream().map(BackendMetricCatalog.MetricCatalogEntry::metricId).toList();
        var full = request(ids, from, to).put("displayWindow", "DEMO_7D");
        long started = System.nanoTime();
        var complete = mvc.perform(batch(viewerA, full)).andExpect(status().isOk()).andReturn();
        long elapsedMs = Duration.ofNanos(System.nanoTime() - started).toMillis();
        var catalogBatch = body(complete);
        assertThat(catalogBatch.path("code").asInt()).isZero();
        assertThat(catalogBatch.path("data").size()).isEqualTo(ids.size());
        assertThat(facts.count()).isEqualTo(persistedFacts);
        long timeouts = catalogBatch.path("data").valueStream()
                .filter(item -> "batch-timeout".equals(item.path("source").asText())).count();
        System.out.printf("DEMO_7D_SPARSE_H2 metrics=%d intervals=%d oneSystemWallMs=%d bytes=%d timeouts=%d%n",
                ids.size(), Duration.between(from, to).toMinutes() / 5, elapsedMs,
                complete.getResponse().getContentAsByteArray().length, timeouts);
        assertThat(timeouts).isZero();
    }

    private void assertHistoricalPoint(JsonNode response, String system, Instant historical, double value) {
        assertThat(response.path("code").asInt()).isZero();
        assertThat(response.at("/meta/applied_systems").valueStream().map(JsonNode::asText).toList())
                .containsExactly(system);
        JsonNode result = response.at("/data/" + METRIC);
        assertThat(result.path("status").asText()).isEqualTo("STALE");
        assertThat(result.path("window").asText()).isEqualTo("5m");
        assertThat(Instant.parse(result.path("sourceUpdatedAt").asText())).isEqualTo(historical);
        assertThat(result.path("freshnessSeconds").asLong()).isGreaterThan(Duration.ofHours(24).toSeconds());
        assertThat(result.path("source_states").size()).isOne();
        assertThat(result.path("source_states").path(system).asText()).isEqualTo("STALE");
        assertThat(result.path("points").valueStream().toList()).isNotEmpty().allSatisfy(point -> {
            assertThat(point.path("value").asDouble()).isEqualTo(value);
            assertThat(point.path("system_key").asText()).isEqualTo(system);
            assertThat(Instant.parse(point.path("timestamp").asText()))
                    .isBetween(historical, historical.plus(Duration.ofMinutes(5)));
        });
    }

    private ObjectNode request(List<String> ids, Instant from, Instant to) {
        ObjectNode data = json.createObjectNode();
        ids.forEach(data.putArray("metricIds")::add);
        return data.put("from", from.toString()).put("to", to.toString()).put("step", "5m");
    }

    private MockHttpServletRequestBuilder batch(MockHttpSession session, ObjectNode request) throws Exception {
        Csrf token = csrf(session);
        return post(BATCH).session(session).cookie(token.cookie()).header(token.header(), token.value())
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(request));
    }

    private MockHttpSession loginViewer(String system) throws Exception {
        Instant now = Instant.now();
        String username = "week-viewer-" + UUID.randomUUID();
        String password = "P@" + UUID.randomUUID() + "!9";
        var role = roles.findByCode("VIEWER").orElseThrow();
        var viewer = users.saveAndFlush(AuthUser.builder().username(username).displayName(username)
                .passwordHash(encoder.encode(password)).enabled(true).mustChangePassword(false)
                .createdAt(now).updatedAt(now).roles(Set.of(role)).build());
        scopes.saveAndFlush(ObsUserSystemScope.builder().userId(viewer.getId()).systemKey(system)
                .grantedBy("test").createdAt(now).build());
        MockHttpSession session = new MockHttpSession();
        Csrf token = csrf(session);
        mvc.perform(post("/api/v1/auth/login").session(session).cookie(token.cookie()).header(token.header(), token.value())
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("username", username).param("password", password))
                .andExpect(status().isOk());
        return session;
    }

    private Csrf csrf(MockHttpSession session) throws Exception {
        var result = mvc.perform(get("/api/v1/auth/csrf").session(session)).andExpect(status().isOk()).andReturn();
        var data = body(result).path("data");
        var cookie = result.getResponse().getCookie("XSRF-TOKEN");
        if (cookie == null) {
            cookie = new Cookie("XSRF-TOKEN", data.path("token").asText());
        }
        return new Csrf(cookie, data.path("headerName").asText(), data.path("token").asText());
    }

    private void ingestTokenFact(String system, Instant historical, double value) {
        var governed = catalog.governQuery(METRIC, null, historical.minusSeconds(60), historical, "5m", Map.of());
        var observation = MetricObservation.createRaw(METRIC, governed.canonicalName(),
                historical.minusSeconds(60), historical, "1m", value, null, null,
                null, null, null, List.of(), List.of(),
                Map.of("model", "week-h2", "gen_ai.token.type", "input"), MetricInstrument.COUNTER,
                MetricAggregationTemporality.DELTA, "fixture", MetricDataStatus.FRESH, historical).withSystemKey(system);
        assertThat(sql.ingest(observation)).isEqualTo(MetricIngestResult.INSERTED);
    }

    private JsonNode body(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsByteArray());
    }

    private record Csrf(Cookie cookie, String header, String value) {}
}
