package com.observability.controller;

import com.observability.ingest.ProfileMetricDispositionView;
import com.observability.ingest.SourceCapabilityRegistry;
import com.observability.ingest.SystemDirectory;
import com.observability.metrics.NativeToolSourcePreview;
import com.observability.security.PermissionCodes;
import com.observability.security.SystemQueryScope;
import com.observability.security.SystemScopeRequestParser.ParsedScopeRequest;
import com.observability.security.SystemScopeService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Real method-security proxy and scope resolver; no HTTP server or bank input. */
class NativeToolSourceAuthorizationTest {
    private AnnotationConfigApplicationContext context;
    private SourceCapabilityController controller;
    private SystemScopeService scopes;
    private NativeToolSourcePreview source;
    private final MockHttpServletRequest request =
            new MockHttpServletRequest("GET", "/api/v1/source-capabilities/native-tool-count");

    @Configuration
    @EnableMethodSecurity(proxyTargetClass = true)
    static class Config {
        @Bean SystemScopeService scopes() { return mock(SystemScopeService.class); }
        @Bean NativeToolSourcePreview source() { return mock(NativeToolSourcePreview.class); }
        @Bean SourceCapabilityController controller(SystemScopeService scopes, NativeToolSourcePreview source) {
            return new SourceCapabilityController(mock(SourceCapabilityRegistry.class), scopes,
                    mock(SystemDirectory.class), mock(ProfileMetricDispositionView.class), source);
        }
    }

    @BeforeEach void open() {
        context = new AnnotationConfigApplicationContext(Config.class);
        controller = context.getBean(SourceCapabilityController.class);
        scopes = context.getBean(SystemScopeService.class);
        source = context.getBean(NativeToolSourcePreview.class);
        when(scopes.resolveScope(eq(ParsedScopeRequest.singleSystem(NativeToolSourcePreview.SYSTEM)),
                eq(PermissionCodes.OBS_METRICS_READ), isNull(), same(request)))
                .thenReturn(new SystemQueryScope(NativeToolSourcePreview.SYSTEM, Set.of(NativeToolSourcePreview.SYSTEM)));
    }
    @AfterEach void close() { SecurityContextHolder.clearContext(); context.close(); }

    private void signIn(String permission) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "test-reader", "", List.of(new SimpleGrantedAuthority(permission))));
    }
    private Map<String,String> params() {
        return Map.of("systemKey", NativeToolSourcePreview.SYSTEM, "toolName", "execute_transfer",
                "from", "2026-11-26T17:16:30Z", "to", "2026-11-26T17:18:15Z");
    }

    @Test void anonymousCannotInvokeMethodOrReadSource() {
        assertThatThrownBy(() -> controller.toolCount(params(), null, request))
                .isInstanceOf(AuthenticationCredentialsNotFoundException.class);
        verifyNoInteractions(source, scopes);
    }
    @Test void anotherBusinessReadPermissionDoesNotAuthorizeMetricSource() {
        signIn("OBS_LOG_READ");
        assertThatThrownBy(() -> controller.toolCount(params(), null, request)).isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(source, scopes);
    }
    @Test void metricsReadStillCannotBypassSystemGrant() {
        signIn("OBS_METRICS_READ");
        when(scopes.resolveScope(eq(ParsedScopeRequest.singleSystem(NativeToolSourcePreview.SYSTEM)),
                eq(PermissionCodes.OBS_METRICS_READ), isNull(), same(request)))
                .thenThrow(new AccessDeniedException("not granted"));
        assertThatThrownBy(() -> controller.toolCount(params(), null, request)).isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(source);
    }
    @Test void scopedReaderGetsEchoedScopeAndOnlyServerResolvedQuery() {
        signIn("OBS_METRICS_READ");
        var result = controller.toolCount(params(), null, request);
        assertThat(result.getMeta()).containsEntry("applied_systems", List.of(NativeToolSourcePreview.SYSTEM));
        verify(source).preview(argThat(query -> query.readableSystemKeys().equals(List.of(NativeToolSourcePreview.SYSTEM))
                && query.metricId().equals(NativeToolSourcePreview.SOURCE_ID)
                && query.tags().equals(Map.of("tool_name", "execute_transfer"))
                && query.from().equals(Instant.parse("2026-11-26T17:16:30Z"))));
    }
    @Test void arbitraryQueryAndPerTurnSelectorsNeverReachSource() {
        signIn("OBS_METRICS_READ");
        for (String key : List.of("query", "producer", "runId", "sessionId")) {
            var request = new HashMap<>(params()); request.put(key, "untrusted");
            assertThatThrownBy(() -> controller.toolCount(request, null, this.request)).isInstanceOf(IllegalArgumentException.class);
        }
        verifyNoInteractions(source);
    }
    @Test void allSystemQueryCannotWidenThisFixedSource() {
        signIn("OBS_METRICS_READ");
        when(scopes.resolveScope(eq(ParsedScopeRequest.authorizedSet()),
                eq(PermissionCodes.OBS_METRICS_READ), isNull(), same(request)))
                .thenReturn(new SystemQueryScope(null, Set.of(NativeToolSourcePreview.SYSTEM, "other")));
        var request = new HashMap<>(params()); request.remove("systemKey");
        assertThatThrownBy(() -> controller.toolCount(request, null, this.request)).isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(source);
    }
    @Test void malformedWindowNeverReachesSource() {
        signIn("OBS_METRICS_READ");
        var request = new HashMap<>(params()); request.put("to", "not-a-date");
        assertThatThrownBy(() -> controller.toolCount(request, null, this.request)).isInstanceOf(java.time.format.DateTimeParseException.class);
        verifyNoInteractions(source);
    }
}
