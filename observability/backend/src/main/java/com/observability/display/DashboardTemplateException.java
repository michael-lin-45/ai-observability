package com.observability.display;

import org.springframework.http.HttpStatus;

import java.util.Map;

/** Domain exception for dashboard template lifecycle, validation, drift, and binding errors. */
public class DashboardTemplateException extends RuntimeException {

    private final HttpStatus status;
    private final String code;
    private final Map<String, Object> details;

    public DashboardTemplateException(HttpStatus status, String code, String message, Map<String, Object> details) {
        super(message == null || message.isBlank() ? code : message);
        this.status = status;
        this.code = code;
        this.details = details == null ? Map.of() : Map.copyOf(details);
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getCode() {
        return code;
    }

    public Map<String, Object> getDetails() {
        return details;
    }

    public static DashboardTemplateException badRequest(String code, String message) {
        return new DashboardTemplateException(HttpStatus.BAD_REQUEST, code, message, Map.of());
    }

    public static DashboardTemplateException badRequest(String code, String message, Map<String, Object> details) {
        return new DashboardTemplateException(HttpStatus.BAD_REQUEST, code, message, details);
    }

    public static DashboardTemplateException forbidden(String code, String message) {
        return new DashboardTemplateException(HttpStatus.FORBIDDEN, code, message, Map.of());
    }

    public static DashboardTemplateException notFound(String code, String message) {
        return new DashboardTemplateException(HttpStatus.NOT_FOUND, code, message, Map.of());
    }

    public static DashboardTemplateException conflict(String code, String message) {
        return new DashboardTemplateException(HttpStatus.CONFLICT, code, message, Map.of());
    }

    public static DashboardTemplateException conflict(String code, String message, Map<String, Object> details) {
        return new DashboardTemplateException(HttpStatus.CONFLICT, code, message, details);
    }
}
