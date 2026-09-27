package com.observability.ingest;

import java.util.List;
import java.util.Optional;

/** Read model for {@code obs_system} and {@code obs_system_producer}. */
public interface SystemDirectory {

    List<RegisteredSystem> systems();

    Optional<String> systemKeyForProducer(String producer);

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
