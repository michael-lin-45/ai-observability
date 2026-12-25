package com.observability.security;

import com.observability.dto.ApiResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Maps {@link ScopeRequestException} globally to HTTP 400 with a structured error code.
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class ScopeExceptionHandler {

    @ExceptionHandler(ScopeRequestException.class)
    public ResponseEntity<ApiResponse<Void>> handleScopeRequestException(ScopeRequestException ex) {
        ApiResponse<Void> response = ApiResponse.error(HttpStatus.BAD_REQUEST.value(), ex.getMessage());
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("errorCode", ex.getCode());
        response.setMeta(meta);
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(response);
    }
}
