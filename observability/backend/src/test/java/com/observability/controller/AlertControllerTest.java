package com.observability.controller;

import com.observability.dto.ApiResponse;
import com.observability.model.AlertEvent;
import com.observability.security.CurrentUserPrincipal;
import com.observability.security.SecurityAuditService;
import com.observability.security.SystemScopeService;
import com.observability.service.AlertService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AlertControllerTest {

    @Test
    void outOfScopeEventGetAckResolveReturnHttp404AndRecordAccessDeniedAudit() {
        AlertService alertService = mock(AlertService.class);
        SystemScopeService scopeService = mock(SystemScopeService.class);
        SecurityAuditService auditService = mock(SecurityAuditService.class);
        CurrentUserPrincipal principal = mock(CurrentUserPrincipal.class);
        HttpServletRequest request = new MockHttpServletRequest();

        AlertController controller = new AlertController(alertService);
        ReflectionTestUtils.setField(controller, "systemScopeService", scopeService);
        ReflectionTestUtils.setField(controller, "securityAuditService", auditService);

        when(scopeService.requireReadableSystems(null, principal))
                .thenReturn(List.of("mbank-demo"));
        AlertEvent foreign = AlertEvent.builder()
                .id(42L)
                .systemKey("other-system")
                .status("FIRING")
                .build();
        when(alertService.getEvent(42L)).thenReturn(foreign);

        ResponseEntity<ApiResponse<Map<String, Object>>> getRes =
                controller.getEvent(42L, null, principal, request);
        ResponseEntity<ApiResponse<Map<String, Object>>> ackRes =
                controller.ackEvent(42L, null, new AlertController.AckEventRequest("out of scope"), principal, request);
        ResponseEntity<ApiResponse<Map<String, Object>>> resolveRes =
                controller.resolveEvent(42L, null, principal, request);

        for (ResponseEntity<ApiResponse<Map<String, Object>>> res : new ResponseEntity[]{getRes, ackRes, resolveRes}) {
            assertThat(res.getStatusCode().value()).isEqualTo(404);
            assertThat(res.getBody()).isNotNull();
            assertThat(res.getBody().getCode()).isEqualTo(404);
            assertThat(res.getBody().getMessage()).isEqualTo("Alert event not found: 42");
        }
        verify(alertService, never()).ackEvent(eq(42L), any(), any(), any());
        verify(alertService, never()).resolveEvent(42L);
        verify(auditService, times(3)).record(
                eq(principal),
                eq("ACCESS_DENIED"),
                eq("ALERT_EVENT"),
                eq("42"),
                eq("DENIED"),
                eq(Map.of("deniedSystemKey", "other-system", "reason", "ALERT_EVENT_OUT_OF_SCOPE")),
                eq(request));
    }

    @Test
    void missingEventReturnsHttp404WithoutAuditAndNullAuditServiceIsSafe() {
        AlertService alertService = mock(AlertService.class);
        SystemScopeService scopeService = mock(SystemScopeService.class);
        SecurityAuditService auditService = mock(SecurityAuditService.class);
        CurrentUserPrincipal principal = mock(CurrentUserPrincipal.class);
        HttpServletRequest request = new MockHttpServletRequest();

        AlertController controller = new AlertController(alertService);
        ReflectionTestUtils.setField(controller, "systemScopeService", scopeService);
        ReflectionTestUtils.setField(controller, "securityAuditService", auditService);

        when(scopeService.requireReadableSystems(null, principal))
                .thenReturn(List.of("mbank-demo"));
        when(alertService.getEvent(99L)).thenReturn(null);

        ResponseEntity<ApiResponse<Map<String, Object>>> missingRes =
                controller.getEvent(99L, null, principal, request);
        assertThat(missingRes.getStatusCode().value()).isEqualTo(404);
        verifyNoInteractions(auditService);

        // Null audit service must not fail on out-of-scope access
        ReflectionTestUtils.setField(controller, "securityAuditService", null);
        when(alertService.getEvent(100L)).thenReturn(AlertEvent.builder().id(100L).systemKey("other-system").build());
        ResponseEntity<ApiResponse<Map<String, Object>>> noAuditRes =
                controller.ackEvent(100L, null, null, principal, request);
        assertThat(noAuditRes.getStatusCode().value()).isEqualTo(404);
    }

    @Test
    void inScopeEventGetAckResolveReturnHttp200() {
        AlertService alertService = mock(AlertService.class);
        SystemScopeService scopeService = mock(SystemScopeService.class);
        SecurityAuditService auditService = mock(SecurityAuditService.class);
        CurrentUserPrincipal principal = mock(CurrentUserPrincipal.class);
        HttpServletRequest request = new MockHttpServletRequest();

        AlertController controller = new AlertController(alertService);
        ReflectionTestUtils.setField(controller, "systemScopeService", scopeService);
        ReflectionTestUtils.setField(controller, "securityAuditService", auditService);

        when(scopeService.requireReadableSystems(null, principal))
                .thenReturn(List.of("mbank-demo"));
        AlertEvent event = AlertEvent.builder().id(7L).systemKey("mbank-demo").status("FIRING").build();
        AlertEvent acked = AlertEvent.builder().id(7L).systemKey("mbank-demo").status("ACKED").build();
        AlertEvent resolved = AlertEvent.builder().id(7L).systemKey("mbank-demo").status("RESOLVED").build();
        when(alertService.getEvent(7L)).thenReturn(event);
        when(principal.getUsername()).thenReturn("operator");
        when(alertService.ackEvent(7L, "mbank-demo", "operator", "  reviewed by on-call  ")).thenReturn(acked);
        when(alertService.ackEvent(7L, "mbank-demo", "operator", "x".repeat(513)))
                .thenThrow(new IllegalArgumentException("Acknowledgment note is limited to 512 characters"));
        when(alertService.ackEvent(7L, "mbank-demo", "operator", null)).thenReturn(resolved);
        when(alertService.resolveEvent(7L)).thenReturn(resolved);
        when(alertService.toEventVO(any(AlertEvent.class)))
                .thenAnswer(inv -> Map.of("id", ((AlertEvent) inv.getArgument(0)).getId(),
                        "status", ((AlertEvent) inv.getArgument(0)).getStatus()));

        ResponseEntity<ApiResponse<Map<String, Object>>> getRes =
                controller.getEvent(7L, null, principal, request);
        ResponseEntity<ApiResponse<Map<String, Object>>> ackRes =
                controller.ackEvent(7L, null, new AlertController.AckEventRequest("  reviewed by on-call  "), principal, request);
        ResponseEntity<ApiResponse<Map<String, Object>>> tooLong =
                controller.ackEvent(7L, null, new AlertController.AckEventRequest("x".repeat(513)), principal, request);
        ResponseEntity<ApiResponse<Map<String, Object>>> conflict =
                controller.ackEvent(7L, null, null, principal, request);
        ResponseEntity<ApiResponse<Map<String, Object>>> resolveRes =
                controller.resolveEvent(7L, null, principal, request);

        assertThat(getRes.getStatusCode().value()).isEqualTo(200);
        assertThat(ackRes.getStatusCode().value()).isEqualTo(200);
        assertThat(ackRes.getBody().getData()).containsEntry("status", "ACKED");
        assertThat(tooLong.getStatusCode().value()).isEqualTo(400);
        assertThat(conflict.getStatusCode().value()).isEqualTo(409);
        assertThat(conflict.getBody().getData()).isNull();
        verify(alertService, times(3)).ackEvent(eq(7L), eq("mbank-demo"), eq("operator"), any());
        assertThat(resolveRes.getStatusCode().value()).isEqualTo(200);
        assertThat(resolveRes.getBody().getData()).containsEntry("status", "RESOLVED");
        verifyNoInteractions(auditService);
    }

    @Test
    void acknowledgmentRequiresAuthenticatedUserPrincipalBeforeLookingUpTheEvent() {
        AlertService alertService = mock(AlertService.class);
        AlertController controller = new AlertController(alertService);

        var response = controller.ackEvent(7L, null, null, null, new MockHttpServletRequest());

        assertThat(response.getStatusCode().value()).isEqualTo(401);
        verifyNoInteractions(alertService);
    }
}
