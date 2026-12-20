package com.observability.ingest;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The scope layer can only protect what the directory knows about: registering the demo system is
 * what makes grants resolvable at all (design §N.4-bis, residual L-6d, ruling 方案①).
 */
@DataJpaTest(showSql = false, properties = {"observability.demo.seed-systems=true",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.show-sql=false",
        "logging.level.org.hibernate.SQL=OFF"
})
@Import({JacksonAutoConfiguration.class, DemoSystemRegistrar.class, JpaSystemDirectory.class})
class DemoSystemRegistrarTest {

    @Autowired
    private DemoSystemRegistrar registrar;

    @Autowired
    private ObsSystemRepository systemRepository;

    @Autowired
    private SystemDirectory systemDirectory;

    @Autowired
    private ObsSystemProducerRepository producerRepository;

    @Test
    void theDemoSystemBecomesResolvableInTheDirectory() {
        registrar.registerDemoSystems();

        assertThat(systemDirectory.systems())
                .anySatisfy(system -> {
                    assertThat(system.systemKey()).isEqualTo(DemoSystemRegistrar.DEMO_SYSTEM_KEY);
                    assertThat(system.mappingProfile()).isEqualTo("legacy-default-v1");
                    assertThat(system.status()).isEqualTo("ACTIVE");
                });
    }

    @Test
    void registeringTwiceDoesNotDuplicateOrRenameTheSystem() {
        registrar.registerDemoSystems();
        int rows = (int) systemRepository.count();
        String displayName = systemRepository.findById(DemoSystemRegistrar.DEMO_SYSTEM_KEY)
                .orElseThrow().getDisplayName();

        registrar.registerDemoSystems();

        assertThat(systemRepository.count()).isEqualTo(rows);
        assertThat(systemRepository.findById(DemoSystemRegistrar.DEMO_SYSTEM_KEY)
                .orElseThrow().getDisplayName()).isEqualTo(displayName);
    }

    @Test
    void anOperatorRegisteredRowIsNeverOverwritten() {
        systemRepository.saveAndFlush(registered("mbank-demo", "运维起的名字", "openjiuwen-v1"));

        registrar.registerDemoSystems();

        ObsSystem row = systemRepository.findById("mbank-demo").orElseThrow();
        assertThat(row.getDisplayName()).isEqualTo("运维起的名字");
        assertThat(row.getMappingProfile()).isEqualTo("openjiuwen-v1");
    }

    @Test
    void aGrantAgainstTheDemoSystemNowResolvesToSomethingReadable() {
        registrar.registerDemoSystems();

        assertThat(systemDirectory.isKnownSystemKey(DemoSystemRegistrar.DEMO_SYSTEM_KEY)).isTrue();
        assertThat(systemDirectory.systems().stream().map(RegisteredSystem::systemKey).toList())
                .contains(DemoSystemRegistrar.DEMO_SYSTEM_KEY);
    }

    @Test
    void theTrustedDemoProducerMappingIsRegisteredOnlyWhenMissing() {
        registrar.registerDemoSystems();

        assertThat(producerRepository.findById("mobile-ai-bank-agent"))
                .hasValueSatisfying(mapping -> assertThat(mapping.getSystemKey())
                        .isEqualTo(DemoSystemRegistrar.DEMO_SYSTEM_KEY));
    }

    @Test
    void aProducerAlreadyMappedToAnotherSystemIsRejectedInsteadOfOverwritten() {
        // an operator (or another source line) already owns this producer: startup must demand
        // adjudication instead of silently remapping it to the demo system (design §N.5 L-6e)
        com.observability.ingest.ObsSystemProducer existing = new com.observability.ingest.ObsSystemProducer();
        existing.setProducer("mobile-ai-bank-agent");
        existing.setSystemKey("jiuwenclaw");
        existing.setCreatedAt(Instant.now());
        producerRepository.saveAndFlush(existing);

        org.assertj.core.api.Assertions.assertThatThrownBy(registrar::registerDemoSystems)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("mobile-ai-bank-agent");
        assertThat(producerRepository.findById("mobile-ai-bank-agent"))
                .hasValueSatisfying(mapping -> assertThat(mapping.getSystemKey()).isEqualTo("jiuwenclaw"));
    }

    @Test
    void anOperatorMappingToTheDemoSystemIsKeptAsIs() {
        com.observability.ingest.ObsSystemProducer operatorRow = new com.observability.ingest.ObsSystemProducer();
        operatorRow.setProducer("mobile-ai-bank-agent");
        operatorRow.setSystemKey(DemoSystemRegistrar.DEMO_SYSTEM_KEY);
        operatorRow.setCreatedAt(Instant.now());
        producerRepository.saveAndFlush(operatorRow);

        registrar.registerDemoSystems();

        assertThat(producerRepository.count()).isEqualTo(1);
    }

    @Test
    void producerRegistrationDoesNotInventResourceServiceNames() {
        registrar.registerDemoSystems();

        // the registrar never derives service.name entries from a producer mapping (宁缺不造);
        // a fresh row carries only the three verified default identities, identical to schema.sql
        // (1022 §5.1: both initialization paths must produce the same set).
        assertThat(systemRepository.findById(DemoSystemRegistrar.DEMO_SYSTEM_KEY))
                .map(ObsSystem::getResourceServiceNames)
                .contains(DemoSystemRegistrar.DEFAULT_DEMO_RESOURCE_SERVICE_NAMES);
        assertThat(DemoSystemRegistrar.DEFAULT_DEMO_RESOURCE_SERVICE_NAMES)
                .isEqualTo("[\"mobile-ai-bank-agent\",\"mobile-bank-demo\",\"mobile-ai-demo\"]");
    }

    private ObsSystem registered(String systemKey, String displayName, String profile) {
        ObsSystem row = new ObsSystem();
        row.setSystemKey(systemKey);
        row.setDisplayName(displayName);
        row.setStatus("ACTIVE");
        row.setMappingProfile(profile);
        row.setResourceServiceNames("[]");
        row.setDeploymentEnvironment("demo");
        row.setCreatedAt(Instant.now());
        row.setUpdatedAt(Instant.now());
        return row;
    }
}
