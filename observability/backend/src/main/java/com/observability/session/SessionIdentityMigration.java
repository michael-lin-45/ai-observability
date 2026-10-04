package com.observability.session;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;

import com.observability.model.ObsMigrationIsolation;
import com.observability.model.ObsMigrationState;
import com.observability.repository.ObsMigrationIsolationRepository;
import com.observability.repository.ObsMigrationStateRepository;
import com.observability.repository.SessionRepository;
import com.observability.repository.SessionTurnRepository;
import com.observability.ingest.ObsSystemProducerRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;

/**
 * One-time migration of legacy {@code producer='unknown'} session projections onto the composite
 * identity {@code (system_key, producer, session_id)} (design §N.1.2).
 *
 * <p>Contract highlights:
 * <ul>
 *   <li>shadow backup of {@code sessions}/{@code session_turns} before any rewrite, kept on re-runs;</li>
 *   <li>a row is rebuilt only from reliable fact events; unique attribution rebuilds in a transaction,
 *       multiple legal producers each get their own projection and never collapse into one;</li>
 *   <li>attribution follows the fact stamps, never the (changeable) registration config (§N.5 L-6e);</li>
 *   <li>rows without reliable provenance or with contradictory evidence go to an isolation list for
 *       human adjudication — never assigned to the demo system, never bulk-UPDATEd;</li>
 *   <li>uses its own {@code obs_migration_state} key, distinct from the scope seeding checkpoint;</li>
 *   <li>idempotent: {@code COMPLETED} short-circuits, re-runs add no duplicate projections.</li>
 * </ul>
 */
@Service
public class SessionIdentityMigration {

    public static final String MIGRATION_KEY = "session-identity-v1";

    public static final String REASON_NO_RELIABLE_PROVENANCE = "NO_RELIABLE_PROVENANCE";
    public static final String REASON_AMBIGUOUS_IDENTITY = "AMBIGUOUS_IDENTITY";

    private static final String BACKUP_SESSIONS_TABLE = "obs_migration_backup_sessions";
    private static final String BACKUP_TURNS_TABLE = "obs_migration_backup_session_turns";
    private static final String BACKUP_FACTS_TABLE = "obs_migration_backup_session_fact_events";
    private static final String BACKUP_OUTBOX_TABLE = "obs_migration_backup_reliable_fact_outbox";

    private final JdbcTemplate jdbcTemplate;
    private final ObsMigrationStateRepository migrationStates;
    private final ObsMigrationIsolationRepository isolationRepository;
    private final ObsSystemProducerRepository producerRepository;
    private final SessionRepository sessionRepository;
    private final SessionTurnRepository turnRepository;
    private final SessionMaterializer materializer;
    private final PlatformTransactionManager transactionManager;


    public SessionIdentityMigration(
            JdbcTemplate jdbcTemplate,
            ObsMigrationStateRepository migrationStates,
            ObsMigrationIsolationRepository isolationRepository,
            ObsSystemProducerRepository producerRepository,
            SessionRepository sessionRepository,
            SessionTurnRepository turnRepository,
            SessionMaterializer materializer,
            PlatformTransactionManager transactionManager) {
        this.jdbcTemplate = jdbcTemplate;
        this.migrationStates = migrationStates;
        this.isolationRepository = isolationRepository;
        this.producerRepository = producerRepository;
        this.sessionRepository = sessionRepository;
        this.turnRepository = turnRepository;
        this.materializer = materializer;
        this.transactionManager = transactionManager;
    }

    /** Executes the migration once per database; safe to re-run. */
    public synchronized MigrationReport run() {
        try {
            return executeMigration();
        } catch (RuntimeException failure) {
            migrationStates.findById(MIGRATION_KEY).ifPresent(state -> {
                state.setState("FAILED");
                state.setCompletedAt(null);
                migrationStates.saveAndFlush(state);
            });
            throw failure;
        }
    }

