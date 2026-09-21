package com.observability.security;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.bind.MissingServletRequestParameterException;

import java.util.Map;
import java.util.LinkedHashMap;

/** Uniform JSON errors for security-admin controllers; filter-chain 401/403 stays untouched. */
@RestControllerAdvice(basePackages = "com.observability.security")
public class SecurityAdminExceptionHandler {

    @ExceptionHandler(SecurityAdminException.class)
    public ResponseEntity<Map<String, Object>> handle(SecurityAdminException exception) {
        return error(exception.getHttpStatus(), exception.getCode(), exception.getMessage(),
                exception.getDetails().isEmpty() ? null : exception.getDetails());
    }

    @ExceptionHandler({ObjectOptimisticLockingFailureException.class, DataIntegrityViolationException.class})
    public ResponseEntity<Map<String, Object>> handleConflict(Exception ignored) {
        return error(HttpStatus.CONFLICT.value(), 409102, "SECURITY_DATA_CONFLICT", null);
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class,
            MissingServletRequestParameterException.class, IllegalArgumentException.class})
    public ResponseEntity<Map<String, Object>> handleBadRequest(Exception ignored) {
        return error(HttpStatus.BAD_REQUEST.value(), 400102, "INVALID_SECURITY_REQUEST", null);
    }

    private ResponseEntity<Map<String, Object>> error(int status, int code, String message, Object data) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", code);
        body.put("message", message);
        body.put("data", data);
        return ResponseEntity.status(status).body(body);
    }
}
