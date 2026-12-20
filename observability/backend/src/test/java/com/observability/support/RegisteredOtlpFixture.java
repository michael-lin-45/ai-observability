package com.observability.support;

import com.observability.ingest.RegisteredSystem;
import com.observability.ingest.SystemDirectory;
import com.observability.ingest.SystemResolver;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** Explicit resource registrations for parser tests which do not exercise discovery. */
public final class RegisteredOtlpFixture {
    private RegisteredOtlpFixture() {}

    public static SystemResolver resolver(String... services) {
        var registered = new RegisteredSystem("mbank-demo", "legacy-default-v1", Set.of(services), "demo", "ACTIVE");
        return new SystemResolver(new SystemDirectory() {
            public List<RegisteredSystem> systems() { return List.of(registered); }
            public Optional<String> systemKeyForProducer(String producer) { return Optional.empty(); }
        });
    }
}
