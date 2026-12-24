package com.observability.security;

import java.util.Map;

/** Safe, typed failures for security administration endpoints. */
public class SecurityAdminException extends RuntimeException {

    private final int httpStatus;
    private final int code;
    private final Map<String, Object> details;

    public SecurityAdminException(int httpStatus, int code, String message) {
        this(httpStatus, code, message, Map.of());
    }

    public SecurityAdminException(int httpStatus, int code, String message, Map<String, Object> details) {
        super(message);
        this.httpStatus = httpStatus;
        this.code = code;
        this.details = details == null ? Map.of() : Map.copyOf(details);
    }

    public int getHttpStatus() {
        return httpStatus;
    }

    public int getCode() {
        return code;
    }

    public Map<String, Object> getDetails() {
        return details;
    }

    public static SecurityAdminException badRequest(String message) {
        return new SecurityAdminException(400, 400101, message);
    }

    public static SecurityAdminException forbidden(String message) {
        return new SecurityAdminException(403, 403101, message);
    }

    public static SecurityAdminException forbidden(String message, Map<String, Object> details) {
        return new SecurityAdminException(403, 403101, message, details);
    }

    public static SecurityAdminException notFound(String message) {
        return new SecurityAdminException(404, 404101, message);
    }

    public static SecurityAdminException conflict(String message) {
        return new SecurityAdminException(409, 409101, message);
    }

    public static SecurityAdminException conflict(String message, Map<String, Object> details) {
        return new SecurityAdminException(409, 409101, message, details);
    }
}
