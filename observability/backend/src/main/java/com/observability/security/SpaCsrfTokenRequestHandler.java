package com.observability.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.csrf.CsrfTokenRequestHandler;
import org.springframework.security.web.csrf.XorCsrfTokenRequestAttributeHandler;
import org.springframework.util.StringUtils;

import java.util.function.Supplier;

/**
 * Spring Security's SPA handler: expose the raw token through the cookie and
 * resolve JavaScript headers plainly while retaining XOR/BREACH protection
 * for server-rendered request attributes.
 */
public final class SpaCsrfTokenRequestHandler implements CsrfTokenRequestHandler {

    /** Request attribute used by the JSON csrf endpoint to return the cookie's raw token. */
    public static final String RAW_TOKEN_ATTRIBUTE = SpaCsrfTokenRequestHandler.class.getName() + ".rawToken";

    private final CsrfTokenRequestHandler plain = new CsrfTokenRequestAttributeHandler();
    private final CsrfTokenRequestHandler xor = new XorCsrfTokenRequestAttributeHandler();

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response,
                       Supplier<CsrfToken> csrfToken) {
        xor.handle(request, response, csrfToken);
        // Force CookieCsrfTokenRepository to emit XSRF-TOKEN on the csrf API.
        CsrfToken raw = csrfToken.get();
        request.setAttribute(RAW_TOKEN_ATTRIBUTE, raw.getToken());
    }

    @Override
    public String resolveCsrfTokenValue(HttpServletRequest request, CsrfToken csrfToken) {
        String headerValue = request.getHeader(csrfToken.getHeaderName());
        return (StringUtils.hasText(headerValue) ? plain : xor)
                .resolveCsrfTokenValue(request, csrfToken);
    }
}
