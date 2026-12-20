package com.observability.ingest;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * One-time, explicit upgrade of the existing demo system's {@code resource_service_names}
 * (1022 §5.2): append the verified Micrometer exporter identity {@code mobile-ai-demo} to
 * {@code mbank-demo} without touching anything else.
 *
 * <p>Deliberately not a startup reset:
 * <ul>
 *   <li>disabled by default — the runner passes the flag for an approved window only;</li>
 *   <li>runs right after {@code SchemaInitializer} and before the app is reported ready;</li>
 *   <li>refuses to guess: missing target, illegal JSON, alias owned by another system (including
 *       disabled ones) or an unknown/failed checkpoint all fail the startup instead of writing;</li>
 *   <li>appends in place, preserving order and every manager-owned column and relation;</li>
 *   <li>one row per {@code obs_migration_state.migration_key}, never re-adding an alias a manager
 *       removed after COMPLETED.</li>
 * </ul>
 */
@Component
@ConditionalOnProperty(prefix = "observability.migrations.mbank-resource-alias-1022",
        name = "enabled", havingValue = "true")
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class MbankResourceAliasMigration implements ApplicationRunner {

    private static final Logger LOGGER = LoggerFactory.getLogger(MbankResourceAliasMigration.class);

    /** Independent checkpoint key; never borrowed from the system-grant or session migrations. */
    public static final String MIGRATION_KEY = "mbank-resource-alias-20261022-v1";

    public static final String DEMO_SYSTEM_KEY = "mbank-demo";

    /** The exporter identity proven by the 06:00 runtime self-report (Micrometer {@code service.name}). */
    public static final String ALIAS_SERVICE_NAME = "mobile-ai-demo";

    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() { };

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transaction;

    @Autowired
    public MbankResourceAliasMigration(JdbcTemplate jdbc,
                                       ObjectMapper objectMapper,
                                       PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    @org.springframework.beans.factory.annotation.Value("${observability.demo.seed-systems:false}")
    private boolean seedSystems;

    @Override
    public void run(ApplicationArguments args) {
        if (!seedSystems) return;
        MigrationOutcome outcome = apply();
        LOGGER.info("mbank resource alias migration: state={} appended={} aliasPresent={} key={}",
                outcome.state(), outcome.aliasAppended(), outcome.aliasPresent(), outcome.migrationKey());
    }

    /** Executes (or re-verifies) the migration in a single transaction. Throws on any refusal. */
    public MigrationOutcome apply() {
        return transaction.execute(status -> migrate());
    }

    private MigrationOutcome migrate() {
        StateRow existing = readState();
        if (existing != null && "COMPLETED".equals(existing.state())) {
            // Idempotent: report only. An alias a manager removed afterwards stays removed.
            RowSnapshot row = requireTarget();
            LinkedHashSet<String> names = parseNames(row.resourceServiceNames(), row.systemKey());
            return new MigrationOutcome(MIGRATION_KEY, "COMPLETED", false,
                    names.contains(ALIAS_SERVICE_NAME), row.resourceServiceNames(),
                    row.resourceServiceNames(), existing.evidenceRef());
        }
        if (existing != null) {
            // PREPARED/RUNNING/FAILED: an interrupted or failed attempt must be adjudicated by a human.
            throw new IllegalStateException("migration '" + MIGRATION_KEY + "' is in state '"
                    + existing.state() + "': refusing to write — adjudicate the checkpoint explicitly");
        }

        RowSnapshot before = requireTarget();
        LinkedHashSet<String> names = parseNames(before.resourceServiceNames(), before.systemKey());
        ensureAliasIsNotOwnedByAnotherSystem(before.systemKey());

        writeState("RUNNING", before.resourceServiceNames());

        boolean appended = false;
        String after = before.resourceServiceNames();
        if (!names.contains(ALIAS_SERVICE_NAME)) {
            names.add(ALIAS_SERVICE_NAME);
            after = serialize(names);
            // 旧值 CAS：并发管理者在此期间改过数组时，updated 会是 0，绝不覆盖其新配置。
            int updated = jdbc.update("UPDATE obs_system SET resource_service_names = ?, "
                            + "updated_at = CURRENT_TIMESTAMP "
                            + "WHERE system_key = ? AND resource_service_names = ?",
                    after, before.systemKey(), before.resourceServiceNames());
            if (updated == 0) {
                throw new IllegalStateException("resource_service_names of '" + before.systemKey()
                        + "' changed concurrently: refusing to overwrite the newer value");
            }
            if (updated != 1) {
                throw new IllegalStateException("expected exactly one obs_system row for '"
                        + before.systemKey() + "' but updated " + updated);
            }
            appended = true;
        }

        // Update and COMPLETED commit (or roll back) together.
        jdbc.update("UPDATE obs_migration_state SET state = 'COMPLETED', completed_at = CURRENT_TIMESTAMP, "
                        + "evidence_ref = ? WHERE migration_key = ?",
                "obs_system/" + before.systemKey() + "/resource_service_names", MIGRATION_KEY);
        return new MigrationOutcome(MIGRATION_KEY, "COMPLETED", appended, true,
                before.resourceServiceNames(), after,
                "obs_system/" + before.systemKey() + "/resource_service_names");
    }

    private RowSnapshot requireTarget() {
        List<RowSnapshot> rows = jdbc.query(
                "SELECT system_key, resource_service_names FROM obs_system WHERE system_key = ?",
                (rs, rowNum) -> new RowSnapshot(rs.getString(1), rs.getString(2)), DEMO_SYSTEM_KEY);
        if (rows.isEmpty()) {
            throw new IllegalStateException("target system '" + DEMO_SYSTEM_KEY
                    + "' is missing: the migration never creates it (that would guess ownership)");
        }
        return rows.get(0);
    }

    /** Scans every other system, including disabled ones: an alias owned elsewhere is never stolen. */
    private void ensureAliasIsNotOwnedByAnotherSystem(String targetKey) {
        List<RowSnapshot> others = jdbc.query(
                "SELECT system_key, resource_service_names FROM obs_system WHERE system_key <> ?",
                (rs, rowNum) -> new RowSnapshot(rs.getString(1), rs.getString(2)), targetKey);
        Map<String, String> conflicts = new LinkedHashMap<>();
        for (RowSnapshot other : others) {
            if (parseNames(other.resourceServiceNames(), other.systemKey()).contains(ALIAS_SERVICE_NAME)) {
                conflicts.put(other.systemKey(), "owns '" + ALIAS_SERVICE_NAME + "'");
            }
        }
        if (!conflicts.isEmpty()) {
            throw new IllegalStateException("alias '" + ALIAS_SERVICE_NAME
                    + "' is already registered to another system " + conflicts.keySet()
                    + ": refusing to transfer it — adjudicate the registration manually");
        }
    }

    private LinkedHashSet<String> parseNames(String json, String systemKey) {
        if (json == null || json.isBlank()) {
            throw new IllegalStateException("resource_service_names of '" + systemKey
                    + "' is empty: refusing to guess the intended alias set");
        }
        List<String> parsed;
        try {
            parsed = objectMapper.readValue(json, STRING_LIST);
        } catch (Exception failure) {
            throw new IllegalStateException("resource_service_names of '" + systemKey
                    + "' is not a legal string array: " + json, failure);
        }
        return new LinkedHashSet<>(parsed);
    }

    private String serialize(LinkedHashSet<String> names) {
        try {
            return objectMapper.writeValueAsString(List.copyOf(names));
        } catch (Exception failure) {
            throw new IllegalStateException("cannot serialize resource_service_names", failure);
        }
    }

    private StateRow readState() {
        List<StateRow> rows = jdbc.query(
                "SELECT state, evidence_ref FROM obs_migration_state WHERE migration_key = ?",
                (rs, rowNum) -> new StateRow(rs.getString(1), rs.getString(2)), MIGRATION_KEY);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private void writeState(String state, String beforeJson) {
        jdbc.update("INSERT INTO obs_migration_state "
                        + "(migration_key, batch_id, state, started_at, evidence_ref) "
                        + "VALUES (?, ?, ?, CURRENT_TIMESTAMP, ?)",
                MIGRATION_KEY, MIGRATION_KEY + "-batch", state,
                "obs_system/" + DEMO_SYSTEM_KEY + "/resource_service_names");
        LOGGER.info("mbank resource alias migration started: before={}", beforeJson);
    }

    /** Outcome of one invocation; {@code state} is COMPLETED only when nothing needs adjudication. */
    public record MigrationOutcome(String migrationKey, String state, boolean aliasAppended,
                                   boolean aliasPresent, String beforeJson, String afterJson,
                                   String evidenceRef) {
    }

    private record RowSnapshot(String systemKey, String resourceServiceNames) {
    }

    private record StateRow(String state, String evidenceRef) {
    }
}
