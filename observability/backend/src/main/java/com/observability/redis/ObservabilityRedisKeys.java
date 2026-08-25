package com.observability.redis;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Arrays;

/** Central builder for versioned, environment-scoped observability Redis keys. */
@Component
public final class ObservabilityRedisKeys {

    private final String namespace;

    public ObservabilityRedisKeys(
            @Value("${observability.metrics.cache.namespace:workbuddy:obs:v1:demo}")
            String namespace) {
        String normalized = namespace == null ? "" : namespace.trim();
        while (normalized.endsWith(":")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        if (normalized.isBlank() || containsLineBreak(normalized)) {
            throw new IllegalArgumentException("Redis namespace is invalid");
        }
        this.namespace = normalized;
    }

    public String key(String... segments) {
        if (segments == null || segments.length == 0) {
            throw new IllegalArgumentException("Redis key requires at least one segment");
        }
        Arrays.stream(segments).forEach(this::validateSegment);
        return namespace + ":" + String.join(":", segments);
    }

    public String prefix(String domain) {
        return key(domain) + ":";
    }

    public String namespace() {
        return namespace;
    }

    private void validateSegment(String segment) {
        if (segment == null || segment.isBlank() || segment.contains(":")
                || containsLineBreak(segment)) {
            throw new IllegalArgumentException("Redis key segment is invalid");
        }
    }

    private static boolean containsLineBreak(String value) {
        return value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0;
    }
}
