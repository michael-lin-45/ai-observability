package com.observability.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.ObservabilityBackendApplication;
import com.observability.model.AuthRole;
import com.observability.model.AuthUser;
import com.observability.repository.AnswerFeedbackRepository;
import com.observability.repository.BusinessEventRepository;
import com.observability.repository.AuthRoleRepository;
import com.observability.repository.AuthUserRepository;
import com.observability.repository.LogRepository;
import com.observability.session.SessionFactEventRepository;
import com.observability.session.SessionInboxEventRepository;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Public browser-ingest and independent service-token boundary tests. */
@SpringBootTest(classes = ObservabilityBackendApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.MOCK,
        properties = {"observability.demo.seed-systems=true",
                "spring.datasource.url=jdbc:h2:mem:task3-ingest;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
                "spring.datasource.username=sa",
                "spring.datasource.password=",
                "spring.jpa.hibernate.ddl-auto=none",
                "spring.sql.init.mode=never",
                "observability.demo.seed-business-events=false",
                "observability.alerts.scheduler-enabled=false",
                "observability.metrics.cache.enabled=false",
                "observability.session.spring-transfer-receipt.enabled=true",
                "spring.task.scheduling.enabled=false",
                "app.ingest.public.rate-limit-per-minute=2"
        })
@AutoConfigureMockMvc
@org.springframework.context.annotation.Import(com.observability.support.MockMvcWithoutNonBlockingTransport.class)
class PublicAndMachineIngestSecurityTest {

    private static final String BOOTSTRAP_USERNAME = "task3-public-bootstrap-" + UUID.randomUUID();
    private static final String BOOTSTRAP_PASSWORD = randomPassword();
    private static final String INGEST_TOKEN = "task3-public-ingest-" + UUID.randomUUID();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private AuthRoleRepository roleRepository;

    @Autowired
    private AuthUserRepository userRepository;

    @Autowired
    private BusinessEventRepository businessEventRepository;

    @Autowired
    private com.observability.repository.UserSystemScopeRepository scopeRepository;

    @Autowired
    private AnswerFeedbackRepository answerFeedbackRepository;

    @Autowired private com.observability.repository.AnswerPresentedRepository presentedRepository;
    @Autowired private com.observability.ingest.PublicBusinessEventQuarantine quarantine;

    @Autowired
    private SessionInboxEventRepository sessionInboxEventRepository;

    @Autowired
    private SessionFactEventRepository sessionFactEventRepository;

    @Autowired
    private LogRepository logRepository;

    @DynamicPropertySource
    static void securityProperties(DynamicPropertyRegistry registry) {
        registry.add("OBS_BOOTSTRAP_ADMIN_USERNAME", () -> BOOTSTRAP_USERNAME);
        registry.add("OBS_BOOTSTRAP_ADMIN_PASSWORD", () -> BOOTSTRAP_PASSWORD);
        registry.add("OBS_INGEST_TOKEN", () -> INGEST_TOKEN);
    }

