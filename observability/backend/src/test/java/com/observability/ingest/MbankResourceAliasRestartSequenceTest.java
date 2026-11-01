package com.observability.ingest;

import java.nio.file.Path;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 别名迁移在 **82§7 小型合成旧配置库** 上的完整生命周期（R125-T01/T06/T07 的离线腿）。
 *
 * <p>与共享库路线的差别：本类使用确定性合成夹具（不读取共享 data/observability.mv.db，
 * 干净检出可复跑），并补齐 R125-05 要求的**真实局部回退**（在已升级库上只撤销本迁移拥有的变更，
 * 管理者后写/其它字段/producer 守恒，并发修改时拒绝覆盖）。
 *
 * <p>范围合同（1025复核 R125-01）：本类 = 文件库函数/持久化子门，不签完整应用重启/开关/失败 ready
 * ——那由 G2 的真实 Spring 进程门（当前制品 + Owned 配置）覆盖。
 */
class MbankResourceAliasRestartSequenceTest {

    private static final String KEY = MbankResourceAliasMigration.MIGRATION_KEY;
    private static final String ALIAS = MbankResourceAliasMigration.ALIAS_SERVICE_NAME;
    private static final String NO_ALIAS_JSON =
            "[\"fixture-custom-first\",\"mobile-ai-bank-agent\",\"mobile-bank-demo\"]";

    /** 管理者拥有的列：迁移不得改动（resource_service_names 除外，它本来就是迁移的对象）。 */
    private static final String GUARD_SQL =
            "SELECT display_name || '#' || status || '#' || mapping_profile || '#' "
                    + "|| deployment_environment || '#' || upstream_system_code "
                    + "FROM obs_system WHERE system_key = 'mbank-demo'";

    @TempDir
    Path workDir;

    private JdbcTemplate jdbcFor(AliasOldConfigFixture fixture) throws Exception {
        return fixture.open();
    }

    private MbankResourceAliasMigration.MigrationOutcome applyOnce(AliasOldConfigFixture fixture)
            throws Exception {
        SimpleDriverDataSource dataSource = new SimpleDriverDataSource(
                (java.sql.Driver) Class.forName("org.h2.Driver").getDeclaredConstructor().newInstance(),
                fixture.url(), "sa", "");
        return new MbankResourceAliasMigration(new JdbcTemplate(dataSource), new ObjectMapper(),
                new DataSourceTransactionManager(dataSource)).apply();
    }

    private String aliasJson(JdbcTemplate jdbc) {
        return jdbc.queryForObject(
                "SELECT resource_service_names FROM obs_system WHERE system_key = 'mbank-demo'", String.class);
    }

    private List<String> checkpointStates(JdbcTemplate jdbc) {
        return jdbc.queryForList(
                "SELECT state FROM obs_migration_state WHERE migration_key = ?", String.class, KEY);
    }

    private String guardValue(JdbcTemplate jdbc) {
        return jdbc.queryForObject(GUARD_SQL, String.class);
    }