    private MigrationReport executeMigration() {
        ObsMigrationState state = migrationStates.findById(MIGRATION_KEY).orElseGet(() ->
                migrationStates.saveAndFlush(ObsMigrationState.builder()
                        .migrationKey(MIGRATION_KEY)
                        .batchId(UUID.randomUUID().toString())
                        .state("PREPARED")
                        .evidenceRef("migration/" + MIGRATION_KEY)
                        .build()));
        if ("COMPLETED".equals(state.getState())) {
            // idempotent re-entry: the backup tables keep the first (pre-migration) snapshot
            return new MigrationReport("COMPLETED",
                    countRows(BACKUP_SESSIONS_TABLE), countRows(BACKUP_TURNS_TABLE),
                    frozenFactRows(state), state.getSourceConfigHash(),
                    0L, 0L, isolationList().size());
        }
        state.setState("RUNNING");
        if (state.getStartedAt() == null) {
            state.setStartedAt(Instant.now());
        }
        migrationStates.saveAndFlush(state);

        // 1. shadow backup before any rewrite; the first photo is kept on re-runs
        createBackupTableIfAbsent(BACKUP_SESSIONS_TABLE, "sessions");
        createBackupTableIfAbsent(BACKUP_TURNS_TABLE, "session_turns");
        createBackupTableIfAbsent(BACKUP_FACTS_TABLE, "session_fact_events");
        createBackupTableIfAbsent(BACKUP_OUTBOX_TABLE, "reliable_fact_outbox");
        if (!Boolean.TRUE.equals(state.getBackupCaptured())) {
            // Freeze all evidence and the completion marker in one DML transaction. An empty
            // first photo is still a captured photo; row count alone cannot identify it.
            TransactionTemplate capture = new TransactionTemplate(transactionManager);
            capture.executeWithoutResult(tx -> {
                snapshotIntoBackupIfEmpty(BACKUP_SESSIONS_TABLE, "sessions");
                snapshotIntoBackupIfEmpty(BACKUP_TURNS_TABLE, "session_turns");
                snapshotIntoBackupIfEmpty(BACKUP_FACTS_TABLE, "session_fact_events");
                snapshotIntoBackupIfEmpty(BACKUP_OUTBOX_TABLE, "reliable_fact_outbox");
                state.setFrozenFactRows(countRows(BACKUP_FACTS_TABLE));
                state.setFrozenFactMaxId(jdbcTemplate.queryForObject(
                        "SELECT COALESCE(MAX(id),0) FROM " + BACKUP_FACTS_TABLE, Long.class));
                state.setSourceConfigHash(sourceConfigHash());
                state.setBackupCaptured(true);
                migrationStates.saveAndFlush(state);
            });
        }
        long backupSessionRows = countRows(BACKUP_SESSIONS_TABLE);
        long backupTurnRows = countRows(BACKUP_TURNS_TABLE);

        // 2. freeze the evidence: stable fact set size and the registration config hash
        long factRowsFrozen = frozenFactRows(state);
        String configHash = state.getSourceConfigHash();

        // 3. enumerate legacy unknown rows and adjudicate each one
        List<LegacyRow> legacyRows = jdbcTemplate.query(
                "SELECT DISTINCT system_key, session_id FROM sessions "
                        + "WHERE COALESCE(NULLIF(TRIM(producer), ''), 'unknown') = 'unknown' "
                        + "UNION SELECT DISTINCT system_key, session_id FROM session_turns "
                        + "WHERE COALESCE(NULLIF(TRIM(producer), ''), 'unknown') = 'unknown'",
                (rs, rowNum) -> new LegacyRow(rs.getString(1), rs.getString(2)));

        long rebuilt = 0;
        long removedShells = 0;
        List<ObsMigrationIsolation> isolatedRows = new ArrayList<>();
        TransactionTemplate perSession = new TransactionTemplate(transactionManager);

        for (LegacyRow legacy : legacyRows) {
            // reliable attribution comes from fact stamps only, never from the changeable
            // registration config (design §N.5 L-6e: the fact stamp is the authority)
            List<Attribution> evidence = jdbcTemplate.query(
                    "SELECT DISTINCT system_key, producer FROM " + BACKUP_FACTS_TABLE
                            + " WHERE session_id = ? AND COALESCE(NULLIF(TRIM(producer), ''), 'unknown') <> 'unknown'"
                            + " AND system_key IS NOT NULL AND TRIM(system_key) NOT IN ('', 'UNKNOWN')",
                    (rs, rowNum) -> new Attribution(rs.getString(1), rs.getString(2)),
                    legacy.sessionId());

            if (evidence.isEmpty()) {
                isolatedRows.add(isolation(legacy, REASON_NO_RELIABLE_PROVENANCE,
                        "no reliable fact event attributes this session to any producer"));
                continue;
            }
            Map<String, Set<String>> producerSystems = new LinkedHashMap<>();
            for (Attribution attribution : evidence) {
                producerSystems.computeIfAbsent(attribution.producer(), ignored -> new TreeSet<>())
                        .add(attribution.systemKey());
            }
            Map<String, Set<String>> ambiguous = producerSystems.entrySet().stream()
                    .filter(entry -> entry.getValue().size() > 1)
                    .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
            if (!ambiguous.isEmpty()) {
                String detail = ambiguous.entrySet().stream()
                        .map(entry -> "producer '" + entry.getKey() + "' stamped under system keys "
                                + entry.getValue())
                        .collect(Collectors.joining("; "));
                isolatedRows.add(isolation(legacy, REASON_AMBIGUOUS_IDENTITY, detail));
                continue;
            }

            // unique attribution: remove the legacy shell first (counted), then rebuild every
            // identity inside one transaction — a failure leaves the shell and evidence intact
            Integer shellsRemoved = perSession.execute(txStatus -> {
                jdbcTemplate.update("DELETE FROM session_turns WHERE session_id = ? "
                        + "AND (system_key = ? OR (system_key IS NULL AND ? IS NULL)) "
                        + "AND COALESCE(NULLIF(TRIM(producer), ''), 'unknown') = 'unknown'",
                        legacy.sessionId(), legacy.systemKey(), legacy.systemKey());
                int removed = jdbcTemplate.update("DELETE FROM sessions WHERE session_id = ? "
                        + "AND (system_key = ? OR (system_key IS NULL AND ? IS NULL)) "
                        + "AND COALESCE(NULLIF(TRIM(producer), ''), 'unknown') = 'unknown'",
                        legacy.sessionId(), legacy.systemKey(), legacy.systemKey());
                for (Attribution attribution : evidence) {
                    materializer.rebuild(SessionIdentity.of(
                            attribution.systemKey(), attribution.producer(), legacy.sessionId()));
                }
                return removed;
            });
            removedShells += shellsRemoved == null ? 0 : shellsRemoved;
            rebuilt += evidence.size();
        }

        // 4. rewrite the isolation list so it always reflects the latest run
        isolationRepository.deleteByMigrationKey(MIGRATION_KEY);
        if (!isolatedRows.isEmpty()) {
            isolationRepository.saveAll(isolatedRows);
            isolationRepository.flush();
        }

        // 5. COMPLETED only when nothing is left unadjudicated
        String finalState = isolatedRows.isEmpty() ? "COMPLETED" : "FAILED";
        state.setState(finalState);
        if ("COMPLETED".equals(finalState)) {
            state.setCompletedAt(Instant.now());
        }
        migrationStates.saveAndFlush(state);

        return new MigrationReport(finalState, backupSessionRows, backupTurnRows,
                factRowsFrozen, configHash, rebuilt, removedShells, isolatedRows.size());
    }

