package com.observability.security;

import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import org.springframework.security.access.AccessDeniedException;

/**
 * What the server decided an account may read: optional single/multi-system narrowing keys,
 * the authorized range, selection kind, operation, and monotonic access/rollup revisions.
 * Requested keys can only shrink {@code visibleSystemKeys}; they never widen it (R-41, I-14, Topic 87 §4.1).
 */
public record SystemQueryScope(
        String requestedSystemKey,
        List<String> requestedSystemKeys,
        Set<String> visibleSystemKeys,
        String scopeKind,
        String operation,
        long accessRevision,
        long rollupRevision,
        String scopeRevision,
        String queryRevision) {

    public SystemQueryScope {
        requestedSystemKeys = requestedSystemKeys == null ? List.of() : List.copyOf(requestedSystemKeys);
        visibleSystemKeys = visibleSystemKeys == null ? Set.of() : Set.copyOf(visibleSystemKeys);
        if (scopeKind == null || scopeKind.isBlank()) {
            if (!requestedSystemKeys.isEmpty()) {
                scopeKind = (requestedSystemKey != null && !requestedSystemKey.isBlank() && requestedSystemKeys.size() == 1)
                        ? "SYSTEM" : "SUBSET";
            } else {
                scopeKind = (requestedSystemKey == null || requestedSystemKey.isBlank()) ? "AUTHORIZED_SET" : "SYSTEM";
            }
        }
        if (queryRevision == null || queryRevision.isBlank()) {
            queryRevision = "a" + accessRevision + ":r" + rollupRevision;
        }
    }

    /** Backwards-compatible 2-arg constructor retained for pre-87 callers and unit tests. */
    public SystemQueryScope(String requestedSystemKey, Set<String> visibleSystemKeys) {
        this(
                requestedSystemKey,
                (requestedSystemKey == null || requestedSystemKey.isBlank())
                        ? List.of()
                        : List.of(requestedSystemKey.trim()),
                visibleSystemKeys == null ? Set.of() : visibleSystemKeys,
                (requestedSystemKey == null || requestedSystemKey.isBlank()) ? "AUTHORIZED_SET" : "SYSTEM",
                null,
                1L,
                1L,
                null,
                "a1:r1");
    }

    public static SystemQueryScope none() {
        return new SystemQueryScope(null, Set.of());
    }

    /**
     * The systems a read may touch: the authorized range, optionally narrowed to the explicit
     * key or key subset the caller sent. Even a single unauthorized/unregistered/revoked key
     * fails uniformly with {@code SYSTEM_SCOPE_FORBIDDEN} (no existence leak, Topic 87 §4.1, B05).
     */
    public List<String> readableSystemKeys() {
        Set<String> visible = visibleSystemKeys == null ? Set.of() : visibleSystemKeys;
        if (requestedSystemKeys != null && !requestedSystemKeys.isEmpty()) {
            Set<String> resolved = new TreeSet<>();
            for (String raw : requestedSystemKeys) {
                if (raw == null || raw.isBlank()) {
                    throw new AccessDeniedException("SYSTEM_SCOPE_FORBIDDEN");
                }
                String key = raw.trim();
                if (!visible.contains(key)) {
                    throw new AccessDeniedException("SYSTEM_SCOPE_FORBIDDEN");
                }
                resolved.add(key);
            }
            return List.copyOf(resolved);
        }
        if (requestedSystemKey == null || requestedSystemKey.isBlank()) {
            return List.copyOf(new TreeSet<>(visible));
        }
        String key = requestedSystemKey.trim();
        if (!visible.contains(key)) {
            throw new AccessDeniedException("SYSTEM_SCOPE_FORBIDDEN");
        }
        return List.of(key);
    }

    public String effectiveScopeRevision() {
        if (scopeRevision != null && !scopeRevision.isBlank()) {
            return scopeRevision;
        }
        return SystemScopeService.revisionOf(readableSystemKeys());
    }
}
