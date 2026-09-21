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
