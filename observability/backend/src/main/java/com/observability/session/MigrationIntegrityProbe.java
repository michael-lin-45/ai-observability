package com.observability.session;

import java.util.List;
import java.util.Locale;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Map;
import java.util.TreeMap;
import java.util.LinkedHashMap;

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

    /** The column set a real composite-identity unique index must cover, in ordinal order. */
    static final List<String> IDENTITY_INDEX_COLUMNS = List.of("SYSTEM_KEY", "PRODUCER", "SESSION_ID");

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
        Long tripleDuplicates = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM (SELECT system_key, producer, session_id FROM sessions "
                        + "GROUP BY system_key, producer, session_id HAVING COUNT(*) > 1) duplicated",
                Long.class);
        Long unknownRows = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM sessions WHERE COALESCE(NULLIF(TRIM(producer), ''), 'unknown') = 'unknown'"
                        + " OR system_key IS NULL OR TRIM(system_key) IN ('', 'UNKNOWN') OR TRIM(session_id) = ''",
                Long.class);
        Long unknownTurns = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM session_turns t WHERE COALESCE(NULLIF(TRIM(t.producer), ''), 'unknown') = 'unknown'"
                        + " OR t.system_key IS NULL OR TRIM(t.system_key) IN ('', 'UNKNOWN')"
                        + " OR NOT EXISTS (SELECT 1 FROM sessions s WHERE s.system_key=t.system_key AND s.producer=t.producer AND s.session_id=t.session_id)",
                Long.class);
        MetadataCheck metadata = metadataCheck();
        return new Report(tripleDuplicates == null ? 0L : tripleDuplicates,
                unknownRows == null ? 0L : unknownRows,
                metadata.sessionIndexPresent(), metadata.sessionIdentityUnique(),
                metadata.scopeTablePresent(), enforced, metadata.turnIdentityUnique(),
                unknownTurns == null ? 0L : unknownTurns);
    }

    private MetadataCheck metadataCheck() {
        try (Connection connection = jdbcTemplate.getDataSource().getConnection()) {
            Map<String, String> tables = new LinkedHashMap<>();
            String schema = connection.getSchema();
            try (var rows = connection.getMetaData().getTables(connection.getCatalog(), schema, null, new String[]{"TABLE"})) {
                while (rows.next()) tables.put(rows.getString("TABLE_NAME").toLowerCase(Locale.ROOT), rows.getString("TABLE_NAME"));
            }
            Map<String, List<String>> sessions = uniqueIndexes(connection, schema, tables.get("sessions"));
            Map<String, List<String>> turns = uniqueIndexes(connection, schema, tables.get("session_turns"));
            boolean present = sessions.keySet().stream().anyMatch(name -> name.equalsIgnoreCase(UNIQUE_INDEX))
                    || sessions.containsValue(IDENTITY_INDEX_COLUMNS);
            return new MetadataCheck(present, sessions.containsValue(IDENTITY_INDEX_COLUMNS),
                    tables.containsKey(SCOPE_TABLE),
                    turns.containsValue(List.of("SYSTEM_KEY", "PRODUCER", "SESSION_ID", "TURN_ID")));
        } catch (SQLException failure) {
            throw new IllegalStateException("cannot verify composite identity metadata", failure);
        }
    }

    private Map<String, List<String>> uniqueIndexes(Connection connection, String schema, String table) throws SQLException {
        if (table == null) return Map.of();
        Map<String, TreeMap<Integer, String>> columns = new LinkedHashMap<>();
        try (var rows = connection.getMetaData().getIndexInfo(connection.getCatalog(), schema, table, true, false)) {
            while (rows.next()) {
                String name = rows.getString("INDEX_NAME");
                String column = rows.getString("COLUMN_NAME");
                if (name != null && column != null && !rows.getBoolean("NON_UNIQUE")) {
                    columns.computeIfAbsent(name, ignored -> new TreeMap<>())
                            .put(rows.getInt("ORDINAL_POSITION"), column.toUpperCase(Locale.ROOT));
                }
            }
        }
        Map<String, List<String>> result = new LinkedHashMap<>();
        columns.forEach((name, values) -> result.put(name, List.copyOf(values.values())));
        return result;
    }

    private record MetadataCheck(boolean sessionIndexPresent, boolean sessionIdentityUnique,
                                 boolean scopeTablePresent, boolean turnIdentityUnique) { }

    public void verifyOrRecord() {
        Report report = verify();
        if (!report.faulted()) {
            return;
        }
        String message = "migration integrity check failed: duplicated composite identities="
                + report.tripleDuplicates() + ", unadjudicated unknown rows="
                + report.unadjudicatedUnknownRows() + ", unique index " + UNIQUE_INDEX
                + " present=" + report.uniqueIndexPresent() + ", scope table " + SCOPE_TABLE
                + " present=" + report.scopeTablePresent()
                + ", turn identity unique=" + report.turnIdentityUnique()
                + ", unadjudicated/orphan turns=" + report.unadjudicatedTurns()
                + " - resolve ownership explicitly, never by picking a system (I-1)";
        if (report.enforced()) {
            throw new IllegalStateException(message);
        }
        LOGGER.warn(message);
    }

    /** What the probe saw; {@code enforced} is the gray-release flag, not an observation. */
    public record Report(long tripleDuplicates, long unadjudicatedUnknownRows, boolean uniqueIndexPresent,
                         boolean uniqueIndexCoversIdentity, boolean scopeTablePresent, boolean enforced,
                         boolean turnIdentityUnique, long unadjudicatedTurns) {

        public boolean faulted() {
            return tripleDuplicates > 0 || unadjudicatedUnknownRows > 0
                    || !uniqueIndexPresent || !uniqueIndexCoversIdentity || !scopeTablePresent
                    || !turnIdentityUnique || unadjudicatedTurns > 0;
        }
    }
}
