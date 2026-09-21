package com.observability.security.dto;

/** Browser CSRF metadata; the only secret is the short-lived CSRF token itself. */
public record CsrfResponse(String token, String headerName, String parameterName) {
}
