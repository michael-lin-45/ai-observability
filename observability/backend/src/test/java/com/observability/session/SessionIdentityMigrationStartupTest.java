package com.observability.session;

import java.util.UUID;
import com.observability.ObservabilityBackendApplication;
import com.observability.repository.ObsMigrationStateRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(classes = ObservabilityBackendApplication.class, properties = {
        "observability.session.identity-migration.run-on-startup=true",
        "observability.session.composite-identity.enabled=true",
        "observability.alerts.scheduler-enabled=false",
        "observability.metrics.cache.enabled=false",
        "spring.jpa.hibernate.ddl-auto=none", "spring.sql.init.mode=never"})
class SessionIdentityMigrationStartupTest {
    private static final String DB = "jdbc:h2:mem:migration-startup-" + UUID.randomUUID()
            + ";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE";
    @DynamicPropertySource static void configuration(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", () -> DB);
        properties.add("OBS_BOOTSTRAP_ADMIN_USERNAME", () -> "migration-test-admin");
        properties.add("OBS_BOOTSTRAP_ADMIN_PASSWORD", () -> "Fixture-" + UUID.randomUUID() + "!aA1");
    }
    @Autowired ObsMigrationStateRepository states;
    @Autowired MigrationIntegrityProbe probe;

    @Test void explicitStartupParameterPersistsEvidenceBeforeStrictStartupProbe() {
        assertThat(states.findById(SessionIdentityMigration.MIGRATION_KEY))
                .hasValueSatisfying(state -> assertThat(state.getState()).isEqualTo("COMPLETED"));
        assertThat(probe.verify().faulted()).isFalse();
    }
}
