package com.observability.security.dto;

import java.util.List;

/** Stable page envelope used by security administration tables. */
public record PageResponse<T>(
        List<T> content,
        int page,
        int size,
        long totalElements,
        int totalPages,
        String sort) {
}
