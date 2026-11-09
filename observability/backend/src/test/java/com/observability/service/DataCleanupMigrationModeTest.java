package com.observability.service;

import com.observability.config.TraceProcessClockConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;

/** Maintenance must preserve committed old rows before ApplicationReady migration takes its photo. */
@DataJpaTest(showSql = false, properties = {
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "observability.session.identity-migration.run-on-startup=true"
})
@Import({DataCleanupService.class, TraceProcessClockConfiguration.class})
class DataCleanupMigrationModeTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired DataCleanupService cleanup;

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void explicitMigrationSkipsStartupAndScheduledRetentionCleanup() {
        jdbc.update("INSERT INTO sessions(session_id, system_key, producer, start_time) VALUES ('maintenance-old', 'old-system', 'unknown', TIMESTAMP '2020-01-01 00:00:00')");
        try {
            cleanup.cleanupOnStartup();
            cleanup.scheduledCleanup();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM sessions WHERE session_id = 'maintenance-old'", Long.class)).isEqualTo(1);
        } finally {
            jdbc.update("DELETE FROM sessions WHERE session_id = 'maintenance-old'");
        }
    }
}
