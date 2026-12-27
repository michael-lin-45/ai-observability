package com.observability.controller;

import java.util.List;
import java.util.Map;

import com.observability.model.AuthRole;
import com.observability.model.AuthUser;
import com.observability.security.CurrentUserPrincipal;
import com.observability.security.SecurityAuditService;
import com.observability.security.SystemScopeService;
import com.observability.service.SessionService;
import com.observability.session.LegacySessionBridgeException;
import com.observability.session.LegacySessionBridgeRequest;
import com.observability.session.LegacySessionBridgeService;
import com.observability.session.SessionEventIngestOutcome;
import com.observability.session.SessionEventIngestRequest;
import com.observability.session.SessionEventIngestResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * L-3 深链 + L-9 兼容入口的 HTTP 层契约（§N.7.1 / §N.10.2）：
 * resolve-link 唯一命中 302 同源链接、0/多命中 404/409（含授权内候选）；详情 JSON 不 302；
 * 只给一半身份 400；旧 flat POST 400 LEGACY_BRIDGE_IDENTITY_REQUIRED；
 * 合法 canonical 事件 202；越权 403 原样上抛并审计（不被通用 catch 压成 200）。
 */
class SessionControllerDeepLinkAndBridgeTest {

    private MockMvc mockMvc;
    private SessionService sessionService;
    private LegacySessionBridgeService bridgeService;
    private SecurityAuditService auditService;
    private CurrentUserPrincipal principal;

