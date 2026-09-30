package com.observability.security;

import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import org.springframework.security.access.AccessDeniedException;

/**
 * What the server decided an account may read: the optional narrowing key plus the authorized range.
 * The requested key can only shrink {@code visibleSystemKeys}; it never widens it (R-41, I-14).
 */
public record SystemQueryScope(String requestedSystemKey, Set<String> visibleSystemKeys) {

    public static SystemQueryScope none() {
        return new SystemQueryScope(null, Set.of());
    }

    /**
     * The systems a read may touch: the authorized range, optionally narrowed to the single key the
     * caller sent. Three rules, identical for every read path (logs, metrics, traces, sessions):
     * no key means the whole authorized range and never "every system"; a key outside the grant is
     * refused instead of widening it; an account without any grant reads nothing.
     */
    public List<String> readableSystemKeys() {
        Set<String> visible = visibleSystemKeys == null ? Set.of() : visibleSystemKeys;
        if (requestedSystemKey == null || requestedSystemKey.isBlank()) {
            return List.copyOf(new TreeSet<>(visible));
        }
        String key = requestedSystemKey.trim();
        if (!visible.contains(key)) {
            throw new AccessDeniedException("systemKey is not granted: " + key);
        }
        return List.of(key);
    }
}
