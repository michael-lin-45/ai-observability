package com.observability.metrics.catalog;

public enum ValueFormat {
    SCALAR,
    JSON,
    PYTHON_REPR;

    public static ValueFormat parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return SCALAR;
        }
        return switch (raw.trim().toLowerCase()) {
            case "json" -> JSON;
            case "python_repr" -> PYTHON_REPR;
            case "scalar" -> SCALAR;
            default -> throw new IllegalArgumentException("Unknown value format: " + raw);
        };
    }
}
