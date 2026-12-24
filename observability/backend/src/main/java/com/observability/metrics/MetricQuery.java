package com.observability.metrics;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

import com.observability.security.SystemQueryScope;
import org.springframework.security.access.AccessDeniedException;

/** Backend-stable metric query; callers never submit PromQL. */
public record MetricQuery(
        String metricId,
        String canonicalName,
        Instant from,
        Instant to,
        String window,
        Map<String, String> tags,
        String systemKey,
        List<String> grantedSystemKeys,
        String operation,
        String scopeKind,
        long accessRevision,
        long rollupRevision,
        String ruleVersion) {

    /** Same identifier shape the ingest side writes into {@code metric_fact.system_key}. */
    private static final Pattern SYSTEM_KEY = Pattern.compile(com.observability.ingest.SystemIdentifiers.SYSTEM_PATTERN);

    public MetricQuery(
            String metricId,
            String canonicalName,
            Instant from,
            Instant to,
            String window,
            Map<String, String> tags) {
        this(metricId, canonicalName, from, to, window, tags, null, null, null, null, 1L, 1L, null);
    }

    public MetricQuery(
            String metricId,
            String canonicalName,
            Instant from,
            Instant to,
            String window,
            Map<String, String> tags,
            String systemKey) {
        this(metricId, canonicalName, from, to, window, tags, systemKey, null, null, null, 1L, 1L, null);
    }

    public MetricQuery(
            String metricId,
            String canonicalName,
            Instant from,
            Instant to,
            String window,
            Map<String, String> tags,
            String systemKey,
            List<String> grantedSystemKeys) {
        this(metricId, canonicalName, from, to, window, tags, systemKey, grantedSystemKeys, null, null, 1L, 1L, null);
    }

    public MetricQuery {
        Objects.requireNonNull(metricId, "metricId");
        Objects.requireNonNull(canonicalName, "canonicalName");
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        Objects.requireNonNull(window, "window");
        if (metricId.isBlank() || canonicalName.isBlank() || window.isBlank()) {
            throw new IllegalArgumentException("metricId, canonicalName and window must not be blank");
        }
        if (from.isAfter(to)) {
            throw new IllegalArgumentException("from must not be after to");
        }
        tags = tags == null ? Map.of() : Map.copyOf(tags);
        if (systemKey != null && !systemKey.isBlank()
                && !SYSTEM_KEY.matcher(systemKey).matches()) {
            throw new IllegalArgumentException("systemKey is not a registered identifier");
        }
        if (systemKey != null && systemKey.isBlank()) {
            systemKey = null;
        }
        // A null grant means "no server-side scope was resolved yet" and is refused at read time;
        // an empty grant means "resolved, and this account may read nothing" (R-41, I-14).
        grantedSystemKeys = grantedSystemKeys == null ? null : normalizeGrant(grantedSystemKeys);
    }

    public MetricQuery withSystemKey(String replacement) {
        return new MetricQuery(metricId, canonicalName, from, to, window, tags, replacement,
                grantedSystemKeys, operation, scopeKind, accessRevision, rollupRevision, ruleVersion);
    }

    /**
     * Attaches the range the server resolved for the current identity. The value must already be
     * the authorized set (or its narrowing); it is never taken from a request parameter.
     */
    public MetricQuery withGrantedSystemKeys(Collection<String> keys) {
        Objects.requireNonNull(keys, "grantedSystemKeys");
        return new MetricQuery(metricId, canonicalName, from, to, window, tags, systemKey,
                new java.util.ArrayList<>(keys), operation, scopeKind, accessRevision, rollupRevision, ruleVersion);
    }

    public MetricQuery withScopeMetadata(String operation,
                                         String scopeKind,
                                         long accessRevision,
                                         long rollupRevision,
                                         String ruleVersion) {
        return new MetricQuery(metricId, canonicalName, from, to, window, tags, systemKey,
                grantedSystemKeys, operation, scopeKind, accessRevision, rollupRevision, ruleVersion);
    }

    /** Attaches full server-resolved scope, selection kind, operation, and revisions. */
    public MetricQuery withScope(SystemQueryScope scope) {
        Objects.requireNonNull(scope, "scope");
        List<String> applied = scope.readableSystemKeys();
        String singleKey = applied.size() == 1 ? applied.get(0) : null;
        return new MetricQuery(
                metricId, canonicalName, from, to, window, tags,
                singleKey,
                applied,
                scope.operation(),
                scope.scopeKind(),
                scope.accessRevision(),
                scope.rollupRevision(),
                ruleVersion);
    }

    /**
     * The systems this query may read: the granted range, narrowed to the explicit request key when
     * one was sent. An ungranted explicit key is refused instead of widening the range, and a query
     * that carries no resolved grant is refused rather than treated as "all systems" - that was the
     * bypass ruled out by {@code 00} R-41 / I-14.
     */
    public List<String> readableSystemKeys() {
        if (grantedSystemKeys == null) {
            throw new AccessDeniedException(
                    "metric query carries no server-resolved system scope");
        }
        if (systemKey == null) {
            return grantedSystemKeys;
        }
        if (!grantedSystemKeys.contains(systemKey)) {
            throw new AccessDeniedException("SYSTEM_SCOPE_FORBIDDEN");
        }
        return List.of(systemKey);
    }

    /** True once the caller attached the server-resolved range; reads refuse before that. */
    public boolean hasResolvedSystemScope() {
        return grantedSystemKeys != null;
    }

    /**
     * Copies the authorized range, narrowing key, and revision metadata of {@code parent} onto this
     * query. Derived operands and recording-rule sub-reads must run under exactly the scope the
     * caller was granted; otherwise a derived metric would read every system the parent was not
     * allowed to see, or would widen a single-system filter back to the whole grant.
     * An unresolved parent stays unresolved, so the refusal is not lost by derivation.
     */
    public MetricQuery inheritSystemScopeFrom(MetricQuery parent) {
        if (parent == null || parent.grantedSystemKeys() == null) {
            return this;
        }
        MetricQuery scoped = withGrantedSystemKeys(parent.grantedSystemKeys())
                .withScopeMetadata(
                        parent.operation(),
                        parent.scopeKind(),
                        parent.accessRevision(),
                        parent.rollupRevision(),
                        parent.ruleVersion());
        return parent.systemKey() == null ? scoped : scoped.withSystemKey(parent.systemKey());
    }

    private static List<String> normalizeGrant(Collection<String> keys) {
        Set<String> normalized = new TreeSet<>();
        for (String key : keys) {
            if (key == null || !SYSTEM_KEY.matcher(key).matches()) {
                throw new IllegalArgumentException("granted systemKey is not a registered identifier");
            }
            normalized.add(key);
        }
        return List.copyOf(normalized);
    }
}