    @BeforeEach
    void setUp() {
        sessionService = mock(SessionService.class);
        bridgeService = mock(LegacySessionBridgeService.class);
        auditService = mock(SecurityAuditService.class);
        SystemScopeService scopeService = mock(SystemScopeService.class);

        principal = CurrentUserPrincipal.from(AuthUser.builder()
                .id(7L).username("ops-real")
                .roles(java.util.Set.of(AuthRole.builder().code("OBS_ADMIN").name("OBS_ADMIN").build()))
                .build());
        when(scopeService.visibleSystemKeys(any(CurrentUserPrincipal.class)))
                .thenReturn(java.util.Set.of("system-a"));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));

        mockMvc = MockMvcBuilders
                .standaloneSetup(new SessionController(sessionService, bridgeService, scopeService, auditService))
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .build();
    }

    @Test
    void forwardsScopedBeijingDayBoundsAndPage() throws Exception {
        mockMvc.perform(get("/api/v1/sessions").param("systemKey", "system-a").param("page", "1")
                        .param("from", "2026-09-04T00:00:00+08:00").param("to", "2026-09-04T23:59:59.999999+08:00"))
                .andExpect(jsonPath("$.code").value(0));
        verify(sessionService).listSessions(java.time.Instant.parse("2026-09-03T16:00:00Z"),
                java.time.Instant.parse("2026-09-04T15:59:59.999999Z"), null, null, null, null, null, null,
                1, 10, new com.observability.security.SystemQueryScope("system-a", java.util.Set.of("system-a")));
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void invalidOrReversedTimeRangeCannotBecomeAnUnboundedQuery() throws Exception {
        for (var bounds : List.of(
                List.of("invalid", ""),
                List.of("", "invalid"),
                List.of("2026-09-04T00:00:00Z", "2026-09-03T23:59:59Z"))) {
            mockMvc.perform(get("/api/v1/sessions").param("systemKey", "system-a")
                            .param("from", bounds.get(0)).param("to", bounds.get(1)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value(400));
        }
        verifyNoInteractions(sessionService);
    }

    @Test
    void omittedDatesStayUnboundedAndEqualInstantsAreValid() throws Exception {
        mockMvc.perform(get("/api/v1/sessions").param("systemKey", "system-a").param("from", "  "))
                .andExpect(status().isOk());
        verify(sessionService).listSessions(null, null, null, null, null, null, null, null, 0, 10,
                new com.observability.security.SystemQueryScope("system-a", java.util.Set.of("system-a")));

        mockMvc.perform(get("/api/v1/sessions").param("systemKey", "system-a")
                        .param("from", " 2026-09-04T00:00:00+08:00 ").param("to", "2026-09-03T16:00:00Z"))
                .andExpect(status().isOk());
        var instant = java.time.Instant.parse("2026-09-03T16:00:00Z");
        verify(sessionService).listSessions(instant, instant, null, null, null, null, null, null, 0, 10,
                new com.observability.security.SystemQueryScope("system-a", java.util.Set.of("system-a")));
    }

    @Test
    void resolveLinkRedirectsToTheSameOriginCanonicalUrlOnAUniqueAuthorizedHit() throws Exception {
        when(sessionService.resolveSessionForRead(anyString(), ArgumentMatchers.isNull(), ArgumentMatchers.isNull(), any(), anyInt(), anyInt()))
                .thenReturn(SessionService.SessionDetailResolution.found(
                        Map.of("sessionId", "sess-1", "canonicalUrl",
                                "/obs/session?sessionId=sess-1&systemKey=system-a&producer=p-a")));

        mockMvc.perform(get("/api/v1/sessions/resolve-link").param("sessionId", "sess-1"))
                .andExpect(status().isFound())
                .andExpect(result -> assertThat(result.getResponse().getRedirectedUrl())
                        .isEqualTo("/obs/session?sessionId=sess-1&systemKey=system-a&producer=p-a"));
    }

    @Test
    void resolveLinkKeepsTheSameNotFoundShapeForMissingAndUnauthorized() throws Exception {
        when(sessionService.resolveSessionForRead(anyString(), ArgumentMatchers.isNull(), ArgumentMatchers.isNull(), any(), anyInt(), anyInt()))
                .thenReturn(SessionService.SessionDetailResolution.notFound(null));

        mockMvc.perform(get("/api/v1/sessions/resolve-link").param("sessionId", "ghost"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value(SessionController.SESSION_NOT_FOUND_MESSAGE));
    }

    @Test
    void resolveLinkReturns409WithAuthorizedCandidatesOnMultipleHits() throws Exception {
        when(sessionService.resolveSessionForRead(anyString(), ArgumentMatchers.isNull(), ArgumentMatchers.isNull(), any(), anyInt(), anyInt()))
                .thenReturn(SessionService.SessionDetailResolution.ambiguous(List.of(
                        new SessionService.SessionCandidate("system-a", "p-a", "sess-1", "u-a",
                                "/obs/session?sessionId=sess-1&systemKey=system-a&producer=p-a"),
                        new SessionService.SessionCandidate("system-b", "p-b", "sess-1", "u-b",
                                "/obs/session?sessionId=sess-1&systemKey=system-b&producer=p-b"))));

        mockMvc.perform(get("/api/v1/sessions/resolve-link").param("sessionId", "sess-1"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(SessionController.AMBIGUOUS_SESSION_CODE))
                .andExpect(jsonPath("$.data.candidates.length()").value(2))
                .andExpect(jsonPath("$.data.candidates[0].systemKey").exists())
                .andExpect(jsonPath("$.data.candidates[0].producer").exists())
                .andExpect(jsonPath("$.data.candidates[0].canonicalUrl").exists())
                // 总数只数授权内候选，不泄漏他域总数
                .andExpect(jsonPath("$.data.totalElements").value(2));
    }

    @Test
    void theJsonDetailEndpointStays200AndCarriesTheCanonicalUrlInsteadOfRedirecting() throws Exception {
        when(sessionService.resolveSessionForRead(anyString(), ArgumentMatchers.isNull(), ArgumentMatchers.isNull(), any(), anyInt(), anyInt()))
                .thenReturn(SessionService.SessionDetailResolution.found(
                        Map.of("sessionId", "sess-1", "canonicalUrl",
                                "/obs/session?sessionId=sess-1&systemKey=system-a&producer=p-a")));

        mockMvc.perform(get("/api/v1/sessions/sess-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.canonicalUrl")
                        .value("/obs/session?sessionId=sess-1&systemKey=system-a&producer=p-a"));
    }

    @Test
    void aDetailReadWithOnlyHalfOfTheIdentityIsAReal400() throws Exception {
        when(sessionService.resolveSessionForRead(anyString(), anyString(), ArgumentMatchers.isNull(), any(), anyInt(), anyInt()))
                .thenThrow(new IllegalArgumentException("partial"));

        mockMvc.perform(get("/api/v1/sessions/sess-1").param("systemKey", "system-a"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(SessionController.PARTIAL_IDENTITY_MESSAGE));
    }

    @Test
    void anUnauthorizedDetailReadAuditsTheDeniedSystemAndKeepsThe404Shape() throws Exception {
        when(sessionService.resolveSessionForRead(anyString(), anyString(), anyString(), any(), anyInt(), anyInt()))
                .thenReturn(SessionService.SessionDetailResolution.notFound("system-b"));

        mockMvc.perform(get("/api/v1/sessions/sess-1")
                        .param("systemKey", "system-b").param("producer", "p-b"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value(SessionController.SESSION_NOT_FOUND_MESSAGE));

        verify(auditService).record(any(), eq("ACCESS_DENIED"), eq("SESSION"), eq("sess-1"),
                eq("DENIED"), anyMap(), any());
    }

    @Test
    void aFlatLegacyPostIsRefusedWithIdentityRequired() throws Exception {
        when(bridgeService.ingest(any(), any()))
                .thenThrow(new LegacySessionBridgeException(
                        HttpStatus.BAD_REQUEST, "LEGACY_BRIDGE_IDENTITY_REQUIRED",
                        "LEGACY_BRIDGE_IDENTITY_REQUIRED: flat bridge bodies are no longer accepted"));

        mockMvc.perform(post("/api/v1/sessions")
                        .contentType("application/json")
                        .content("{\"sessionId\":\"sess-1\",\"turns\":[]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("LEGACY_BRIDGE_IDENTITY_REQUIRED"))
                .andExpect(jsonPath("$.data.ingest_status").value("REJECTED"));
    }

    @Test
    void anAuthorizedCanonicalBridgePostIsAcceptedWith202() throws Exception {
        when(bridgeService.ingest(any(LegacySessionBridgeRequest.class), any(CurrentUserPrincipal.class)))
                .thenReturn(new SessionEventIngestResult(SessionEventIngestOutcome.ACCEPTED, "event-1", null));

        mockMvc.perform(post("/api/v1/sessions")
                        .contentType("application/json")
                        .content(canonicalBridgeBody()))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.code").value("SESSION_EVENT_ACCEPTED"))
                .andExpect(jsonPath("$.data.event_id").value("event-1"));
    }

    @Test
    void aDuplicateBridgeReplayIsAcknowledgedWith200() throws Exception {
        when(bridgeService.ingest(any(LegacySessionBridgeRequest.class), any(CurrentUserPrincipal.class)))
                .thenReturn(new SessionEventIngestResult(SessionEventIngestOutcome.DUPLICATE, "event-1", null));

        mockMvc.perform(post("/api/v1/sessions")
                        .contentType("application/json")
                        .content(canonicalBridgeBody()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("SESSION_EVENT_DUPLICATE"));
    }

    @Test
    void anOutOfScopeBridgePostReThrowsAccessDeniedAndAuditsBeforeThat() {
        when(bridgeService.ingest(any(LegacySessionBridgeRequest.class), any(CurrentUserPrincipal.class)))
                .thenThrow(new AccessDeniedException("NO_SYSTEM_SCOPE"));

        assertThatThrownBy(() -> mockMvc.perform(post("/api/v1/sessions")
                        .contentType("application/json")
                        .content(canonicalBridgeBody())))
                .hasCauseInstanceOf(AccessDeniedException.class);

        verify(auditService).record(any(), eq("ACCESS_DENIED"), eq("SESSION_BRIDGE"), eq("system-b"),
                eq("DENIED"), anyMap(), any());
    }

    private static String canonicalBridgeBody() {
        // producer p-b 登记归属 system-b（越权用例的目标系统），body 不自授
        SessionEventIngestRequest event = new SessionEventIngestRequest(
                "1.0", "event-1", "TURN_COMPLETED",
                java.time.Instant.parse("2026-10-03T08:00:00Z"),
                "p-b", "sess-1", "turn-1", 1L,
                null, null, null, null, "COMPLETED", null, Map.of("tokens", 10));
        return """
                {"systemKey":"system-b","event":{"schema_version":"1.0","event_id":"event-1",\
                "event_type":"TURN_COMPLETED","occurred_at":"2026-10-03T08:00:00Z","producer":"p-b",\
                "session_id":"sess-1","turn_id":"turn-1","sequence":1,"status":"COMPLETED",\
                "safe_projection":{"tokens":10}}}
                """;
    }
}
