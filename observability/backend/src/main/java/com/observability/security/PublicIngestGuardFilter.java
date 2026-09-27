package com.observability.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpMethod;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Set;

/** Exact-path body-size and per-client rate guard for public browser ingest. */
public final class PublicIngestGuardFilter extends OncePerRequestFilter {

    public static final long MAX_PUBLIC_BODY_BYTES = 64 * 1024L;
    private static final Set<String> PUBLIC_POST_PATHS = Set.of(
            "/api/v1/public/business-events",
            "/api/v1/public/answer-feedback");

    private final PublicIngestRateLimiter rateLimiter;
    private final ClientIdentityResolver clientIdentity;
    private final JsonSecurityResponseWriter responseWriter;

    public PublicIngestGuardFilter(PublicIngestRateLimiter rateLimiter,
                                   ClientIdentityResolver clientIdentity,
                                   JsonSecurityResponseWriter responseWriter) {
        this.rateLimiter = rateLimiter;
        this.clientIdentity = clientIdentity;
        this.responseWriter = responseWriter;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        if (!isPublicPost(request)) {
            filterChain.doFilter(request, response);
            return;
        }
        if (request.getContentLengthLong() > MAX_PUBLIC_BODY_BYTES) {
            responseWriter.write(response, 413, 413001, "PAYLOAD_TOO_LARGE");
            return;
        }
        HttpServletRequest boundedRequest;
        try {
            boundedRequest = new LimitedBodyRequest(request, MAX_PUBLIC_BODY_BYTES);
        } catch (PayloadTooLargeException ignored) {
            responseWriter.write(response, 413, 413001, "PAYLOAD_TOO_LARGE");
            return;
        }
        if (!rateLimiter.allow(clientKey(request))) {
            responseWriter.write(response, 429, 429001, "RATE_LIMITED");
            return;
        }
        filterChain.doFilter(boundedRequest, response);
    }

    static boolean isPublicPost(HttpServletRequest request) {
        if (!HttpMethod.POST.matches(request.getMethod())) {
            return false;
        }
        String path = request.getRequestURI();
        String contextPath = request.getContextPath();
        if (contextPath != null && !contextPath.isEmpty() && path.startsWith(contextPath)) {
            path = path.substring(contextPath.length());
        }
        return PUBLIC_POST_PATHS.contains(path);
    }

    private String clientKey(HttpServletRequest request) {
        // The socket peer is the default identity; a forwarded header is only honored behind a
        // configured trusted proxy, because a public browser must never choose its own rate bucket.
        // Per-end-user limits behind a NAT still belong to the edge proxy (Task 7 / §10).
        return clientIdentity.resolve(request);
    }

    private static final class PayloadTooLargeException extends IOException {
    }

    private static final class LimitedBodyRequest extends HttpServletRequestWrapper {

        private final byte[] body;

        private LimitedBodyRequest(HttpServletRequest request, long maxBytes)
                throws IOException {
            super(request);
            ByteArrayOutputStream output = new ByteArrayOutputStream((int) Math.min(maxBytes, 8192));
            try (InputStream input = request.getInputStream()) {
                byte[] buffer = new byte[8192];
                long total = 0;
                int read;
                while ((read = input.read(buffer)) != -1) {
                    total += read;
                    if (total > maxBytes) {
                        throw new PayloadTooLargeException();
                    }
                    output.write(buffer, 0, read);
                }
            }
            this.body = output.toByteArray();
        }

        @Override
        public ServletInputStream getInputStream() {
            ByteArrayInputStream input = new ByteArrayInputStream(body);
            return new ServletInputStream() {
                @Override
                public int read() {
                    return input.read();
                }

                @Override
                public int read(byte[] bytes, int offset, int length) {
                    return input.read(bytes, offset, length);
                }

                @Override
                public boolean isFinished() {
                    return input.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener readListener) {
                    // Synchronous MVC reads the stream.  No async listener is needed.
                }
            };
        }

        @Override
        public BufferedReader getReader() {
            String encoding = getCharacterEncoding();
            return new BufferedReader(new InputStreamReader(getInputStream(),
                    encoding == null ? StandardCharsets.UTF_8 : java.nio.charset.Charset.forName(encoding)));
        }

        @Override
        public int getContentLength() {
            return body.length;
        }

        @Override
        public long getContentLengthLong() {
            return body.length;
        }
    }
}