    @Test
    void publicBusinessEventAndAnswerFeedbackUseExactAnonymousPosts() throws Exception {
        String sessionId = "task3-session-" + UUID.randomUUID();
        String answerId = "task3-answer-" + UUID.randomUUID();
        String eventId = "task3-event-" + UUID.randomUUID();
        String event = objectMapper.writeValueAsString(java.util.Map.of(
                "event_id", eventId,
                "event_type", "mbank_answer_presented",
                "session_id", sessionId,
                "turn_id", "task3-turn-" + UUID.randomUUID(),
                "answer_id", answerId,
                "answer_status", "COMPLETED"));
        long factsBefore = businessEventRepository.count();
        long presentedBefore = presentedRepository.count();
        mockMvc.perform(post("/api/v1/public/business-events")
                        .contentType("application/json").content(event)
                        .with(remote("198.51.100.11")))
                .andExpect(status().isAccepted());

        assertThat(businessEventRepository.count()).isEqualTo(factsBefore);
        assertThat(presentedRepository.count()).isEqualTo(presentedBefore);
        // Existing legitimate presentation fixture: the anonymous event above did NOT create it.
        presentedRepository.saveAndFlush(com.observability.model.AnswerPresented.builder()
                .eventId("controlled-parent-"+UUID.randomUUID()).sessionId(sessionId).turnId("controlled-turn")
                .answerId(answerId).userIdHash("a".repeat(64)).answerStatus("COMPLETED")
                .presentedAt(Instant.now()).presentationVersion(1).build());

        String feedback = objectMapper.writeValueAsString(java.util.Map.of(
                "session_id", sessionId,
                "message_id", answerId,
                "rating", "satisfied"));
        long before = answerFeedbackRepository.count();
        MvcResult first = mockMvc.perform(post("/api/v1/public/answer-feedback")
                        .contentType("application/json").content(feedback)
                        .with(remote("198.51.100.12")))
                .andExpect(status().isOk()).andReturn();
        assertThat(objectMapper.readTree(first.getResponse().getContentAsString())
                .path("data").path("scope").asText()).isEqualTo("ANSWER");
        assertThat(answerFeedbackRepository.count()).isEqualTo(before + 1);

        mockMvc.perform(post("/api/v1/public/answer-feedback")
                        .contentType("application/json").content(feedback)
                        .with(remote("198.51.100.12")))
                .andExpect(status().isOk());
        assertThat(answerFeedbackRepository.count()).isEqualTo(before + 1);

        String missing = objectMapper.writeValueAsString(java.util.Map.of(
                "session_id", sessionId,
                "message_id", "missing-answer-" + UUID.randomUUID(),
                "rating", "satisfied"));
        mockMvc.perform(post("/api/v1/public/answer-feedback")
                        .contentType("application/json").content(missing)
                        .with(remote("198.51.100.13")))
                .andExpect(status().isNotFound());
        assertThat(answerFeedbackRepository.count()).isEqualTo(before + 1);
    }

    @Test
    void rootCancelCapabilityDoesNotAuthenticateAMachineOrHuman() throws Exception {
        long before=sessionInboxEventRepository.count();
        for(String endpoint:java.util.List.of("/api/v1/sessions/events","/api/v1/sessions/events/batch")) {
            mockMvc.perform(post(endpoint).header("X-OpenJiuwen-Root-Cancel","1")
                    .contentType("application/json").content("{}"))
                    .andExpect(status().isUnauthorized());
            mockMvc.perform(post(endpoint).header("X-OpenJiuwen-Root-Cancel","1")
                    .header("Authorization","Bearer invalid-placeholder")
                    .contentType("application/json").content("{}"))
                    .andExpect(status().isUnauthorized());
        }
        assertThat(sessionInboxEventRepository.count()).isEqualTo(before);
    }

