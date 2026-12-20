package com.observability.ingest;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Resolves {@code system_key} without guessing.
 * Order: producer map, explicit upstream system code, then {@code service.name} membership, then the
 * service-name + environment pair only when the service name is ambiguous.
 * A miss is {@code UNKNOWN}.
 */
@Component
public class SystemResolver {

    private final SystemDirectory directory;

    public SystemResolver(SystemDirectory directory) {
        this.directory = directory;
    }

    public SystemResolution resolveProducer(String producer) {
        if (producer == null || producer.isBlank()) {
            return SystemResolution.unregistered();
        }
        return directory.systemKeyForProducer(producer.trim())
                .map(SystemResolution::matched)
                .orElseGet(SystemResolution::unregistered);
    }

    /**
     * Resolve Studio identity by producer first and {@code space_id} (registered upstream code)
     * second. When both sources resolve but disagree, return UNKNOWN so the caller can quarantine
     * instead of silently attributing the trace to either system.
     */
    public SystemResolution resolveLowCode(String producer, String spaceId) {
        boolean hasProducer = producer != null && !producer.isBlank();
        boolean hasSpaceId = spaceId != null && !spaceId.isBlank();
        SystemResolution producerResolution = hasProducer
                ? resolveProducer(producer)
                : SystemResolution.unregistered();
        SystemResolution spaceResolution = hasSpaceId
                ? directory.systemKeyForUpstreamCode(spaceId.trim())
                        .map(SystemResolution::matched)
                        .orElseGet(SystemResolution::unregistered)
                : SystemResolution.unregistered();

        if (producerResolution.matched()) {
            if (spaceResolution.matched()
                    && !producerResolution.systemKey().equals(spaceResolution.systemKey())) {
                return new SystemResolution(SystemResolution.UNKNOWN, SystemResolution.CONFLICTING_IDENTITY);
            }
            return producerResolution;
        }
        if (hasSpaceId) {
            return spaceResolution;
        }
        return producerResolution;
    }

    public SystemResolution resolveResource(String serviceName, Map<String, String> resourceAttributes) {
        String legacy = resourceAttributes == null ? null : resourceAttributes.get("system_key");
        String standard = resourceAttributes == null ? null : resourceAttributes.get("obs.system.key");
        if (standard != null && legacy != null && !standard.equals(legacy)) {
            return new SystemResolution(SystemResolution.UNKNOWN, SystemResolution.CONFLICTING_IDENTITY);
        }
        String explicit = standard == null ? legacy : standard;
        if (explicit != null && explicit.isBlank()) return SystemResolution.unregistered();
        String producer = resourceAttributes == null ? null : resourceAttributes.get("producer.id");
        String code = resourceAttributes == null ? null : resourceAttributes.get("system_code");
        boolean hasExplicit = explicit != null && !explicit.isBlank();
        boolean hasProducer = producer != null && !producer.isBlank();
        if (hasExplicit || hasProducer) {
            var mapped = hasProducer ? resolveProducer(producer) : SystemResolution.unregistered();
            var codeSystem = code == null || code.isBlank() ? java.util.Optional.<String>empty() : directory.systemKeyForUpstreamCode(code.trim());
            if (hasExplicit) {
                if (hasProducer && !mapped.matched()) return SystemResolution.unregistered();
                if (!TelemetrySystemDiscovery.identifier(explicit) || SystemResolution.UNKNOWN.equalsIgnoreCase(explicit)) return SystemResolution.unregistered();
                if ((mapped.matched() && !explicit.equals(mapped.systemKey())) || codeSystem.filter(key -> !explicit.equals(key)).isPresent()) {
                    return new SystemResolution(SystemResolution.UNKNOWN, SystemResolution.CONFLICTING_IDENTITY);
                }
                return directory.systems().stream().anyMatch(system -> explicit.equals(system.systemKey()))
                        ? SystemResolution.matched(explicit) : SystemResolution.unregistered();
            }
            if (mapped.matched() && codeSystem.filter(key -> !mapped.systemKey().equals(key)).isPresent()) {
                return new SystemResolution(SystemResolution.UNKNOWN, SystemResolution.CONFLICTING_IDENTITY);
            }
            // An unknown declared producer must never silently inherit a bank service-name alias.
            return mapped;
        }
        String upstreamSystemCode = resourceAttributes == null
                ? null
                : resourceAttributes.get("system_code");
        if (upstreamSystemCode != null && !upstreamSystemCode.isBlank()) {
            return directory.systemKeyForUpstreamCode(upstreamSystemCode.trim())
                    .map(SystemResolution::matched)
                    .orElseGet(SystemResolution::unregistered);
        }

        String service = serviceName == null || serviceName.isBlank() ? "" : serviceName.trim();
        String environment = resourceAttributes == null
                ? null
                : resourceAttributes.get("deployment.environment.name");
        List<RegisteredSystem> byService = new ArrayList<>();
        for (RegisteredSystem system : directory.systems()) {
            if (system.resourceServiceNames().contains(service)) {
                byService.add(system);
            }
        }
        if (byService.size() == 1) {
            return SystemResolution.matched(byService.get(0).systemKey());
        }
        if (byService.size() > 1) {
            if (environment != null && !environment.isBlank()) {
                List<RegisteredSystem> byEnv = byService.stream()
                        .filter(system -> environment.equals(system.deploymentEnvironment()))
                        .toList();
                if (byEnv.size() == 1) {
                    return SystemResolution.matched(byEnv.get(0).systemKey());
                }
            }
            return new SystemResolution(SystemResolution.UNKNOWN, SystemResolution.UNKNOWN_ENV);
        }
        return SystemResolution.unregistered();
    }
}
