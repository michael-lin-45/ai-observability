package com.observability.ingest;

import java.util.List;
import java.util.Optional;

/** Read model for {@code obs_system} and {@code obs_system_producer}. */
public interface SystemDirectory {

    List<RegisteredSystem> systems();

    Optional<String> systemKeyForProducer(String producer);

    default Optional<String> systemKeyForUpstreamCode(String upstreamSystemCode) {
        if (upstreamSystemCode == null || upstreamSystemCode.isBlank()) {
            return Optional.empty();
        }
        List<RegisteredSystem> matches = systems().stream()
                .filter(system -> upstreamSystemCode.trim().equals(system.upstreamSystemCode()))
                .toList();
        return matches.size() == 1 ? Optional.of(matches.get(0).systemKey()) : Optional.empty();
    }

    default boolean isKnownSystemKey(String systemKey) {
        if (systemKey == null || systemKey.isBlank()) {
            return false;
        }
        if (SystemResolution.UNKNOWN.equals(systemKey)) {
            return true;
        }
        return systems().stream().anyMatch(system -> system.systemKey().equals(systemKey));
    }
}
