package com.observability.ingest;

import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.core.annotation.Order;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Registers the demo system so the directory is never empty on a fresh database: grants and
 * default-deny both resolve against it, so an unregistered system makes every grant unreadable
 * (design §N.4-bis residual L-6d, ruling 方案①).
 */
@Component
public class DemoSystemRegistrar {

    private static final Logger LOGGER = LoggerFactory.getLogger(DemoSystemRegistrar.class);

    public static final String DEMO_SYSTEM_KEY = "mbank-demo";

    private static final String DEMO_DISPLAY_NAME = "手机银行演示系统";

    /** The pre-multi-system catalogue equivalence profile; not a framework profile. */
    private static final String DEMO_MAPPING_PROFILE = "legacy-default-v1";

    private final ObsSystemRepository systemRepository;

    public DemoSystemRegistrar(ObsSystemRepository systemRepository) {
        this.systemRepository = systemRepository;
    }

    /** Runs before scope seeding, which orders itself at lowest precedence on purpose. */
    @Order(100)
    @EventListener(ApplicationReadyEvent.class)
    public void registerWhenReady() {
        int registered = registerDemoSystems();
        if (registered > 0) {
            LOGGER.info("demo system registered in obs_system: systemKey={}", DEMO_SYSTEM_KEY);
        }
    }

    @Transactional
    public int registerDemoSystems() {
        if (systemRepository.existsById(DEMO_SYSTEM_KEY)) {
            return 0;
        }
        Instant now = Instant.now();
        ObsSystem system = new ObsSystem();
        system.setSystemKey(DEMO_SYSTEM_KEY);
        system.setDisplayName(DEMO_DISPLAY_NAME);
        system.setStatus("ACTIVE");
        system.setMappingProfile(DEMO_MAPPING_PROFILE);
        system.setResourceServiceNames("[]");
        system.setDeploymentEnvironment("demo");
        system.setCreatedAt(now);
        system.setUpdatedAt(now);
        systemRepository.saveAndFlush(system);
        return 1;
    }
}
