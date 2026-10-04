package com.observability.session;

import com.observability.repository.ObsMigrationStateRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Deployment lifecycle is separate from the callable migration engine and its JPA slice. */
@Component
public class SessionIdentityMigrationStartup {
    private final SessionIdentityMigration migration;
    private final ObsMigrationStateRepository states;
    private final JdbcTemplate jdbc;
    private final boolean optedIn;

    public SessionIdentityMigrationStartup(SessionIdentityMigration migration, ObsMigrationStateRepository states,
            JdbcTemplate jdbc, @Value("${observability.session.identity-migration.run-on-startup:false}") boolean optedIn) {
        this.migration = migration;
        this.states = states;
        this.jdbc = jdbc;
        this.optedIn = optedIn;
    }

    @Order(250)
    @EventListener(ApplicationReadyEvent.class)
    public void initialize() {
        boolean fresh = states.findById(SessionIdentityMigration.MIGRATION_KEY).isEmpty()
                && empty("sessions") && empty("session_turns")
                && empty("session_fact_events") && empty("reliable_fact_outbox");
        if (optedIn || fresh) {
            var report = migration.run();
            if (!"COMPLETED".equals(report.state())) {
                throw new IllegalStateException("session identity migration requires explicit adjudication; state=" + report.state());
            }
        }
    }

    private boolean empty(String table) {
        return Long.valueOf(0).equals(jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Long.class));
    }
}
