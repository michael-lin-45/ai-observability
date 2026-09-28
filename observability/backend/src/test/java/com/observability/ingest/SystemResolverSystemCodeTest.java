package com.observability.ingest;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class SystemResolverSystemCodeTest {

    private final RegisteredSystem legacy = new RegisteredSystem(
            "legacy", "legacy-profile", Set.of("obs-probe-agent"), "demo", "ACTIVE", null);
    private final RegisteredSystem bank = new RegisteredSystem(
            "icbc", "icbc-profile", Set.of("icbc-agent"), "prod", "ACTIVE", "ICBC-MBANK");
    private final SystemResolver resolver = new SystemResolver(directory(legacy, bank));

    @Test
    void explicitRegisteredSystemCodeOverridesServiceName() {
        SystemResolution result = resolver.resolveResource(
                "obs-probe-agent", Map.of("system_code", "ICBC-MBANK"));

        assertThat(result).isEqualTo(SystemResolution.matched("icbc"));
    }

    @Test
    void unknownExplicitSystemCodeDoesNotFallBackToKnownServiceName() {
        SystemResolution result = resolver.resolveResource(
                "obs-probe-agent", Map.of("system_code", "NOT-REGISTERED"));

        assertThat(result.systemKey()).isEqualTo(SystemResolution.UNKNOWN);
        assertThat(result.reasonCode()).isEqualTo(SystemResolution.UNREGISTERED);
    }

    @Test
    void missingSystemCodeKeepsLegacyServiceNameFallback() {
        SystemResolution result = resolver.resolveResource("obs-probe-agent", Map.of());

        assertThat(result).isEqualTo(SystemResolution.matched("legacy"));
    }

    @Test
    void deploymentLocationAttributesDoNotBecomeSystemIdentity() {
        SystemResolution result = resolver.resolveResource(
                "unknown-agent", Map.of("data_center", "icbc", "node", "ICBC-MBANK"));

        assertThat(result.systemKey()).isEqualTo(SystemResolution.UNKNOWN);
    }

    private static SystemDirectory directory(RegisteredSystem... systems) {
        List<RegisteredSystem> registered = List.of(systems);
        return new SystemDirectory() {
            @Override
            public List<RegisteredSystem> systems() {
                return registered;
            }

            @Override
            public Optional<String> systemKeyForProducer(String producer) {
                return Optional.empty();
            }
        };
    }
}
