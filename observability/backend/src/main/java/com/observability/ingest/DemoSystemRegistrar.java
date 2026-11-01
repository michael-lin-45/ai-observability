package com.observability.ingest;

import java.time.Instant;
import java.util.Optional;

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

    /**
     * The producer this application itself emits session events under. Its mapping to the demo
     * system is trusted knowledge, not a guess — registered only when missing, never overwritten
     * (design §N.5 L-6e).
     */
    public static final String TRUSTED_DEMO_PRODUCER = "mobile-ai-bank-agent";

    private static final String DEMO_DISPLAY_NAME = "手机银行演示系统";

    /**
     * The verified default service-name set of a fresh demo system (1022 §5.1): the Java Agent
     * identity, the legacy business identity and the Micrometer exporter identity that the runtime
     * self-reported. Schema seeding and this registrar must produce the same set, otherwise a
     * database created by one path attributes Micrometer metrics differently from the other.
     */
    public static final String DEFAULT_DEMO_RESOURCE_SERVICE_NAMES =
            "[\"mobile-ai-bank-agent\",\"mobile-bank-demo\",\"mobile-ai-demo\"]";

    /** The pre-multi-system catalogue equivalence profile; not a framework profile. */
    private static final String DEMO_MAPPING_PROFILE = "legacy-default-v1";

    private final ObsSystemRepository systemRepository;
    private final ObsSystemProducerRepository producerRepository;

    public DemoSystemRegistrar(ObsSystemRepository systemRepository,
                               ObsSystemProducerRepository producerRepository) {
        this.systemRepository = systemRepository;
        this.producerRepository = producerRepository;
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
        int registered = 0;
        if (!systemRepository.existsById(DEMO_SYSTEM_KEY)) {
            Instant now = Instant.now();
            ObsSystem system = new ObsSystem();
            system.setSystemKey(DEMO_SYSTEM_KEY);
            system.setDisplayName(DEMO_DISPLAY_NAME);
            system.setStatus("ACTIVE");
            system.setMappingProfile(DEMO_MAPPING_PROFILE);
            system.setResourceServiceNames(DEFAULT_DEMO_RESOURCE_SERVICE_NAMES);
            system.setDeploymentEnvironment("demo");
            system.setCreatedAt(now);
            system.setUpdatedAt(now);
            systemRepository.saveAndFlush(system);
            registered = 1;
        }
        registerTrustedProducerMapping();
        return registered;
    }

    /**
     * Registers {@code mobile-ai-bank-agent → mbank-demo} only when missing. A producer already
     * mapped to another system must be adjudicated by an operator — startup fails instead of
     * silently remapping it (design §N.5 L-6e). An existing mapping to the demo system is kept
     * as-is; resource service names are never invented here.
     */
    private void registerTrustedProducerMapping() {
        Optional<ObsSystemProducer> existing = producerRepository.findById(TRUSTED_DEMO_PRODUCER);
        if (existing.isPresent()) {
            ObsSystemProducer mapping = existing.get();
            if (!DEMO_SYSTEM_KEY.equals(mapping.getSystemKey())) {
                throw new IllegalStateException("producer '" + TRUSTED_DEMO_PRODUCER
                        + "' is already mapped to system '" + mapping.getSystemKey()
                        + "': refusing to overwrite — adjudicate the producer registration"
                        + " explicitly instead of re-guessing (design §N.5 L-6e)");
            }
            return;
        }
        ObsSystemProducer mapping = new ObsSystemProducer();
        mapping.setProducer(TRUSTED_DEMO_PRODUCER);
        mapping.setSystemKey(DEMO_SYSTEM_KEY);
        mapping.setCreatedAt(Instant.now());
        producerRepository.saveAndFlush(mapping);
        LOGGER.info("trusted demo producer registered in obs_system_producer: producer={}",
                TRUSTED_DEMO_PRODUCER);
    }
}
