package com.observability.ingest;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Resolves {@code system_key} without guessing.
 * Order: producer map, then {@code service.name} membership, then the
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

    public SystemResolution resolveResource(String serviceName, Map<String, String> resourceAttributes) {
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
