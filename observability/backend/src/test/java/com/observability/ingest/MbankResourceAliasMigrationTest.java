package com.observability.ingest;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 1022 §5.2 contract for the explicit one-time alias migration:
 * append-only, idempotent, refuses to guess, and commits the change together with its checkpoint.
 */
class MbankResourceAliasMigrationTest {

    private static final String KEY = MbankResourceAliasMigration.MIGRATION_KEY;
    private static final String ALIAS = MbankResourceAliasMigration.ALIAS_SERVICE_NAME;

    private EmbeddedDatabase database;
    private JdbcTemplate jdbc;
    private MbankResourceAliasMigration migration;

    @BeforeEach
    void setUp() {
        database = new EmbeddedDatabaseBuilder()
                .generateUniqueName(true)
                .setType(EmbeddedDatabaseType.H2)
                .build();
        jdbc = new JdbcTemplate(database);
        new ResourceDatabasePopulator(new ClassPathResource("schema.sql"), new ClassPathResource("db/seed-demo-systems.sql")).execute(database);
        migration = new MbankResourceAliasMigration(jdbc, new ObjectMapper(),
                new DataSourceTransactionManager(database));
    }

    @AfterEach
    void tearDown() {
        if (database != null) {
            database.shutdown();
        }
    }

    @Test
    void appendsTheAliasInPlaceAndLeavesEveryOtherValueAndRelationUntouched() {
        jdbc.update("UPDATE obs_system SET resource_service_names = ?, display_name = ?, "
                        + "mapping_profile = ?, deployment_environment = ?, status = ?, "
                        + "default_catalog_version = ?, upstream_system_code = ? WHERE system_key = 'mbank-demo'",
                "[\"mobile-ai-bank-agent\",\"custom-alias\",\"mobile-bank-demo\"]", "manager-owned-name",
                "custom-profile-v2", "staging", "DISABLED", "cat-2026-09", "UPSTREAM-CODE-1");
        Map<String, Object> before = row();
        int producersBefore = jdbc.queryForObject("SELECT COUNT(*) FROM obs_system_producer", Integer.class);

        MbankResourceAliasMigration.MigrationOutcome outcome = migration.apply();

        assertThat(outcome.state()).isEqualTo("COMPLETED");
        assertThat(outcome.aliasAppended()).isTrue();
        assertThat(outcome.aliasPresent()).isTrue();
        Map<String, Object> after = row();
        assertThat(names(after)).containsExactly(
                "mobile-ai-bank-agent", "custom-alias", "mobile-bank-demo", ALIAS);
        assertThat(after.get("DISPLAY_NAME")).isEqualTo(before.get("DISPLAY_NAME"));
        assertThat(after.get("MAPPING_PROFILE")).isEqualTo(before.get("MAPPING_PROFILE"));
        assertThat(after.get("DEPLOYMENT_ENVIRONMENT")).isEqualTo(before.get("DEPLOYMENT_ENVIRONMENT"));
        assertThat(after.get("STATUS")).isEqualTo(before.get("STATUS"));
        assertThat(after.get("DEFAULT_CATALOG_VERSION")).isEqualTo(before.get("DEFAULT_CATALOG_VERSION"));
        assertThat(after.get("UPSTREAM_SYSTEM_CODE")).isEqualTo(before.get("UPSTREAM_SYSTEM_CODE"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM obs_system_producer", Integer.class))
                .isEqualTo(producersBefore);
        assertThat(jdbc.queryForObject("SELECT state FROM obs_migration_state WHERE migration_key = ?",
                String.class, KEY)).isEqualTo("COMPLETED");
    }

    @Test
    void casPredicateMatchesNothingAfterAConcurrentManagerUpdate() {
        // 本用例只验证 CAS 谓词本身（手写 SQL，不经过迁移）。「迁移真的撞上冲突分支」在
        // MbankResourceAliasMigrationTransactionTest#casConflictReachedThroughTheMigrationEntryKeepsTheManagerValue。
        // 复现「读后管理更新」窗口：迁移读到旧值 [a]，管理者期间改成 [a,b]，迁移再用旧值写就应被 CAS 挡住。
        jdbc.update("UPDATE obs_system SET resource_service_names = ? WHERE system_key = 'mbank-demo'",
                "[\"mobile-ai-bank-agent\"]");
        String stale = jdbc.queryForObject(
                "SELECT resource_service_names FROM obs_system WHERE system_key = 'mbank-demo'", String.class);

        // 管理者并发更新（引入一个新别名）
        jdbc.update("UPDATE obs_system SET resource_service_names = ? WHERE system_key = 'mbank-demo'",
                "[\"mobile-ai-bank-agent\",\"manager-new-alias\"]");

        // 迁移用旧值做 CAS：必须 0 行受影响
        int updated = jdbc.update("UPDATE obs_system SET resource_service_names = ?, "
                        + "updated_at = CURRENT_TIMESTAMP WHERE system_key = ? AND resource_service_names = ?",
                "[\"mobile-ai-bank-agent\"," + "\"" + ALIAS + "\"]", "mbank-demo", stale);

        assertThat(updated).isZero();
        assertThat(names(row())).containsExactly("mobile-ai-bank-agent", "manager-new-alias");
    }

    @Test
    void runningTwiceAppendsOnlyOnce() {
        migration.apply();
        MbankResourceAliasMigration.MigrationOutcome second = migration.apply();

        assertThat(second.aliasAppended()).isFalse();
        assertThat(second.state()).isEqualTo("COMPLETED");
        assertThat(names(row()).stream().filter(ALIAS::equals).count()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM obs_migration_state WHERE migration_key = ?",
                Integer.class, KEY)).isEqualTo(1);
    }

    @Test
    void completedCheckpointDoesNotReAddAnAliasTheManagerRemoved() {
        migration.apply();
        jdbc.update("UPDATE obs_system SET resource_service_names = ? WHERE system_key = 'mbank-demo'",
                "[\"mobile-ai-bank-agent\"]");

        MbankResourceAliasMigration.MigrationOutcome outcome = migration.apply();

        assertThat(outcome.aliasAppended()).isFalse();
        assertThat(outcome.aliasPresent()).isFalse();
        assertThat(names(row())).containsExactly("mobile-ai-bank-agent");
        assertThat(jdbc.queryForObject("SELECT state FROM obs_migration_state WHERE migration_key = ?",
                String.class, KEY)).isEqualTo("COMPLETED");
    }

    @Test
    void aliasOwnedByAnotherSystemIsRefusedWithoutAnyChange() {
        jdbc.update("UPDATE obs_system SET resource_service_names = ? WHERE system_key = 'jiuwenclaw'",
                "[\"jiuwenclaw\",\"" + ALIAS + "\"]");
        String targetBefore = String.valueOf(row().get("RESOURCE_SERVICE_NAMES"));

        assertThatThrownBy(() -> migration.apply())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already registered to another system");

        assertThat(String.valueOf(row().get("RESOURCE_SERVICE_NAMES"))).isEqualTo(targetBefore);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM obs_migration_state WHERE migration_key = ?",
                Integer.class, KEY)).isZero();
    }

    @Test
    void illegalJsonIsRefusedWithoutAnyChange() {
        jdbc.update("UPDATE obs_system SET resource_service_names = ? WHERE system_key = 'mbank-demo'",
                "not-a-json-array");

        assertThatThrownBy(() -> migration.apply())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not a legal string array");

        assertThat(jdbc.queryForList("SELECT state FROM obs_migration_state WHERE migration_key = ?",
                String.class, KEY)).isEmpty();
    }

    @Test
    void missingTargetIsRefusedInsteadOfRecreated() {
        jdbc.update("DELETE FROM obs_system WHERE system_key = 'mbank-demo'");

        assertThatThrownBy(() -> migration.apply())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("is missing");

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM obs_system WHERE system_key = 'mbank-demo'",
                Integer.class)).isZero();
    }

    @Test
    void interruptedOrFailedCheckpointRequiresAdjudication() {
        jdbc.update("INSERT INTO obs_migration_state (migration_key, batch_id, state, started_at) "
                + "VALUES (?, 'batch', 'FAILED', CURRENT_TIMESTAMP)", KEY);

        assertThatThrownBy(() -> migration.apply())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("adjudicate the checkpoint");

        assertThat(names(row())).containsExactly("mobile-ai-bank-agent", "mobile-bank-demo", ALIAS);
    }

    private Map<String, Object> row() {
        return jdbc.queryForMap("SELECT system_key, display_name, mapping_profile, deployment_environment, "
                + "status, default_catalog_version, upstream_system_code, resource_service_names, updated_at "
                + "FROM obs_system WHERE system_key = 'mbank-demo'");
    }

    private List<String> names(Map<String, Object> row) {
        try {
            return new ObjectMapper().readValue(
                    String.valueOf(row.get("RESOURCE_SERVICE_NAMES")), new TypeReference<List<String>>() { });
        } catch (Exception failure) {
            throw new AssertionError("resource_service_names is not a legal string array", failure);
        }
    }
}
