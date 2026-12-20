package com.observability.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.ObservabilityBackendApplication;
import com.observability.model.AuthRole;
import com.observability.model.AuthUser;
import com.observability.model.Session;
import com.observability.repository.AnswerFeedbackRepository;
import com.observability.repository.AuthPermissionRepository;
import com.observability.repository.AuthRoleRepository;
import com.observability.repository.AuthUserRepository;
import com.observability.repository.BusinessEventRepository;
import com.observability.repository.SessionRepository;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Task 7 real FilterChain proof for legacy write closure and CSAT semantics. */
@SpringBootTest(classes = ObservabilityBackendApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.MOCK,
        properties = {"observability.demo.seed-systems=true",
                "spring.datasource.url=jdbc:h2:mem:task7-legacy;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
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
class Task7LegacyWriteSecurityIntegrationTest {

    private static final String BOOTSTRAP_USERNAME = "task7-bootstrap-" + UUID.randomUUID();
    private static final String BOOTSTRAP_PASSWORD = randomPassword();
    private static final AtomicInteger SEQUENCE = new AtomicInteger();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private AuthRoleRepository roleRepository;

    @Autowired
    private AuthPermissionRepository permissionRepository;

    @Autowired
    private AuthUserRepository userRepository;

    @Autowired
    private BusinessEventRepository businessEventRepository;

    @Autowired
    private SessionRepository sessionRepository;

    @Autowired
    private AnswerFeedbackRepository answerFeedbackRepository;

    private final PasswordEncoder passwordEncoder = PasswordEncoderFactories.createDelegatingPasswordEncoder();

    @DynamicPropertySource
    static void securityProperties(DynamicPropertyRegistry registry) {
        registry.add("OBS_BOOTSTRAP_ADMIN_USERNAME", () -> BOOTSTRAP_USERNAME);
        registry.add("OBS_BOOTSTRAP_ADMIN_PASSWORD", () -> BOOTSTRAP_PASSWORD);
    }

    @Test
    void anonymousLegacyWritesAreRejectedWithoutAnyBusinessOrSessionMutation() throws Exception {
        String event = "{\"event_id\":\"task7-legacy-" + UUID.randomUUID()
                + "\",\"event_type\":\"mbank_page_view\",\"page\":\"/legacy\"}";
        long eventsBefore = businessEventRepository.count();
        long sessionsBefore = sessionRepository.count();
        MockHttpSession anonymousSession = new MockHttpSession();
        CsrfContext anonymousCsrf = csrf(anonymousSession);

        mockMvc.perform(post("/api/v1/business-events")
                        .session(anonymousSession)
                        .cookie(anonymousCsrf.cookie()).header(anonymousCsrf.headerName(), anonymousCsrf.token())
                        .contentType("application/json").content(event).with(remote("198.51.100.51")))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/ai/satisfaction")
                        .session(anonymousSession)
                        .cookie(anonymousCsrf.cookie()).header(anonymousCsrf.headerName(), anonymousCsrf.token())
                        .contentType("application/json")
                        .content("{\"sessionId\":\"missing\",\"rating\":\"satisfied\"}")
                        .with(remote("198.51.100.52")))
                .andExpect(status().isUnauthorized());

        assertThat(businessEventRepository.count()).isEqualTo(eventsBefore);
        assertThat(sessionRepository.count()).isEqualTo(sessionsBefore);
    }

    @Test
    void sessionReplayCsatRequiresSessionPermissionAndMatchingCsrf() throws Exception {
        String sessionId = "task7-csat-" + UUID.randomUUID();
        Session replay = sessionRepository.saveAndFlush(Session.builder()
                .sessionId(sessionId)
                .systemKey("mbank-demo").producer("mobile-ai-bank-agent")
                .userId("replay-user")
                .channel("web")
                .startTime(Instant.now().minusSeconds(5))
                .turnCount(1)
                .status("COMPLETED")
                .build());
        long answerBefore = answerFeedbackRepository.count();

        AuthUser viewer = createUser("VIEWER");
        scopeRepository.saveAndFlush(com.observability.model.ObsUserSystemScope.builder()
                .userId(viewer.getId()).systemKey("mbank-demo").grantedBy("test-controlled-grant").createdAt(Instant.now()).build());
        MockHttpSession viewerSession = login(viewer, password());
        CsrfContext viewerCsrf = csrf(viewerSession);
        mockMvc.perform(post("/api/v1/ai/satisfaction").session(viewerSession)
                        .cookie(viewerCsrf.cookie()).header(viewerCsrf.headerName(), viewerCsrf.token())
                        .contentType("application/json")
                        .content("{\"sessionId\":\"" + sessionId
                                + "\",\"rating\":\"satisfied\",\"reason\":\"Task7\"}"))
                .andExpect(status().isForbidden());
        assertThat(sessionRepository.findById(replay.getId()).orElseThrow().getSatisfactionRating())
                .isNull();

        AuthUser operator = createUser("OPERATOR");
        scopeRepository.saveAndFlush(com.observability.model.ObsUserSystemScope.builder()
                .userId(operator.getId()).systemKey("mbank-demo").grantedBy("test-controlled-grant").createdAt(Instant.now()).build());
        MockHttpSession operatorSession = login(operator, password());
        mockMvc.perform(post("/api/v1/ai/satisfaction").session(operatorSession)
                        .contentType("application/json")
                        .content("{\"sessionId\":\"" + sessionId
                                + "\",\"rating\":\"satisfied\",\"reason\":\"Task7\"}"))
                .andExpect(status().isForbidden());
        assertThat(sessionRepository.findById(replay.getId()).orElseThrow().getSatisfactionRating())
                .isNull();

        CsrfContext csrf = csrf(operatorSession);
        mockMvc.perform(post("/api/v1/ai/satisfaction").session(operatorSession)
                        .cookie(csrf.cookie()).header(csrf.headerName(), csrf.token())
                        .contentType("application/json")
                        .content("{\"sessionId\":\"" + sessionId
                                + "\",\"rating\":\"satisfied\",\"reason\":\"Task7\"}"))
                .andExpect(status().isOk());
        assertThat(sessionRepository.findById(replay.getId()).orElseThrow().getSatisfactionRating())
                .isEqualTo("satisfied");
        assertThat(answerFeedbackRepository.count()).isEqualTo(answerBefore);

        AuthUser insightOnly = createUser(customRole(PermissionCodes.OBS_INSIGHT_READ));
        MockHttpSession noInsightAction = login(insightOnly, password());
        CsrfContext deniedCsrf = csrf(noInsightAction);
        mockMvc.perform(post("/api/v1/ai/satisfaction").session(noInsightAction)
                        .cookie(deniedCsrf.cookie()).header(deniedCsrf.headerName(), deniedCsrf.token())
                        .contentType("application/json")
                        .content("{\"sessionId\":\"" + sessionId
                                + "\",\"rating\":\"unsatisfied\"}"))
                .andExpect(status().isForbidden());
        assertThat(sessionRepository.findById(replay.getId()).orElseThrow().getSatisfactionRating())
                .isEqualTo("satisfied");

        // AUTH-ING-018(b): a user with OBS_INSIGHT_ACTION still needs the
        // matching CSRF cookie/header. Missing and mismatched tokens must not
        // mutate a second Session Replay row.
        String csrfSessionId = "task7-csrf-" + UUID.randomUUID();
        Session csrfReplay = sessionRepository.saveAndFlush(Session.builder()
                .sessionId(csrfSessionId)
                .systemKey("mbank-demo").producer("mobile-ai-bank-agent")
                .userId("replay-csrf-user")
                .channel("web")
                .startTime(Instant.now().minusSeconds(5))
                .turnCount(1)
                .status("COMPLETED")
                .build());
        MockHttpSession csrfSession = login(operator, password());
        CsrfContext validCsrf = csrf(csrfSession);
        long csrfBefore = sessionRepository.findById(csrfReplay.getId()).orElseThrow()
                .getSatisfactionRating() == null ? 0 : 1;
        String csrfPayload = "{\"sessionId\":\"" + csrfSessionId
                + "\",\"rating\":\"satisfied\",\"reason\":\"Task7\"}";
        mockMvc.perform(post("/api/v1/ai/satisfaction").session(csrfSession)
                        .contentType("application/json").content(csrfPayload))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/ai/satisfaction").session(csrfSession)
                        .cookie(validCsrf.cookie()).header(validCsrf.headerName(), "mismatched-token")
                        .contentType("application/json").content(csrfPayload))
                .andExpect(status().isForbidden());
        assertThat(sessionRepository.findById(csrfReplay.getId()).orElseThrow().getSatisfactionRating())
                .isNull();
        assertThat(sessionRepository.findById(csrfReplay.getId()).orElseThrow()
                .getSatisfactionRating() == null ? 0 : 1).isEqualTo(csrfBefore);
    }

    @Test
    void publicAnswerFeedbackRequiresMessageIdAndDoesNotDowngradeToSessionCsat() throws Exception {
        String sessionId = "task7-answer-" + UUID.randomUUID();
        String missingMessage = "{\"session_id\":\"" + sessionId
                + "\",\"rating\":\"satisfied\"}";
        long before = sessionRepository.count();
        mockMvc.perform(post("/api/v1/public/answer-feedback")
                        .contentType("application/json").content(missingMessage)
                        .with(remote("198.51.100.53")))
                .andExpect(status().isBadRequest());
        assertThat(sessionRepository.count()).isEqualTo(before);
        assertThat(sessionRepository.findBySessionId(sessionId)).isEmpty();
    }

    private AuthUser createUser(String roleCode) {
        return createUser(roleRepository.findByCode(roleCode).orElseThrow());
    }

    @Autowired private com.observability.repository.UserSystemScopeRepository scopeRepository;

    private AuthUser createUser(AuthRole role) {
        Instant now = Instant.now();
        return userRepository.saveAndFlush(AuthUser.builder()
                .username("task7-user-" + SEQUENCE.incrementAndGet())
                .displayName("task7")
                .passwordHash(passwordEncoder.encode(password()))
                .enabled(true)
                .mustChangePassword(false)
                .failedAttempts(0)
                .passwordChangedAt(now)
                .authVersion(0)
                .createdAt(now)
                .updatedAt(now)
                .roles(new LinkedHashSet<>(Set.of(role)))
                .build());
    }

    private AuthRole customRole(String permissionCode) {
        AuthRole role = AuthRole.builder()
                .code("TASK7_" + permissionCode + "_" + SEQUENCE.incrementAndGet())
                .name("Task7 " + permissionCode)
                .description("Task 7 permission boundary")
                .systemRole(false)
                .createdAt(Instant.now())
                .updatedAt(Instant.now())
                .permissions(new LinkedHashSet<>(Set.of(
                        permissionRepository.findById(permissionCode).orElseThrow())))
                .build();
        return roleRepository.saveAndFlush(role);
    }

    private MockHttpSession login(AuthUser user, String rawPassword) throws Exception {
        MockHttpSession session = new MockHttpSession();
        CsrfContext context = csrf(session);
        mockMvc.perform(post("/api/v1/auth/login").session(session)
                        .cookie(context.cookie()).header(context.headerName(), context.token())
                        .contentType("application/x-www-form-urlencoded")
                        .param("username", user.getUsername()).param("password", rawPassword))
                .andExpect(status().isOk());
        return session;
    }

    private CsrfContext csrf(MockHttpSession session) throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/auth/csrf").session(session))
                .andExpect(status().isOk()).andReturn();
        JsonNode data = objectMapper.readTree(result.getResponse().getContentAsString()).path("data");
        return new CsrfContext(data.path("token").asText(), data.path("headerName").asText(),
                result.getResponse().getCookie("XSRF-TOKEN"));
    }

    private record CsrfContext(String token, String headerName, Cookie cookie) {
    }

    private static RequestPostProcessor remote(String address) {
        return request -> {
            request.setRemoteAddr(address);
            return request;
        };
    }

    private static String password() {
        return BOOTSTRAP_PASSWORD;
    }

    private static String randomPassword() {
        return "P" + UUID.randomUUID().toString().replace("-", "") + "a9!";
    }
}
