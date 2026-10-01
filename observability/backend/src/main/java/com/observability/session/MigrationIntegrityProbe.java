package com.observability.session;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.core.annotation.Order;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Gate for the B1 migration: legacy rows that already collide, a unique index that never got
 * created, or a missing authorization table must not stay invisible. {@code SchemaInitializer} swallows DDL failures with a
 * warning, so it cannot be the check (design §N.1.2 and §N.4-bis).
 */
@Component
public class MigrationIntegrityProbe {

    private static final Logger LOGGER = LoggerFactory.getLogger(MigrationIntegrityProbe.class);

    static final String UNIQUE_INDEX = "uk_sessions_identity";

    /** Authorization truth: without this table every non-admin read would fail closed silently. */
    static final String SCOPE_TABLE = "obs_user_system_scope";

    private final JdbcTemplate jdbcTemplate;
    private final boolean enforced;

    public MigrationIntegrityProbe(JdbcTemplate jdbcTemplate,
                                        @Value("${observability.session.composite-identity.enabled:false}")
                                                boolean enforced) {
        this.jdbcTemplate = jdbcTemplate;
        this.enforced = enforced;
    }

    /** Runs after the demo system registration and scope seeding; it only reads what they left behind. */
    @Order(300)
    @EventListener(ApplicationReadyEvent.class)
    public void verifyOnStartup() {
        verifyOrRecord();
    }

    public Report verify() {
        Long collisions = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM (SELECT session_id FROM sessions "
                        + "GROUP BY session_id HAVING COUNT(DISTINCT COALESCE(system_key, 'UNKNOWN')) > 1) collide",
                Long.class);
        Long indexRows = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM INFORMATION_SCHEMA.INDEXES WHERE UPPER(INDEX_NAME) = ?",
                Long.class, UNIQUE_INDEX.toUpperCase(java.util.Locale.ROOT));
        Long scopeTableRows = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE UPPER(TABLE_NAME) = ?",
                Long.class, SCOPE_TABLE.toUpperCase(java.util.Locale.ROOT));
        return new Report(collisions == null ? 0L : collisions,
                indexRows != null && indexRows > 0,
                scopeTableRows != null && scopeTableRows > 0, enforced);
    }

    public void verifyOrRecord() {
        Report report = verify();
        if (!report.faulted()) {
            return;
        }
        String message = "migration integrity check failed: colliding session_id groups="
                + report.collidingSessionIds() + ", unique index " + UNIQUE_INDEX
                + " present=" + report.uniqueIndexPresent() + ", scope table " + SCOPE_TABLE
                + " present=" + report.scopeTablePresent()
                + " - resolve ownership explicitly, never by picking a system (I-1)";
        if (report.enforced()) {
            throw new IllegalStateException(message);
        }
        LOGGER.warn(message);
    }

    /** What the probe saw; {@code enforced} is the gray-release flag, not an observation. */
    public record Report(long collidingSessionIds, boolean uniqueIndexPresent,
                         boolean scopeTablePresent, boolean enforced) {

        public boolean faulted() {
            return collidingSessionIds > 0 || !uniqueIndexPresent || !scopeTablePresent;
        }
    }
}