    /** Latest isolation list of this migration (rows awaiting human adjudication). */
    public List<IsolatedSession> isolationList() {
        return isolationRepository.findByMigrationKeyOrderByIdAsc(MIGRATION_KEY).stream()
                .map(row -> new IsolatedSession(row.getSessionId(), row.getSystemKey(),
                        row.getReasonCode(), row.getDetail()))
                .toList();
    }

    private ObsMigrationIsolation isolation(LegacyRow legacy, String reasonCode, String detail) {
        ObsMigrationIsolation row = new ObsMigrationIsolation();
        row.setMigrationKey(MIGRATION_KEY);
        row.setSessionId(legacy.sessionId());
        row.setSystemKey(legacy.systemKey());
        row.setReasonCode(reasonCode);
        row.setDetail(detail.length() > 512 ? detail.substring(0, 512) : detail);
        row.setCreatedAt(Instant.now());
        return row;
    }

    private long countRows(String table) {
        Long count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM " + table, Long.class);
        return count == null ? 0L : count;
    }

    private long frozenFactRows(ObsMigrationState state) {
        if (!Boolean.TRUE.equals(state.getBackupCaptured()) || state.getFrozenFactRows() == null
                || state.getSourceConfigHash() == null) {
            throw new IllegalStateException("migration checkpoint has no frozen evidence; explicit maintenance required");
        }
        return state.getFrozenFactRows();
    }

    /**
     * Backup DDL must never run on the caller's connection: H2 implicitly commits the active
     * transaction when it executes DDL, so creating the table in-transaction would silently
     * commit the caller's pending writes (and break test rollback isolation). The empty
     * structure is committed on a dedicated connection instead.
     */
    private void createBackupTableIfAbsent(String backupTable, String sourceTable) {
        DataSource dataSource = jdbcTemplate.getDataSource();
        if (dataSource == null) {
            throw new IllegalStateException("JdbcTemplate must be backed by a DataSource");
        }
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE IF NOT EXISTS " + backupTable
                    + " AS SELECT * FROM " + sourceTable + " WHERE 1 = 0");
        } catch (SQLException failure) {
            throw new IllegalStateException("cannot create backup table " + backupTable, failure);
        }
    }

    /**
     * Snapshots the current rows into the (still empty) backup table. Plain DML on the shared
     * connection participates in the caller's transaction and never commits anything behind the
     * caller's back; a non-empty backup means an earlier run already froze its first photo.
     */
    private void snapshotIntoBackupIfEmpty(String backupTable, String sourceTable) {
        if (countRows(backupTable) == 0) {
            jdbcTemplate.update("INSERT INTO " + backupTable + " SELECT * FROM " + sourceTable);
        }
    }

    /** SHA-256 over the sorted producer→system mappings; freezes the registration config as evidence. */
    private String sourceConfigHash() {
        String frozen = producerRepository.findAll().stream()
                .map(mapping -> mapping.getProducer() + "=" + mapping.getSystemKey())
                .sorted()
                .collect(Collectors.joining(";"));
        return sha256(frozen);
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is unavailable", impossible);
        }
    }

    private record LegacyRow(String systemKey, String sessionId) {
    }

    private record Attribution(String systemKey, String producer) {
    }

    /** Outcome summary; {@code state} is COMPLETED only when nothing is left unadjudicated. */
    public record MigrationReport(
            String state,
            long backupSessionRows,
            long backupTurnRows,
            long factRowsFrozen,
            String sourceConfigHash,
            long rebuiltProjections,
            long removedLegacyShells,
            long isolatedSessions) {
    }

    /** One unadjudicated legacy row; the demo system is never auto-assigned. */
    public record IsolatedSession(String sessionId, String systemKey, String reasonCode, String detail) {
    }
}
