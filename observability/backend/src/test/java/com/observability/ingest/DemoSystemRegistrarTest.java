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
@DataJpaTest(showSql = false, properties = {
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