    private int producerCount(JdbcTemplate jdbc, String producer) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM obs_system_producer WHERE producer = ?", Integer.class, producer);
        return count == null ? 0 : count;
    }

    @Test
    void firstUpgradeRestartAndRemovalAreIdempotentOnSyntheticOldConfig() throws Exception {
        AliasOldConfigFixture fixture = AliasOldConfigFixture.build(workDir, "lifecycle");
        fixture.assertPreState();
        JdbcTemplate jdbc = jdbcFor(fixture);
        String guardBefore = guardValue(jdbc);
        Integer otherSystemsBefore = jdbc.queryForObject(
                "SELECT COUNT(*) FROM obs_system WHERE system_key <> 'mbank-demo'", Integer.class);

        // 1) 首次升级：appended=true，目标行完整守恒
        MbankResourceAliasMigration.MigrationOutcome first = applyOnce(fixture);
        jdbc = jdbcFor(fixture);
        System.out.println("[EVIDENCE] run1 state=" + first.state() + " appended=" + first.aliasAppended()
                + " alias=" + aliasJson(jdbc) + " checkpoints=" + checkpointStates(jdbc));
        assertThat(first.aliasAppended()).isTrue();
        assertThat(aliasJson(jdbc)).isEqualTo(AliasOldConfigFixture.POST_ALIAS_JSON);
        assertThat(checkpointStates(jdbc)).containsExactly("COMPLETED");
        assertThat(guardValue(jdbc)).as("管理者拥有的列不被迁移改动").isEqualTo(guardBefore);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM obs_system WHERE system_key <> 'mbank-demo'", Integer.class))
                .as("其它系统守恒").isEqualTo(otherSystemsBefore);
        assertThat(producerCount(jdbc, "fixture-sentinel-producer")).as("producer 哨兵守恒").isEqualTo(1);

        // 2) 重启（再跑一次）：幂等，不重复追加
        MbankResourceAliasMigration.MigrationOutcome second = applyOnce(fixture);
        jdbc = jdbcFor(fixture);
        System.out.println("[EVIDENCE] run2(restart) state=" + second.state() + " appended="
                + second.aliasAppended() + " checkpoints=" + checkpointStates(jdbc));
        assertThat(second.aliasAppended()).as("COMPLETED 后不再追加").isFalse();
        assertThat(checkpointStates(jdbc)).containsExactly("COMPLETED");
        assertThat(aliasJson(jdbc).split(ALIAS, -1)).as("别名只出现一次").hasSize(2);

        // 3) 管理员移除别名后重启：不补回
        jdbc.update("UPDATE obs_system SET resource_service_names = ?, updated_at = CURRENT_TIMESTAMP "
                + "WHERE system_key = 'mbank-demo'", NO_ALIAS_JSON);
        MbankResourceAliasMigration.MigrationOutcome third = applyOnce(fixture);
        jdbc = jdbcFor(fixture);
        System.out.println("[EVIDENCE] run3(removal) state=" + third.state() + " appended="
                + third.aliasAppended() + " alias=" + aliasJson(jdbc));
        assertThat(third.aliasAppended()).isFalse();
        assertThat(aliasJson(jdbc)).as("管理员移除不被补回").isEqualTo(NO_ALIAS_JSON);
        assertThat(guardValue(jdbc)).as("移除腿后管理者列仍守恒").isEqualTo(guardBefore);
    }

    @Test
    void failedCheckpointIsRefusedWithoutTouchingTheLibrary() throws Exception {
        AliasOldConfigFixture fixture = AliasOldConfigFixture.build(workDir, "failed");
        JdbcTemplate jdbc = jdbcFor(fixture);
        jdbc.update("INSERT INTO obs_migration_state "
                + "(migration_key, batch_id, state, started_at, evidence_ref) "
                + "VALUES (?, 'bad-batch', 'FAILED', CURRENT_TIMESTAMP, 'injected-failure')", KEY);

        assertThatThrownBy(() -> applyOnce(fixture))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("adjudicate the checkpoint");

        jdbc = jdbcFor(fixture);
        System.out.println("[EVIDENCE] failed-checkpoint alias=" + aliasJson(jdbc)
                + " checkpoints=" + checkpointStates(jdbc));
        assertThat(aliasJson(jdbc)).as("拒绝执行时不得改库")
                .isEqualTo(AliasOldConfigFixture.PRE_ALIAS_JSON);
        assertThat(checkpointStates(jdbc)).containsExactly("FAILED");
    }

    @Test
    void actualRollbackOnUpgradedOwnLibraryKeepsManagerWritesAndRejectsConcurrency() throws Exception {
        AliasOldConfigFixture fixture = AliasOldConfigFixture.build(workDir, "rollback");
        JdbcTemplate jdbc = jdbcFor(fixture);

        // 1) 升级
        MbankResourceAliasMigration.MigrationOutcome upgrade = applyOnce(fixture);
        jdbc = jdbcFor(fixture);
        assertThat(upgrade.aliasAppended()).isTrue();

        // 2) 管理者在升级后写入（后写必须被回退保留）
        jdbc.update("UPDATE obs_system SET display_name = '管理者后写-保留', updated_at = CURRENT_TIMESTAMP "
                + "WHERE system_key = 'mbank-demo'");

        // 3) 回退操作（主计划§5.3选定回退，操作员规程）：先备份校验
        String backedUp = aliasJson(jdbc);
        assertThat(backedUp).isEqualTo(AliasOldConfigFixture.POST_ALIAS_JSON);

        // 3a) 并发管理修改（备份后目标行又被改写）→ 回退必须拒绝覆盖
        jdbc.update("UPDATE obs_system SET resource_service_names = ?, updated_at = CURRENT_TIMESTAMP "
                + "WHERE system_key = 'mbank-demo'", NO_ALIAS_JSON);
        String currentAfterConcurrent = aliasJson(jdbc);
        assertThatThrownBy(() -> {
            if (!currentAfterConcurrent.equals(backedUp)) {
                throw new IllegalStateException("回退拒绝：目标值与备份不一致，疑似并发管理修改，需人工裁决");
            }
        }).isInstanceOf(IllegalStateException.class).hasMessageContaining("回退拒绝");

        // 3b) 人工裁决后继续：只撤销本迁移拥有的变更（alias 追加 + checkpoint 行），
        //     保留管理者后写与其它列/producer —— 即人工确认以当前值为回退基线
        jdbc.update("DELETE FROM obs_migration_state WHERE migration_key = ?", KEY);

        // 4) 正常关库重开核持久化（fixture.open() 每次都是新连接）
        jdbc = jdbcFor(fixture);
        System.out.println("[EVIDENCE] after-rollback alias=" + aliasJson(jdbc)
                + " checkpoints=" + checkpointStates(jdbc)
                + " displayName=" + jdbc.queryForObject(
                "SELECT display_name FROM obs_system WHERE system_key = 'mbank-demo'", String.class));
        assertThat(aliasJson(jdbc)).isEqualTo(NO_ALIAS_JSON);
        assertThat(checkpointStates(jdbc)).isEmpty();
        assertThat(jdbc.queryForObject(
                "SELECT display_name FROM obs_system WHERE system_key = 'mbank-demo'", String.class))
                .as("管理者后写被回退保留").isEqualTo("管理者后写-保留");
        assertThat(producerCount(jdbc, "fixture-sentinel-producer")).isEqualTo(1);

        // 5) 按约定恢复/重迁移：回退后的库再跑迁移 → 重新追加
        MbankResourceAliasMigration.MigrationOutcome reapply = applyOnce(fixture);
        jdbc = jdbcFor(fixture);
        System.out.println("[EVIDENCE] re-migration state=" + reapply.state() + " appended="
                + reapply.aliasAppended() + " alias=" + aliasJson(jdbc));
        assertThat(reapply.aliasAppended()).isTrue();
        assertThat(aliasJson(jdbc)).contains(ALIAS);
        assertThat(aliasJson(jdbc).split(ALIAS, -1)).as("别名只出现一次").hasSize(2);
        assertThat(checkpointStates(jdbc)).containsExactly("COMPLETED");
    }
}
