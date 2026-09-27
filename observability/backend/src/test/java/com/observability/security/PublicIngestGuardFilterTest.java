package com.observability.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.util.ContentCachingRequestWrapper;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

class PublicIngestGuardFilterTest {

    @Test
    void unknownLengthBodyIsStillRejectedAfterReadingTheStreamLimit() throws Exception {
        MockHttpServletRequest base = new MockHttpServletRequest("POST", "/api/v1/public/business-events");
        base.setRemoteAddr("198.51.100.55");
        base.setContent(new byte[(int) PublicIngestGuardFilter.MAX_PUBLIC_BODY_BYTES + 1]);
        HttpServletRequest unknownLength = new ContentCachingRequestWrapper(base) {
            @Override
            public long getContentLengthLong() {
                return -1;
            }

            @Override
            public int getContentLength() {
                return -1;
            }
        };
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean chainCalled = new AtomicBoolean();
        PublicIngestGuardFilter filter = new PublicIngestGuardFilter(
                new PublicIngestRateLimiter(60),
                ClientIdentityResolver.loopbackOnly(),
                new JsonSecurityResponseWriter(new ObjectMapper()));

        filter.doFilter(unknownLength, response, (request, result) -> chainCalled.set(true));

        assertThat(response.getStatus()).isEqualTo(413);
        assertThat(chainCalled).isFalse();
    }
}
