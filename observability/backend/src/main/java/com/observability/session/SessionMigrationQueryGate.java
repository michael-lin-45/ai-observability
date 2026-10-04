package com.observability.session;

import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;

/** Public human merged-query gate. It has no gray bypass and never gates machine intake. */
public final class SessionMigrationQueryGate {
    private final JdbcTemplate jdbc;
    private final MigrationIntegrityProbe probe;

    public SessionMigrationQueryGate(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.probe = new MigrationIntegrityProbe(jdbc, false);
    }

    public void requireReady(List<String> appliedSystems) {
        if (appliedSystems.size() <= 1) return;
        try {
            List<String> state = jdbc.query("SELECT state FROM obs_migration_state WHERE migration_key = ?",
                    (row, n) -> row.getString(1), SessionIdentityMigration.MIGRATION_KEY);
            Long isolated = jdbc.queryForObject("SELECT COUNT(*) FROM obs_migration_isolation WHERE migration_key = ?",
                    Long.class, SessionIdentityMigration.MIGRATION_KEY);
            if (!state.equals(List.of("COMPLETED")) || isolated == null || isolated > 0 || probe.verify().faulted()) {
                throw new AccessDeniedException("SESSION_IDENTITY_MIGRATION_NOT_READY");
            }
        } catch (AccessDeniedException denied) {
            throw denied;
        } catch (RuntimeException unavailable) {
            // Missing schema or inaccessible integrity evidence is not a healthy migration.
            throw new AccessDeniedException("SESSION_IDENTITY_MIGRATION_NOT_READY", unavailable);
        }
    }
}
