package com.observability.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

class IngestTokenFilterTest {
    @Test
    void validIngestRetriesDuringSchemaSetupAndSucceedsOnlyAfterReadiness() throws Exception {
        String value = UUID.randomUUID().toString();
        AtomicBoolean ready = new AtomicBoolean();
        var filter = new IngestTokenFilter(value, new JsonSecurityResponseWriter(new ObjectMapper()),
                java.util.Set.of("support"), com.observability.ingest.NativeDiagnosticIngress.disabled(), ready::get);
        for (int expected : new int[]{401, 503, 200}) {
            var request = new MockHttpServletRequest("POST", "/v1/logs");
            if (expected != 401) request.addHeader("Authorization", "Bearer " + value);
            ready.set(expected == 200);
            var response = new MockHttpServletResponse();
            AtomicBoolean called = new AtomicBoolean();
            filter.doFilter(request, response, (req, res) -> called.set(true));
            assertThat(response.getStatus()).isEqualTo(expected);
            assertThat(called.get()).isEqualTo(expected == 200);
        }
    }


    @Test
    void nativeWriterNameInAnUnrelatedSystemKeepsItsExistingRoutes() throws Exception {
        for (String deployment : new String[] {"", "dify"}) {
            String token = UUID.randomUUID().toString();
            String bindings = IngestTokenFilter.digest(token) + ":other:df-native";
            if (!deployment.isEmpty()) {
                bindings += "," + IngestTokenFilter.digest(UUID.randomUUID().toString()) + ":dify:df-agent"
                        + "," + IngestTokenFilter.digest(UUID.randomUUID().toString()) + ":dify:df-native";
            }
            var filter = new IngestTokenFilter("", new JsonSecurityResponseWriter(new ObjectMapper()),
                    java.util.Set.of("other", "dify"), com.observability.ingest.NativeDiagnosticIngress.disabled(),
                    () -> true, bindings, "", false,
                    new GraphWriterBindings(deployment.isEmpty() ? "" : "dify:df-agent"), deployment);
            var req = new MockHttpServletRequest("POST", "/v1/logs");
            req.addHeader("Authorization", "Bearer " + token);
            var res = new MockHttpServletResponse();
            AtomicBoolean called = new AtomicBoolean();
            filter.doFilter(req, res, (ignored, response) -> called.set(true));
            assertThat(res.getStatus()).isEqualTo(200);
            assertThat(called.get()).isTrue();
        }
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void emptyConfiguredTokenFailsClosedEvenWhenAHeaderIsPresented() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/v1/logs");
        request.addHeader("Authorization", "Bearer anything");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean chainCalled = new AtomicBoolean();

        new IngestTokenFilter("", new JsonSecurityResponseWriter(new ObjectMapper()))
                .doFilter(request, response, (ignored, ignoredResponse) -> chainCalled.set(true));

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(chainCalled).isFalse();
    }

    @Test
    void exactSessionEventPostIsMachineOnly() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/sessions/events");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean chainCalled = new AtomicBoolean();
        String configuredToken = "test-ingest-" + UUID.randomUUID();

        new IngestTokenFilter(configuredToken, new JsonSecurityResponseWriter(new ObjectMapper()))
                .doFilter(request, response, (ignored, ignoredResponse) -> chainCalled.set(true));

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(chainCalled).isFalse();
    }
}
