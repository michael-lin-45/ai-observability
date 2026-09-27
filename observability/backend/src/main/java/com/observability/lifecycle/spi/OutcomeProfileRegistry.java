package com.observability.lifecycle.spi;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/** Exact domain/version lookup. Unknown versions fail closed instead of falling back to a newer profile. */
public final class OutcomeProfileRegistry {
    private final Map<Key, OutcomeProfile> profiles;

    public OutcomeProfileRegistry(Collection<? extends OutcomeProfile> profiles) {
        Map<Key, OutcomeProfile> indexed = new LinkedHashMap<>();
        if (profiles != null) {
            for (OutcomeProfile profile : profiles) {
                Key key = new Key(required(profile.businessDomain(), "businessDomain"),
                        required(profile.sourceSchemaVersion(), "sourceSchemaVersion"));
                if (indexed.putIfAbsent(key, profile) != null) {
                    throw new IllegalArgumentException("duplicate outcome profile: " + key);
                }
            }
        }
        this.profiles = Map.copyOf(indexed);
    }

    public Optional<OutcomeProfile> find(String businessDomain, String sourceSchemaVersion) {
        if (businessDomain == null || sourceSchemaVersion == null) return Optional.empty();
        return Optional.ofNullable(profiles.get(new Key(businessDomain, sourceSchemaVersion)));
    }

    public OutcomeProfile require(String businessDomain, String sourceSchemaVersion) {
        return find(businessDomain, sourceSchemaVersion)
                .orElseThrow(() -> new UnsupportedOperationException(
                        "UNSUPPORTED_OUTCOME_PROFILE: " + businessDomain + "@" + sourceSchemaVersion));
    }

    private static String required(String value, String name) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(name + " is required");
        return value.trim();
    }

    private record Key(String businessDomain, String sourceSchemaVersion) { }
}