    @Test
    void publicEndpointRejectsNonPostUnknownAndOversizedOrOverlongPayloads() throws Exception {
        long businessEventsBefore = businessEventRepository.count();
        mockMvc.perform(get("/api/v1/public/business-events"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/public/business-events")
                        .contentType("text/plain").content("{}")
                        .with(remote("198.51.100.21")))
                .andExpect(status().isUnsupportedMediaType());
        mockMvc.perform(post("/api/v1/public/business-events")
                        .contentType("application/json")
                        .content("{\"event_id\":\"unknown-" + UUID.randomUUID()
                                + "\",\"event_type\":\"mbank_page_view\",\"page\":\"/home\",\"unknown\":true}")
                        .with(remote("198.51.100.22")))
                .andExpect(status().isBadRequest());
        String overlong = "x".repeat(130);
        mockMvc.perform(post("/api/v1/public/business-events")
                        .contentType("application/json")
                        .content("{\"event_type\":\"mbank_page_view\",\"page\":\"" + overlong + "\"}")
                        .with(remote("198.51.100.23")))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/v1/public/business-events")
                        .contentType("application/json")
                        .content(new byte[65 * 1024])
                        .with(remote("198.51.100.24")))
                .andExpect(status().isPayloadTooLarge());

        long feedbackBefore = answerFeedbackRepository.count();
        mockMvc.perform(post("/api/v1/public/answer-feedback")
                        .contentType("application/json")
                        .content("{\"session_id\":\"s\",\"message_id\":\"a\",\"rating\":\"satisfied\","
                                + "\"unknown\":true}")
                        .with(remote("198.51.100.25")))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/v1/public/answer-feedback")
                        .contentType("application/json")
                        .content("{\"session_id\":\"s\",\"message_id\":\"a\",\"rating\":\"satisfied\","
                                + "\"reason\":\"" + "x".repeat(513) + "\"}")
                        .with(remote("198.51.100.26")))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/v1/public/answer-feedback")
                        .contentType("text/plain").content("{}")
                        .with(remote("198.51.100.27")))
                .andExpect(status().isUnsupportedMediaType());
        assertThat(answerFeedbackRepository.count()).isEqualTo(feedbackBefore);
        assertThat(businessEventRepository.count()).isEqualTo(businessEventsBefore);
    }

    @Test
    void publicPostWithInvalidSessionCookieStillUsesAnonymousPublicBoundary() throws Exception {
        String body = "{\"event_id\":\"invalid-session-public-" + UUID.randomUUID()
                + "\",\"event_type\":\"mbank_page_view\",\"page\":\"/invalid-session\"}";

        mockMvc.perform(post("/api/v1/public/business-events")
                .cookie(new Cookie("OBSSESSION", "missing-session-" + UUID.randomUUID()))
                        .contentType("application/json").content(body)
                        .with(remote("198.51.100.28"))
                        .with(invalidSessionRequest()))
                .andExpect(status().isAccepted());
    }

    @Test
    void publicRateLimitIsPerIpAndDoesNotOpenQueries() throws Exception {
        long businessBefore = businessEventRepository.count();
        String body = "{\"event_id\":\"rate-" + UUID.randomUUID()
                + "\",\"event_type\":\"mbank_page_view\",\"page\":\"/rate\"}";
        for (int i = 0; i < 2; i++) {
            mockMvc.perform(post("/api/v1/public/business-events")
                            .contentType("application/json").content(body)
                            .with(remote("198.51.100.31"))
                            .header("X-Forwarded-For", "198.51.100." + (70 + i)))
                    .andExpect(status().is2xxSuccessful());
        }
        mockMvc.perform(post("/api/v1/public/business-events")
                        .contentType("application/json").content(body)
                        .with(remote("198.51.100.31"))
                        .header("X-Forwarded-For", "203.0.113.99"))
                .andExpect(status().isTooManyRequests());
        mockMvc.perform(get("/api/v1/settings")
                        .header("X-Forwarded-For", "198.51.100.31"))
                .andExpect(status().isUnauthorized());
        assertThat(businessEventRepository.count()).isEqualTo(businessBefore);
    }

    @Test
    void machineTokenIsRequiredIndependentFromHumanSession() throws Exception {
        long before = sessionInboxEventRepository.count();
        long logsBefore = logRepository.count();
        mockMvc.perform(post("/v1/logs").contentType("application/json").content("{}"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/v1/logs").header("Authorization", "Bearer wrong")
                        .contentType("application/json").content("{}"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/v1/logs").header("Authorization", "Bearer " + INGEST_TOKEN)
                        .contentType("application/json").content("{}"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/traces").header("Authorization", "Bearer " + INGEST_TOKEN)
                        .contentType("application/json").content("{}"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/traces").header("Authorization", "Bearer " + INGEST_TOKEN))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/sessions/events")
                        .header("Authorization", "Bearer wrong")
                        .header("Idempotency-Key", "wrong")
                        .contentType("application/json")
                        .content(sessionEventJson("denied-" + UUID.randomUUID())))
                .andExpect(status().isUnauthorized());
        assertThat(sessionInboxEventRepository.count()).isEqualTo(before);
        assertThat(logRepository.count()).isEqualTo(logsBefore);
    }

    @Test
    void validSessionEventUsesServiceBoundaryAndPersistsOnlyWithToken() throws Exception {
        String eventId = "session-event-" + UUID.randomUUID();
        long before = sessionInboxEventRepository.count();
        mockMvc.perform(post("/api/v1/sessions/events")
                        .header("Authorization", "Bearer " + INGEST_TOKEN)
                        .header("Idempotency-Key", "mobile-ai-bank-agent:" + eventId)
                        .contentType("application/json")
                        .content(sessionEventJson(eventId)))
                .andExpect(status().isAccepted());
        assertThat(sessionInboxEventRepository.count()).isEqualTo(before + 1);
    }

    @Test
    void springTransferSingleAndBatchKeepTypedAckAndRejectUnknownOrDuplicateWireFields() throws Exception {
        String invocation = UUID.randomUUID().toString();
        String eventId = UUID.randomUUID().toString().replace("-", "") + UUID.randomUUID().toString().replace("-", "");
        String body = """
                {
                  "schema_version":"1.3","event_id":"%s","event_type":"TURN_COMPLETED",
                  "occurred_at":"2026-08-25T03:21:45Z","producer":"mobile-ai-bank-agent",
                  "session_id":"session-%s","turn_id":"turn-%s","sequence":1,
                  "trace_id":"4bf92f3577b34da6a3ce929d0e0e4736","graph_id":"bank.transfer","status":"COMPLETED",
                  "safe_projection":{
                    "attempt_id":"%s","business_result_state":"AVAILABLE",
                    "business_result":{"schema_version":"1","scope":"DEMO","summary":"COMPLETED","operations":[{
                      "operation_id":"spring-transfer-op:%s","tool_call_id":"spring-transfer-call:%s",
                      "attempt":1,"tool_name":"execute_transfer","outcome":"COMPLETED","result_code":"COMPLETED",
                      "code_source":"TOOL_STATUS","receipt_kind":"DEMO_SIMULATION_RESULT",
                      "result_returned_at_utc":"2026-08-25T03:21:44Z",
                      "receipt":{"amount":7.250000000012345678901,"currency":"CNY","transferId":"TXN-101"}
                    }]}
                  }
                }
                """.formatted(eventId, eventId, eventId, invocation, invocation, invocation);
        String authorization = "Bearer " + INGEST_TOKEN;
        for (String malformed : java.util.List.of(
                body.replace("\"sequence\":1", "\"sequence\":1,\"recipient\":\"forbidden\""),
                body.replace("\"amount\":7.25", "\"amount\":5,\"amount\":7.25"))) {
            mockMvc.perform(post("/api/v1/sessions/events").header("Authorization", authorization)
                            .contentType("application/json").content(malformed))
                    .andExpect(status().isBadRequest());
        }
        assertThat(sessionInboxEventRepository.existsByProducerAndEventId("mobile-ai-bank-agent", eventId)).isFalse();

        mockMvc.perform(post("/api/v1/sessions/events").header("Authorization", authorization)
                        .header("Idempotency-Key", "mobile-ai-bank-agent:" + eventId)
                        .contentType("application/json").content(body))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.code").value("SESSION_EVENT_ACCEPTED"))
                .andExpect(jsonPath("$.data.event_id").value(eventId));
        mockMvc.perform(post("/api/v1/sessions/events/batch").header("Authorization", authorization)
                        .contentType("application/json").content("[" + body + "]"))
                .andExpect(status().isMultiStatus())
                .andExpect(jsonPath("$.data.results[0].http_status").value(200))
                .andExpect(jsonPath("$.data.results[0].result.code").value("SESSION_EVENT_DUPLICATE"))
                .andExpect(jsonPath("$.data.results[0].result.data.event_id").value(eventId));
        assertThat(sessionFactEventRepository.findByProducerAndEventId("mobile-ai-bank-agent", eventId))
                .hasValueSatisfying(fact -> assertThat(fact.getSafeProjectionJson()).contains("7.250000000012345678901"));
    }

    @Test
    void publicSentinelStaysOutsideAuthoritativeFactsIncludingDuplicateDelivery() throws Exception {
        businessEventRepository.deleteAllInBatch();
        businessEventRepository.flush();
        String eventId = "task7-sentinel-" + UUID.randomUUID();
        long receivedBefore = quarantine.snapshot().stream().filter(e->e.event_type().equals("mbank_page_view"))
                .mapToLong(com.observability.ingest.PublicBusinessEventQuarantine.Entry::received_count).sum();
        String body = objectMapper.writeValueAsString(java.util.Map.of(
                "event_id", eventId,
                "event_type", "mbank_page_view",
                "page", "/task7-sentinel"));

        mockMvc.perform(post("/api/v1/public/business-events")
                        .contentType("application/json")
                        .content(body)
                        .with(remote("198.51.100.61")))
                .andExpect(status().isAccepted());

        assertThat(businessEventRepository.count()).isZero();
        mockMvc.perform(post("/api/v1/public/business-events").contentType("application/json")
                        .content(body).with(remote("198.51.100.61")))
                .andExpect(status().isAccepted())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.message").value("quarantined"));
        assertThat(businessEventRepository.count()).isZero();
        assertThat(quarantine.snapshot().stream().filter(e->e.event_type().equals("mbank_page_view"))
                .mapToLong(com.observability.ingest.PublicBusinessEventQuarantine.Entry::received_count).sum())
                .isEqualTo(receivedBefore+2);

        AuthRole viewer = roleRepository.findByCode("VIEWER").orElseThrow();
        AuthUser reader = userRepository.saveAndFlush(AuthUser.builder()
                .username("task7-sentinel-reader-" + UUID.randomUUID())
                .displayName("Task1 sentinel reader")
                .passwordHash(org.springframework.security.crypto.factory.PasswordEncoderFactories
                        .createDelegatingPasswordEncoder().encode(randomPassword()))
                .enabled(true).mustChangePassword(false).authVersion(0).failedAttempts(0)
                .createdAt(Instant.now()).updatedAt(Instant.now()).roles(new LinkedHashSet<>(Set.of(viewer))).build());
        scopeRepository.saveAndFlush(com.observability.model.ObsUserSystemScope.builder()
                .userId(reader.getId()).systemKey("mbank-demo").grantedBy("test-controlled-grant")
                .createdAt(Instant.now()).build());
        MvcResult count = mockMvc.perform(get("/api/v1/business-events/count")
                        .param("event", "mbank_page_view").with(user(CurrentUserPrincipal.from(reader))))
                .andExpect(status().isOk())
                .andReturn();
        var countPayload = objectMapper.readTree(count.getResponse().getContentAsString());
        assertThat(countPayload.path("code").asInt()).isEqualTo(503);
        assertThat(countPayload.path("data").isMissingNode() || countPayload.path("data").isNull()).isTrue();
        assertThat(countPayload.path("meta").path("sourceStatus").asText()).isEqualTo("UNAVAILABLE");
        assertThat(countPayload.path("meta").path("reason").asText()).isEqualTo("LEGACY_EVENT_ATTRIBUTION_UNVERIFIED");

        businessEventRepository.deleteAllInBatch();
        businessEventRepository.flush();
    }

    @Test
    void anonymousWritesAreRejectedWithoutMutatingPublicStores() throws Exception {
        String body = "{\"event_id\":\"legacy-" + UUID.randomUUID()
                + "\",\"event_type\":\"mbank_page_view\",\"page\":\"/legacy\"}";
        long businessBefore = businessEventRepository.count();
        long feedbackBefore = answerFeedbackRepository.count();
        mockMvc.perform(post("/api/v1/business-events")
                        .contentType("application/json").content(body)
                        .with(remote("198.51.100.41")))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/ai/satisfaction")
                        .contentType("application/json")
                        .content("{\"sessionId\":\"missing\",\"messageId\":\"answer\",\"rating\":\"satisfied\"}")
                        .with(remote("198.51.100.42")))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/business-events")
                        .contentType("application/json")
                        .content("{\"event_id\":\"legacy-unknown-" + UUID.randomUUID()
                                + "\",\"event_type\":\"mbank_page_view\",\"page\":\"/legacy\","
                                + "\"unknown\":true}")
                        .with(remote("198.51.100.43")))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/ai/satisfaction")
                        .contentType("application/json")
                        .content("{\"sessionId\":\"missing\",\"rating\":\"satisfied\",\"unknown\":true}")
                        .with(remote("198.51.100.44")))
                .andExpect(status().isForbidden());
        assertThat(businessEventRepository.count()).isEqualTo(businessBefore);
        assertThat(answerFeedbackRepository.count()).isEqualTo(feedbackBefore);
    }

    @Test
    void serviceAuthorityIsNotPartOfHumanPermissionCatalog() {
        assertThat(PermissionCodes.ALL).hasSize(28)
                .contains(PermissionCodes.OBS_TRACE_RAW_TEST_READ, PermissionCodes.OBS_TRACE_RAW_TEST_MANAGE,
                        PermissionCodes.OBS_DASHBOARD_TEMPLATE_PUBLISH, PermissionCodes.OBS_DASHBOARD_TEMPLATE_ASSIGN);
        assertThat(PermissionCodes.DEFAULT_BOOTSTRAP_PERMISSIONS).hasSize(24)
                .doesNotContain(PermissionCodes.OBS_TRACE_RAW_TEST_READ, PermissionCodes.OBS_TRACE_RAW_TEST_MANAGE,
                        PermissionCodes.OBS_DASHBOARD_TEMPLATE_PUBLISH, PermissionCodes.OBS_DASHBOARD_TEMPLATE_ASSIGN);
        assertThat(PermissionCodes.ALL).doesNotContain(IngestTokenFilter.INGEST_AUTHORITY);
    }

    private static String randomPassword() {
        return "P" + UUID.randomUUID().toString().replace("-", "") + "a9!";
    }

    private static RequestPostProcessor remote(String address) {
        return request -> {
            request.setRemoteAddr(address);
            return request;
        };
    }

    private static RequestPostProcessor invalidSessionRequest() {
        return request -> {
            request.setRequestedSessionId("missing-session");
            request.setRequestedSessionIdValid(false);
            request.setRequestedSessionIdFromCookie(true);
            return request;
        };
    }

    private static String sessionEventJson(String eventId) {
        return "{"
                + "\"schema_version\":\"1.0\","
                + "\"event_id\":\"" + eventId + "\","
                + "\"event_type\":\"TURN_COMPLETED\","
                + "\"occurred_at\":\"2026-08-25T03:21:45Z\","
                + "\"producer\":\"mobile-ai-bank-agent\","
                + "\"session_id\":\"session-" + eventId + "\","
                + "\"turn_id\":\"turn-" + eventId + "\","
                + "\"sequence\":1,"
                + "\"trace_id\":\"4bf92f3577b34da6a3ce929d0e0e4736\","
                + "\"graph_run_id\":\"graph-run-" + eventId + "\","
                + "\"graph_id\":\"bank.transfer\","
                + "\"status\":\"COMPLETED\","
                + "\"safe_projection\":{\"intent\":\"transfer\"}"
                + "}";
    }
}
