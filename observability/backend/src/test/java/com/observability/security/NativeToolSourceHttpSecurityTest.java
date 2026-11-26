package com.observability.security;

import com.observability.ObservabilityBackendApplication;
import com.observability.metrics.NativeToolSourcePreview;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Real application HTTP security chain; only scope/source dependencies are isolated. */
@SpringBootTest(classes = ObservabilityBackendApplication.class, webEnvironment = SpringBootTest.WebEnvironment.MOCK,
    properties = {"spring.jpa.hibernate.ddl-auto=none", "spring.sql.init.mode=never",
        "observability.demo.seed-business-events=false", "observability.alerts.scheduler-enabled=false",
        "observability.metrics.cache.enabled=false", "observability.retention.days=0"})
@AutoConfigureMockMvc
class NativeToolSourceHttpSecurityTest {
    private static final String DB = "jdbc:h2:mem:native-tool-source-security-" + UUID.randomUUID()
            + ";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE";
    private static final String ADMIN = "private-test-admin-" + UUID.randomUUID();
    private static final String PASSWORD = "A-" + UUID.randomUUID() + "!9";
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> DB);
        registry.add("OBS_BOOTSTRAP_ADMIN_USERNAME", () -> ADMIN);
        registry.add("OBS_BOOTSTRAP_ADMIN_PASSWORD", () -> PASSWORD);
    }
    @Autowired MockMvc http;
    @MockitoBean SystemScopeService scopes;
    @MockitoBean NativeToolSourcePreview source;

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request() {
        return get("/api/v1/source-capabilities/native-tool-count")
                .param("systemKey", NativeToolSourcePreview.SYSTEM).param("toolName", "execute_transfer")
                .param("from", "2026-11-26T17:16:30Z").param("to", "2026-11-26T17:18:15Z");
    }
    @Test void anonymousIs401AndReadsNothing() throws Exception {
        http.perform(request()).andExpect(status().isUnauthorized());
        verifyNoInteractions(source);
    }
    @Test void otherReadAuthorityIs403AndReadsNothing() throws Exception {
        http.perform(request().with(user("logs-only").authorities(() -> "OBS_LOG_READ")))
                .andExpect(status().isForbidden());
        verifyNoInteractions(source);
    }
    @Test void metricsAuthorityReachesScopedExistingControllerThroughSecurityChain() throws Exception {
        when(scopes.requireReadableSystems(eq(NativeToolSourcePreview.SYSTEM), isNull()))
                .thenReturn(List.of(NativeToolSourcePreview.SYSTEM));
        http.perform(request().with(user("metric-reader").authorities(() -> "OBS_METRICS_READ")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.meta.applied_systems[0]").value(NativeToolSourcePreview.SYSTEM));
        verify(source).preview(any());
    }
}
