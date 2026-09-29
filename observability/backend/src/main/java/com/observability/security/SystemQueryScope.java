package com.observability.security;

import java.util.Set;

/**
 * What the server decided an account may read: the optional narrowing key plus the authorized range.
 * The requested key can only shrink {@code visibleSystemKeys}; it never widens it (R-41, I-14).
 */
public record SystemQueryScope(String requestedSystemKey, Set<String> visibleSystemKeys) {

    public static SystemQueryScope none() {
        return new SystemQueryScope(null, Set.of());
    }
}
